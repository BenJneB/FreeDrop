package fr.freedrop.app.data.source

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * Lit une date ISO 8601 comme `parse_date` de free_games.py :
 * `null`, vide ou `"N/A"` → null ; sans fuseau horaire → UTC ; illisible → null.
 * Accepte "2026-12-03T16:00:00.000Z", "2026-12-03T16:00:00+01:00" et "2026-12-10 23:59:00" (GamerPower).
 */
internal fun parseDate(value: String?): Instant? {
    if (value.isNullOrBlank() || value == "N/A") return null
    val iso = value.trim().replace(' ', 'T')
    return try {
        OffsetDateTime.parse(iso).toInstant()
    } catch (_: DateTimeParseException) {
        try {
            LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
