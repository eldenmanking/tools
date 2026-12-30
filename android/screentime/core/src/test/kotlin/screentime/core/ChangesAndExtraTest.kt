package screentime.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChangesTest {
    private val work = Allowlist("work", "Work", setOf("mail", "docs"))
    private val lock = Schedule("s", "Work hours", start = 9 * 60, end = 17 * 60, allowlistId = "work")
    private val open = Schedule("o", "Lunch", start = 12 * 60, end = 13 * 60, action = Action.OPEN)
    private val office = Place("p", "Office", 1.0, 2.0, allowlistId = "work")
    private val config = Config(listOf(work), listOf(lock, open), listOf(office))

    private fun loose(c: Change) = loosens(config, c)

    @Test
    fun allowlists() {
        assertTrue(loose(Change.PutAllowlist(work.copy(apps = work.apps + "game"))))
        assertFalse(loose(Change.PutAllowlist(work.copy(apps = setOf("mail")))))
        assertFalse(loose(Change.PutAllowlist(work.copy(name = "Focus"))))
        assertFalse(loose(Change.PutAllowlist(Allowlist("new", "New", setOf("game")))))
        assertFalse(loose(Change.Delete(Change.Kind.ALLOWLIST, "work")))
    }

    @Test
    fun lockRules() {
        assertFalse(loose(Change.PutSchedule(Schedule("n", "New", start = 0, end = 60, allowlistId = "work"))))
        assertFalse(loose(Change.PutSchedule(lock.copy(name = "Renamed"))))
        assertTrue(loose(Change.PutSchedule(lock.copy(end = 16 * 60))))
        assertTrue(loose(Change.PutSchedule(lock.copy(enabled = false))))
        assertTrue(loose(Change.Delete(Change.Kind.SCHEDULE, "s")))
        assertFalse(loose(Change.PutSchedule(lock)))
        // Enabling a disabled lock tightens.
        val off = config.copy(schedules = listOf(lock.copy(enabled = false)))
        assertFalse(loosens(off, Change.PutSchedule(lock)))
        assertFalse(loosens(off, Change.Delete(Change.Kind.SCHEDULE, "s")))
        assertTrue(loose(Change.PutPlace(office.copy(radiusM = 50))))
        assertTrue(loose(Change.Delete(Change.Kind.PLACE, "p")))
    }

    @Test
    fun openRules() {
        assertTrue(loose(Change.PutSchedule(Schedule("n", "Evening", start = 0, end = 60, action = Action.OPEN))))
        assertTrue(loose(Change.PutSchedule(open.copy(end = 14 * 60))))
        assertFalse(loose(Change.PutSchedule(open.copy(enabled = false))))
        assertFalse(loose(Change.Delete(Change.Kind.SCHEDULE, "o")))
        assertTrue(loose(Change.PutPlace(Place("h", "Home", 0.0, 0.0, action = Action.OPEN))))
        assertFalse(loose(Change.PutPlace(Place("h", "Here", 0.0, 0.0, action = null))))
    }

    @Test
    fun settings() {
        val locked = config.copy(settings = Settings(defaultAction = Action.LOCK, defaultAllowlistId = "work"))
        assertTrue(loosens(locked, Change.PutSettings(locked.settings.copy(defaultAction = Action.OPEN))))
        assertTrue(loosens(locked, Change.PutSettings(locked.settings.copy(defaultAllowlistId = "other"))))
        assertFalse(loose(Change.PutSettings(Settings(defaultAction = Action.LOCK, defaultAllowlistId = "work"))))
        assertTrue(loose(Change.PutSettings(Settings(extraMinutes = 20))))
        assertTrue(loose(Change.PutSettings(Settings(rechargeHours = 2))))
        assertFalse(loose(Change.PutSettings(Settings(extraMinutes = 5, rechargeHours = 8))))
    }

    @Test
    fun applyingOnlyDueChangesInOrder() {
        val p1 = Pending("1", Change.PutSchedule(lock.copy(end = 16 * 60)), 0, effectiveAt = 100)
        val p2 = Pending("2", Change.Delete(Change.Kind.SCHEDULE, "s"), 0, effectiveAt = 200)
        assertEquals(config, config.applying(listOf(p1, p2), 99))
        assertEquals(16 * 60, config.applying(listOf(p2, p1), 150).schedules.first { it.id == "s" }.end)
        assertTrue(config.applying(listOf(p2, p1), 200).schedules.none { it.id == "s" })
    }

    @Test
    fun json() {
        val changes = listOf(
            Change.PutAllowlist(work), Change.PutSchedule(lock), Change.PutPlace(office),
            Change.PutSettings(Settings(extraMinutes = 3)), Change.Delete(Change.Kind.PLACE, "p"),
        )
        changes.forEach { assertEquals(it, changeFromJson(it.toJson())) }
        assertEquals("schedule:s", Change.PutSchedule(lock).key)
        assertEquals(Change.Delete(Change.Kind.SCHEDULE, "s").key, Change.PutSchedule(lock).key)
    }
}

class ExtraTest {
    private val s = Settings(extraMinutes = 10, rechargeHours = 4)

    @Test
    fun spentOnlyWhileALockedAppIsInFront() {
        var b = ExtraBalance().start(s, at("10:00"))
        assertTrue(b.covers(s, at("10:00")))
        b = b.tick(s, at("10:01"), MIN, lockedInFront = true)
        assertEquals(9 * MIN, b.remainingMs(s, at("10:01")))
        b = b.tick(s, at("10:01") + 30_000, 30_000, lockedInFront = false)
        assertEquals(9 * MIN, b.remainingMs(s, at("10:02")))
        assertTrue(b.inUse)
        // A minute away from locked apps and it's no longer in use.
        b = b.tick(s, at("10:02"), 30_000, lockedInFront = false)
        assertFalse(b.inUse)
        assertFalse(b.covers(s, at("10:02")))
    }

    @Test
    fun runsOutAndRechargesFromTheFirstUse() {
        var b = ExtraBalance().start(s, at("10:00"))
        b = b.tick(s, at("10:10"), 10 * MIN, lockedInFront = true)
        assertFalse(b.inUse)
        assertEquals(0, b.remainingMs(s, at("10:10")))
        assertEquals(at("14:00"), b.rechargesAt(s, at("10:10")))
        // Can't start with nothing left.
        assertFalse(b.start(s, at("11:00")).inUse)
        assertEquals(10 * MIN, b.remainingMs(s, at("14:00")))
        assertEquals(null, b.rechargesAt(s, at("14:00")))
        assertTrue(b.start(s, at("14:00")).covers(s, at("14:00")))
    }

    @Test
    fun spendAndIdle() {
        val b = ExtraBalance().start(s, at("10:00"))
        assertEquals(b, b.spend(s, at("10:00"), 0))
        val used = b.spend(s, at("10:05"), 2 * MIN)
        assertEquals(8 * MIN, used.remainingMs(s, at("10:05")))
        assertEquals(at("10:03"), used.windowStartedAt)
        assertTrue(used.idle(at("10:05") + 59_000).inUse)
        assertFalse(used.idle(at("10:06")).inUse)
        assertFalse(b.spend(s, at("10:20"), 15 * MIN).inUse)
        // In use with nothing left (the allowance was lowered): spending nothing stops it.
        assertFalse(used.spend(s.copy(extraMinutes = 1), at("10:06"), 0).inUse)
    }

    @Test
    fun spendingIsCappedAtTheAllowance() {
        val b = ExtraBalance().start(s, at("10:00")).tick(s, at("10:20"), 20 * MIN, lockedInFront = true)
        assertEquals(10 * MIN, b.spentMs)
    }

    @Test
    fun allowsUsesTheGateAndExtraTime() {
        val locked = Gate.Locked(setOf("mail"), listOf("Work"), emptyList())
        assertTrue(allows(locked, "mail", emptySet(), false))
        assertTrue(allows(locked, "launcher", setOf("launcher"), false))
        assertFalse(allows(locked, "game", emptySet(), false))
        assertTrue(allows(locked, "game", emptySet(), true))
        assertTrue(allows(Gate.Open(emptyList()), "game", emptySet(), false))
    }

    @Test
    fun text() {
        assertEquals("7:00", countdownText(7 * MIN))
        assertEquals("0:45", countdownText(45_999))
        assertEquals("1:30:00", countdownText(90 * MIN))
        assertEquals("0:00", countdownText(-5))
        assertEquals("22:00–7:00", spanText(22 * 60, 7 * 60))
        assertEquals("all day", spanText(0, 0))
        assertEquals("0:00", clockText(MINUTES_PER_DAY))
    }
}

class TextTest {
    private val zone = java.time.ZoneOffset.UTC
    private val locked = Gate.Locked(setOf("mail"), listOf("Work", "Chat"), listOf(Reason(Reason.Kind.SCHEDULE, "Work hours"), Reason(Reason.Kind.PLACE, "Office")))

    @Test
    fun line() {
        val e = Evaluation(locked, at("17:00"), breakFrom("b", 5, at("14:00")))
        assertEquals("Locked to Work and Chat", gateTitle(locked))
        assertEquals("Work hours, At Office · until 17:00 · break at 14:30", gateLine(e, at("10:00"), zone))
        assertEquals("No rule applies", gateLine(Evaluation(Gate.Open(listOf(Reason(Reason.Kind.DEFAULT))), null, null), at("10:00"), zone))
        // A break that ends the lock is the "until".
        assertEquals("Work hours, At Office · until 14:30", gateLine(Evaluation(locked, at("14:30"), breakFrom("b", 5, at("14:00"))), at("10:00"), zone))
    }

    @Test
    fun whenAndDays() {
        assertEquals("tomorrow 9:00", whenText(at("09:00", 1), at("10:00"), zone))
        assertEquals("midnight", whenText(at("00:00", 1), at("10:00"), zone))
        assertEquals("tomorrow 0:30", whenText(at("00:30", 1), at("10:00"), zone))
        assertEquals("Weekdays", daysText((1..5).toSet()))
        assertEquals("Every day", daysText((1..7).toSet()))
    }
}

class SnapshotTest {
    private val lock = Schedule("s", "Work hours", start = 9 * 60, end = 17 * 60, allowlistId = "w")
    private val config = Config(listOf(Allowlist("w", "Work", setOf("mail"))), listOf(lock))

    @Test
    fun pendingEditsWaitButEditorsSeeThem() {
        val p = Pending("1", Change.PutSchedule(lock.copy(enabled = false)), at("10:00"), at("10:30"))
        val s = Snapshot(config, listOf(p))
        assertTrue(s.evaluate(at("10:29"), java.time.ZoneOffset.UTC).gate is Gate.Locked)
        assertTrue(s.evaluate(at("10:30"), java.time.ZoneOffset.UTC).gate is Gate.Open)
        assertFalse(s.planned().schedules.single().enabled)
        assertEquals(listOf(p), s.waiting(at("10:29")))
        assertEquals(emptyList(), s.waiting(at("10:30")))
        assertEquals("Turn off the schedule Work hours", changeText(p.change, config))
        assertEquals("Add 1 app to Work", changeText(Change.PutAllowlist(Allowlist("w", "Work", setOf("mail", "x"))), config))
    }
}
