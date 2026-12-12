package fr.freedrop.app.ui

import android.Manifest
import android.annotation.SuppressLint
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.work.Notifier
import kotlinx.coroutines.launch

/** Barre du haut des écrans secondaires : titre et flèche de retour. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
            }
        },
    )
}

/** Titre de section (couleur principale). */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        // Titre pour TalkBack : on passe d'une section à l'autre en naviguant par titres.
        modifier = modifier.semantics { heading() },
    )
}

/** Petit texte d'explication, en gris. */
@Composable
fun HelpText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Message centré d'un écran vide (historique, journal). */
/**
 * Boutons de filtre par boutique (accueil, historique) : toucher le filtre actif l'enlève ([onSelect] reçoit null).
 * Défilables : plusieurs boutiques, ou une grande police, ne tiennent pas sur la largeur de l'écran.
 */
@Composable
fun StoreFilterChips(
    stores: List<Store>,
    selected: Store?,
    onSelect: (Store?) -> Unit,
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp),
    label: @Composable (Store) -> String = { it.shortLabel },
) {
    Row(modifier = modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = horizontalArrangement) {
        for (store in stores) {
            FilterChip(
                selected = selected == store,
                onClick = { onSelect(store.takeIf { it != selected }) },
                label = { Text(label(store), maxLines = 1) },
            )
        }
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}

/** Valeur relue à chaque retour sur l'écran (ex. après un passage dans les réglages d'Android). */
@Composable
fun <T> rememberOnResume(read: () -> T): T {
    var value by remember { mutableStateOf(read()) }
    LifecycleResumeEffect(Unit) {
        value = read()
        onPauseOrDispose { }
    }
    return value
}

/** Demande de la permission de notifier (Android 13+). [canAsk] faux : Android n'affichera plus la fenêtre. */
class NotificationPermissionRequest(val canAsk: Boolean, val launch: () -> Unit)

/**
 * Demande de permission partagée par l'assistant, l'écran Fiabilité et les Réglages. Android n'affiche plus la
 * fenêtre après deux refus : on le sait quand la permission a déjà été demandée et qu'Android ne propose plus
 * d'explication ; seuls les réglages d'Android permettent alors d'autoriser.
 * Les jeux en attente sont notifiés au retour dans l'appli (MainActivity.onResume), pas ici.
 */
// POST_NOTIFICATIONS est une simple chaîne, copiée à la compilation : sans risque, elle ne sert que si
// Notifier.needsPermission (Android 13 et plus).
@SuppressLint("InlinedApi")
@Composable
fun rememberNotificationPermissionRequest(onResult: (granted: Boolean) -> Unit = {}): NotificationPermissionRequest {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val settings = context.appContainer.settings
    val scope = rememberCoroutineScope()
    val askedBefore by settings.notificationPermissionAsked.collectAsStateWithLifecycle(initialValue = false)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scope.launch { settings.setNotificationPermissionAsked() }
        onResult(granted)
    }
    val canAsk = Notifier.needsPermission(context) && (
        !askedBefore || (activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS))
    )
    return NotificationPermissionRequest(canAsk) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
}
