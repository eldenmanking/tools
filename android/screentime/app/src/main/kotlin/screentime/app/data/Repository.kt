package screentime.app.data

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import screentime.core.Change
import screentime.core.Config
import screentime.core.EDIT_DELAY_MS
import screentime.core.EXIT_DEBOUNCE_MS
import screentime.core.ExtraBalance
import screentime.core.LockLength
import screentime.core.Pending
import screentime.core.Place
import screentime.core.Presence
import screentime.core.Session
import screentime.core.Settings
import screentime.core.Snapshot
import screentime.core.breakFrom
import screentime.core.lockNow
import screentime.core.loosens
import screentime.core.requestEnd
import java.time.ZoneId
import java.util.UUID

/**
 * The one place the app reads and writes its data. Every edit to the rules goes through [save], which
 * applies it now or, when it loosens them, keeps it pending for [EDIT_DELAY_MS]; a sync with a remote
 * would hook in here.
 */
class Repository private constructor(private val db: Db) {
    private val rules = db.rules()
    private val state = db.state()
    private val lock = Mutex()

    private val config: Flow<Config> = combine(rules.allowlists(), rules.schedules(), rules.places(), rules.settings()) { a, s, p, st ->
        Config(a.map { it.toModel() }, s.map { it.toModel() }, p.map { it.toModel() }, st?.toModel() ?: Settings())
    }

    /** Everything the gate depends on, updated on every write. */
    val snapshots: Flow<Snapshot> = combine(
        config,
        state.pending(),
        state.sessions(),
        state.presence(),
        state.extra(),
    ) { c, pending, sessions, presence, extra ->
        Snapshot(
            config = c,
            pending = pending.map { it.toModel() },
            sessions = sessions.map { it.toModel() },
            presence = presence.associate { it.placeId to it.toModel() },
            extra = extra?.toModel() ?: ExtraBalance(),
        )
    }.distinctUntilChanged()

    /** The rules as stored, read directly (safe inside a transaction, unlike the flows). */
    private suspend fun configNow() = Config(
        rules.allowlistsNow().map { it.toModel() },
        rules.schedulesNow().map { it.toModel() },
        rules.placesNow().map { it.toModel() },
        rules.settingsNow()?.toModel() ?: Settings(),
    )

    suspend fun snapshot(): Snapshot = snapshots.first()

    /**
     * Save [change]: it replaces any pending edit to the same thing, then applies now if it doesn't
     * loosen the rules in effect, or waits [EDIT_DELAY_MS]. Returns the [Pending] when it waits.
     */
    suspend fun save(change: Change, now: Long = System.currentTimeMillis()): Pending? = lock.withLock {
        db.withTransaction {
            applyDueLocked(now)
            state.deletePendingFor(change.key)
            if (loosens(configNow(), change)) {
                Pending(newId(), change, now, now + EDIT_DELAY_MS).also { state.put(it.toRow()) }
            } else {
                write(change, now)
                null
            }
        }
    }

    /** Drop a pending edit; the rules stay as they are. */
    suspend fun cancel(pending: Pending) = state.deletePending(pending.id)

    /** Write the pending edits that are due into the rules, and drop sessions that are over. */
    suspend fun applyDue(now: Long = System.currentTimeMillis()) = lock.withLock {
        db.withTransaction { applyDueLocked(now) }
    }

    private suspend fun applyDueLocked(now: Long) {
        state.due(now).forEach { row ->
            write(row.toModel().change, now)
            state.deletePending(row.id)
        }
        val presence = state.presenceNow().associate { it.placeId to it.toModel() }
        val (over, live) = state.sessionsNow().map { it.toModel() }.partition { it.over(now, presence) }
        over.forEach { state.deleteSession(it.id, now) }
        // Markers ("here" for a lock until you leave) go once no session uses them.
        val used = live.mapNotNull { it.untilLeavePlaceId }.toSet()
        rules.placesNow().filter { it.action == null && it.id !in used }.forEach { write(Change.Delete(Change.Kind.PLACE, it.id), now) }
    }

    private suspend fun write(change: Change, now: Long) {
        when (change) {
            is Change.PutAllowlist -> rules.put(change.list.toRow(now))
            is Change.PutSchedule -> rules.put(change.schedule.toRow(now))
            is Change.PutPlace -> {
                // Moved or resized: whether you're inside is no longer known; registering it again tells.
                val old = rules.placesNow().firstOrNull { it.id == change.place.id }
                val p = change.place
                if (old != null && (old.lat != p.lat || old.lng != p.lng || old.radiusM != p.radiusM)) state.deletePresence(p.id)
                rules.put(p.toRow(now))
            }
            is Change.PutSettings -> rules.put(change.settings.toRow(now))
            is Change.Delete -> when (change.kind) {
                Change.Kind.ALLOWLIST -> rules.deleteAllowlist(change.id, now)
                Change.Kind.SCHEDULE -> rules.deleteSchedule(change.id, now)
                Change.Kind.PLACE -> {
                    rules.deletePlace(change.id, now)
                    state.deletePresence(change.id)
                }
            }
        }
    }

    // Sessions: starting a lock or cancelling a break tightens, so they apply at once. Ending a
    // lock early waits (Session.requestEnd), and a break starts later (breakFrom).

    /**
     * Lock to [allowlistId] for [length]. A lock until you leave gets its own marker circle [here] (where you
     * are, or a copy of the place you're at), saved with the lock, so editing or deleting places can't
     * leave it without a way to end.
     */
    suspend fun lockNow(allowlistId: String, length: LockLength, zone: ZoneId, here: Circle? = null, now: Long = System.currentTimeMillis()) =
        lock.withLock {
            db.withTransaction {
                val marker = here?.let { Place(newId(), "Here", it.lat, it.lng, radiusM = it.radiusM, action = null, graceMin = 0) }
                marker?.let {
                    write(Change.PutPlace(it), now)
                    // You're at its centre (or inside the place it copies): a first report of "outside" from a
                    // poor fix then only ends the lock after the debounce, and is undone by entering again.
                    state.put(Presence.entered(it.id, now).toRow())
                }
                state.put(lockNow(newId(), allowlistId, length, now, zone, marker?.id).toRow(now))
            }
        }

    /** A circle on the map: where "until I leave" is. */
    data class Circle(val lat: Double, val lng: Double, val radiusM: Int = HERE_RADIUS_M)

    suspend fun takeBreak(minutes: Int, now: Long = System.currentTimeMillis()) = state.put(breakFrom(newId(), minutes, now).toRow(now))

    suspend fun endEarly(session: Session, now: Long = System.currentTimeMillis()) = state.put(session.requestEnd(now).toRow(now))

    suspend fun cancelBreak(session: Session, now: Long = System.currentTimeMillis()) = state.deleteSession(session.id, now)

    // Places: written by the geofence receiver.

    suspend fun entered(placeId: String, now: Long = System.currentTimeMillis()) {
        val p = state.presenceOf(placeId)?.toModel()?.entered(now) ?: Presence.entered(placeId, now)
        state.put(p.toRow())
    }

    /** Left, or (the first report after registering) outside already: either way, not there from [now]. */
    suspend fun exited(placeId: String, now: Long = System.currentTimeMillis()) {
        val p = state.presenceOf(placeId)?.toModel()?.exited(now)
            ?: (now - EXIT_DEBOUNCE_MS).let { Presence(placeId, enteredAt = it, exitedAt = it) }
        state.put(p.toRow())
    }

    // Extra time: every write is a read-modify-write under the lock, so the gate starting it and the
    // watcher metering it don't overwrite each other.

    suspend fun updateExtra(f: (ExtraBalance) -> ExtraBalance) = lock.withLock {
        db.withTransaction { state.put(f(state.extraNow()?.toModel() ?: ExtraBalance()).toRow()) }
    }

    suspend fun startExtra(now: Long = System.currentTimeMillis()) {
        val settings = snapshot().rules(now).settings
        updateExtra { it.start(settings, now) }
    }

    suspend fun stopExtra() = updateExtra { it.stop() }

    companion object {
        /** How big "here" is for a lock until you leave. */
        const val HERE_RADIUS_M = 150

        @Volatile private var instance: Repository? = null

        fun get(context: Context): Repository = instance ?: synchronized(this) {
            instance ?: Repository(Db.get(context)).also { instance = it }
        }

        fun newId(): String = UUID.randomUUID().toString()
    }
}
