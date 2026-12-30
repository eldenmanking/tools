package screentime.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Why the gate is open or locked; [name] is the rule's or list's name. */
data class Reason(val kind: Kind, val name: String = "") {
    enum class Kind { BREAK, LOCK_NOW, SCHEDULE, PLACE, DEFAULT }
}

/** What the rules say, before extra time. */
sealed interface Gate {
    val reasons: List<Reason>

    data class Open(override val reasons: List<Reason>) : Gate

    /** Only [allowed] (and the always-allowed system apps) can be used; [lists] names the allowlists. */
    data class Locked(val allowed: Set<String>, val lists: List<String>, override val reasons: List<Reason>) : Gate
}

/** The gate now, when it next changes (if known), and the next break waiting to start. */
data class Evaluation(val gate: Gate, val changesAt: Long?, val nextBreak: Session?)

/** A break starts this long after you ask for it. */
const val BREAK_DELAY_MS = EDIT_DELAY_MS

/** How far ahead [evaluate] looks for the next change. */
private const val HORIZON_MS = 8 * 24 * 3_600_000L

/**
 * The gate at [now]. First match wins: a running break opens everything; a lock you started locks to its
 * list; an OPEN schedule or place opens; LOCK schedules and places lock to the apps all their lists share;
 * otherwise the default. [presence] is keyed by place id; a lock until you leave a place with no presence
 * yet counts as still there.
 */
fun evaluate(config: Config, sessions: List<Session>, presence: Map<String, Presence>, now: Long, zone: ZoneId): Evaluation {
    val gate = gateAt(config, sessions, presence, now, zone)
    val changesAt = boundaries(config, sessions, presence, now, zone)
        .firstOrNull { gateAt(config, sessions, presence, it, zone) != gate }
    val nextBreak = sessions.filter { it.kind == Session.Kind.BREAK && it.startsAt > now }.minByOrNull { it.startsAt }
    return Evaluation(gate, changesAt, nextBreak)
}

/** The gate at [t], assuming you stay where [presence] says you are. */
fun gateAt(config: Config, sessions: List<Session>, presence: Map<String, Presence>, t: Long, zone: ZoneId): Gate {
    val running = sessions.filter { it.runs(t, presence) }
    if (running.any { it.kind == Session.Kind.BREAK }) return Gate.Open(listOf(Reason(Reason.Kind.BREAK)))

    val locks = running.filter { it.kind == Session.Kind.LOCK }
    if (locks.isNotEmpty()) {
        return locked(config, locks.map { it.allowlistId }, locks.map { Reason(Reason.Kind.LOCK_NOW) }.distinct())
    }

    val schedules = config.schedules.filter { it.enabled && it.appliesAt(t, zone) }
    val places = config.places.filter { it.appliesAt(presence[it.id], t) }
    val opens = schedules.filter { it.action == Action.OPEN }.map { Reason(Reason.Kind.SCHEDULE, it.name) } +
        places.filter { it.action == Action.OPEN }.map { Reason(Reason.Kind.PLACE, it.name) }
    if (opens.isNotEmpty()) return Gate.Open(opens)

    val lockSchedules = schedules.filter { it.action == Action.LOCK }
    val lockPlaces = places.filter { it.action == Action.LOCK }
    if (lockSchedules.isNotEmpty() || lockPlaces.isNotEmpty()) {
        return locked(
            config,
            lockSchedules.map { it.allowlistId } + lockPlaces.map { it.allowlistId },
            lockSchedules.map { Reason(Reason.Kind.SCHEDULE, it.name) } + lockPlaces.map { Reason(Reason.Kind.PLACE, it.name) },
        )
    }

    val s = config.settings
    return if (s.defaultAction == Action.LOCK) locked(config, listOf(s.defaultAllowlistId), listOf(Reason(Reason.Kind.DEFAULT)))
    else Gate.Open(listOf(Reason(Reason.Kind.DEFAULT)))
}

/** Locked to the apps every one of [listIds] allows; a missing list allows nothing. */
private fun locked(config: Config, listIds: List<String?>, reasons: List<Reason>): Gate.Locked {
    val lists = listIds.distinct().map { config.allowlist(it) }
    val allowed = lists.map { it?.apps ?: emptySet() }.reduce { a, b -> a intersect b }
    return Gate.Locked(allowed, lists.map { it?.name ?: "no list" }, reasons)
}

/** Whether the place's rule applies at [t]: enabled, you're there, and the grace period is over. */
fun Place.appliesAt(presence: Presence?, t: Long): Boolean =
    enabled && action != null && presence != null && presence.there(t) && t >= presence.enteredAt + graceMin * 60_000L

/** The schedule's occurrences that overlap [from, to), as [start, end) instants. */
fun Schedule.occurrences(from: Long, to: Long, zone: ZoneId): List<LongRange> {
    val first = Instant.ofEpochMilli(from).atZone(zone).toLocalDate().minusDays(1)
    val last = Instant.ofEpochMilli(to).atZone(zone).toLocalDate()
    val out = ArrayList<LongRange>()
    var d: LocalDate = first
    while (!d.isAfter(last)) {
        if (d.dayOfWeek.value in days) {
            // Local times, so a schedule keeps its hours on the days the clocks change.
            fun at(day: LocalDate, minute: Int) = day.atStartOfDay().plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli()
            val (s, e) = when {
                start == end -> at(d, 0) to at(d.plusDays(1), 0)
                end > start -> at(d, start) to at(d, end)
                else -> at(d, start) to at(d.plusDays(1), end)
            }
            if (e > from && s < to) out.add(s until e)
        }
        d = d.plusDays(1)
    }
    return out
}

fun Schedule.appliesAt(t: Long, zone: ZoneId): Boolean = occurrences(t, t + 1, zone).any { t in it }

/** Every instant after [now] where the gate might change, in order. */
private fun boundaries(config: Config, sessions: List<Session>, presence: Map<String, Presence>, now: Long, zone: ZoneId): List<Long> {
    val end = now + HORIZON_MS
    val out = sortedSetOf<Long>()
    config.schedules.filter { it.enabled }.forEach { s ->
        s.occurrences(now, end, zone).forEach { out.add(it.first); out.add(it.last + 1) }
    }
    config.places.forEach { p -> presence[p.id]?.let { out.add(it.enteredAt + p.graceMin * 60_000L); it.leftAt?.let(out::add) } }
    sessions.forEach { s -> out.add(s.startsAt); s.endAt(presence)?.let(out::add) }
    return out.filter { it > now && it <= end }
}
