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
import fr.freedrop.app.data.source.Store
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Économie d'un mois (graphique) ou d'une boutique, en centimes d'euro (dollars comptés comme des euros). */
data class MonthSaving(val month: YearMonth, val cents: Long)

data class StoreSaving(val store: Store, val cents: Long)

/**
 * Statistiques des jeux récupérés (W5). [saved] est calculé comme dans l'historique, donc les deux totaux sont égaux ;
 * les mois, les boutiques et la plus belle économie ne comptent que les euros (et les dollars, comptés comme des
 * euros) : une autre devise ne s'additionne pas.
 */
data class Stats(
    val saved: Savings,
    val claimedCount: Int,
    /** Les 12 derniers mois, du plus ancien au mois en cours ; un mois sans jeu vaut 0. */
    val months: List<MonthSaving>,
    /** Boutiques avec au moins un jeu chiffré, de la plus grosse économie à la plus petite. */
    val byStore: List<StoreSaving>,
    val best: GameEntity?,
)

/**
 * Le mois d'un jeu est celui où il a été marqué récupéré ; pour un jeu récupéré avant la version 11 de la base
 * (date inconnue), celui où l'appli l'a vu la première fois.
 */
internal fun stats(games: List<GameEntity>, now: Instant, zone: ZoneId): Stats {
    val claimed = games.filter { it.claimed }
    val current = YearMonth.from(now.atZone(zone))
    // Jeux chiffrés en euros (ou en dollars), avec leur montant.
    val priced = claimed.mapNotNull { game -> game.euroCents()?.let { game to it } }
    val perMonth = priced
        .groupBy({ (game, _) -> YearMonth.from((game.claimedAt ?: game.firstSeenAt).atZone(zone)) }, { it.second })
    val months = (11 downTo 0).map { back ->
        val month = current.minusMonths(back.toLong())
        MonthSaving(month, perMonth[month].orEmpty().sum())
    }
    val byStore = priced
        .groupBy({ (game, _) -> game.store }, { it.second })
        .map { (store, cents) -> StoreSaving(store, cents.sum()) }
        .sortedByDescending { it.cents }
    return Stats(
        saved = savings(claimed),
        claimedCount = claimed.size,
        months = months,
        byStore = byStore,
        best = priced.maxByOrNull { it.second }?.first,
    )
}

/** Écran Statistiques : suit la base, comme l'historique. */
class StatsViewModel(repository: GameRepository) : ViewModel() {

    /** null le temps de la première lecture de la base. */
    val stats: StateFlow<Stats?> = repository.allGames
        .map { stats(it, Instant.now(), ZoneId.systemDefault()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { StatsViewModel(this[APPLICATION_KEY]!!.appContainer.repository) }
        }
    }
}
