package fr.freedrop.app.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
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

    /** Remplace les lignes par celles que calcule [merge] à partir de la base actuelle, puis purge, en une transaction. */
    @Transaction
    open suspend fun mergeAndPurge(purgeBefore: Instant, merge: (List<GameEntity>) -> List<GameEntity>) {
        upsertAll(merge(getAll()))
        purgeOlderThan(purgeBefore)
    }
}
