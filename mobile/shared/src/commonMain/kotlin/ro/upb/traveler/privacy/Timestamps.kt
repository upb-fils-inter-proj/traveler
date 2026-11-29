package ro.upb.traveler.privacy

import kotlin.time.Instant

/** Milliseconds since 1970 of an ISO 8601 instant, or null if the text is not one. */
fun parseInstantMillis(text: String?): Long? =
    text?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

private fun two(n: Int) = n.toString().padStart(2, '0')

private fun civil(millis: Long): List<Int> {
    val seconds = millis.floorDiv(1000L)
    val days = seconds.floorDiv(86_400L)
    val secondOfDay = (seconds - days * 86_400L).toInt()
    // Days to year, month and day (proleptic Gregorian calendar).
    val z = days + 719_468
    val era = z.floorDiv(146_097L)
    val dayOfEra = (z - era * 146_097).toInt()
    val yearOfEra = (dayOfEra - dayOfEra / 1_460 + dayOfEra / 36_524 - dayOfEra / 146_096) / 365
    val dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
    val mp = (5 * dayOfYear + 2) / 153
    val day = dayOfYear - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = (yearOfEra + era * 400).toInt() + if (month <= 2) 1 else 0
    return listOf(year, month, day, secondOfDay / 3600, secondOfDay % 3600 / 60)
}

/** `31.12.2026`, in UTC. The app has no time zone library, so the dates are shown in UTC. */
fun formatDateUtc(millis: Long): String {
    val (y, m, d) = civil(millis)
    return "${two(d)}.${two(m)}.$y"
}

/** `31.12.2026 14:30`, in UTC. */
fun formatDateTimeUtc(millis: Long): String {
    val c = civil(millis)
    return "${formatDateUtc(millis)} ${two(c[3])}:${two(c[4])}"
}

/** `2026-12-31`, in UTC, for file names. */
fun formatIsoDateUtc(millis: Long): String {
    val (y, m, d) = civil(millis)
    return "$y-${two(m)}-${two(d)}"
}
