package fr.freedrop.app.work

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import fr.freedrop.app.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Action « Déjà récupéré » d'une notification : marque le jeu et retire la notification, sans ouvrir l'appli. */
class ClaimReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val gameId = intent.data?.schemeSpecificPart ?: return
        val container = context.appContainer
        container.notifier.cancel(gameId)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                container.repository.setClaimed(gameId, true)
            } catch (e: Exception) {
                Log.w("ClaimReceiver", "Impossible de marquer $gameId comme récupéré", e)
            } finally {
                pending.finish()
            }
        }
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
