package fr.freedrop.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import fr.freedrop.app.R
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATE_TIME = DateTimeFormatter.ofPattern("d MMMM 'à' HH'h'mm", Locale.FRENCH)

/** « 3 décembre à 14h05 », dans le fuseau du téléphone. */
fun formatDateTime(instant: Instant): String = DATE_TIME.format(instant.atZone(ZoneId.systemDefault()))

/** « à l'instant », « il y a 12 min », « il y a 3 h », « il y a 2 j ». */
@Composable
fun agoText(then: Instant, now: Instant): String {
    val elapsed = Duration.between(then, now)
    return when {
        elapsed.toDays() >= 1 -> stringResource(R.string.ago_days, elapsed.toDays())
        elapsed.toHours() >= 1 -> stringResource(R.string.ago_hours, elapsed.toHours())
        elapsed.toMinutes() >= 1 -> stringResource(R.string.ago_minutes, elapsed.toMinutes())
        else -> stringResource(R.string.ago_now)
    }
}
