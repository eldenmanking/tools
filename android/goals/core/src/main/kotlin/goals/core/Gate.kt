package goals.core

import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** Whether apps are gated right now, judged from the last status the app fetched. */
sealed interface GateState {
    /** Rest day, done, between windows, or opened by the allowance or an unlock code: nothing is gated. */
    data object Open : GateState

    /**
     * Apps outside the allowlist are gated: in the window of a workout not done yet ([session];
     * null from servers before windows, or when only a focus block gates) and/or in a focus block
     * ([focus]).
     */
    data class Locked(val status: Status, val session: Session? = null, val focus: FocusRun? = null) : GateState {
        /** Not only a focus block: a workout gates, so logging it helps. */
        val workout: Boolean get() = session != null || focus == null
    }

    /**
     * The cached status can't vouch for today (never fetched, from an earlier day, or the
     * device clock is behind the last check). Gate until a fresh check says otherwise, so
     * going offline or winding the clock back doesn't unlock anything.
     */
    data class Unknown(val reason: String) : GateState
}

/** The zone "today" is judged in: the sheet's, from [cached], else [deviceZone]. */
fun statusZone(cached: Status?, deviceZone: ZoneId): ZoneId = cached?.timeZone?.let { zoneOrNull(it) } ?: deviceZone

/**
 * Judge [cached] (the last status fetched, or null) at [now], with what this device opened
 * itself ([unlocks]: the allowance, an unlock code). "Today" and the time of day are computed in
 * the sheet's time zone from the status, falling back to [deviceZone].
 */
fun gateState(cached: Status?, now: Instant, deviceZone: ZoneId, unlocks: Unlocks = Unlocks()): GateState {
    val zone = statusZone(cached, deviceZone)
    val checkedAt = cached?.serverTime?.let { instantOrNull(it) }
    val clockBehind = checkedAt != null && now.isBefore(checkedAt.minusSeconds(CLOCK_SLACK_SECONDS))
    // now.atZone(zone).toLocalDate(), not LocalDate.ofInstant: that needs API 34, the tablet is 33.
    val today = now.atZone(zone).toLocalDate().toString()
    val base = when {
        cached == null -> GateState.Unknown("Not checked yet.")
        clockBehind -> GateState.Unknown("The clock is behind the last check.")
        today != cached.today -> GateState.Unknown("Last checked ${cached.today}.")
        else -> {
            val minute = minuteOfDay(now, zone)
            // An unlock code opens the day's workouts; focus blocks gate on their own.
            val workout = unlocks.openDay != today && cached.gatedAt(minute)
            val focus = cached.focusAt(minute)
            if (workout || focus != null) GateState.Locked(cached, if (workout) cached.gatedSession(minute) else null, focus)
            else GateState.Open
        }
    }
    if (base == GateState.Open) return base
    if (allowanceEnds(unlocks, now) != null) return GateState.Open
    // Offline, today's focus blocks aren't known either: the code opens everything.
    if (base is GateState.Unknown && !clockBehind && unlocks.openDay == today) return GateState.Open
    return base
}

/**
 * The breaks while in [state]: those of the workout or focus block gating, the shorter and less
 * often of the two when both do; the default while today isn't known.
 */
fun breaksFor(state: GateState): Breaks {
    val all = (state as? GateState.Locked)?.let { listOfNotNull(it.session?.breaks, it.focus?.breaks) }.orEmpty()
    if (all.isEmpty()) return Breaks.DEFAULT
    return Breaks(all.minOf { it.minutes }, all.maxOf { it.every })
}

/**
 * Whether opening [packageName] should show the gate. [alwaysAllowed] (this app, the
 * launcher, Settings) never is. While locked or unknown, only the allowlist of the last
 * status fetched is let through. When that status is from an earlier day the list may be
 * out of date until the next successful check.
 */
fun shouldGate(packageName: String, state: GateState, cached: Status?, alwaysAllowed: Set<String>): Boolean =
    when {
        state is GateState.Open -> false
        packageName in alwaysAllowed -> false
        else -> packageName !in (cached?.allowlist ?: emptyList())
    }

/** Device clock may run this far behind the server's before a cached status stops counting. */
private const val CLOCK_SLACK_SECONDS = 5 * 60L

/** When the running break ends, or null when none is running. */
fun allowanceEnds(u: Unlocks, now: Instant): Instant? {
    val start = u.allowanceStart?.let(Instant::ofEpochMilli) ?: return null
    val end = start.plus(Duration.ofMinutes((u.allowanceMinutes ?: Breaks.DEFAULT.minutes).toLong()))
    return if (!now.isBefore(start) && now.isBefore(end)) end else null
}

/**
 * When a break can be started again, or null if it can now: [breaks].every minutes after the last
 * one started. Winding the clock back only puts that further away.
 */
fun allowanceReady(u: Unlocks, now: Instant, breaks: Breaks = Breaks.DEFAULT): Instant? {
    val ready = u.allowanceStart?.let(Instant::ofEpochMilli)?.plus(Duration.ofMinutes(breaks.every.toLong())) ?: return null
    return if (now.isBefore(ready)) ready else null
}

/** Starts a break of [breaks].minutes at [now], or null when [breaks] has none or one isn't ready yet. */
fun startBreak(u: Unlocks, now: Instant, breaks: Breaks): Unlocks? =
    if (breaks.minutes <= 0 || allowanceReady(u, now, breaks) != null) null
    else u.copy(allowanceStart = now.toEpochMilli(), allowanceMinutes = breaks.minutes)

private fun zoneOrNull(id: String): ZoneId? = try { ZoneId.of(id) } catch (e: DateTimeException) { null }

private fun instantOrNull(s: String): Instant? = try { Instant.parse(s) } catch (e: DateTimeParseException) { null }
