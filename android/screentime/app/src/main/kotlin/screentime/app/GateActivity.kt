package screentime.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import screentime.app.data.AppEntry
import screentime.app.data.Repository
import screentime.app.data.appLabel
import screentime.app.ui.AppTheme
import screentime.app.ui.GateScreen
import screentime.app.ui.GateState
import screentime.core.BREAK_DELAY_MS
import screentime.core.Gate
import screentime.core.Session
import screentime.core.gateLine
import screentime.core.gateTitle
import screentime.core.whenText
import java.time.ZoneId

/**
 * Shown over a locked app by the watcher. It closes itself once the app is allowed again (extra time,
 * a break starting), which brings the app back.
 */
class GateActivity : ComponentActivity() {
    /** The locked app's name, from the watcher. */
    private var blocked by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        blocked = intent.getStringExtra(EXTRA_PACKAGE)?.let { appLabel(this, it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        blocked = intent.getStringExtra(EXTRA_PACKAGE)?.let { appLabel(this, it) }
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
        val repo = Repository.get(this)
        setContent {
            AppTheme {
                Surface {
                    val snapshot by repo.snapshots.collectAsState(null)
                    val scope = rememberCoroutineScope()
                    // Ticks, so the gate closes when a break starts.
                    val now by produceState(System.currentTimeMillis()) {
                        while (true) {
                            delay(1_000)
                            value = System.currentTimeMillis()
                        }
                    }
                    val s = snapshot ?: return@Surface
                    val zone = ZoneId.systemDefault()
                    val e = s.evaluate(now, zone)
                    val gate = e.gate
                    val open = gate !is Gate.Locked || s.extra.covers(s.rules(now).settings, now)
                    LaunchedEffect(open) { if (open) finish() }
                    if (gate !is Gate.Locked) return@Surface
                    val brk = s.sessions.firstOrNull { it.kind == Session.Kind.BREAK && !it.over(now, s.presence) }
                    GateScreen(
                        GateState(
                            title = gateTitle(gate),
                            blocked = blocked,
                            line = gateLine(e, now, zone),
                            allowed = gate.allowed.filter { packageManager.getLaunchIntentForPackage(it) != null }
                                .map { AppEntry(appLabel(this, it), it) }.sortedBy { it.label.lowercase() },
                            extraLeftMs = s.extra.remainingMs(s.rules(now).settings, now),
                            breakText = brk?.let { "Break at ${whenText(it.startsAt, now, zone)}" },
                            breakStarts = whenText(now + BREAK_DELAY_MS, now, zone),
                        ),
                        onExtra = { scope.launch { repo.startExtra() } },
                        onBreak = { scope.launch { repo.takeBreak(it) } },
                        onLaunch = { pkg ->
                            packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
                            finish()
                        },
                        onHome = ::goHome,
                    )
                }
            }
        }
    }

    companion object {
        /** The package of the app the gate covers. */
        const val EXTRA_PACKAGE = "package"
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
