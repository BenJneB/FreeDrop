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
import fr.freedrop.app.data.db.isEnded
import fr.freedrop.app.data.db.isUpcoming
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant

/** Historique, en quatre listes triées du plus récent au plus ancien. */
data class History(
    val claimed: List<GameEntity> = emptyList(),
    /** Encore proposés mais ignorés : on peut les remettre dans « En cours ». */
    val dismissed: List<GameEntity> = emptyList(),
    /** Terminés sans avoir été récupérés. */
    val ended: List<GameEntity> = emptyList(),
    /** Déjà dans la bibliothèque Steam (W1), non récupérés ici : en cours ou terminés, hors du total économisé. */
    val owned: List<GameEntity> = emptyList(),
    /** Heure du calcul, pour les textes « jusqu'au » / « terminé le ». */
    val now: Instant = Instant.EPOCH,
    /** Total économisé, voir [savings]. */
    val saved: Savings = Savings(emptyMap(), approximate = false),
) {
    fun isEmpty() = claimed.isEmpty() && dismissed.isEmpty() && ended.isEmpty() && owned.isEmpty()
}

/**
 * Range les jeux de la base pour l'historique : récupérés, ignorés (encore en cours), terminés sans être récupérés,
 * déjà possédés (un jeu récupéré reste dans « Récupérés », même possédé). Les jeux en cours ni récupérés, ni ignorés,
 * ni possédés, et les jeux à venir non possédés, n'y figurent pas.
 */
internal fun splitHistory(games: List<GameEntity>, now: Instant): History {
    val recentFirst = games.sortedWith(compareByDescending<GameEntity> { it.endsAt ?: it.lastSeenAt })
    val claimed = recentFirst.filter { it.claimed }
    return History(
        claimed = claimed,
        dismissed = recentFirst.filter { !it.claimed && !it.owned && it.dismissed && !it.isEnded(now) },
        ended = recentFirst.filter { !it.claimed && !it.owned && it.isEnded(now) && !it.isUpcoming(now) },
        owned = recentFirst.filter { !it.claimed && it.owned },
        now = now,
        saved = savings(claimed),
    )
}

/** Total économisé : centimes par devise, l'euro d'abord ; [approximate] si des dollars y sont comptés en euros. */
data class Savings(val totals: Map<String, Long>, val approximate: Boolean)

/**
 * Somme des prix habituels des [claimed]. Un dollar compte pour un euro : les éditeurs donnent le plus souvent le
 * même chiffre dans les deux devises ($19.99 / 19,99 €), plus proche du prix européen qu'une conversion au cours du
 * jour. Une autre devise reste à part. Les jeux sans prix lisible ne comptent pas. Les jeux récupérés de toutes les
 * boutiques sont là (A10) et ne sont jamais purgés (A13).
 */
internal fun savings(claimed: List<GameEntity>): Savings {
    val priced = claimed.filter { it.worthCents != null && it.currency != null }
    val totals = priced
        .groupBy(keySelector = { it.countedCurrency()!! }, valueTransform = { it.worthCents!! })
        .mapValues { (_, cents) -> cents.sum() }
        .toSortedMap(compareBy<String> { it != "EUR" }.thenBy { it })
    return Savings(totals, approximate = priced.any { it.currency == "USD" })
}

/** Devise dans laquelle le prix d'un jeu est compté : le dollar compte pour un euro (voir [savings]). */
private fun GameEntity.countedCurrency(): String? = if (currency == "USD") "EUR" else currency

/** Montant d'un jeu en centimes d'euro, s'il est en euros ou en dollars (même règle que [savings]). */
internal fun GameEntity.euroCents(): Long? = worthCents?.takeIf { countedCurrency() == "EUR" }

/** Écran Historique : la liste suit la base et les réglages ; « Annuler » / « Rétablir » remettent un jeu en cours. */
class HistoryViewModel(private val repository: GameRepository) : ViewModel() {

    /** null le temps de la première lecture de la base. */
    val history: StateFlow<History?> = repository.allGames
        .map { splitHistory(it, Instant.now()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun unclaim(game: GameEntity) = viewModelScope.launch { repository.setClaimed(game.id, false) }

    fun restore(game: GameEntity) = viewModelScope.launch { repository.setDismissed(game.id, false) }

    /** « Ce n'est pas le cas » : le jeu n'est plus tenu pour possédé et revient à l'accueil s'il est en cours. */
    fun rejectOwned(game: GameEntity) = viewModelScope.launch { repository.rejectOwned(game.id) }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { HistoryViewModel(this[APPLICATION_KEY]!!.appContainer.repository) }
        }
    }
}
