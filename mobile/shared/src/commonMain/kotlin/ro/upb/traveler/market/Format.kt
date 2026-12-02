package ro.upb.traveler.market

import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Milliseconds of an ISO 8601 instant (`2026-12-01T10:15:30Z`), or null when the text is not one. */
fun parseInstantMillis(iso: String): Long? =
    try {
        Instant.parse(iso).toEpochMilliseconds()
    } catch (_: IllegalArgumentException) {
        null
    }

private fun two(n: Int) = n.toString().padStart(2, '0')

/** `01.12.2026 12:15` in [zone]; the original text when [iso] cannot be read. */
fun formatDateTime(iso: String, zone: TimeZone = TimeZone.currentSystemDefault()): String =
    try {
        val t = Instant.parse(iso).toLocalDateTime(zone)
        "${two(t.day)}.${two(t.month.number)}.${t.year} ${two(t.hour)}:${two(t.minute)}"
    } catch (_: IllegalArgumentException) {
        iso
    }

/** `01.12.2026` in [zone]; the original text when [iso] cannot be read. */
fun formatDate(iso: String, zone: TimeZone = TimeZone.currentSystemDefault()): String =
    try {
        val t = Instant.parse(iso).toLocalDateTime(zone)
        "${two(t.day)}.${two(t.month.number)}.${t.year}"
    } catch (_: IllegalArgumentException) {
        iso
    }

/** `01.12.2026 12:15` for a time in epoch milliseconds, in [zone]. */
fun formatDateTime(epochMillis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String =
    formatDateTime(Instant.fromEpochMilliseconds(epochMillis).toString(), zone)
