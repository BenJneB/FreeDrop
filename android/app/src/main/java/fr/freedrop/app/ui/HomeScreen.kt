package fr.freedrop.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import fr.freedrop.app.R
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.work.Notifier
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Écran d'accueil « En cours » : jeux gratuits du moment, puis jeux Epic à venir. Tirer vers le bas pour vérifier. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory)) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val undoLabel = stringResource(R.string.undo)
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val result = snackbar.showSnackbar(message.text, actionLabel = message.undo?.let { undoLabel })
            if (result == SnackbarResult.ActionPerformed) message.undo?.invoke()
        }
    }

    // Permission Android 13+ : demandée une fois à l'ouverture (l'assistant du jalon J5 prendra le relais),
    // ou au moment d'envoyer la notification de test.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val blockedText = stringResource(R.string.notifications_blocked)
    var testAfterGrant by rememberSaveable { mutableStateOf(false) }
    var permissionAsked by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            viewModel.onNotificationsAllowed()
            if (testAfterGrant) viewModel.sendTestNotification()
        } else if (testAfterGrant) {
            scope.launch { snackbar.showSnackbar(blockedText) }
        }
        testAfterGrant = false
    }
    LaunchedEffect(Unit) {
        if (!permissionAsked && Notifier.needsPermission(context)) {
            permissionAsked = true
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val sendTest = {
        if (Notifier.needsPermission(context)) {
            testAfterGrant = true
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!viewModel.sendTestNotification()) {
            scope.launch { snackbar.showSnackbar(blockedText) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = { OverflowMenu(onTestNotification = sendTest) },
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
                EmptyState(refreshing = state.refreshing)
            } else {
                GameList(state.current, state.upcoming, state.now, onClaimed = viewModel::markClaimed, onDismiss = viewModel::dismiss)
            }
        }
    }
}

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
                Button(onClick = { openInBrowser(context, game.url) }) { Text(stringResource(R.string.action_claim)) }
                OutlinedButton(onClick = { onClaimed(game) }) { Text(stringResource(R.string.action_claimed)) }
                TextButton(onClick = { onDismiss(game) }) { Text(stringResource(R.string.action_dismiss)) }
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StoreBadge(game.store)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) { actions() }
        }
    }
}

/** Menu « ⋮ » de la barre du haut. Les réglages complets arrivent au jalon J6. */
@Composable
private fun OverflowMenu(onTestNotification: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) {
        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.menu_more))
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_test_notification)) },
            onClick = {
                expanded = false
                onTestNotification()
            },
        )
    }
}

/** Petite étiquette avec la couleur de la boutique. */
@Composable
private fun StoreBadge(store: String) {
    val color = when {
        store.startsWith("Epic") -> Color(0xFF2A2A2A)
        store == "Steam" -> Color(0xFF1B2838)
        store == "GOG" -> Color(0xFF86328A)
        store.startsWith("Amazon") -> Color(0xFF00A8E1)
        store == "Ubisoft" -> Color(0xFF0070FF)
        else -> Color(0xFF5F6368)
    }
    Surface(color = color, contentColor = Color.White, shape = MaterialTheme.shapes.small) {
        Text(store, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

@Composable
private fun EmptyState(refreshing: Boolean) {
    // Défilable pour que le geste « tirer pour rafraîchir » marche aussi quand la liste est vide.
    Box(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(if (refreshing) R.string.home_loading else R.string.home_empty),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 120.dp),
        )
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

private val START_FORMAT = DateTimeFormatter.ofPattern("d MMMM 'à' HH'h'mm", Locale.FRENCH)

@Composable
private fun startText(startsAt: Instant?): String =
    if (startsAt == null) "" else stringResource(R.string.starts_at, START_FORMAT.format(startsAt.atZone(ZoneId.systemDefault())))
