package screentime.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** "Open" or "Locked to Work", or "Locked to Work and Chat" when several locks share their apps. */
fun gateTitle(gate: Gate): String = when (gate) {
    is Gate.Open -> "Open"
    is Gate.Locked -> "Locked to " + gate.lists.joinToString(" and ")
}

/** What the gate is down to: "Work hours", "At Office", "Break", "Lock now" or "Default". */
fun reasonText(r: Reason): String = when (r.kind) {
    Reason.Kind.BREAK -> "Break"
    Reason.Kind.LOCK_NOW -> "Lock now"
    Reason.Kind.SCHEDULE -> r.name
    Reason.Kind.PLACE -> "At ${r.name}"
    Reason.Kind.DEFAULT -> "Default"
}

/** "Work hours · until 17:00 · break at 14:30"; the break is left out when it's what ends the lock. */
fun gateLine(e: Evaluation, now: Long, zone: ZoneId): String = listOfNotNull(
    if (e.gate.reasons.all { it.kind == Reason.Kind.DEFAULT }) {
        if (e.gate is Gate.Open) "No rule applies" else "By default"
    } else {
        e.gate.reasons.joinToString(", ") { reasonText(it) }
    },
    e.changesAt?.let { "until ${whenText(it, now, zone)}" },
    e.nextBreak?.takeIf { it.startsAt != e.changesAt }?.let { "break at ${whenText(it.startsAt, now, zone)}" },
).joinToString(" · ")

/** [t] as "17:00" today, "midnight" tonight, "tomorrow 9:00", or "Mon 9:00" within the week. */
fun whenText(t: Long, now: Long, zone: ZoneId): String {
    val at = Instant.ofEpochMilli(t).atZone(zone)
    val day = at.toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val clock = clockText(t, zone)
    return when {
        day == today -> clock
        day == today.plusDays(1) && at.toLocalTime() == java.time.LocalTime.MIDNIGHT -> "midnight"
        day == today.plusDays(1) -> "tomorrow $clock"
        else -> day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " $clock"
    }
}

/** "Weekdays", "Every day", "Weekends", or "Mon, Wed, Fri". */
fun daysText(days: Set<Int>): String = when (days) {
    (1..7).toSet() -> "Every day"
    (1..5).toSet() -> "Weekdays"
    setOf(6, 7) -> "Weekends"
    emptySet<Int>() -> "No days"
    else -> days.sorted().joinToString(", ") { java.time.DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
}

/** What a pending edit does, e.g. "Add 2 apps to Work" or "Delete the schedule Work hours". */
fun changeText(change: Change, config: Config): String = when (change) {
    is Change.PutAllowlist -> {
        val old = config.allowlist(change.list.id)
        val added = change.list.apps - (old?.apps ?: emptySet())
        if (old != null && added.isNotEmpty()) "Add ${added.size} app${if (added.size == 1) "" else "s"} to ${change.list.name}"
        else "Edit the list ${change.list.name}"
    }
    is Change.PutSchedule -> {
        val old = config.schedules.firstOrNull { it.id == change.schedule.id }
        when {
            old == null -> "Add the schedule ${change.schedule.name}"
            old.enabled && !change.schedule.enabled -> "Turn off the schedule ${change.schedule.name}"
            else -> "Edit the schedule ${change.schedule.name}"
        }
    }
    is Change.PutPlace -> {
        val old = config.place(change.place.id)
        when {
            old == null -> "Add the place ${change.place.name}"
            old.enabled && !change.place.enabled -> "Turn off the place ${change.place.name}"
            else -> "Edit the place ${change.place.name}"
        }
    }
    is Change.PutSettings -> "Change the settings"
    is Change.Delete -> when (change.kind) {
        Change.Kind.ALLOWLIST -> "Delete the list ${config.allowlist(change.id)?.name ?: ""}".trim()
        Change.Kind.SCHEDULE -> "Delete the schedule ${config.schedules.firstOrNull { it.id == change.id }?.name ?: ""}".trim()
        Change.Kind.PLACE -> "Delete the place ${config.place(change.id)?.name ?: ""}".trim()
    }
}
