package fr.freedrop.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.FreeDropApp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant

/** Ce qu'affiche l'écran « En cours ». [loaded] passe à vrai dès la première lecture de la base. */
data class HomeState(
    val current: List<GameEntity> = emptyList(),
    val upcoming: List<GameEntity> = emptyList(),
    val refreshing: Boolean = false,
    val loaded: Boolean = false,
)

/** Message ponctuel à afficher en bas de l'écran, avec éventuellement une action « Annuler ». */
data class HomeMessage(val text: String, val undo: (() -> Unit)? = null)

class HomeViewModel(private val repository: GameRepository) : ViewModel() {

    private val refreshing = MutableStateFlow(false)
    private val messageChannel = Channel<HomeMessage>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    val state: StateFlow<HomeState> = combine(repository.visibleGames, refreshing) { games, isRefreshing ->
        splitGames(games, Instant.now()).copy(refreshing = isRefreshing, loaded = true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    init {
        refresh() // une vérification à chaque ouverture de l'appli
    }

    fun refresh() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            try {
                val errors = repository.refresh()
                if (errors.isNotEmpty()) messageChannel.send(HomeMessage("Source indisponible — ${errors.joinToString(" ; ")}"))
            } finally {
                refreshing.value = false
            }
        }
    }

    fun markClaimed(game: GameEntity) = viewModelScope.launch {
        repository.setClaimed(game.id, true)
        messageChannel.send(HomeMessage("« ${game.title} » marqué comme récupéré") { setClaimed(game.id, false) })
    }

    fun dismiss(game: GameEntity) = viewModelScope.launch {
        repository.setDismissed(game.id, true)
        messageChannel.send(HomeMessage("« ${game.title} » ignoré") { setDismissed(game.id, false) })
    }

    private fun setClaimed(id: String, claimed: Boolean) = viewModelScope.launch { repository.setClaimed(id, claimed) }

    private fun setDismissed(id: String, dismissed: Boolean) = viewModelScope.launch { repository.setDismissed(id, dismissed) }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { HomeViewModel((this[APPLICATION_KEY] as FreeDropApp).container.repository) }
        }
    }
}

/**
 * Sépare les jeux en cours (triés par fin la plus proche, fin inconnue en dernier) et à venir (par date de début).
 * Les jeux dont la fin est passée depuis la dernière vérification sont écartés.
 */
internal fun splitGames(games: List<GameEntity>, now: Instant): HomeState {
    val (upcoming, current) = games
        .filter { it.endsAt == null || it.endsAt > now }
        .partition { it.startsAt != null && it.startsAt > now }
    return HomeState(
        current = current.sortedWith(compareBy(nullsLast()) { it.endsAt }),
        upcoming = upcoming.sortedBy { it.startsAt },
    )
}
