package fr.freedrop.app.work

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import fr.freedrop.app.MainActivity
import fr.freedrop.app.R
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.ui.customTabIntent
import fr.freedrop.app.ui.formatDateTime
import kotlinx.coroutines.CancellationException

/**
 * Notifications « nouveau jeu gratuit » (une par jeu, regroupées au-delà de [GROUP_THRESHOLD]) et rappels avant
 * la fin d'un jeu. Les deux ont leur propre canal, réglable dans Android ; le rappel remplace la notification du jeu.
 */
class Notifier(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    /** Crée les canaux (sans effet s'ils existent déjà). À appeler au démarrage de l'appli. */
    fun createChannels() {
        manager.createNotificationChannelsCompat(
            listOf(
                NotificationChannelCompat.Builder(CHANNEL_NEW_GAMES, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(context.getString(R.string.channel_new_games))
                    .build(),
                NotificationChannelCompat.Builder(CHANNEL_REMINDERS, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(context.getString(R.string.channel_reminders))
                    .build(),
            ),
        )
    }

    /** Vrai si les notifications peuvent s'afficher (permission Android 13+ accordée et notifications activées). */
    fun canNotify(): Boolean = !needsPermission(context) && manager.areNotificationsEnabled()

    /**
     * Vrai si une notification du [channel] s'afficherait : [canNotify], et canal non coupé dans les réglages
     * d'Android. Sinon on ne marque rien, pour que les jeux soient annoncés quand le canal sera réactivé.
     */
    fun canNotify(channel: String): Boolean =
        canNotify() && manager.getNotificationChannelCompat(channel)?.importance != NotificationManagerCompat.IMPORTANCE_NONE

    /** Notification d'un jeu prête à afficher : l'image (téléchargement lent, annulable) est déjà chargée. */
    class Prepared internal constructor(val game: GameEntity, internal val image: Bitmap?)

    /** Télécharge les images des notifications. Peut être annulé sans conséquence : rien n'est encore affiché. */
    suspend fun prepare(games: List<GameEntity>): List<Prepared> = games.map { Prepared(it, loadImage(it.imageUrl)) }

    /**
     * Affiche une notification « nouveau jeu » par jeu, sans suspendre. [onShown] est appelé après chaque
     * notification affichée, pour que l'appelant marque exactement ce qui a été montré, même en cas d'erreur.
     */
    @SuppressLint("MissingPermission") // vérifiée par canNotify(channel) chez l'appelant ; sans elle, notify ne fait rien
    fun showGames(games: List<Prepared>, onShown: (String) -> Unit) {
        val grouped = games.size > GROUP_THRESHOLD
        for (item in games) {
            val game = item.game
            val text = context.getString(R.string.notif_game_text, game.store)
            val notification = gameBuilder(game, CHANNEL_NEW_GAMES, game.title, text, item.image)
                .apply { if (grouped) setGroup(GROUP_NEW_GAMES) }
                .build()
            manager.notify(game.id, ID_GAME, notification)
            onShown(game.id)
        }
        if (grouped) manager.notify(ID_SUMMARY, summary(games.map { it.game }))
    }

    /** Rappel « se termine bientôt », un par jeu, à la place de sa notification « nouveau jeu » si elle est encore là. */
    @SuppressLint("MissingPermission")
    fun showReminders(games: List<Prepared>, onShown: (String) -> Unit) {
        for (item in games) {
            val game = item.game
            val title = context.getString(R.string.notif_reminder_title, game.title)
            val text = game.endsAt?.let { context.getString(R.string.notif_reminder_text, game.store, formatDateTime(it)) }
                ?: context.getString(R.string.notif_game_text, game.store)
            manager.notify(game.id, ID_GAME, gameBuilder(game, CHANNEL_REMINDERS, title, text, item.image).build())
            onShown(game.id)
        }
        // Un rappel sort sa notification du groupe : le résumé peut se retrouver seul.
        cancelOrphanSummary()
    }

    /** Notification d'essai, pour vérifier que tout s'affiche. Ouvre l'appli. */
    @SuppressLint("MissingPermission")
    fun notifyTest(): Boolean {
        if (!canNotify()) return false
        val notification = NotificationCompat.Builder(context, CHANNEL_NEW_GAMES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notif_test_title))
            .setContentText(context.getString(R.string.notif_test_text))
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        manager.notify(ID_TEST, notification)
        return true
    }

    /** Retire la notification d'un jeu (ex. après « Déjà récupéré »), et le résumé s'il ne résume plus rien. */
    fun cancel(gameId: String) {
        manager.cancel(gameId, ID_GAME)
        cancelOrphanSummary()
    }

    /** Retire le résumé « N nouveaux jeux » quand plus aucune notification de son groupe n'est affichée. */
    private fun cancelOrphanSummary() {
        val active = context.getSystemService(NotificationManager::class.java)?.activeNotifications ?: return
        val children = active.count { it.notification.group == GROUP_NEW_GAMES && it.id != ID_SUMMARY }
        if (children == 0) manager.cancel(ID_SUMMARY)
    }

    private fun gameBuilder(
        game: GameEntity,
        channel: String,
        title: String,
        text: String,
        image: Bitmap?,
    ): NotificationCompat.Builder {
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openGameIntent(game))
            .addAction(0, context.getString(R.string.action_claimed), ClaimReceiver.pendingIntent(context, game.id))
            .setAutoCancel(true)
            .apply {
                if (image != null) {
                    setLargeIcon(image)
                    setStyle(NotificationCompat.BigPictureStyle().bigPicture(image).bigLargeIcon(null as Bitmap?))
                }
            }
    }

    private fun summary(games: List<GameEntity>) = NotificationCompat.Builder(context, CHANNEL_NEW_GAMES)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(context.getString(R.string.notif_summary_title, games.size))
        .setStyle(NotificationCompat.InboxStyle().also { style -> games.forEach { style.addLine(it.title) } })
        .setContentIntent(openAppIntent())
        .setGroup(GROUP_NEW_GAMES)
        .setGroupSummary(true)
        .setAutoCancel(true)
        .build()

    /** Toucher la notification ouvre directement la page du jeu dans Chrome. */
    private fun openGameIntent(game: GameEntity): PendingIntent = PendingIntent.getActivity(
        context,
        game.id.hashCode(),
        customTabIntent(context, game.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).setData("freedrop://home".toUri()),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Image du jeu pour BigPictureStyle ; null si absente ou illisible (la notification part quand même). */
    private suspend fun loadImage(url: String?): Bitmap? {
        if (url == null) return null
        return try {
            val request = ImageRequest.Builder(context).data(url).size(1024, 512).allowHardware(false).build()
            (context.imageLoader.execute(request) as? SuccessResult)?.image?.toBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Image de notification illisible : $url", e)
            null
        }
    }

    companion object {
        private const val TAG = "Notifier"
        const val CHANNEL_NEW_GAMES = "new_games"
        const val CHANNEL_REMINDERS = "reminders"
        private const val GROUP_NEW_GAMES = "fr.freedrop.app.NEW_GAMES"
        private const val GROUP_THRESHOLD = 3
        private const val ID_GAME = 1 // + le tag = id du jeu
        private const val ID_SUMMARY = 2
        private const val ID_TEST = 3

        /** Android 13+ : la permission POST_NOTIFICATIONS n'est pas encore accordée. */
        fun needsPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
    }
}
