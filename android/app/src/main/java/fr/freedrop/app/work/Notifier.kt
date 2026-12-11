package fr.freedrop.app.work

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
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
import fr.freedrop.app.BuildConfig
import fr.freedrop.app.MainActivity
import fr.freedrop.app.R
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.claimTarget
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.ui.customTabIntent
import fr.freedrop.app.ui.formatDateTime
import fr.freedrop.app.update.AvailableUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Ce dont [GameChecker] a besoin pour notifier : une interface, pour le tester avec un faux sur la JVM.
 * Voir [Notifier] pour le détail de chaque méthode.
 */
interface GameNotifier {
    fun canNotify(channel: String): Boolean
    suspend fun prepare(games: List<GameEntity>): List<Prepared>
    fun show(item: Prepared, reminder: Boolean, grouped: Boolean)
    fun showSummary(games: List<GameEntity>)
    /** Résumé quotidien (W3) : une notification qui liste [games] ; faux si rien ne s'affiche. */
    fun showDigest(games: List<GameEntity>): Boolean
    fun cancelOrphanSummary(removed: Collection<String>)
    /** Rappel mensuel « Voir les jeux Prime Gaming » ; faux si rien ne s'affiche (permission, canal coupé). */
    fun notifyPrimeGaming(): Boolean
    /** « Source en panne » ([sources] sans réponse depuis plus de 24 h) ; faux si rien ne s'affiche. */
    fun notifySourcesDown(sources: List<Source>): Boolean
}

/** Notification d'un jeu prête à afficher : l'image (téléchargement lent, annulable) est déjà chargée. */
class Prepared(val game: GameEntity, internal val image: Bitmap?)

/**
 * Notifications « nouveau jeu gratuit » (une par jeu, regroupées au-delà de [GROUP_THRESHOLD]), rappels avant
 * la fin d'un jeu et nouvelle version de l'appli. Chacune a son canal, réglable dans Android ; le rappel remplace
 * la notification du jeu.
 */
class Notifier(private val context: Context) : GameNotifier {

    private val manager = NotificationManagerCompat.from(context)

    /** Crée les canaux (sans effet s'ils existent déjà). À appeler au démarrage de l'appli. */
    fun createChannels() {
        val channels = buildList {
            add(channel(CHANNEL_NEW_GAMES, R.string.channel_new_games))
            add(channel(CHANNEL_REMINDERS, R.string.channel_reminders))
            add(channel(CHANNEL_SOURCES, R.string.channel_sources, NotificationManagerCompat.IMPORTANCE_LOW))
            if (BuildConfig.UPDATES_ENABLED) add(channel(CHANNEL_UPDATES, R.string.channel_updates)) // pas dans « FreeDrop dev »
        }
        manager.createNotificationChannelsCompat(channels)
    }

    private fun channel(id: String, @StringRes name: Int, importance: Int = NotificationManagerCompat.IMPORTANCE_DEFAULT) =
        NotificationChannelCompat.Builder(id, importance)
            .setName(context.getString(name))
            .build()

    /** Vrai si les notifications peuvent s'afficher (permission Android 13+ accordée et notifications activées). */
    fun canNotify(): Boolean = !needsPermission(context) && manager.areNotificationsEnabled()

    /**
     * Vrai si une notification du [channel] s'afficherait : [canNotify], et canal non coupé dans les réglages
     * d'Android. Sinon on ne marque rien, pour que les jeux soient annoncés quand le canal sera réactivé.
     */
    override fun canNotify(channel: String): Boolean =
        canNotify() && manager.getNotificationChannelCompat(channel)?.importance != NotificationManagerCompat.IMPORTANCE_NONE

    /** Télécharge en parallèle les images des notifications. Annulable sans conséquence : rien n'est affiché. */
    override suspend fun prepare(games: List<GameEntity>): List<Prepared> = coroutineScope {
        games.map { game -> async { Prepared(game, loadImage(game.imageUrl)) } }.awaitAll()
    }

    /**
     * Affiche, sans suspendre, la notification d'un jeu : « nouveau jeu » (dans le groupe si [grouped]) ou
     * [reminder] « se termine bientôt », qui remplace la première si elle est encore là.
     */
    @SuppressLint("MissingPermission") // vérifiée par canNotify(channel) chez l'appelant ; sans elle, notify ne fait rien
    override fun show(item: Prepared, reminder: Boolean, grouped: Boolean) {
        val game = item.game
        val notification = if (reminder) {
            val text = game.endsAt?.let { context.getString(R.string.notif_reminder_text, game.store.label, formatDateTime(it)) }
                ?: context.getString(R.string.notif_game_text, game.store.label)
            gameBuilder(game, CHANNEL_REMINDERS, context.getString(R.string.notif_reminder_title, game.title), text, item.image)
        } else {
            val text = game.worth?.let { context.getString(R.string.notif_game_text_worth, game.store.label, it) }
                ?: context.getString(R.string.notif_game_text, game.store.label)
            gameBuilder(game, CHANNEL_NEW_GAMES, game.title, text, item.image)
                .apply { if (grouped) setGroup(GROUP_NEW_GAMES) }
        }
        manager.notify(game.id, ID_GAME, notification.build())
    }

    /** Résumé « N nouveaux jeux » du groupe, à afficher après ses notifications. */
    @SuppressLint("MissingPermission")
    override fun showSummary(games: List<GameEntity>) = manager.notify(ID_SUMMARY, summary(games))

    /** Notification seule (hors groupe), qui remplace le résumé de la veille s'il est encore là. */
    @SuppressLint("MissingPermission") // vérifiée par canNotify(channel) chez l'appelant
    override fun showDigest(games: List<GameEntity>): Boolean {
        if (!canNotify(CHANNEL_NEW_GAMES)) return false
        val notification = NotificationCompat.Builder(context, CHANNEL_NEW_GAMES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.resources.getQuantityString(R.plurals.notif_digest_title, games.size, games.size))
            .setContentText(games.joinToString(", ") { it.title })
            .setStyle(NotificationCompat.InboxStyle().also { style -> games.forEach { style.addLine(it.title) } })
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        manager.notify(ID_DIGEST, notification)
        return true
    }

    /**
     * Retire le résumé « N nouveaux jeux » quand plus aucune notification de son groupe n'est affichée.
     * [removed] : jeux dont la notification vient d'être retirée ou remplacée (rappel). Android applique notify et
     * cancel de façon asynchrone : la liste des notifications actives peut encore les montrer dans le groupe.
     */
    override fun cancelOrphanSummary(removed: Collection<String>) {
        val children = manager.activeNotifications.count {
            it.notification.group == GROUP_NEW_GAMES && it.id != ID_SUMMARY && it.tag !in removed
        }
        if (children == 0) manager.cancel(ID_SUMMARY)
    }

    /** Notification d'essai, pour vérifier que tout s'affiche. Ouvre l'appli. */
    fun notifyTest(): Boolean = notifySimple(
        CHANNEL_NEW_GAMES, ID_TEST, context.getString(R.string.notif_test_title),
        context.getString(R.string.notif_test_text), openAppIntent(),
    )

    /** « FreeDrop X est disponible » ; la toucher ouvre les Réglages (bandeau « Installer »). Faux si rien ne s'affiche. */
    fun notifyUpdate(update: AvailableUpdate): Boolean = notifySimple(
        CHANNEL_UPDATES, ID_UPDATE, context.getString(R.string.update_available, update.versionName),
        context.getString(R.string.notif_update_text), openSettingsIntent(),
    )

    /** Sur le canal des rappels ; la toucher ouvre la page Prime Gaming dans Chrome. */
    override fun notifyPrimeGaming(): Boolean = notifySimple(
        CHANNEL_REMINDERS, ID_PRIME, context.getString(R.string.notif_prime_title),
        context.getString(R.string.notif_prime_text), browserIntent(PRIME_GAMING_URL, ID_PRIME),
    )

    /** Discrète (canal à importance faible : ni son ni bandeau) ; la toucher ouvre les Réglages (état des sources). */
    override fun notifySourcesDown(sources: List<Source>): Boolean = notifySimple(
        CHANNEL_SOURCES, ID_SOURCES,
        context.resources.getQuantityString(R.plurals.notif_sources_down_title, sources.size, sources.joinToString { it.label }),
        context.getString(R.string.notif_sources_down_text), openSettingsIntent(),
    )

    /** Notification d'un titre et d'une ligne sur [channel], qui ouvre [intent] ; faux si elle ne peut pas s'afficher. */
    @SuppressLint("MissingPermission")
    private fun notifySimple(channel: String, id: Int, title: String, text: String, intent: PendingIntent): Boolean {
        if (!canNotify(channel)) return false
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        manager.notify(id, notification)
        return true
    }

    /** Retire la notification d'un jeu (ex. après « Déjà récupéré »), et le résumé s'il ne résume plus rien. */
    fun cancel(gameId: String) {
        manager.cancel(gameId, ID_GAME)
        cancelOrphanSummary(removed = listOf(gameId))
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
            .addAction(0, context.getString(R.string.action_dismiss), ClaimReceiver.dismissIntent(context, game.id))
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

    /** Toucher la notification ouvre directement dans Chrome la page de commande (Epic) ou, sinon, celle du jeu. */
    private fun openGameIntent(game: GameEntity): PendingIntent = browserIntent(game.claimTarget, game.id.hashCode())

    private fun browserIntent(url: String, requestCode: Int): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        customTabIntent(context, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).setData("freedrop://home".toUri()),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Ouvre les Réglages, dans l'activité déjà affichée s'il y en a une (voir MainActivity.onNewIntent). */
    private fun openSettingsIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java)
            .setData(MainActivity.SETTINGS_URI.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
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
        const val CHANNEL_UPDATES = "updates"
        const val CHANNEL_SOURCES = "sources"
        private const val GROUP_NEW_GAMES = "fr.freedrop.app.NEW_GAMES"
        /** Au-delà, les notifications « nouveau jeu » sont regroupées sous un résumé. */
        const val GROUP_THRESHOLD = 3
        private const val ID_GAME = 1 // + le tag = id du jeu
        private const val ID_SUMMARY = 2
        private const val ID_TEST = 3
        private const val ID_UPDATE = 4
        private const val ID_PRIME = 5
        private const val ID_DIGEST = 6
        private const val ID_SOURCES = 7

        /** Page des jeux offerts aux abonnés Prime (ouverte par le rappel mensuel). */
        private const val PRIME_GAMING_URL = "https://gaming.amazon.com/home"

        /** Android 13+ : la permission POST_NOTIFICATIONS n'est pas encore accordée. */
        fun needsPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
    }
}
