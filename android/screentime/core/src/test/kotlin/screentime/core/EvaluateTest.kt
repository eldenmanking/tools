package screentime.core

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val zone = ZoneOffset.UTC
private val monday = LocalDate.of(2026, 12, 28)

/** [hhmm] on the Monday plus [days], as epoch millis. */
internal fun at(hhmm: String, days: Long = 0): Long =
    monday.plusDays(days).atStartOfDay(zone).plusMinutes(minuteOf(hhmm)!!.toLong()).toInstant().toEpochMilli()

internal const val MIN = 60_000L

class EvaluateTest {
    private val work = Allowlist("work", "Work", setOf("mail", "docs"))
    private val chat = Allowlist("chat", "Chat", setOf("mail", "chat"))
    private val workHours = Schedule("s1", "Work hours", days = (1..5).toSet(), start = 9 * 60, end = 17 * 60, allowlistId = "work")
    private val base = Config(allowlists = listOf(work, chat), schedules = listOf(workHours))

    private fun gate(config: Config = base, now: Long, sessions: List<Session> = emptyList(), presence: Map<String, Presence> = emptyMap()) =
        evaluate(config, sessions, presence, now, zone)

    @Test
    fun scheduleLocksOnItsDaysAndHours() {
        val g = gate(now = at("10:00")).gate
        assertIs<Gate.Locked>(g)
        assertEquals(setOf("mail", "docs"), g.allowed)
        assertEquals(listOf(Reason(Reason.Kind.SCHEDULE, "Work hours")), g.reasons)
        assertIs<Gate.Open>(gate(now = at("08:59")).gate)
        assertIs<Gate.Open>(gate(now = at("17:00")).gate)
        assertIs<Gate.Open>(gate(now = at("10:00", days = 5)).gate) // Saturday
    }

    @Test
    fun changesAtIsTheNextDifferentGate() {
        assertEquals(at("17:00"), gate(now = at("10:00")).changesAt)
        assertEquals(at("09:00"), gate(now = at("08:00")).changesAt)
        // Friday evening: the next lock is Monday morning.
        assertEquals(at("09:00", days = 7), gate(now = at("18:00", days = 4)).changesAt)
    }

    @Test
    fun overnightScheduleRunsPastMidnight() {
        val night = Schedule("n", "Night", days = setOf(7), start = 22 * 60, end = 7 * 60, allowlistId = "chat")
        val config = Config(allowlists = listOf(chat), schedules = listOf(night))
        val sunday = 6L
        assertIs<Gate.Locked>(gate(config, at("23:00", sunday)).gate)
        assertIs<Gate.Locked>(gate(config, at("06:59", sunday + 1)).gate) // Monday morning, from Sunday's night
        assertIs<Gate.Open>(gate(config, at("07:00", sunday + 1)).gate)
        assertIs<Gate.Open>(gate(config, at("23:00")).gate) // Monday night isn't in its days
        assertEquals(at("07:00", sunday + 1), gate(config, at("23:00", sunday)).changesAt)
    }

    @Test
    fun startEqualToEndIsAllDay() {
        val all = Schedule("a", "All", days = setOf(1), start = 0, end = 0, allowlistId = "work")
        val config = Config(allowlists = listOf(work), schedules = listOf(all))
        assertIs<Gate.Locked>(gate(config, at("00:00")).gate)
        assertIs<Gate.Locked>(gate(config, at("23:59")).gate)
        assertIs<Gate.Open>(gate(config, at("00:00", 1)).gate)
    }

    @Test
    fun startEqualToEndAtAnyTimeIsTheCalendarDay() {
        val mon = Schedule("a", "Mon", days = setOf(1), start = 10 * 60, end = 10 * 60, allowlistId = "work")
        val config = Config(allowlists = listOf(work), schedules = listOf(mon))
        assertIs<Gate.Locked>(gate(config, at("09:00")).gate)
        assertIs<Gate.Open>(gate(config, at("09:00", 1)).gate)
    }

    @Test
    fun schedulesKeepTheirHoursWhenTheClocksChange() {
        val ny = java.time.ZoneId.of("America/New_York")
        val nine = Schedule("n", "Nine", start = 9 * 60, end = 17 * 60, allowlistId = "work")
        // 2027-03-14 (spring forward) and 2027-11-07 (fall back) are Sundays.
        for (day in listOf(LocalDate.of(2027, 3, 14), LocalDate.of(2027, 11, 7))) {
            val occ = nine.occurrences(day.atStartOfDay(ny).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(ny).toInstant().toEpochMilli(), ny)
                .first { java.time.Instant.ofEpochMilli(it.first).atZone(ny).toLocalDate() == day }
            assertEquals(day.atTime(9, 0).atZone(ny).toInstant().toEpochMilli(), occ.first)
            assertEquals(day.atTime(17, 0).atZone(ny).toInstant().toEpochMilli(), occ.last + 1)
        }
    }

    @Test
    fun severalLocksAllowOnlyAppsAllTheirListsShare() {
        val evening = Schedule("s2", "Evening", start = 16 * 60, end = 20 * 60, allowlistId = "chat")
        val g = gate(base.copy(schedules = listOf(workHours, evening)), at("16:30")).gate
        assertIs<Gate.Locked>(g)
        assertEquals(setOf("mail"), g.allowed)
        assertEquals(listOf("Work", "Chat"), g.lists)
    }

    @Test
    fun missingListAllowsNothing() {
        val g = gate(base.copy(allowlists = emptyList()), at("10:00")).gate
        assertIs<Gate.Locked>(g)
        assertEquals(emptySet(), g.allowed)
    }

    @Test
    fun openRuleBeatsLockRules() {
        val lunch = Schedule("l", "Lunch", start = 12 * 60, end = 13 * 60, action = Action.OPEN)
        val config = base.copy(schedules = listOf(workHours, lunch))
        assertEquals(Gate.Open(listOf(Reason(Reason.Kind.SCHEDULE, "Lunch"))), gate(config, at("12:30")).gate)
        assertEquals(at("13:00"), gate(config, at("12:30")).changesAt)
    }

    @Test
    fun defaultAppliesWhenNoRuleDoes() {
        val config = base.copy(settings = Settings(defaultAction = Action.LOCK, defaultAllowlistId = "chat"))
        val g = gate(config, at("20:00")).gate
        assertIs<Gate.Locked>(g)
        assertEquals(listOf(Reason(Reason.Kind.DEFAULT)), g.reasons)
        assertEquals(setOf("mail", "chat"), g.allowed)
        // An OPEN rule means something once the default locks.
        val evening = Schedule("e", "Evening", start = 19 * 60, end = 21 * 60, action = Action.OPEN)
        assertIs<Gate.Open>(gate(config.copy(schedules = listOf(evening)), at("20:00")).gate)
    }

    @Test
    fun lockNowBeatsOpenRulesAndEndsOnTime() {
        val lunch = Schedule("l", "Lunch", start = 12 * 60, end = 13 * 60, action = Action.OPEN)
        val config = base.copy(schedules = listOf(lunch))
        val lock = lockNow("x", "chat", LockLength.HOUR, at("12:10"), zone)
        val g = gate(config, at("12:20"), listOf(lock))
        assertEquals(Gate.Locked(setOf("mail", "chat"), listOf("Chat"), listOf(Reason(Reason.Kind.LOCK_NOW))), g.gate)
        assertEquals(at("13:10"), lock.endsAt)
        // When the lock ends, lunch is over and no rule applies.
        assertIs<Gate.Open>(gate(config, at("13:10"), listOf(lock)).gate)
    }

    @Test
    fun lockUntilEndOfDay() {
        val lock = lockNow("x", "chat", LockLength.END_OF_DAY, at("20:00"), zone)
        assertEquals(at("00:00", 1), lock.endsAt)
        assertIs<Gate.Locked>(gate(Config(listOf(chat)), at("23:59"), listOf(lock)).gate)
        assertIs<Gate.Open>(gate(Config(listOf(chat)), at("00:00", 1), listOf(lock)).gate)
    }

    @Test
    fun endingALockEarlyWaitsHalfAnHour() {
        val lock = lockNow("x", "chat", LockLength.EIGHT_HOURS, at("10:00"), zone).requestEnd(at("11:00"))
        val config = Config(listOf(chat))
        assertIs<Gate.Locked>(gate(config, at("11:29"), listOf(lock)).gate)
        assertIs<Gate.Open>(gate(config, at("11:30"), listOf(lock)).gate)
        assertEquals(at("11:30"), gate(config, at("11:00"), listOf(lock)).changesAt)
        // Asking again doesn't push the end back.
        assertEquals(lock, lock.requestEnd(at("11:20")))
    }

    @Test
    fun lockUntilILeave() {
        val home = Place("p", "Here", 0.0, 0.0, action = null)
        val config = Config(listOf(chat), places = listOf(home))
        val lock = lockNow("x", "chat", LockLength.UNTIL_I_LEAVE, at("10:00"), zone, placeId = "p")
        assertNull(lock.endsAt)
        // No presence yet: still locked.
        assertIs<Gate.Locked>(gate(config, at("15:00"), listOf(lock)).gate)
        val inside = mapOf("p" to Presence.entered("p", at("10:00")))
        assertIs<Gate.Locked>(gate(config, at("15:00"), listOf(lock), inside).gate)
        val left = mapOf("p" to inside.getValue("p").exited(at("16:00")))
        assertIs<Gate.Locked>(gate(config, at("16:01"), listOf(lock), left).gate)
        assertIs<Gate.Open>(gate(config, at("16:02"), listOf(lock), left).gate)
    }

    @Test
    fun breakStartsHalfAnHourLaterAndBeatsEverything() {
        val lock = lockNow("x", "chat", LockLength.EIGHT_HOURS, at("09:30"), zone)
        val brk = breakFrom("b", 15, at("10:00"))
        val sessions = listOf(lock, brk)
        val e = gate(now = at("10:00"), sessions = sessions)
        assertIs<Gate.Locked>(e.gate)
        assertEquals(brk, e.nextBreak)
        assertEquals(at("10:30"), e.changesAt)
        assertEquals(Gate.Open(listOf(Reason(Reason.Kind.BREAK))), gate(now = at("10:30"), sessions = sessions).gate)
        assertIs<Gate.Locked>(gate(now = at("10:45"), sessions = sessions).gate)
        assertNull(gate(now = at("10:31"), sessions = sessions).nextBreak)
    }

    @Test
    fun placeLocksAfterItsGracePeriod() {
        val office = Place("o", "Office", 1.0, 2.0, action = Action.LOCK, allowlistId = "work", graceMin = 5)
        val config = Config(listOf(work), places = listOf(office))
        val p = mapOf("o" to Presence.entered("o", at("08:00")))
        assertIs<Gate.Open>(gate(config, at("08:04"), presence = p).gate)
        assertEquals(at("08:05"), gate(config, at("08:04"), presence = p).changesAt)
        val g = gate(config, at("08:05"), presence = p).gate
        assertEquals(listOf(Reason(Reason.Kind.PLACE, "Office")), g.reasons)
        assertIs<Gate.Open>(gate(config.copy(places = listOf(office.copy(enabled = false))), at("09:00"), presence = p).gate)
    }

    @Test
    fun leavingAPlaceIsDebounced() {
        val office = Place("o", "Office", 1.0, 2.0, action = Action.LOCK, allowlistId = "work", graceMin = 5)
        val config = Config(listOf(work), places = listOf(office))
        val left = Presence.entered("o", at("08:00")).exited(at("12:00"))
        assertIs<Gate.Locked>(gate(config, at("12:01"), presence = mapOf("o" to left)).gate)
        assertIs<Gate.Open>(gate(config, at("12:02"), presence = mapOf("o" to left)).gate)
        // Back within the debounce: never left, no new grace period.
        val back = left.entered(at("12:01"))
        assertEquals(at("08:00"), back.enteredAt)
        assertIs<Gate.Locked>(gate(config, at("12:03"), presence = mapOf("o" to back)).gate)
        // Back after it: a new visit, with a new grace period.
        val later = left.entered(at("13:00"))
        assertEquals(at("13:00"), later.enteredAt)
        assertIs<Gate.Open>(gate(config, at("13:01"), presence = mapOf("o" to later)).gate)
    }

    @Test
    fun overSessions() {
        val lock = lockNow("x", "chat", LockLength.HOUR, at("10:00"), zone)
        val brk = breakFrom("b", 5, at("10:00"))
        assertEquals(emptyList(), listOf(lock, brk).over(at("10:30"), emptyMap()))
        assertEquals(listOf(brk, lock), listOf(brk, lock).over(at("11:00"), emptyMap()))
        assertTrue(lock.runs(at("10:59"), emptyMap()))
        assertFalse(lock.runs(at("09:59"), emptyMap()))
    }
}
