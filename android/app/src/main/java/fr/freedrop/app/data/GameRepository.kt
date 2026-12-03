package fr.freedrop.app.data

import fr.freedrop.app.data.db.GameDao
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.FetchResult
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

/** Les jeux expirés depuis plus longtemps que ça sont supprimés de la base. */
private val PURGE_AFTER: Duration = Duration.ofDays(180)

/** Point d'entrée unique vers les jeux : la base pour l'affichage, les sources pour la mise à jour. */
class GameRepository(
    private val dao: GameDao,
    private val sources: GameSources,
    private val clock: () -> Instant = Instant::now,
) {
    /** Jeux encore proposés, ni récupérés ni ignorés. Se met à jour tout seul quand la base change. */
    val visibleGames: Flow<List<GameEntity>> = dao.observeVisible()

    /** Interroge les sources et met la base à jour. Renvoie les erreurs des sources en panne (vide si tout va bien). */
    suspend fun refresh(): List<String> = withContext(Dispatchers.IO) {
        val now = clock()
        val result = sources.fetchAll(now)
        dao.applyFetch(result, now, purgeBefore = now - PURGE_AFTER)
        result.errors
    }

    suspend fun setClaimed(id: String, claimed: Boolean) = dao.setClaimed(id, claimed)

    suspend fun setDismissed(id: String, dismissed: Boolean) = dao.setDismissed(id, dismissed)
}

/**
 * Calcule les lignes à écrire après une vérification :
 * - un jeu reçu est créé, ou mis à jour en gardant son état local (notifié, récupéré, ignoré, première apparition) ;
 * - un jeu absent de la réponse d'une source **qui a répondu** n'est plus proposé (`available = false`).
 *   Une source en panne ne retire donc jamais ses jeux de la liste.
 */
internal fun mergeFetch(existing: List<GameEntity>, result: FetchResult, now: Instant): List<GameEntity> {
    val byId = existing.associateBy { it.id }
    val fetched = (result.games + result.upcoming).distinctBy { it.id }
    val fetchedIds = fetched.mapTo(HashSet()) { it.id }

    val upserts = fetched.map { game ->
        val old = byId[game.id]
        old?.copy(
            title = game.title,
            store = game.store,
            url = game.url,
            imageUrl = game.imageUrl,
            startsAt = game.startsAt,
            endsAt = game.endsAt,
            lastSeenAt = now,
            available = true,
        ) ?: GameEntity(
            id = game.id,
            title = game.title,
            store = game.store,
            url = game.url,
            imageUrl = game.imageUrl,
            startsAt = game.startsAt,
            endsAt = game.endsAt,
            firstSeenAt = now,
            lastSeenAt = now,
            available = true,
        )
    }
    val gone = existing
        .filter { it.available && it.id !in fetchedIds && Source.ofGameId(it.id) in result.succeeded }
        .map { it.copy(available = false) }
    return upserts + gone
}
