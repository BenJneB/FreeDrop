package fr.freedrop.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import fr.freedrop.app.R
import fr.freedrop.app.data.DEFAULT_BAR_STORES
import fr.freedrop.app.data.MAX_BAR_STORES
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.claimTarget
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Store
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
    // Boutique choisie dans la barre du bas (null : toutes).
    var filter by rememberSaveable { mutableStateOf<Store?>(null) }
    val savedBarStores by viewModel.barStores.collectAsStateWithLifecycle()
    val barStores = savedBarStores ?: DEFAULT_BAR_STORES
    var choosing by rememberSaveable { mutableStateOf(false) }
    // Boutique retirée de la barre : son filtre n'a plus de bouton pour être enlevé. Pas avant la lecture des
    // réglages : un filtre restauré (processus recréé) serait effacé par la barre par défaut.
    if (savedBarStores != null && filter != null && filter !in barStores) filter = null
    if (choosing) BarStoresSheet(barStores, onChange = viewModel::setBarStores, onDismiss = { choosing = false })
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
        bottomBar = { StoreFilterBar(barStores, filter, onSelect = { filter = it }, onChoose = { choosing = true }) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            GameList(
                remember(state, filter) { state.filteredBy(filter) }, filter,
                onClaimed = viewModel::markClaimed, onDismiss = viewModel::dismiss, onClaimedAll = viewModel::markAllClaimed,
            )
        }
    }
}

/**
 * Marges des boutons d'une carte, plus serrées que celles de Material (24 dp) : « Récupérer », « Déjà récupéré » et
 * « Ignorer » tiennent sur une ligne d'un téléphone courant (avec une grande police, ils passent à la ligne).
 */
private val CompactPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/**
 * Jeux en cours, puis jeux à venir. Liste vide : un message à la
 * place des jeux (la liste reste défilable, pour que « tirer pour rafraîchir » marche aussi).
 */
@Composable
private fun GameList(
    state: HomeState,
    filter: Store?,
    onClaimed: (GameEntity) -> Unit,
    onDismiss: (GameEntity) -> Unit,
    onClaimedAll: (List<GameEntity>) -> Unit,
) {
    val context = LocalContext.current
    val current = state.current
    val upcoming = state.upcoming
    val now = state.now
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.loaded && current.isEmpty() && upcoming.isEmpty()) {
            item(key = "empty") {
                Text(
                    when {
                        state.refreshing -> stringResource(R.string.home_loading)
                        filter != null -> stringResource(R.string.filter_empty, filter.label)
                        else -> stringResource(R.string.home_empty)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 96.dp),
                )
            }
        }
        if (filter != null) {
            item(key = "claim-all-${filter.name}") { ClaimAllCard(filter, current, onClaimedAll) }
        }
        items(current, key = { it.id }) { game ->
            GameCard(
                game,
                subtitle = remainingText(LocalResources.current, game.endsAt, now),
                onShare = { shareGame(context, game) },
            ) {
                Button(onClick = { openInBrowser(context, game.claimTarget) }, contentPadding = CompactPadding) {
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
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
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

/**
 * « Récupérer tout » pour la boutique filtrée (au moins 2 jeux en cours) : ouvre les pages une à une, l'utilisateur
 * revenant dans l'appli entre deux pour toucher « Ouvrir ». Pas d'enchaînement automatique au retour : il empêcherait
 * d'arrêter. À la fin, propose de marquer récupérés les jeux ouverts (encore affichés). Rien à afficher : rien.
 */
@Composable
private fun ClaimAllCard(store: Store, games: List<GameEntity>, onClaimedAll: (List<GameEntity>) -> Unit) {
    val context = LocalContext.current
    // Jeux du lot, figés au départ (null : pas commencé), et nombre de ces jeux déjà passés (ouverts ou disparus).
    var batch by rememberSaveable(store) { mutableStateOf<List<String>?>(null) }
    var passed by rememberSaveable(store) { mutableIntStateOf(0) }
    val byId = games.associateBy { it.id }
    val ids = batch
    // Un jeu du lot marqué récupéré ou ignoré entre-temps n'est plus proposé.
    val nextIndex = ids?.withIndex()?.firstOrNull { (i, id) -> i >= passed && id in byId }?.index
    val opened = ids?.take(passed)?.mapNotNull(byId::get).orEmpty()
    fun open(batchIds: List<String>, index: Int) {
        passed = index + 1
        openInBrowser(context, byId.getValue(batchIds[index]).claimTarget)
    }
    fun stop() {
        batch = null
        passed = 0
    }
    if (ids == null && games.size < 2) return
    if (ids != null && nextIndex == null && opened.isEmpty()) {
        // Lot terminé sans rien à marquer (jeux récupérés ou ignorés un à un) : on l'oublie, pour que de nouveaux
        // jeux de la boutique fassent réapparaître la carte.
        LaunchedEffect(ids) { stop() }
        return
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                ids == null -> {
                    Text(
                        pluralStringResource(R.plurals.claim_all_intro, games.size, games.size, store.label),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    HelpText(stringResource(R.string.claim_all_help))
                    Button(onClick = {
                        val started = games.map { it.id } // ArrayList : enregistrable avec l'état de l'écran
                        batch = started
                        open(started, 0)
                    }) { Text(stringResource(R.string.claim_all_start)) }
                }
                nextIndex != null -> {
                    Text(
                        stringResource(R.string.claim_all_next, nextIndex + 1, ids.size, byId.getValue(ids[nextIndex]).title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { open(ids, nextIndex) }) { Text(stringResource(R.string.claim_all_open)) }
                        TextButton(onClick = ::stop) { Text(stringResource(R.string.claim_all_stop)) }
                    }
                }
                else -> {
                    Text(stringResource(R.string.claim_all_done), style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            onClaimedAll(opened)
                            stop()
                        }) { Text(pluralStringResource(R.plurals.claim_all_mark, opened.size, opened.size)) }
                        TextButton(onClick = ::stop) { Text(stringResource(R.string.claim_all_close)) }
                    }
                }
            }
        }
    }
}

/**
 * Barre toujours visible en bas de l'accueil : un bouton de filtre par boutique choisie (Epic, Prime, Ubisoft par
 * défaut ; toucher le filtre actif l'enlève), puis « Autres » qui ouvre le choix de ces boutiques.
 */
@Composable
private fun StoreFilterBar(stores: List<Store>, selected: Store?, onSelect: (Store?) -> Unit, onChoose: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Row(
            // Défilable : avec une grande police, les boutons ne tiennent plus sur la largeur de l'écran.
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            for (store in stores) {
                FilterChip(
                    selected = selected == store,
                    onClick = { onSelect(store.takeIf { it != selected }) },
                    label = { Text(store.shortLabel, maxLines = 1) },
                )
            }
            AssistChip(onClick = onChoose, label = { Text(stringResource(R.string.bar_other)) })
        }
    }
}

/** Panneau « Boutons de la barre » : cocher jusqu'à [MAX_BAR_STORES] boutiques, dans l'ordre des coches. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BarStoresSheet(stores: List<Store>, onChange: (List<Store>) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                stringResource(R.string.bar_stores_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            HelpText(
                stringResource(R.string.bar_stores_help, MAX_BAR_STORES),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            for (store in Store.entries) {
                val checked = store in stores
                val enabled = checked || stores.size < MAX_BAR_STORES
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .toggleable(
                            value = checked,
                            enabled = enabled,
                            role = Role.Checkbox,
                            onValueChange = { onChange(if (it) stores + store else stores - store) },
                        )
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(store.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
                }
            }
        }
    }
}

@Composable
private fun GameCard(
    game: GameEntity,
    subtitle: String,
    onShare: (() -> Unit)? = null,
    actions: @Composable () -> Unit,
) {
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
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    game.title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                // « Partager » (W4) à côté du titre : les trois actions principales restent sur une ligne.
                onShare?.let {
                    TextButton(onClick = it, contentPadding = CompactPadding) { Text(stringResource(R.string.action_share)) }
                }
            }
            game.worth?.let { WorthText(it) }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                StoreBadge(game.store)
                GameBadges(game)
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
fun WorthText(worth: String) {
    val spoken = stringResource(R.string.worth_was, worth)
    val free = stringResource(R.string.worth_free)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(worth) }
            append(" ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) { append(free) }
        },
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { contentDescription = spoken },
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
        Store.ITCH -> Color(0xFFD93A3A)
        Store.INDIEGALA -> Color(0xFFB5121B)
        Store.OTHER -> Color(0xFF5F6368)
    }
    Badge(store.label, color, Color.White)
}

/** Étiquettes « DRM-Free », « DLC » (rien pour un jeu PC), et note des joueurs si elle est connue (W2). */
@Composable
fun GameBadges(game: GameEntity) {
    val outline = MaterialTheme.colorScheme.secondaryContainer
    val onOutline = MaterialTheme.colorScheme.onSecondaryContainer
    when (game.kind) {
        Kind.DLC -> Badge(stringResource(R.string.kind_badge_dlc), outline, onOutline)
        Kind.GAME -> Unit
    }
    if (game.drmFree) Badge(stringResource(R.string.badge_drm_free), outline, onOutline)
    game.rating?.let { rating ->
        val description = stringResource(R.string.rating_badge_description, rating)
        Badge(
            stringResource(R.string.rating_badge, rating), outline, onOutline,
            modifier = Modifier.semantics { contentDescription = description },
        )
    }
}

@Composable
private fun Badge(text: String, color: Color, contentColor: Color, modifier: Modifier = Modifier) {
    Surface(color = color, contentColor = contentColor, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

@Composable
private fun startText(startsAt: Instant?): String =
    if (startsAt == null) "" else stringResource(R.string.starts_at, formatDateTime(startsAt))
