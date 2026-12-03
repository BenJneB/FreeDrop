package fr.freedrop.app.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import fr.freedrop.app.data.mergeFetch
import fr.freedrop.app.data.source.FetchResult
import kotlinx.coroutines.flow.Flow
import java.time.Instant

@Dao
abstract class GameDao {

    /** Jeux encore proposés, ni récupérés ni ignorés (en cours et à venir ; le tri par date se fait à l'affichage). */
    @Query("SELECT * FROM games WHERE available = 1 AND claimed = 0 AND dismissed = 0")
    abstract fun observeVisible(): Flow<List<GameEntity>>

    @Query("SELECT * FROM games")
    abstract suspend fun getAll(): List<GameEntity>

    @Upsert
    abstract suspend fun upsertAll(games: List<GameEntity>)

    @Query("UPDATE games SET claimed = :claimed WHERE id = :id")
    abstract suspend fun setClaimed(id: String, claimed: Boolean)

    @Query("UPDATE games SET dismissed = :dismissed WHERE id = :id")
    abstract suspend fun setDismissed(id: String, dismissed: Boolean)

    /** Supprime les jeux plus proposés dont la fin (ou, à défaut, la dernière apparition) est antérieure à [before]. */
    @Query("DELETE FROM games WHERE available = 0 AND COALESCE(endsAt, lastSeenAt) < :before")
    abstract suspend fun purgeOlderThan(before: Instant)

    /** Enregistre le résultat d'une vérification en une seule transaction. */
    @Transaction
    open suspend fun applyFetch(result: FetchResult, now: Instant, purgeBefore: Instant) {
        upsertAll(mergeFetch(getAll(), result, now))
        purgeOlderThan(purgeBefore)
    }
}
