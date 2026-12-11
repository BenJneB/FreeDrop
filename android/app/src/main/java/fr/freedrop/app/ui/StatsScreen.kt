package fr.freedrop.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.freedrop.app.R
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MONTH_SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM", Locale.FRANCE)
private val MONTH_LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRANCE)
private val BARS_HEIGHT = 140.dp

/**
 * Écran Statistiques (W5), ouvert depuis l'historique : total économisé (le même que l'historique), nombre de jeux
 * récupérés, économie des 12 derniers mois, par boutique, et plus belle économie. Couleurs du thème : lisible en
 * clair comme en sombre.
 */
@Composable
fun StatsScreen(onBack: () -> Unit, viewModel: StatsViewModel = viewModel(factory = StatsViewModel.Factory)) {
    val stats by viewModel.stats.collectAsStateWithLifecycle()

    Scaffold(topBar = { BackTopBar(stringResource(R.string.stats_title), onBack) }) { padding ->
        val current = stats ?: return@Scaffold
        if (current.claimedCount == 0) {
            EmptyState(stringResource(R.string.stats_empty), modifier = Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                pluralStringResource(R.plurals.stats_claimed_count, current.claimedCount, current.claimedCount),
                style = MaterialTheme.typography.titleMedium,
            )
            if (current.saved.totals.isNotEmpty()) {
                SavedTotal(current.saved)
            }
            SectionTitle(stringResource(R.string.stats_by_month))
            MonthBars(current.months)
            if (current.byStore.isNotEmpty()) {
                SectionTitle(stringResource(R.string.stats_by_store))
                StoreBars(current.byStore)
            }
            current.best?.let { best ->
                SectionTitle(stringResource(R.string.stats_best))
                Text(best.title, style = MaterialTheme.typography.bodyLarge)
                best.worth?.let { WorthText(it) }
            }
        }
    }
}

/** Douze barres verticales ; chacune est lue « décembre 2026 : 12,49 € » par TalkBack. */
@Composable
private fun MonthBars(months: List<MonthSaving>) {
    val max = months.maxOf { it.cents }.coerceAtLeast(1)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (month in months) {
            val amount = formatMoney(month.cents, "EUR")
            val description = stringResource(R.string.stats_bar_description, month.month.format(MONTH_LONG), amount)
            Column(
                modifier = Modifier.weight(1f).clearAndSetSemantics { contentDescription = description },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(modifier = Modifier.height(BARS_HEIGHT), contentAlignment = Alignment.BottomCenter) {
                    val fraction = month.cents.toFloat() / max
                    if (month.cents > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(BARS_HEIGHT * fraction.coerceAtLeast(0.03f))
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
                Text(
                    month.month.format(MONTH_SHORT).removeSuffix("."),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Une ligne par boutique : nom, montant, barre proportionnelle à la plus grosse économie. */
@Composable
private fun StoreBars(stores: List<StoreSaving>) {
    val max = stores.first().cents.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (store in stores) {
            val amount = formatMoney(store.cents, "EUR")
            Column(
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = "${store.store.label} : $amount"
                },
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(store.store.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(amount, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(store.cents.toFloat() / max)
                            .height(8.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}
