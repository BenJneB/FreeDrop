package fr.freedrop.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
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
 */
@Composable
fun AppRoot() {
    val settings = LocalContext.current.appContainer.settings
    val scope = rememberCoroutineScope()
    // null le temps de lire les réglages : rien n'est affiché (quelques millisecondes).
    val onboardingDone by settings.onboardingDone.collectAsStateWithLifecycle(initialValue = null)
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }

    when (onboardingDone) {
        null -> Unit
        false -> OnboardingScreen(onFinish = { scope.launch { settings.setOnboardingDone() } })
        true -> when (screen) {
            Screen.Home -> HomeScreen(
                onOpenHistory = { screen = Screen.History },
                onOpenSettings = { screen = Screen.Settings },
            )
            Screen.History -> {
                BackHandler { screen = Screen.Home }
                HistoryScreen(onBack = { screen = Screen.Home })
            }
            Screen.Settings -> {
                BackHandler { screen = Screen.Home }
                SettingsScreen(onBack = { screen = Screen.Home }, onOpenReliability = { screen = Screen.Reliability })
            }
            Screen.Reliability -> {
                BackHandler { screen = Screen.Settings }
                ReliabilityScreen(onBack = { screen = Screen.Settings })
            }
        }
    }
}
