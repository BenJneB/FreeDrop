package fr.freedrop.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.isExpired
import fr.freedrop.app.data.db.isUpcoming
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant

/** Historique, en trois listes triées du plus récent au plus ancien. */
data class History(
    val claimed: List<GameEntity> = emptyList(),
    /** Encore proposés mais ignorés : on peut les remettre dans « En cours ». */
    val dismissed: List<GameEntity> = emptyList(),
    /** Terminés sans avoir été récupérés. */
    val ended: List<GameEntity> = emptyList(),
    /** Heure du calcul, pour les textes « jusqu'au » / « terminé le ». */
    val now: Instant = Instant.EPOCH,
) {
    fun isEmpty() = claimed.isEmpty() && dismissed.isEmpty() && ended.isEmpty()
}

/**
 * Range les jeux de la base pour l'historique : récupérés, ignorés (encore en cours), terminés sans être récupérés.
 * Les jeux en cours ni récupérés ni ignorés, et les jeux à venir, n'y figurent pas.
 */
internal fun splitHistory(games: List<GameEntity>, now: Instant): History {
    val recentFirst = games.sortedWith(compareByDescending<GameEntity> { it.endsAt ?: it.lastSeenAt })
    val ended = { game: GameEntity -> !game.available || game.isExpired(now) }
    return History(
        claimed = recentFirst.filter { it.claimed },
        dismissed = recentFirst.filter { !it.claimed && it.dismissed && !ended(it) },
        ended = recentFirst.filter { !it.claimed && ended(it) && !it.isUpcoming(now) },
        now = now,
    )
}

/** Écran Historique : la liste suit la base et les réglages ; « Annuler » / « Rétablir » remettent un jeu en cours. */
class HistoryViewModel(private val repository: GameRepository) : ViewModel() {

    /** null le temps de la première lecture de la base. */
    val history: StateFlow<History?> = repository.allGames
        .map { splitHistory(it, Instant.now()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun unclaim(game: GameEntity) = viewModelScope.launch { repository.setClaimed(game.id, false) }

    fun restore(game: GameEntity) = viewModelScope.launch { repository.setDismissed(game.id, false) }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { HistoryViewModel(this[APPLICATION_KEY]!!.appContainer.repository) }
        }
    }
}
