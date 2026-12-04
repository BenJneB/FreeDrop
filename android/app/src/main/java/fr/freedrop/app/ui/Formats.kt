package fr.freedrop.app.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import fr.freedrop.app.R
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

private val DATE_TIME = DateTimeFormatter.ofPattern("d MMMM 'à' HH'h'mm", Locale.FRENCH)

/** « 3 décembre à 14h05 », dans le fuseau du téléphone. */
fun formatDateTime(instant: Instant): String = DATE_TIME.format(instant.atZone(ZoneId.systemDefault()))

/**
 * Montant en centimes : « 84,95 € » pour l'euro (format français), « $32.97 » pour le dollar (format des
 * valeurs de GamerPower), format français pour les autres devises (« 12,00 £ ») ; code brut si la devise est inconnue.
 */
fun formatMoney(cents: Long, currency: String): String {
    val locale = if (currency == "USD") Locale.US else Locale.FRANCE
    val format = NumberFormat.getCurrencyInstance(locale)
    try {
        format.currency = Currency.getInstance(currency)
    } catch (_: IllegalArgumentException) {
        return "%.2f %s".format(Locale.FRANCE, cents / 100.0, currency)
    }
    return format.format(cents / 100.0)
}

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

/** « Epic : HTTP 503 ; GamerPower : pas de réseau », pour un message à l'utilisateur. */
fun describeErrors(res: Resources, errors: Map<Source, SourceError>): String =
    errors.entries.joinToString(res.getString(R.string.source_error_separator)) { (source, error) ->
        res.getString(R.string.source_error_item, source.label, describeError(res, error))
    }

private fun describeError(res: Resources, error: SourceError): String = when (error) {
    is SourceError.Http -> res.getString(R.string.source_error_http, error.code)
    SourceError.NoNetwork -> res.getString(R.string.source_error_no_network)
    SourceError.Timeout -> res.getString(R.string.source_error_timeout)
    SourceError.Network -> res.getString(R.string.source_error_network)
    SourceError.Unreadable -> res.getString(R.string.source_error_unreadable)
    SourceError.Unexpected -> res.getString(R.string.source_error_unexpected)
}
