package screentime.core

import java.time.ZoneId

/** How long a lock you start lasts. */
enum class LockLength(val label: String) {
    HOUR("1 hour"),
    EIGHT_HOURS("8 hours"),
    UNTIL_I_LEAVE("Until I leave"),
    END_OF_DAY("Until the end of the day"),
}

/** A lock to [allowlistId] from [now]; [placeId] is where you are, for [LockLength.UNTIL_I_LEAVE]. */
fun lockNow(id: String, allowlistId: String, length: LockLength, now: Long, zone: ZoneId, placeId: String? = null) = Session(
    id = id,
    kind = Session.Kind.LOCK,
    startsAt = now,
    endsAt = when (length) {
        LockLength.HOUR -> now + 3_600_000L
        LockLength.EIGHT_HOURS -> now + 8 * 3_600_000L
        LockLength.UNTIL_I_LEAVE -> null
        LockLength.END_OF_DAY -> endOfDay(now, zone)
    },
    allowlistId = allowlistId,
    untilLeavePlaceId = placeId.takeIf { length == LockLength.UNTIL_I_LEAVE },
)

/** Break lengths offered, in minutes. */
val BREAK_MINUTES = listOf(5, 15, 30, 60)

/** A break of [minutes] that starts [BREAK_DELAY_MS] after [now]. */
fun breakFrom(id: String, minutes: Int, now: Long) = Session(
    id = id,
    kind = Session.Kind.BREAK,
    startsAt = now + BREAK_DELAY_MS,
    endsAt = now + BREAK_DELAY_MS + minutes * 60_000L,
)

/** Ask to end a lock early: it ends [EDIT_DELAY_MS] later, or at its own end if that's sooner. */
fun Session.requestEnd(now: Long): Session = if (endRequestedAt == null) copy(endRequestedAt = now) else this

/** Sessions that are over and can be dropped. */
fun List<Session>.over(now: Long, presence: Map<String, Presence>) = filter { it.over(now, presence) }
