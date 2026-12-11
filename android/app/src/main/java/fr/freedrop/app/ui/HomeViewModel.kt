package fr.freedrop.app.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.isExpired
import fr.freedrop.app.data.db.isUpcoming
import fr.freedrop.app.work.GameChecker
import fr.freedrop.app.work.Notifier
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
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
            if (shouldCheckOnOpen(settings.checkTimes.first().any, Instant.now())) check(CheckOrigin.OPEN)
        }
    }

    /** Boutiques des boutons de filtre de la barre du bas ; null le temps de lire les réglages. */
    val barStores: StateFlow<List<Store>?> =
        settings.barStores.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setBarStores(stores: List<Store>) = viewModelScope.launch { settings.setBarStores(stores) }

    /** L'utilisateur tire l'écran vers le bas. */
    fun refresh() = check(CheckOrigin.PULL)

    /** Vérification à l'ouverture ou en tirant l'écran : silencieuse si tout va bien. */
    private fun check(origin: CheckOrigin) = launchCheck(
        app, checker, origin, refreshing,
        done = null, partial = R.string.home_source_unavailable, failed = R.string.home_check_failed,
    ) { messageChannel.send(HomeMessage(it)) }

    fun markClaimed(game: GameEntity) = hide(game, repository::setClaimed, R.string.home_claimed)

    fun dismiss(game: GameEntity) = hide(game, repository::setDismissed, R.string.home_dismissed)

    /** Fin de « Récupérer tout » : marque [games] récupérés, retire leurs notifications, et propose « Annuler ». */
    fun markAllClaimed(games: List<GameEntity>) = viewModelScope.launch {
        for (game in games) {
            repository.setClaimed(game.id, true)
            notifier.cancel(game.id)
        }
        val text = app.resources.getQuantityString(R.plurals.home_claimed_all, games.size, games.size)
        messageChannel.send(HomeMessage(text) { viewModelScope.launch { for (game in games) repository.setClaimed(game.id, false) } })
    }

    /** Sort [game] de la liste avec [set] (récupéré ou ignoré), retire sa notification, et propose « Annuler ». */
    private fun hide(game: GameEntity, set: suspend (String, Boolean) -> Unit, @StringRes message: Int) =
        viewModelScope.launch {
            set(game.id, true)
            notifier.cancel(game.id) // sa notification (ou son rappel) n'a plus lieu d'être
            messageChannel.send(HomeMessage(app.getString(message, game.title)) { viewModelScope.launch { set(game.id, false) } })
        }

    companion object {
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

/** Jeux de [store] seulement (filtre de la barre du bas) ; tous si null. */
internal fun HomeState.filteredBy(store: Store?): HomeState =
    if (store == null) this else copy(current = current.filter { it.store == store }, upcoming = upcoming.filter { it.store == store })
