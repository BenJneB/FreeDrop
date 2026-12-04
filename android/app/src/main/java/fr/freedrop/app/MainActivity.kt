package fr.freedrop.app

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import fr.freedrop.app.ui.AppRoot
import fr.freedrop.app.ui.theme.FreeDropTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FreeDropTheme {
                AppRoot()
            }
        }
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
}
