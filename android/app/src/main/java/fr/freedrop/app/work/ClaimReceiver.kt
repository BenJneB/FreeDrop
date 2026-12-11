package fr.freedrop.app.work

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import fr.freedrop.app.appContainer

/**
 * Actions « Déjà récupéré » et « Ignorer » (W4) d'une notification : marquent le jeu et retirent la notification,
 * sans ouvrir l'appli.
 */
class ClaimReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val data = intent.data ?: return
        val gameId = data.schemeSpecificPart ?: return
        val pending = goAsync()
        when (data.scheme) {
            SCHEME_DISMISS -> context.appContainer.dismissInBackground(gameId, onDone = pending::finish)
            else -> context.appContainer.claimInBackground(gameId, onDone = pending::finish)
        }
    }

    companion object {
        private const val SCHEME_DISMISS = "freedrop-dismiss"

        /** Action « Ignorer » ; code de requête distinct de « Déjà récupéré » pour le même jeu. */
        fun dismissIntent(context: Context, gameId: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            gameId.hashCode() + 1,
            Intent(context, ClaimReceiver::class.java).setData("$SCHEME_DISMISS:$gameId".toUri()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** L'id du jeu passe dans l'URI : deux jeux ont donc deux PendingIntent distincts. */
        fun pendingIntent(context: Context, gameId: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            gameId.hashCode(),
            Intent(context, ClaimReceiver::class.java).setData("freedrop-claim:$gameId".toUri()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
