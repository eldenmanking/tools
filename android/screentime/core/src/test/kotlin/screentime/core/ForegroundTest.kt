package screentime.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForegroundTest {
    private fun ev(t: Long, pkg: String, kind: AppEvent.Kind, cls: String = "$pkg.Main") = AppEvent(t, pkg, cls, kind)

    @Test
    fun theLatestResumedActivityIsInFront() {
        val events = listOf(
            ev(1, "com.example.launcher", AppEvent.Kind.RESUMED),
            ev(2, "com.example.launcher", AppEvent.Kind.PAUSED),
            ev(3, "com.example.video", AppEvent.Kind.RESUMED),
        )
        assertEquals("com.example.video", foregroundPackage(events))
        assertEquals("com.example.video", foregroundPackage(events.reversed())) // order doesn't matter
    }

    @Test
    fun aPausedActivityIsNotInFront() {
        val events = listOf(
            ev(1, "com.example.notes", AppEvent.Kind.RESUMED),
            ev(5, "com.example.video", AppEvent.Kind.RESUMED),
            ev(6, "com.example.video", AppEvent.Kind.PAUSED),
            ev(7, "com.example.video", AppEvent.Kind.OTHER),
        )
        assertEquals("com.example.notes", foregroundPackage(events))
    }

    @Test
    fun switchingActivitiesInsideOneAppKeepsIt() {
        val events = listOf(
            ev(1, "com.example.video", AppEvent.Kind.RESUMED, "List"),
            ev(2, "com.example.video", AppEvent.Kind.PAUSED, "List"),
            ev(3, "com.example.video", AppEvent.Kind.RESUMED, "Player"),
        )
        assertEquals("com.example.video", foregroundPackage(events))
    }

    @Test
    fun noEventsMeansUnknown() {
        assertNull(foregroundPackage(emptyList()))
    }
}

class ForegroundTrackerTest {
    private fun ev(t: Long, pkg: String, kind: AppEvent.Kind) = AppEvent(t, pkg, "$pkg.Main", kind)

    @Test
    fun keepsStateAcrossBatches() {
        val t = ForegroundTracker()
        assertNull(t.update(emptyList()))
        assertEquals("com.example.video", t.update(listOf(ev(1, "com.example.video", AppEvent.Kind.RESUMED))))
        // A later poll with no new events keeps the answer.
        assertEquals("com.example.video", t.update(emptyList()))
        // The app pauses and the launcher resumes in the next batch.
        val next = listOf(ev(5, "com.example.video", AppEvent.Kind.PAUSED), ev(6, "com.example.launcher", AppEvent.Kind.RESUMED))
        assertEquals("com.example.launcher", t.update(next))
        // The same events again (overlapping windows) change nothing.
        assertEquals("com.example.launcher", t.update(next))
    }

    @Test
    fun aPauseWithNothingResumedKeepsTheLastAnswer() {
        val t = ForegroundTracker()
        t.update(listOf(ev(1, "com.example.notes", AppEvent.Kind.RESUMED)))
        assertEquals("com.example.notes", t.update(listOf(ev(2, "com.example.notes", AppEvent.Kind.PAUSED))))
    }

    @Test
    fun overlappingBatchesDontBringBackStaleResumes() {
        val t = ForegroundTracker()
        assertEquals("a", t.update(listOf(ev(1, "a", AppEvent.Kind.RESUMED))))
        assertEquals("b", t.update(listOf(ev(1, "a", AppEvent.Kind.RESUMED), ev(2, "a", AppEvent.Kind.PAUSED), ev(3, "b", AppEvent.Kind.RESUMED))))
        // The same events again, with a late one: a's old resume doesn't come back.
        assertEquals("b", t.update(listOf(ev(1, "a", AppEvent.Kind.RESUMED), ev(2, "a", AppEvent.Kind.PAUSED), ev(3, "b", AppEvent.Kind.RESUMED))))
        // A late pause older than a newer resume of the same activity doesn't end it.
        assertEquals("a", t.update(listOf(ev(10, "a", AppEvent.Kind.RESUMED))))
        assertEquals("a", t.update(listOf(ev(5, "a", AppEvent.Kind.PAUSED))))
    }
}
