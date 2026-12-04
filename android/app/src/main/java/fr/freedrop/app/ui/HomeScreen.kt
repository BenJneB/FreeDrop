package fr.freedrop.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import fr.freedrop.app.R
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Store
import java.time.Duration
import java.time.Instant

/** Écran d'accueil « En cours » : jeux gratuits du moment, puis jeux Epic à venir. Tirer vers le bas pour vérifier. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val undoLabel = stringResource(R.string.undo)
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val result = snackbar.showSnackbar(message.text, actionLabel = message.undo?.let { undoLabel })
            if (result == SnackbarResult.ActionPerformed) message.undo?.invoke()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = { OverflowMenu(onOpenHistory = onOpenHistory, onOpenSettings = onOpenSettings) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            if (state.loaded && state.current.isEmpty() && state.upcoming.isEmpty()) {
                // Défilable pour que le geste « tirer pour rafraîchir » marche aussi quand la liste est vide.
                EmptyState(
                    stringResource(if (state.refreshing) R.string.home_loading else R.string.home_empty),
                    scrollable = true,
                )
            } else {
                GameList(state.current, state.upcoming, state.now, onClaimed = viewModel::markClaimed, onDismiss = viewModel::dismiss)
            }
        }
    }
}

/**
 * Marges des boutons d'une carte, plus serrées que celles de Material (24 dp) : « Récupérer », « Déjà récupéré » et
 * « Ignorer » tiennent sur une ligne d'un téléphone courant (avec une grande police, ils passent à la ligne).
 */
private val CompactPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

@Composable
private fun GameList(
    current: List<GameEntity>,
    upcoming: List<GameEntity>,
    now: Instant,
    onClaimed: (GameEntity) -> Unit,
    onDismiss: (GameEntity) -> Unit,
) {
    val context = LocalContext.current
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(current, key = { it.id }) { game ->
            GameCard(game, subtitle = remainingText(game.endsAt, now)) {
                Button(onClick = { openInBrowser(context, game.url) }, contentPadding = CompactPadding) {
                    Text(stringResource(R.string.action_claim))
                }
                OutlinedButton(onClick = { onClaimed(game) }, contentPadding = CompactPadding) {
                    Text(stringResource(R.string.action_claimed))
                }
                TextButton(onClick = { onDismiss(game) }, contentPadding = CompactPadding) {
                    Text(stringResource(R.string.action_dismiss))
                }
            }
        }
        if (upcoming.isNotEmpty()) {
            item(key = "upcoming-header") {
                Text(
                    stringResource(R.string.section_upcoming),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(upcoming, key = { it.id }) { game ->
                GameCard(game, subtitle = startText(game.startsAt)) {
                    OutlinedButton(onClick = { openInBrowser(context, game.url) }) {
                        Text(stringResource(R.string.action_view))
                    }
                }
            }
        }
    }
}

@Composable
private fun GameCard(game: GameEntity, subtitle: String, actions: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        if (game.imageUrl != null) {
            AsyncImage(
                model = game.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            )
        }
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(game.title, style = MaterialTheme.typography.titleLarge)
            game.worth?.let { WorthText(it) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StoreBadge(game.store)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
            }
            game.description?.let { CollapsibleDescription(it) }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) { actions() }
        }
    }
}

/** « ~~19,99 €~~ gratuit ». Le texte barré n'est pas lu par TalkBack : il entend « Prix habituel 19,99 €, gratuit ». */
@Composable
fun WorthText(worth: String, modifier: Modifier = Modifier) {
    val spoken = stringResource(R.string.worth_was, worth)
    val free = stringResource(R.string.worth_free)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(worth) }
            append(" ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) { append(free) }
        },
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.semantics { contentDescription = spoken },
    )
}

/** Description limitée à deux lignes, avec « Lire la suite » / « Réduire » quand elle est plus longue. */
@Composable
private fun CollapsibleDescription(text: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overflows by remember { mutableStateOf(false) }
    Column(modifier = Modifier.animateContentSize()) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
        )
        if (expanded || overflows) {
            TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(stringResource(if (expanded) R.string.description_less else R.string.description_more))
            }
        }
    }
}

/** Menu « ⋮ » de la barre du haut. */
@Composable
private fun OverflowMenu(onOpenHistory: () -> Unit, onOpenSettings: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) {
        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.menu_more))
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.history_title)) },
            onClick = {
                expanded = false
                onOpenHistory()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.settings_title)) },
            onClick = {
                expanded = false
                onOpenSettings()
            },
        )
    }
}

/** Petite étiquette avec la couleur de la boutique. */
@Composable
fun StoreBadge(store: Store) {
    val color = when (store) {
        Store.EPIC -> Color(0xFF2A2A2A)
        Store.STEAM -> Color(0xFF1B2838)
        Store.GOG -> Color(0xFF86328A)
        Store.AMAZON -> Color(0xFF00A8E1)
        Store.UBISOFT -> Color(0xFF0070FF)
    }
    Surface(color = color, contentColor = Color.White, shape = MaterialTheme.shapes.small) {
        Text(store.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

/** « encore 3 j », « encore 5 h », « se termine bientôt », ou « date de fin inconnue ». */
@Composable
private fun remainingText(endsAt: Instant?, now: Instant): String {
    if (endsAt == null) return stringResource(R.string.ends_unknown)
    val left = Duration.between(now, endsAt)
    return when {
        left.toDays() >= 1 -> stringResource(R.string.ends_in_days, left.toDays())
        left.toHours() >= 1 -> stringResource(R.string.ends_in_hours, left.toHours())
        else -> stringResource(R.string.ends_soon)
    }
}

@Composable
private fun startText(startsAt: Instant?): String =
    if (startsAt == null) "" else stringResource(R.string.starts_at, formatDateTime(startsAt))
