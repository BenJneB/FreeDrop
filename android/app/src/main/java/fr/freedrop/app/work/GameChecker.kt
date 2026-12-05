package fr.freedrop.app.work

import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.RefreshResult
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.db.GameEntity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * Une vérification complète, la même pour l'appli et l'arrière-plan : sources → base → notifications
 * (nouveaux jeux, rappels avant la fin, rappel mensuel Prime Gaming), pour les boutiques et types suivis seulement.
 * Une vérification où au moins une source a répondu est notée dans [settings] (écran « Fiabilité ») ; toutes, même
 * celles où aucune source n'a répondu, vont dans le journal (écran « Journal »).
 * Le verrou évite qu'une vérification de l'appli et une du Worker, simultanées, notifient deux fois le même jeu.
 */
class GameChecker(
    private val repository: GameRepository,
    private val notifier: GameNotifier,
    private val settings: AppSettings,
    private val clock: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {

    private val mutex = Mutex()

    /** Renvoie le résultat des sources (erreurs, panne totale). [origin] : ce qui a lancé la vérification. */
    suspend fun check(origin: CheckOrigin): RefreshResult = mutex.withLock {
        val background = origin == CheckOrigin.BACKGROUND
        // Toute première vérification, faite dans l'appli : les jeux du moment s'y affichent, inutile de les notifier.
        // En arrière-plan (Worker passé avant la première ouverture, mise à jour depuis une version sans réglages),
        // l'utilisateur ne les a pas vus : ils sont notifiés normalement.
        val firstCheck = !background && settings.checkTimes.first().any == null
        val refresh = repository.refresh()
        repository.logCheck(origin, refresh)
        settings.recordSources(clock(), refresh.queried, refresh.errors, refresh.allFailed)
        alertSourcesDown(refresh)
        if (!refresh.allFailed) settings.recordCheck(clock(), background)
        notifyPendingLocked(silent = firstCheck)
        remindPrimeGaming()
        refresh
    }

    /**
     * Source sans réponse depuis plus de 24 h (clé IsThereAnyDeal expirée, API changée…) : une notification par
     * panne, plutôt que de le découvrir par hasard dans Réglages › Sources. Sans permission : retentée plus tard.
     */
    private suspend fun alertSourcesDown(refresh: RefreshResult) {
        val down = settings.sourcesToAlert(clock(), refresh.queried)
        if (down.isNotEmpty() && notifier.notifySourcesDown(down)) settings.setSourcesAlerted(down)
    }

    /**
     * Rappel « Voir les jeux Prime Gaming », une fois par mois (à la première vérification du mois), s'il est activé.
     * Prime Gaming n'a pas de source utilisable sans compte : l'appli ne sait pas ce qui est offert, seulement que
     * l'offre change chaque mois. Sans permission, le rappel sera retenté à la vérification suivante.
     */
    private suspend fun remindPrimeGaming() {
        if (!settings.prefs.first().primeReminder) return
        val month = YearMonth.from(clock().atZone(zone())).toString()
        if (settings.primeRemindedMonth() == month) return
        if (notifier.notifyPrimeGaming()) settings.setPrimeRemindedMonth(month)
    }

    /** Notifie les jeux en cours pas encore notifiés, sans interroger les sources (ex. permission tout juste accordée). */
    suspend fun notifyPending() = mutex.withLock { notifyPendingLocked(silent = false) }

    /**
     * Annonce les jeux pas encore notifiés, puis les rappels. Les jeux des boutiques ou types non suivis (ou tous si
     * [silent]) sont marqués notifiés sans notification : recocher une boutique n'annonce pas d'un coup ses vieilles
     * offres.
     * Sans permission ou canal coupé, les jeux à annoncer ne sont pas marqués : ils le seront une fois réactivés.
     * Un jeu annoncé qui se termine bientôt est marqué rappelé en même temps (voir [GameRepository.markNotified]).
     */
    private suspend fun notifyPendingLocked(silent: Boolean) {
        val prefs = settings.prefs.first()
        val (toAnnounce, skipped) = repository.gamesToNotify().partition { !silent && prefs.shows(it) }
        if (skipped.isNotEmpty()) repository.markNotified(skipped.map { it.id })
        if (toAnnounce.isNotEmpty() && notifier.canNotify(Notifier.CHANNEL_NEW_GAMES)) {
            show(toAnnounce, reminder = false) { repository.markNotified(it) }
        }
        if (prefs.remindersEnabled && notifier.canNotify(Notifier.CHANNEL_REMINDERS)) {
            show(repository.gamesToRemind().filter(prefs::shows), reminder = true) { repository.markReminded(it) }
        }
    }

    /**
     * Charge les images (annulable : rien n'est encore affiché), puis affiche et marque sans pouvoir être annulé
     * entre les deux. Seuls les jeux réellement affichés sont marqués, même si l'affichage échoue à mi-chemin :
     * un jeu n'est donc jamais notifié deux fois, ni marqué sans avoir été montré.
     */
    private suspend fun show(games: List<GameEntity>, reminder: Boolean, mark: suspend (List<String>) -> Unit) {
        if (games.isEmpty()) return
        val prepared = notifier.prepare(games)
        val grouped = !reminder && games.size > Notifier.GROUP_THRESHOLD
        val shown = mutableListOf<String>()
        withContext(NonCancellable) {
            try {
                for (item in prepared) {
                    notifier.show(item, reminder, grouped)
                    shown += item.game.id
                }
                if (grouped) notifier.showSummary(games)
                // Un rappel sort sa notification du groupe : le résumé peut se retrouver seul.
                if (reminder) notifier.cancelOrphanSummary(removed = shown)
            } finally {
                if (shown.isNotEmpty()) mark(shown)
            }
        }
    }
}
