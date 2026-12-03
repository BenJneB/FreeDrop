package fr.freedrop.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.isExpired
import fr.freedrop.app.data.db.isUpcoming
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.Instant

/** Historique, en trois listes triées du plus récent au plus ancien. */
data class History(
    val claimed: List<GameEntity> = emptyList(),
    /** Encore proposés mais ignorés : on peut les remettre dans « En cours ». */
    val dismissed: List<GameEntity> = emptyList(),
    /** Terminés sans avoir été récupérés. */
    val ended: List<GameEntity> = emptyList(),
) {
    fun isEmpty() = claimed.isEmpty() && dismissed.isEmpty() && ended.isEmpty()
}

/**
 * Range les jeux de la base pour l'historique : récupérés, ignorés (encore en cours), terminés sans être récupérés.
 * Les jeux en cours ni récupérés ni ignorés, et les jeux à venir, n'y figurent pas.
 */
internal fun splitHistory(games: List<GameEntity>, now: Instant): History {
    val recentFirst = games.sortedWith(compareByDescending<GameEntity> { it.endsAt ?: it.lastSeenAt })
    val ended = { game: GameEntity -> !game.available || game.isExpired(now) }
    return History(
        claimed = recentFirst.filter { it.claimed },
        dismissed = recentFirst.filter { !it.claimed && it.dismissed && !ended(it) },
        ended = recentFirst.filter { !it.claimed && ended(it) && !it.isUpcoming(now) },
    )
}

/** Écran Historique : jeux récupérés, ignorés et terminés des boutiques suivies. La base garde les jeux terminés 180 jours. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val container = LocalContext.current.appContainer
    val repository = container.repository
    val scope = rememberCoroutineScope()
    // Comme l'accueil, l'historique ne montre que les boutiques suivies.
    val games by remember {
        combine(repository.allGames, container.settings.prefs) { all, prefs -> all.filter { prefs.follows(it.store) } }
    }.collectAsStateWithLifecycle(initialValue = null)
    val now = remember(games) { Instant.now() }
    val history = games?.let { splitHistory(it, now) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        when {
            history == null -> Unit
            history.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), Alignment.Center) {
                Text(
                    stringResource(R.string.history_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }
            else -> LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                section(R.string.history_claimed, history.claimed) { game ->
                    TextButton(onClick = { scope.launch { repository.setClaimed(game.id, false) } }) {
                        Text(stringResource(R.string.undo))
                    }
                }
                section(R.string.history_dismissed, history.dismissed) { game ->
                    TextButton(onClick = { scope.launch { repository.setDismissed(game.id, false) } }) {
                        Text(stringResource(R.string.action_restore))
                    }
                }
                section(R.string.history_ended, history.ended, action = null)
            }
        }
    }
}

private fun LazyListScope.section(
    title: Int,
    games: List<GameEntity>,
    action: (@Composable (GameEntity) -> Unit)?,
) {
    if (games.isEmpty()) return
    item(key = "header-$title") {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        )
    }
    items(games, key = { "$title-${it.id}" }) { game -> HistoryRow(game, action) }
}

@Composable
private fun HistoryRow(game: GameEntity, action: (@Composable (GameEntity) -> Unit)?) {
    ListItem(
        headlineContent = { Text(game.title) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                StoreBadge(game.store)
                Text(endText(game), style = MaterialTheme.typography.bodySmall)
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
    )
}

/** « jusqu'au 4 décembre à 17h00 » / « terminé le … », ou dernière apparition pour une offre sans date de fin. */
@Composable
private fun endText(game: GameEntity): String {
    val end = game.endsAt
    return when {
        end == null && game.available -> stringResource(R.string.ends_unknown)
        end == null -> stringResource(R.string.history_last_seen, formatDateTime(game.lastSeenAt))
        end > Instant.now() -> stringResource(R.string.history_until, formatDateTime(end))
        else -> stringResource(R.string.history_ended_at, formatDateTime(end))
    }
}
