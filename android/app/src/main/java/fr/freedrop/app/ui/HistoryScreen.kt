package fr.freedrop.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import fr.freedrop.app.R
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.isEnded
import fr.freedrop.app.data.db.isExpired
import fr.freedrop.app.data.source.Store
import java.time.Instant

/**
 * Écran Historique : jeux récupérés (toutes boutiques), ignorés, terminés et déjà possédés (boutiques suivies).
 * La base garde les jeux terminés 180 jours, et les jeux récupérés pour toujours. Filtre par boutique en haut
 * (boutiques présentes seulement, non mémorisé), qui s'applique aussi au total économisé.
 */
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onOpenStats: () -> Unit,
    viewModel: HistoryViewModel = viewModel(factory = HistoryViewModel.Factory),
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    // Boutique choisie (null : toutes).
    var filter by rememberSaveable { mutableStateOf<Store?>(null) }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.history_title), onBack) }) { padding ->
        val current = history ?: return@Scaffold
        if (current.isEmpty()) {
            EmptyState(stringResource(R.string.history_empty), modifier = Modifier.padding(padding))
            return@Scaffold
        }
        val stores = remember(current) { current.stores }
        // Plus aucun jeu de cette boutique (dernier « Rétablir », purge) : son bouton a disparu, le filtre aussi.
        if (filter != null && filter !in stores) filter = null
        val shown = remember(current, filter) { current.filteredBy(filter) }
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (stores.size > 1) {
                item(key = "filter") {
                    StoreFilterChips(
                        stores, filter, onSelect = { filter = it },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    )
                }
            }
            if (shown.saved.totals.isNotEmpty()) {
                item(key = "saved") { SavedTotal(shown.saved, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) }
            }
            if (current.claimed.isNotEmpty()) {
                item(key = "stats") {
                    TextButton(onClick = onOpenStats, modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text(stringResource(R.string.stats_open))
                    }
                }
            }
            section(R.string.history_claimed, shown.claimed, shown.now) { game ->
                if (game.canUnclaim(shown.now)) {
                    TextButton(onClick = { viewModel.unclaim(game) }) { Text(stringResource(R.string.undo)) }
                }
            }
            section(R.string.history_dismissed, shown.dismissed, shown.now) { game ->
                TextButton(onClick = { viewModel.restore(game) }) { Text(stringResource(R.string.action_restore)) }
            }
            section(R.string.history_ended, shown.ended, shown.now, action = null)
            section(R.string.history_owned, shown.owned, shown.now) { game ->
                TextButton(onClick = { viewModel.rejectOwned(game) }) { Text(stringResource(R.string.action_not_owned)) }
            }
        }
    }
}

private fun LazyListScope.section(
    title: Int,
    games: List<GameEntity>,
    now: Instant,
    action: (@Composable (GameEntity) -> Unit)?,
) {
    if (games.isEmpty()) return
    item(key = "header-$title") {
        SectionTitle(
            stringResource(title),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        )
    }
    items(games, key = { "$title-${it.id}" }) { game -> HistoryRow(game, now, action) }
}

/** « Économisé : ~26,18 € » : prix habituels des jeux récupérés, avec une note si des dollars y sont comptés. */
@Composable
fun SavedTotal(saved: Savings, modifier: Modifier = Modifier) {
    val separator = stringResource(R.string.history_saved_sum_separator)
    val total = saved.totals.entries.joinToString(separator) { (currency, cents) -> formatMoney(cents, currency) }
    Column(modifier = modifier) {
        SectionTitle(stringResource(if (saved.approximate) R.string.history_saved_approx else R.string.history_saved, total))
        if (saved.approximate) HelpText(stringResource(R.string.history_saved_dollars_note))
    }
}

@Composable
private fun HistoryRow(game: GameEntity, now: Instant, action: (@Composable (GameEntity) -> Unit)?) {
    ListItem(
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                StoreBadge(game.store)
                if (game.claimed) game.worth?.let { WorthText(it) }
                Text(endText(game, now), style = MaterialTheme.typography.bodySmall)
            }
        },
        leadingContent = game.imageUrl?.let { url ->
            {
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 80.dp, height = 45.dp).clip(MaterialTheme.shapes.small),
                )
            }
        },
        trailingContent = action?.let { { it(game) } },
    ) { Text(game.title) }
}

/**
 * « jusqu'au 4 décembre à 17h00 » / « terminé le … », ou dernière apparition pour une offre retirée par sa source
 * sans date de fin passée (sinon un jeu de « Terminés » afficherait « jusqu'au » une date à venir).
 */
@Composable
private fun endText(game: GameEntity, now: Instant): String {
    val end = game.endsAt
    return when {
        end != null && game.isExpired(now) -> stringResource(R.string.history_ended_at, formatDateTime(end))
        game.isEnded(now) -> stringResource(R.string.history_last_seen, formatDateTime(game.lastSeenAt))
        end == null -> stringResource(R.string.ends_unknown)
        else -> stringResource(R.string.history_until, formatDateTime(end))
    }
}
