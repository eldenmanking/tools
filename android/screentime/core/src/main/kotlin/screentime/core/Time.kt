package screentime.core

import java.time.Instant
import java.time.ZoneId

const val MINUTES_PER_DAY = 24 * 60

/** "6:30" or "06:30" -> 390; "24:00" is the end of the day. */
fun minuteOf(s: String): Int? {
    val m = Regex("""^(\d{1,2}):(\d{2})$""").find(s.trim()) ?: return null
    val h = m.groupValues[1].toInt()
    val min = m.groupValues[2].toInt()
    if (min > 59 || h > 24 || (h == 24 && min > 0)) return null
    return h * 60 + min
}

/** 390 -> "6:30", for showing. */
fun clockText(m: Int): String = "${m / 60 % 24}:%02d".format(m % 60)

/** [t] as a clock time in [zone], e.g. "17:00". */
fun clockText(t: Long, zone: ZoneId): String = Instant.ofEpochMilli(t).atZone(zone).let { clockText(it.hour * 60 + it.minute) }

/** "6:00–10:00", "22:00–7:00", or "all day". */
fun spanText(start: Int, end: Int): String = if (start == end) "all day" else "${clockText(start)}–${clockText(end)}"

/** The next midnight after [t] in [zone]. */
fun endOfDay(t: Long, zone: ZoneId): Long =
    Instant.ofEpochMilli(t).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

/** "45 s", "7 min", "1 h 30 min". */
fun durationText(ms: Long): String {
    val s = (ms + 999) / 1000
    if (s < 60) return "$s s"
    val min = (s + 59) / 60
    return if (min < 60) "$min min" else "${min / 60} h" + (min % 60).let { if (it > 0) " $it min" else "" }
}
