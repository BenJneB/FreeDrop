package fr.freedrop.app.widget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.ui.openInBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Jeu touché dans le widget : ouvre la page du jeu pour l'ajouter à sa bibliothèque et le marque récupéré (il sort du
 * widget ; « Annuler » dans l'historique s'il n'a finalement pas été ajouté). Activité invisible plutôt qu'un
 * callback : Android laisse une activité touchée depuis un widget ouvrir le navigateur, pas un service en fond.
 */
class WidgetClaimActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gameId = intent.data?.schemeSpecificPart
        val url = intent.getStringExtra(EXTRA_URL)
        if (gameId != null && url != null) {
            val container = appContainer
            container.notifier.cancel(gameId)
            container.appScope.launch(Dispatchers.IO) {
                try {
                    container.repository.setClaimed(gameId, true)
                } catch (e: Exception) {
                    Log.w(TAG, "Impossible de marquer $gameId comme récupéré", e)
                }
            }
            intent.getStringExtra(EXTRA_TITLE)?.let {
                Toast.makeText(this, getString(R.string.home_claimed, it), Toast.LENGTH_LONG).show()
            }
            openInBrowser(this, url)
        }
        finish()
    }

    companion object {
        private const val TAG = "WidgetClaimActivity"
        private const val EXTRA_URL = "url"
        private const val EXTRA_TITLE = "title"

        /** L'id du jeu passe dans l'URI : deux jeux ont deux intents distincts pour le widget. */
        fun intent(context: Context, gameId: String, title: String, url: String): Intent =
            Intent(context, WidgetClaimActivity::class.java)
                .setData("freedrop-widget-claim:$gameId".toUri())
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TITLE, title)
    }
}
