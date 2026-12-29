package screentime.core

import java.time.ZoneId

/** Everything the gate depends on, as stored: the rules, pending loosening edits, sessions, places you're at and extra time. */
data class Snapshot(
    val config: Config = Config(),
    val pending: List<Pending> = emptyList(),
    val sessions: List<Session> = emptyList(),
    val presence: Map<String, Presence> = emptyMap(),
    val extra: ExtraBalance = ExtraBalance(),
) {
    /** The rules in effect at [now], with the pending edits that are due. */
    fun rules(now: Long): Config = config.applying(pending, now)

    fun evaluate(now: Long, zone: ZoneId): Evaluation = evaluate(rules(now), sessions, presence, now, zone)

    /** The rules as they'll be once every pending edit is in: what editors start from. */
    fun planned(): Config = pending.sortedBy { it.effectiveAt }.fold(config) { c, p -> c.apply(p.change) }

    /** Pending edits not yet in effect, soonest first. */
    fun waiting(now: Long): List<Pending> = pending.filter { it.effectiveAt > now }.sortedBy { it.effectiveAt }
}
