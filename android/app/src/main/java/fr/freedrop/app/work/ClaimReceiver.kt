package fr.freedrop.app.work

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import fr.freedrop.app.appContainer

/** Action « Déjà récupéré » d'une notification : marque le jeu et retire la notification, sans ouvrir l'appli. */
class ClaimReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val gameId = intent.data?.schemeSpecificPart ?: return
        val pending = goAsync()
        context.appContainer.claimInBackground(gameId, onDone = pending::finish)
    }

    companion object {
        /** L'id du jeu passe dans l'URI : deux jeux ont donc deux PendingIntent distincts. */
        fun pendingIntent(context: Context, gameId: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            gameId.hashCode(),
            Intent(context, ClaimReceiver::class.java).setData("freedrop-claim:$gameId".toUri()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
