package screentime.app.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import screentime.app.GateActivity
import screentime.app.MainActivity
import screentime.app.Permissions
import screentime.app.R
import screentime.app.data.Repository
import screentime.app.places.Geofences
import screentime.core.AppEvent
import screentime.core.ExtraBalance
import screentime.core.ForegroundTracker
import screentime.core.Gate
import screentime.core.Settings as RuleSettings
import screentime.core.Snapshot
import screentime.core.allows
import screentime.core.gateLine
import screentime.core.gateTitle
import java.time.ZoneId

/**
 * The always-on watcher, a foreground service. While the screen is on it polls the usage events
 * every [POLL_MS], judges the rules afresh, and starts [GateActivity] over any app they lock. It also
 * meters extra time, applies pending edits when they're due, and keeps the geofences in step with the
 * places.
 */
class WatchService : LifecycleService() {
    private val handler = Handler(Looper.getMainLooper())
    private val tracker = ForegroundTracker()
    private lateinit var usage: UsageStatsManager
    private lateinit var repo: Repository
    private lateinit var alwaysAllowed: Set<String>
    private var anchor: View? = null

    @Volatile private var snapshot: Snapshot? = null
    private var queriedTo = 0L
    private var lastTick = 0L
    private var lastDue = 0L
    private var canSee = true
    private var lastResync = 0L
    private var shown: Pair<String, String>? = null
    private var gatedPkg: String? = null
    private var frontPkg: String? = null
    private var previousPkg: String? = null
    private var gatedAt = 0L

    // Extra time: spent and not yet saved; saved but not yet back in the snapshot; when it was last
    // saved (spend() stamps lastUsedAt with that time, which tells when the save has landed); whether
    // a stop is on its way; and when a locked app was last in front.
    private var unsaved = 0L
    private var inFlight = 0L
    private var extraSavedAt = 0L
    private var stopping = false
    private var lockedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, POLL_MS)
        }
    }

    // Poll only while the screen is on: nothing can be opened while it's off.
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.removeCallbacks(tick)
            lastTick = 0L
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                handler.post(tick)
                resyncPlaces()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        usage = getSystemService(UsageStatsManager::class.java)
        repo = Repository.get(this)
        alwaysAllowed = alwaysAllowed()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Status", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        startForeground(NOTIFICATION_ID, build("Screen time", "Starting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        registerReceiver(
            screen,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            RECEIVER_NOT_EXPORTED,
        )
        lifecycleScope.launch {
            repo.applyDue()
            repo.snapshots.collect { snapshot = it }
        }
        // Keep the geofences in step with the places (markers included).
        lifecycleScope.launch {
            repo.snapshots.map { it.config.places }.distinctUntilChanged().collect { Geofences.sync(this@WatchService, it) }
        }
        // Recent history tells the tracker what is in front right now.
        queriedTo = System.currentTimeMillis() - LOOKBACK_MS
        handler.post(tick)
    }

    /**
     * Register the geofences again when the screen comes on, at most every [RESYNC_MS]: each registration
     * reports whether you're inside or out, which catches a leave Play services was slow to report.
     */
    private fun resyncPlaces() {
        val now = System.currentTimeMillis()
        val places = snapshot?.config?.places.orEmpty()
        if (places.isEmpty() || now - lastResync < RESYNC_MS) return
        lastResync = now
        lifecycleScope.launch { Geofences.sync(this@WatchService, places) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // Started again from the app, perhaps with location newly granted.
        lifecycleScope.launch { Geofences.sync(this@WatchService, repo.snapshot().config.places) }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        unregisterReceiver(screen)
        handler.removeCallbacks(dropAnchor)
        dropAnchor.run()
        super.onDestroy()
    }

    private fun check() {
        val now = System.currentTimeMillis()
        // The clock went back (set by hand): read from a little before now again.
        if (queriedTo > now) queriedTo = now - POLL_MS
        val pkg = tracker.update(readEvents(queriedTo, now))
        queriedTo = now
        val s = snapshot ?: return
        val zone = ZoneId.systemDefault()
        val e = s.evaluate(now, zone)
        val settings = s.rules(now).settings

        val elapsed = if (lastTick == 0L) 0L else (now - lastTick).coerceIn(0, 2 * POLL_MS)
        lastTick = now
        if (pkg != frontPkg) {
            previousPkg = frontPkg
            frontPkg = pkg
        }
        // The permission dialog, only over this app: a locked app could keep raising its own to stay in front.
        val allowed = if (pkg != null && pkg in PERMISSION_CONTROLLERS && previousPkg == packageName) alwaysAllowed + pkg else alwaysAllowed
        val lockedInFront = pkg != null && !allows(e.gate, pkg, allowed, extraCovers = false)
        val extraCovers = meter(s.extra, settings, now, elapsed, lockedInFront)

        if (now - lastDue > DUE_MS) {
            lastDue = now
            canSee = Permissions.canWatch(this)
            lifecycleScope.launch {
                repo.applyDue(now)
                // Registering failed (e.g. location accuracy off): try again.
                if (Geofences.error.value != null) Geofences.sync(this@WatchService, repo.snapshot().config.places)
            }
        }

        val notice = if (!canSee) {
            // Without usage access the events stop coming and nothing would be locked.
            "Not locking apps" to "Open Screen time and allow Usage access and Display over other apps."
        } else {
            gateTitle(e.gate).let { t -> if (e.gate is Gate.Locked && extraCovers) "Extra time" else t } to gateLine(e, now, zone)
        }
        if (notice != shown) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(notice.first, notice.second))
            shown = notice
        }

        if (pkg == null || allows(e.gate, pkg, allowed, extraCovers)) {
            gatedPkg = null
            return
        }
        // Once per app coming to the front, and again if it is still there after a while
        // (the gate was somehow dismissed without leaving the app).
        if (pkg != gatedPkg || now - gatedAt > REGATE_MS) {
            gatedPkg = pkg
            gatedAt = now
            Log.i(TAG, "gating $pkg")
            openGate(pkg)
        }
    }

    /**
     * Count extra time used while a locked app is in front, save it every [SAVE_EXTRA_MS] (adding to what's
     * stored, so a start from the gate isn't overwritten), and stop it when it runs out or after a minute
     * away. Until a save shows up in [stored], what it spent still counts. Returns whether it covers a
     * locked app now.
     */
    private fun meter(stored: ExtraBalance, settings: RuleSettings, now: Long, elapsed: Long, lockedInFront: Boolean): Boolean {
        val landed = (stored.lastUsedAt ?: 0) >= extraSavedAt
        if (landed) inFlight = 0
        if (!stored.inUse) {
            // Stopped elsewhere (the Now screen): what was used before still counts.
            if (unsaved > 0) saveExtra(settings, now, stop = false)
            stopping = false
            return false
        }
        if (stopping) return false
        if (lockedInFront) {
            unsaved += elapsed
            lockedAt = now
        }
        val left = stored.remainingMs(settings, now) - inFlight - unsaved
        val idle = now - maxOf(lockedAt, stored.lastUsedAt ?: 0) >= ExtraBalance.IDLE_MS
        if (left <= 0 || idle) {
            saveExtra(settings, now, stop = true)
            return false
        }
        if (unsaved > 0 && now - extraSavedAt >= SAVE_EXTRA_MS) saveExtra(settings, now, stop = false)
        return true
    }

    private fun saveExtra(settings: RuleSettings, now: Long, stop: Boolean) {
        val spent = unsaved
        unsaved = 0
        inFlight += spent
        extraSavedAt = now
        stopping = stop
        lifecycleScope.launch { repo.updateExtra { b -> b.spend(settings, now, spent).let { if (stop) it.stop() else it } } }
    }

    private fun readEvents(from: Long, to: Long): List<AppEvent> {
        val out = ArrayList<AppEvent>()
        val events = usage.queryEvents(from, to) ?: return out
        val e = UsageEvents.Event()
        while (events.getNextEvent(e)) {
            val kind = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> AppEvent.Kind.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> AppEvent.Kind.PAUSED
                else -> continue
            }
            out.add(AppEvent(e.timeStamp, e.packageName, e.className ?: "", kind))
        }
        return out
    }

    /**
     * Start [GateActivity] over the app in front. Android 15 lets an app with "Display over other apps"
     * start an activity from the background only while it shows an overlay window, so a 1-pixel one is
     * shown first, and dropped again shortly after (while it's up, Android notes that the app is
     * displaying over other apps).
     */
    private fun openGate(pkg: String) {
        val gate = Intent(this, GateActivity::class.java).putExtra(GateActivity.EXTRA_PACKAGE, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        handler.removeCallbacks(dropAnchor)
        val view = anchor ?: addAnchor()
        if (view == null) {
            startActivity(gate)
            return
        }
        // Once the window has been drawn, it counts as visible.
        view.post { handler.postDelayed({ startActivity(gate) }, ANCHOR_SETTLE_MS) }
        handler.postDelayed(dropAnchor, ANCHOR_KEEP_MS)
    }

    private val dropAnchor = Runnable {
        anchor?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        anchor = null
    }

    private fun addAnchor(): View? {
        if (!Settings.canDrawOverlays(this)) return null
        val view = View(this)
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        )
        return runCatching { getSystemService(WindowManager::class.java).addView(view, params); view }
            .onSuccess { anchor = it }
            .onFailure { Log.w(TAG, "no overlay anchor; the gate may not open over other apps", it) }
            .getOrNull()
    }

    private fun build(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_status)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
    }

    /**
     * This app, the launcher(s), Settings, the package installer, the phone and screens other apps
     * open (sign-in, share sheet, photo picker). The permission controller only over this app
     * ([PERMISSION_CONTROLLERS]): a locked app could keep raising its own permission dialog to stay in front.
     */
    private fun alwaysAllowed(): Set<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = packageManager.queryIntentActivities(home, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }
        return setOf(packageName) + launchers + SYSTEM_ALLOWED
    }

    companion object {
        private const val TAG = "ScreenTime"
        private const val CHANNEL = "status"
        private const val NOTIFICATION_ID = 1
        private const val POLL_MS = 1_000L
        private const val LOOKBACK_MS = 10 * 60_000L
        private const val REGATE_MS = 5_000L
        private const val DUE_MS = 60_000L
        private const val SAVE_EXTRA_MS = 15_000L
        private const val RESYNC_MS = 10 * 60_000L
        private val PERMISSION_CONTROLLERS = setOf("com.google.android.permissioncontroller", "com.android.permissioncontroller")
        private const val ANCHOR_SETTLE_MS = 50L
        private const val ANCHOR_KEEP_MS = 3_000L
        private val SYSTEM_ALLOWED = setOf(
            "com.android.settings",
            "com.android.systemui",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.phone",
            "com.google.android.dialer", // the Pixel's phone app: emergency calls
            // Screens other apps open: Google sign-in and account pickers, the share sheet, the photo picker.
            "com.google.android.gms",
            "com.android.intentresolver",
            "com.google.android.providers.media.module",
            "com.android.providers.media.module",
        )

        /** Start the watcher if the permissions it needs are granted. Safe to call repeatedly. */
        fun start(context: Context) {
            if (Permissions.canWatch(context)) context.startForegroundService(Intent(context, WatchService::class.java))
        }
    }
}
