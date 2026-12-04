package fr.freedrop.app

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import fr.freedrop.app.ui.AppRoot
import fr.freedrop.app.ui.theme.FreeDropTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Vrai quand une notification demande d'ouvrir les Réglages (mise à jour disponible) ; remis à faux par AppRoot. */
    private var openSettings by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Pas au retour d'une rotation : l'écran affiché est déjà restauré.
        if (savedInstanceState == null) readIntent(intent)
        setContent {
            FreeDropTheme {
                AppRoot(openSettings = openSettings, onSettingsOpened = { openSettings = false })
            }
        }
    }

    /** Notification touchée alors que l'appli est déjà ouverte. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent) {
        if (intent.dataString == SETTINGS_URI) openSettings = true
    }

    /**
     * À chaque retour dans l'appli (fenêtre de permission, réglages d'Android, canal réactivé…), notifie les jeux
     * restés en attente faute de pouvoir notifier. Sans effet s'il n'y en a pas.
     */
    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            try {
                appContainer.checker.notifyPending()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MainActivity", "Échec des notifications en attente", e)
            }
        }
    }

    companion object {
        /** Donnée de l'intent qui ouvre directement les Réglages. */
        const val SETTINGS_URI = "freedrop://settings"
    }
}
