package fr.freedrop.app.work

import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.RefreshResult
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.db.GameEntity
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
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
    private val scheduler: NotifyScheduler = NotifyScheduler.None,
) {

    private val mutex = Mutex()

    private companion object {
        const val TAG = "GameChecker"
    }

    /** Renvoie le résultat des sources (erreurs, panne totale). [origin] : ce qui a lancé la vérification. */
    suspend fun check(origin: CheckOrigin): RefreshResult = mutex.withLock {
        val background = origin == CheckOrigin.BACKGROUND
        // Toute première vérification, faite dans l'appli : les jeux du moment s'y affichent, inutile de les notifier.
        // En arrière-plan (Worker passé avant la première ouverture, mise à jour depuis une version sans réglages),
        // l'utilisateur ne les a pas vus : ils sont notifiés normalement.
        val firstCheck = !background && settings.checkTimes.first().any == null
        val refresh = repository.refresh()
        // Notes des nouveaux jeux avant leur notification (seuil de note). Un échec ne change rien à la vérification.
        try {
            repository.rateNewGames()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Notes des joueurs illisibles", e)
        }
        repository.logCheck(origin, refresh)
        settings.recordSources(clock(), refresh.queried, refresh.errors, refresh.allFailed)
        if (!refresh.allFailed) settings.recordCheck(clock(), background)
        notifyPendingLocked(silent = firstCheck)
        if (!inQuietHours(settings.prefs.first())) {
            remindPrimeGaming()
            alertSourcesDown(refresh)
        }
        rescheduleLocked()
        refresh
    }

    /**
     * Source sans réponse depuis plus de 24 h (clé IsThereAnyDeal expirée, API changée…) : une notification par
     * panne, plutôt que de le découvrir par hasard dans Réglages › Sources. Sans permission, ou pendant les heures
     * calmes : retentée à la vérification suivante.
     */
    private suspend fun alertSourcesDown(refresh: RefreshResult) {
        val down = settings.sourcesToAlert(clock(), refresh.queried)
        if (down.isNotEmpty() && notifier.notifySourcesDown(down)) settings.setSourcesAlerted(down)
    }

    /**
     * Passage programmé (W3) : fin des heures calmes, juste avant elles, ou résumé quotidien. N'interroge pas les
     * sources : annonce ce qui attend, puis programme le passage suivant.
     */
    suspend fun runScheduled(run: NotifyRun) = mutex.withLock {
        notifyPendingLocked(silent = false)
        if (run == NotifyRun.QUIET_END) remindPrimeGaming()
        rescheduleLocked()
    }

    /** Reprogramme les passages après un changement des heures calmes ou du résumé. */
    suspend fun reschedule() = mutex.withLock {
        // Plage qui commence dans moins de [BEFORE_QUIET_MARGIN] : le passage « avant » du jour est déjà passé (ou
        // sera reporté au lendemain), ses rappels partent maintenant.
        if (quietEndAhead(settings.prefs.first()) != null) notifyPendingLocked(silent = false)
        rescheduleLocked()
    }

    private suspend fun rescheduleLocked() {
        val prefs = settings.prefs.first()
        val now = clock().atZone(zone())
        val quiet = prefs.quiet
        if (quiet == null) {
            scheduler.cancel(NotifyRun.QUIET_END)
            scheduler.cancel(NotifyRun.BEFORE_QUIET)
        } else {
            scheduler.schedule(NotifyRun.QUIET_END, quiet.nextEnd(now).toInstant())
            scheduler.schedule(NotifyRun.BEFORE_QUIET, beforeQuiet(quiet, now).toInstant())
        }
        if (prefs.digestEnabled) {
            scheduler.schedule(NotifyRun.DIGEST, nextDigest(prefs.digestHour, quiet, now).toInstant())
        } else {
            scheduler.cancel(NotifyRun.DIGEST)
        }
    }

    /**
     * Vrai si un résumé est dû : la dernière heure de résumé est passée et aucun résumé n'est parti depuis. Ne dépend
     * pas du passage qui l'a déclenché : un résumé retardé (veille d'Android, heures calmes) part au passage suivant.
     * Premier appel après l'activation : pas dû, on part de maintenant.
     */
    private suspend fun digestDue(prefs: UserPrefs): Boolean {
        val now = clock().atZone(zone())
        val shownAt = settings.digestShownAt() ?: run {
            settings.setDigestShownAt(now.toInstant())
            return false
        }
        val lastSlot = nextDigest(prefs.digestHour, prefs.quiet, now.minusDays(1))
        return !lastSlot.isAfter(now) && shownAt.isBefore(lastSlot.toInstant())
    }

    private fun inQuietHours(prefs: UserPrefs): Boolean = prefs.quiet?.contains(clock().atZone(zone())) == true

    /**
     * Fin des heures calmes qui commencent dans moins de [BEFORE_QUIET_MARGIN] : les jeux qui se terminent avant
     * reçoivent leur rappel maintenant, faute de pouvoir le recevoir pendant la plage. null hors de cette marge.
     */
    private fun quietEndAhead(prefs: UserPrefs): Instant? {
        val quiet = prefs.quiet ?: return null
        val now = clock().atZone(zone())
        val start = quiet.nextStart(now)
        if (Duration.between(now, start) > BEFORE_QUIET_MARGIN) return null
        return quiet.nextEnd(start).toInstant()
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
     * Pendant les heures calmes, aucune annonce ne s'affiche ni n'est marquée : tout part au passage de fin de plage.
     * Seuls les rappels des jeux qui se terminent avant cette fin partent quand même (passage « avant la plage »
     * retardé par la veille d'Android, vérification tombée dans la plage) : sinon ils seraient perdus. En mode
     * résumé quotidien, les nouveaux jeux attendent l'heure du résumé ([digestDue]).
     * Un jeu annoncé qui se termine bientôt est marqué rappelé en même temps (voir [GameRepository.markNotified]).
     */
    private suspend fun notifyPendingLocked(silent: Boolean) {
        val prefs = settings.prefs.first()
        val (toAnnounce, skipped) = repository.gamesToNotify().partition { !silent && prefs.notifies(it) }
        if (skipped.isNotEmpty()) repository.markNotified(skipped.map { it.id }, prefs.remindBefore)
        val quietNow = inQuietHours(prefs)
        val markAnnounced: suspend (List<String>) -> Unit = { repository.markNotified(it, prefs.remindBefore) }
        if (!quietNow) {
            if (prefs.digestEnabled) {
                if (digestDue(prefs)) sendDigest(toAnnounce, markAnnounced)
            } else if (toAnnounce.isNotEmpty() && notifier.canNotify(Notifier.CHANNEL_NEW_GAMES)) {
                show(toAnnounce, reminder = false, markAnnounced)
            }
        }
        if (prefs.remindersEnabled && notifier.canNotify(Notifier.CHANNEL_REMINDERS)) {
            // Pendant la plage : seulement les jeux qui se terminent avant sa fin.
            val toRemind = if (quietNow) {
                repository.gamesToRemind(Duration.ZERO, until = prefs.quiet?.nextEnd(clock().atZone(zone()))?.toInstant())
            } else {
                repository.gamesToRemind(prefs.remindBefore, until = quietEndAhead(prefs))
            }.filter(prefs::notifies)
            show(toRemind, reminder = true) { repository.markReminded(it) }
        }
    }

    /** Résumé quotidien ; noté comme envoyé même vide (rien de nouveau), pas si la notification n'a pas pu partir. */
    private suspend fun sendDigest(games: List<GameEntity>, mark: suspend (List<String>) -> Unit) =
        withContext(NonCancellable) {
            if (games.isEmpty() || notifier.showDigest(games)) {
                if (games.isNotEmpty()) mark(games.map { it.id })
                settings.setDigestShownAt(clock())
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
