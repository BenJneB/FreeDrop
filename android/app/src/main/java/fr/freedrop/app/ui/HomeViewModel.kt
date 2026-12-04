package fr.freedrop.app.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.isExpired
import fr.freedrop.app.data.db.isUpcoming
import fr.freedrop.app.work.GameChecker
import fr.freedrop.app.work.Notifier
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/** À l'ouverture, pas de vérification automatique si la dernière réussie date de moins que ça (tirer force toujours). */
private val OPEN_CHECK_MIN_INTERVAL: Duration = Duration.ofMinutes(5)

/** Vrai si l'ouverture de l'appli doit lancer une vérification : aucune réussie, ou la dernière est assez ancienne. */
internal fun shouldCheckOnOpen(lastCheck: Instant?, now: Instant): Boolean =
    lastCheck == null || !lastCheck.isAfter(now - OPEN_CHECK_MIN_INTERVAL)

/** Ce qu'affiche l'écran « En cours ». [loaded] passe à vrai dès la première lecture de la base. */
data class HomeState(
    val current: List<GameEntity> = emptyList(),
    val upcoming: List<GameEntity> = emptyList(),
    val refreshing: Boolean = false,
    val loaded: Boolean = false,
    /** Heure du dernier calcul : change à chaque battement, ce qui rafraîchit aussi les « encore X h ». */
    val now: Instant = Instant.EPOCH,
)

/** Message ponctuel à afficher en bas de l'écran, avec éventuellement une action « Annuler ». */
data class HomeMessage(val text: String, val undo: (() -> Unit)? = null)

class HomeViewModel(
    private val app: Application,
    private val repository: GameRepository,
    private val checker: GameChecker,
    private val notifier: Notifier,
    private val settings: AppSettings,
) : ViewModel() {

    private val refreshing = MutableStateFlow(false)
    private val messageChannel = Channel<HomeMessage>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    /**
     * Battement d'une minute : sans lui, le tri en cours / à venir ne bougerait qu'au prochain changement de la base
     * (un jeu Epic qui démarre resterait « à venir », un jeu expiré resterait affiché). Il ne tourne que tant que
     * l'écran observe [state].
     */
    private val ticks = flow {
        while (true) {
            emit(Unit)
            delay(60_000)
        }
    }

    val state: StateFlow<HomeState> =
        combine(repository.visibleGames, refreshing, ticks) { games, isRefreshing, _ ->
            splitGames(games, Instant.now()).copy(refreshing = isRefreshing, loaded = true)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    init {
        // Une vérification à l'ouverture de l'appli, sauf si la dernière vient d'avoir lieu.
        viewModelScope.launch {
            if (shouldCheckOnOpen(settings.checkTimes.first().any, Instant.now())) refresh()
        }
    }

    fun refresh() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            try {
                val errors = checker.check()
                if (errors.isNotEmpty()) {
                    val details = describeErrors(app.resources, errors)
                    messageChannel.send(HomeMessage(app.getString(R.string.home_source_unavailable, details)))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { // base de données (disque plein, verrou…) : ne doit pas tuer l'appli
                Log.w(TAG, "Échec de la mise à jour", e)
                messageChannel.send(HomeMessage(app.getString(R.string.home_check_failed)))
            } finally {
                refreshing.value = false
            }
        }
    }

    fun markClaimed(game: GameEntity) = viewModelScope.launch {
        repository.setClaimed(game.id, true)
        notifier.cancel(game.id) // sa notification (ou son rappel) n'a plus lieu d'être
        messageChannel.send(HomeMessage(app.getString(R.string.home_claimed, game.title)) { setClaimed(game.id, false) })
    }

    fun dismiss(game: GameEntity) = viewModelScope.launch {
        repository.setDismissed(game.id, true)
        notifier.cancel(game.id)
        messageChannel.send(HomeMessage(app.getString(R.string.home_dismissed, game.title)) { setDismissed(game.id, false) })
    }

    private fun setClaimed(id: String, claimed: Boolean) = viewModelScope.launch { repository.setClaimed(id, claimed) }

    private fun setDismissed(id: String, dismissed: Boolean) = viewModelScope.launch { repository.setDismissed(id, dismissed) }

    companion object {
        private const val TAG = "HomeViewModel"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY]!!
                val container = app.appContainer
                HomeViewModel(app, container.repository, container.checker, container.notifier, container.settings)
            }
        }
    }
}

/**
 * Sépare les jeux en cours (triés par fin la plus proche, fin inconnue en dernier) et à venir (par date de début).
 * Les jeux dont la fin est passée depuis la dernière vérification sont écartés.
 */
internal fun splitGames(games: List<GameEntity>, now: Instant): HomeState {
    val (upcoming, current) = games
        .filterNot { it.isExpired(now) }
        .partition { it.isUpcoming(now) }
    return HomeState(
        current = current.sortedWith(compareBy(nullsLast()) { it.endsAt }),
        upcoming = upcoming.sortedBy { it.startsAt },
        now = now,
    )
}
