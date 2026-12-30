package screentime.core

import kotlinx.serialization.Serializable

// Times are epoch milliseconds; minutes of the day are local to the zone passed to evaluate().

/** What a rule does while it applies. */
@Serializable
enum class Action { LOCK, OPEN }

/** A named set of apps that stay usable while a lock using it applies. */
@Serializable
data class Allowlist(val id: String, val name: String, val apps: Set<String> = emptySet())

/**
 * A weekly rule: on [days] (ISO, 1 = Monday .. 7 = Sunday) from [start] to [end], minutes of the day.
 * [end] < [start] runs past midnight into the next day (22:00–07:00); [start] == [end] is the whole day, midnight to midnight.
 * A LOCK uses [allowlistId]; a missing list allows nothing.
 */
@Serializable
data class Schedule(
    val id: String,
    val name: String,
    val days: Set<Int> = (1..7).toSet(),
    val start: Int,
    val end: Int,
    val action: Action = Action.LOCK,
    val allowlistId: String? = null,
    val enabled: Boolean = true,
)

/**
 * A circle on the map. While you are inside, [action] applies once you've been there [graceMin] minutes.
 * A place without an action is only a marker, e.g. the "here" of a lock that lasts until you leave.
 */
@Serializable
data class Place(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Int = 100,
    val action: Action? = Action.LOCK,
    val allowlistId: String? = null,
    val graceMin: Int = 5,
    val enabled: Boolean = true,
)

/** Whether you are at a place: inside since [enteredAt], or left at [exitedAt]. */
@Serializable
data class Presence(val placeId: String, val enteredAt: Long, val exitedAt: Long? = null) {
    /**
     * Entering again within [EXIT_DEBOUNCE_MS] of leaving is GPS jitter: you never left, so the grace
     * period doesn't start over.
     */
    fun entered(now: Long): Presence =
        if (exitedAt != null && now - exitedAt < EXIT_DEBOUNCE_MS) copy(exitedAt = null)
        else if (exitedAt == null) this
        else Presence(placeId, enteredAt = now)

    fun exited(now: Long): Presence = if (exitedAt == null) copy(exitedAt = now) else this

    /** Still counted as there at [now]: inside, or left less than [EXIT_DEBOUNCE_MS] ago. */
    fun there(now: Long): Boolean = now >= enteredAt && (exitedAt == null || now < exitedAt + EXIT_DEBOUNCE_MS)

    /** When leaving takes effect, or null while inside. */
    val leftAt: Long? get() = exitedAt?.plus(EXIT_DEBOUNCE_MS)

    companion object {
        fun entered(placeId: String, now: Long) = Presence(placeId, now)
    }
}

/**
 * Something you started on the Now screen. A LOCK runs from [startsAt] until the first of [endsAt],
 * leaving [untilLeavePlaceId], and [EDIT_DELAY_MS] after [endRequestedAt]. A BREAK opens everything
 * from [startsAt] to [endsAt].
 */
@Serializable
data class Session(
    val id: String,
    val kind: Kind,
    val startsAt: Long,
    val endsAt: Long? = null,
    val allowlistId: String? = null,
    val untilLeavePlaceId: String? = null,
    val endRequestedAt: Long? = null,
) {
    @Serializable
    enum class Kind { LOCK, BREAK }

    /** When it ends as far as is known now: null while it lasts until leaving a place you're still at. */
    fun endAt(presence: Map<String, Presence>): Long? = listOfNotNull(
        endsAt,
        endRequestedAt?.plus(EDIT_DELAY_MS),
        untilLeavePlaceId?.let { presence[it]?.leftAt },
    ).minOrNull()

    fun runs(now: Long, presence: Map<String, Presence>): Boolean =
        now >= startsAt && endAt(presence).let { it == null || now < it }

    fun over(now: Long, presence: Map<String, Presence>): Boolean = endAt(presence).let { it != null && now >= it }
}

/** Device-wide settings: what applies when no rule does, and the extra-time allowance. */
@Serializable
data class Settings(
    val defaultAction: Action = Action.OPEN,
    val defaultAllowlistId: String? = null,
    val extraMinutes: Int = 10,
    val rechargeHours: Int = 4,
) {
    val extraMs: Long get() = extraMinutes * 60_000L
    val rechargeMs: Long get() = rechargeHours * 3_600_000L
}

/** The rules as stored. */
@Serializable
data class Config(
    val allowlists: List<Allowlist> = emptyList(),
    val schedules: List<Schedule> = emptyList(),
    val places: List<Place> = emptyList(),
    val settings: Settings = Settings(),
) {
    fun allowlist(id: String?): Allowlist? = allowlists.firstOrNull { it.id == id }
    fun place(id: String?): Place? = places.firstOrNull { it.id == id }
}

/** Changes that loosen the rules wait this long; so does ending a lock early, and a break's start. */
const val EDIT_DELAY_MS = 30 * 60_000L

/** Leaving a place only counts after this long outside it. */
const val EXIT_DEBOUNCE_MS = 2 * 60_000L
