package fr.freedrop.app.work

import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.source.Source
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * Une vérification complète, la même pour l'appli et l'arrière-plan : sources → base → notifications.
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
        val errors = repository.refresh()
        if (errors.size < Source.entries.size) settings.recordCheck(Instant.now(), background)
        notifyPendingLocked()
        errors
    }

    /** Notifie les jeux en cours pas encore notifiés, sans interroger les sources (ex. permission tout juste accordée). */
    suspend fun notifyPending() = mutex.withLock { notifyPendingLocked() }

    private suspend fun notifyPendingLocked() {
        // Sans permission, on ne marque rien : les jeux seront notifiés quand elle sera accordée.
        if (!notifier.canNotify()) return
        val games = repository.gamesToNotify()
        if (games.isEmpty()) return
        notifier.notifyGames(games)
        repository.markNotified(games.map { it.id })
    }
}
