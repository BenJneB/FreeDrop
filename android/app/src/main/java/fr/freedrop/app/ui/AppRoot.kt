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

private enum class Screen { Home, History, Settings, Reliability }

/**
 * Racine de l'interface : l'assistant tant qu'il n'a pas été terminé, sinon l'accueil et ses écrans.
 * Navigation volontairement simple (pas de bibliothèque) : Accueil → Historique, Accueil → Réglages → Fiabilité.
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
        false -> OnboardingScreen(onFinish = { scope.launch { settings.setOnboardingDone() } })
        true -> {
            // Fiabilité s'ouvre depuis les Réglages ; les autres écrans depuis l'accueil.
            val back = { screen = if (screen == Screen.Reliability) Screen.Settings else Screen.Home }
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
                Screen.History -> HistoryScreen(onBack = back)
                Screen.Settings -> SettingsScreen(onBack = back, onOpenReliability = { screen = Screen.Reliability })
                Screen.Reliability -> ReliabilityScreen(onBack = back)
            }
        }
    }
}
