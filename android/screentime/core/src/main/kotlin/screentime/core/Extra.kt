package screentime.core

import kotlinx.serialization.Serializable

/**
 * The extra-time allowance: [Settings.extraMinutes] that bypass any lock, refilled to full
 * [Settings.rechargeHours] after the first of them was spent ([windowStartedAt]). It's used up only
 * while a locked app is in front, and stops being [inUse] after [IDLE_MS] away from locked apps.
 */
@Serializable
data class ExtraBalance(
    val spentMs: Long = 0,
    val windowStartedAt: Long? = null,
    val inUse: Boolean = false,
    val lastUsedAt: Long? = null,
) {
    private fun expired(s: Settings, now: Long) = windowStartedAt != null && now >= windowStartedAt + s.rechargeMs

    /** With a finished recharge window refilled. */
    fun current(s: Settings, now: Long): ExtraBalance = if (expired(s, now)) ExtraBalance(inUse = inUse, lastUsedAt = lastUsedAt) else this

    fun remainingMs(s: Settings, now: Long): Long = (s.extraMs - current(s, now).spentMs).coerceAtLeast(0)

    /** When the allowance refills, or null when none of it has been spent. */
    fun rechargesAt(s: Settings, now: Long): Long? = current(s, now).windowStartedAt?.plus(s.rechargeMs)

    /** Whether locked apps are open right now through extra time. */
    fun covers(s: Settings, now: Long): Boolean = inUse && remainingMs(s, now) > 0

    /** Start using it (from the gate); does nothing when none is left. */
    fun start(s: Settings, now: Long): ExtraBalance =
        if (remainingMs(s, now) > 0) current(s, now).copy(inUse = true, lastUsedAt = now) else current(s, now)

    fun stop(): ExtraBalance = copy(inUse = false)

    /**
     * Account for [elapsedMs] up to [now]: spent if a locked app was in front ([lockedInFront]), and
     * no longer in use once it runs out or after [IDLE_MS] without a locked app.
     */
    fun tick(s: Settings, now: Long, elapsedMs: Long, lockedInFront: Boolean): ExtraBalance {
        val b = current(s, now)
        if (!b.inUse) return b
        return if (lockedInFront) b.spend(s, now, elapsedMs) else b.idle(now)
    }

    /** [ms] used up to [now] (starting the recharge window); no longer in use once none is left. */
    fun spend(s: Settings, now: Long, ms: Long): ExtraBalance {
        val b = current(s, now)
        if (ms <= 0) return if (b.inUse && b.spentMs >= s.extraMs) b.stop() else b
        val spent = (b.spentMs + ms).coerceAtMost(s.extraMs)
        val next = b.copy(spentMs = spent, windowStartedAt = b.windowStartedAt ?: (now - ms), lastUsedAt = now)
        return if (spent >= s.extraMs) next.stop() else next
    }

    /** No longer in use after [IDLE_MS] without a locked app in front. */
    fun idle(now: Long): ExtraBalance = if (inUse && lastUsedAt != null && now - lastUsedAt >= IDLE_MS) stop() else this

    companion object {
        /** Extra time stops after this long with no locked app in front, so it isn't left on by mistake. */
        const val IDLE_MS = 60_000L
    }
}

/** Whether [pkg] can be used: the rules allow it, or the rules lock it and extra time [covers] it. */
fun allows(gate: Gate, pkg: String, alwaysAllowed: Set<String>, extraCovers: Boolean): Boolean =
    gate is Gate.Open || pkg in alwaysAllowed || pkg in (gate as Gate.Locked).allowed || extraCovers
