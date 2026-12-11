package fr.freedrop.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.freedrop.app.appContainer
import kotlinx.coroutines.launch

/** Écrans de l'appli, avec celui où ramène le retour. */
private enum class Screen(val parent: Screen?) {
    Home(null), History(Home), Stats(History), Settings(Home), Reliability(Settings), Journal(Reliability),
}

/**
 * Racine de l'interface : l'assistant tant qu'il n'a pas été terminé, sinon l'accueil et ses écrans.
 * Navigation volontairement simple (pas de bibliothèque) : Accueil → Historique → Statistiques, Accueil → Réglages → Fiabilité → Journal.
 * [openSettings] : ouvrir les Réglages (notification de mise à jour), puis [onSettingsOpened].
 */
@Composable
fun AppRoot(openSettings: Boolean = false, onSettingsOpened: () -> Unit = {}) {
    val settings = LocalContext.current.appContainer.settings
    val scope = rememberCoroutineScope()
    // null le temps de lire les réglages : rien n'est affiché (quelques millisecondes).
    val onboardingDone by settings.onboardingDone.collectAsStateWithLifecycle(initialValue = null)
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }

    when (onboardingDone) {
        null -> Unit
        false -> {
            // Notification touchée pendant l'assistant : sans effet, plutôt que d'ouvrir les Réglages à sa fin.
            LaunchedEffect(openSettings) { if (openSettings) onSettingsOpened() }
            OnboardingScreen(onFinish = { scope.launch { settings.setOnboardingDone() } })
        }
        true -> {
            val back = { screen = screen.parent ?: Screen.Home }
            BackHandler(enabled = screen != Screen.Home, onBack = back)
            // Notification « mise à jour disponible » : Réglages, d'où le retour ramène à l'accueil.
            LaunchedEffect(openSettings) {
                if (openSettings) {
                    screen = Screen.Settings
                    onSettingsOpened()
                }
            }
            when (screen) {
                Screen.Home -> HomeScreen(
                    onOpenHistory = { screen = Screen.History },
                    onOpenSettings = { screen = Screen.Settings },
                )
                Screen.History -> HistoryScreen(onBack = back, onOpenStats = { screen = Screen.Stats })
                Screen.Stats -> StatsScreen(onBack = back)
                Screen.Settings -> SettingsScreen(onBack = back, onOpenReliability = { screen = Screen.Reliability })
                Screen.Reliability -> ReliabilityScreen(onBack = back, onOpenJournal = { screen = Screen.Journal })
                Screen.Journal -> JournalScreen(onBack = back)
            }
        }
    }
}
