package screentime.app.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test
import screentime.app.Need
import screentime.app.data.AppEntry
import screentime.core.Action
import screentime.core.Allowlist
import screentime.core.Change
import screentime.core.Config
import screentime.core.ExtraBalance
import screentime.core.LockLength
import screentime.core.Pending
import screentime.core.Place
import screentime.core.Presence
import screentime.core.Schedule
import screentime.core.Settings
import screentime.core.Snapshot
import screentime.core.breakFrom
import screentime.core.lockNow
import java.time.LocalDate
import java.time.ZoneOffset

/** Snapshots of the screens on a Pixel. Record with ./gradlew :app:recordPaparazziDebug, check with :app:verifyPaparazziDebug. */
class ScreensTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, showSystemUi = true)

    private val zone = ZoneOffset.UTC
    private fun at(h: Int, m: Int = 0) = LocalDate.of(2026, 12, 28).atTime(h, m).toInstant(zone).toEpochMilli()
    private val now = at(10, 12)

    private val work = Allowlist("w", "Work", setOf("mail", "cal", "docs"))
    private val calls = Allowlist("c", "Calls only", setOf("phone"))
    private val workHours = Schedule("s1", "Work hours", (1..5).toSet(), 9 * 60, 17 * 60, Action.LOCK, "w")
    private val lunch = Schedule("s2", "Lunch", (1..5).toSet(), 12 * 60, 13 * 60, Action.OPEN)
    private val night = Schedule("s3", "Night", (1..7).toSet(), 23 * 60, 7 * 60, Action.LOCK, "c", enabled = false)
    private val office = Place("p1", "Office", 40.0, -74.0, 150, Action.LOCK, "w", graceMin = 5)
    private val config = Config(listOf(calls, work), listOf(workHours, lunch, night), listOf(office), Settings(extraMinutes = 10))
    private val apps = listOf(AppEntry("Calendar", "cal"), AppEntry("Chat", "chat"), AppEntry("Docs", "docs"), AppEntry("Mail", "mail"), AppEntry("Video", "video"))

    private fun shot(content: @Composable () -> Unit) = paparazzi.snapshot { AppTheme { Surface { content() } } }

    @Test
    fun nowLocked() {
        val pending = Pending("x", Change.PutAllowlist(work.copy(apps = work.apps + "chat")), now - 10 * 60_000, now + 20 * 60_000)
        val s = Snapshot(
            config, listOf(pending),
            sessions = listOf(breakFrom("b", 15, now - 5 * 60_000)),
            extra = ExtraBalance(spentMs = 3 * 60_000, windowStartedAt = now - 3_600_000),
        )
        shot { NowScreen(nowState(s, now, zone, true), { _, _ -> }, {}, {}, {}, {}, {}) }
    }

    @Test
    fun nowLockedByYou() {
        val s = Snapshot(config, sessions = listOf(lockNow("l", "c", LockLength.EIGHT_HOURS, now - 3_600_000, zone).copy(endRequestedAt = now - 60_000)))
        shot { NowScreen(nowState(s, now, zone, true), { _, _ -> }, {}, {}, {}, {}, {}) }
    }

    @Test
    fun nowOpen() {
        shot { NowScreen(nowState(Snapshot(config), at(18), zone, true), { _, _ -> }, {}, {}, {}, {}, {}) }
    }

    @Test
    fun lockDialog() {
        shot { LockDialog(nowState(Snapshot(config), at(18), zone, true), {}, { _, _ -> }) }
    }

    @Test
    fun rules() {
        shot { RulesScreen(config.schedules, config.places, config.allowlists, null, setOf("schedule:s2"), {}, {}, {}, {}) }
    }

    @Test
    fun rulesWithPlacesError() {
        shot {
            RulesScreen(
                config.schedules, config.places, config.allowlists, null, emptySet(), {}, {}, {}, {},
                placesError = "Places aren't working: turn on Google Location Accuracy (Settings > Location > Location services).",
            )
        }
    }

    @Test
    fun rulesWithoutPlaces() {
        shot { RulesScreen(config.schedules, emptyList(), config.allowlists, "To use places, allow location all the time in Settings.", emptySet(), {}, {}, {}, {}) }
    }

    @Test
    fun scheduleEditor() {
        shot { ScheduleEditor(night, config.allowlists, isNew = false, {}, {}) }
    }

    @Test
    fun placeEditor() {
        shot { PlaceEditor(office, config.allowlists, isNew = false, { null }, {}, {}) }
    }

    @Test
    fun lists() {
        shot { ListsScreen(config.allowlists, setOf("allowlist:w"), {}) }
    }

    @Test
    fun listEditor() {
        shot { ListEditor(work, apps, isNew = false, inUse = "the schedule Work hours", {}, {}) }
    }

    @Test
    fun settings() {
        shot {
            SettingsScreen(
                config.settings.copy(defaultAction = Action.LOCK, defaultAllowlistId = "c"), config.allowlists,
                listOf(Need.LOCATION, Need.BACKGROUND_LOCATION), waiting = false, {}, {},
            )
        }
    }

    @Test
    fun gate() {
        val s = Snapshot(config, presence = mapOf("p1" to Presence.entered("p1", at(8))))
        val e = s.evaluate(now, zone)
        shot {
            GateScreen(
                GateState(
                    screentime.core.gateTitle(e.gate), "Video", screentime.core.gateLine(e, now, zone),
                    apps.filter { it.packageName in work.apps }, extraLeftMs = 7 * 60_000, breakText = null, breakStarts = "10:42",
                ),
                {}, {}, {}, {},
            )
        }
    }
}
