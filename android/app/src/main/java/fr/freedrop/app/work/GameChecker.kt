package fr.freedrop.app.work

import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Source
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * Une vérification complète, la même pour l'appli et l'arrière-plan : sources → base → notifications
 * (nouveaux jeux, puis rappels avant la fin), pour les boutiques suivies seulement.
 * Une vérification où au moins une source a répondu est notée dans [settings] (écran « Fiabilité »).
 * Le verrou évite qu'une vérification de l'appli et une du Worker, simultanées, notifient deux fois le même jeu.
 */
class GameChecker(
    private val repository: GameRepository,
    private val notifier: Notifier,
    private val settings: AppSettings,
) {

    private val mutex = Mutex()

    /** Renvoie les erreurs des sources en panne (vide si tout va bien). [background] : lancée par le Worker. */
    suspend fun check(background: Boolean = false): Map<Source, String> = mutex.withLock {
        // Toute première vérification : les jeux du moment s'affichent dans l'appli, inutile de les notifier.
        val firstCheck = settings.checkTimes.first().any == null
        val errors = repository.refresh()
        if (errors.size < Source.entries.size) settings.recordCheck(Instant.now(), background)
        notifyPendingLocked(silent = firstCheck)
        errors
    }

    /** Notifie les jeux en cours pas encore notifiés, sans interroger les sources (ex. permission tout juste accordée). */
    suspend fun notifyPending() = mutex.withLock { notifyPendingLocked(silent = false) }

    /**
     * Annonce les jeux pas encore notifiés, puis les rappels. Les jeux des boutiques non suivies (ou tous si [silent])
     * sont marqués notifiés sans notification : recocher une boutique n'annonce pas d'un coup ses vieilles offres.
     * Sans permission ou canal coupé, les jeux à annoncer ne sont pas marqués : ils le seront une fois réactivés.
     */
    private suspend fun notifyPendingLocked(silent: Boolean) {
        val prefs = settings.prefs.first()
        val (toAnnounce, skipped) = repository.gamesToNotify().partition { !silent && prefs.follows(it.store) }
        if (skipped.isNotEmpty()) repository.markNotified(skipped.map { it.id })

        val announced = HashSet<String>()
        if (toAnnounce.isNotEmpty() && notifier.canNotify(Notifier.CHANNEL_NEW_GAMES)) {
            show(toAnnounce, notifier::showGames) { ids ->
                announced += ids
                repository.markNotified(ids)
            }
        }

        if (!prefs.remindersEnabled || !notifier.canNotify(Notifier.CHANNEL_REMINDERS)) return
        val ending = repository.gamesToRemind().filter { prefs.follows(it.store) }
        // Un jeu annoncé à l'instant qui se termine bientôt ne reçoit pas en plus un rappel : il est juste marqué.
        val (alreadyAnnounced, toRemind) = ending.partition { it.id in announced }
        if (alreadyAnnounced.isNotEmpty()) repository.markReminded(alreadyAnnounced.map { it.id })
        show(toRemind, notifier::showReminders) { ids -> repository.markReminded(ids) }
    }

    /**
     * Charge les images (annulable : rien n'est encore affiché), puis affiche et marque sans pouvoir être annulé
     * entre les deux. Seuls les jeux réellement affichés sont marqués, même si l'affichage échoue à mi-chemin :
     * un jeu n'est donc jamais notifié deux fois, ni marqué sans avoir été montré.
     */
    private suspend fun show(
        games: List<GameEntity>,
        display: (List<Notifier.Prepared>, (String) -> Unit) -> Unit,
        mark: suspend (List<String>) -> Unit,
    ) {
        if (games.isEmpty()) return
        val prepared = notifier.prepare(games)
        val shown = mutableListOf<String>()
        withContext(NonCancellable) {
            try {
                display(prepared) { shown += it }
            } finally {
                if (shown.isNotEmpty()) mark(shown)
            }
        }
    }
}
