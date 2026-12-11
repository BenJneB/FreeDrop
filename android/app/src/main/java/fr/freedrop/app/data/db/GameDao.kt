package fr.freedrop.app.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import java.time.Instant

/** Taille des paquets d'ids d'une requête `IN (…)`, sous la limite de 999 paramètres des anciens SQLite. */
internal const val SQL_CHUNK = 500

@Dao
abstract class GameDao {

    /** Jeux encore proposés, ni récupérés ni ignorés (en cours et à venir ; le tri par date se fait à l'affichage). */
    @Query("SELECT * FROM games WHERE available = 1 AND claimed = 0 AND dismissed = 0")
    abstract fun observeVisible(): Flow<List<GameEntity>>

    /** Tous les jeux gardés en base (écran Historique). */
    @Query("SELECT * FROM games")
    abstract fun observeAll(): Flow<List<GameEntity>>

    @Query("SELECT * FROM games")
    abstract suspend fun getAll(): List<GameEntity>

    /** Jeux encore proposés, ni récupérés ni ignorés, jamais notifiés (y compris à venir et expirés : filtrés ensuite). */
    @Query("SELECT * FROM games WHERE available = 1 AND notified = 0 AND claimed = 0 AND dismissed = 0")
    abstract suspend fun getNotNotified(): List<GameEntity>

    /** Marque notifiés ; ceux qui finissent avant [remindCutoff] sont aussi marqués rappelés (annoncés à temps). */
    @Query(
        "UPDATE games SET notified = 1, reminded = (reminded OR (endsAt IS NOT NULL AND endsAt <= :remindCutoff)) " +
            "WHERE id IN (:ids)",
    )
    abstract suspend fun markNotified(ids: List<String>, remindCutoff: Instant)

    /** Jeux encore proposés, ni récupérés ni ignorés, avec une date de fin et sans rappel envoyé (filtrés ensuite). */
    @Query("SELECT * FROM games WHERE available = 1 AND reminded = 0 AND claimed = 0 AND dismissed = 0 AND endsAt IS NOT NULL")
    abstract suspend fun getNotReminded(): List<GameEntity>

    @Query("UPDATE games SET reminded = 1 WHERE id IN (:ids)")
    abstract suspend fun markReminded(ids: List<String>)

    @Upsert
    abstract suspend fun upsertAll(games: List<GameEntity>)

    /** Marque récupérés à [at] ([at] effacé si [claimed] est faux : « Annuler »). Au plus [SQL_CHUNK] ids. */
    @Query("UPDATE games SET claimed = :claimed, claimedAt = CASE WHEN :claimed THEN :at ELSE NULL END WHERE id IN (:ids)")
    abstract suspend fun setClaimed(ids: List<String>, claimed: Boolean, at: Instant)

    /** Au plus [SQL_CHUNK] ids. */
    @Query("UPDATE games SET dismissed = :dismissed WHERE id IN (:ids)")
    abstract suspend fun setDismissed(ids: List<String>, dismissed: Boolean)

    /** Jeux encore proposés, pas possédés, dont la note n'a jamais été cherchée, les plus récents d'abord. */
    @Query("SELECT * FROM games WHERE available = 1 AND ratingChecked = 0 AND owned = 0 ORDER BY firstSeenAt DESC")
    abstract suspend fun getUnrated(): List<GameEntity>

    @Query("UPDATE games SET rating = :rating, ratingChecked = 1 WHERE id = :id")
    abstract suspend fun setRating(id: String, rating: Int?)

    /** Notes trouvées par [GameRepository.rateNewGames], en une transaction. */
    @Transaction
    open suspend fun setRatings(ratings: Map<String, Int?>) {
        for ((id, rating) in ratings) setRating(id, rating)
    }

    @Query("UPDATE games SET owned = :owned WHERE id IN (:ids)")
    abstract suspend fun setOwned(ids: List<String>, owned: Boolean)

    /** « Ce n'est pas le cas » : le jeu n'est plus jamais tenu pour possédé. */
    @Query("UPDATE games SET ownedRejected = 1, owned = 0 WHERE id = :id")
    abstract suspend fun rejectOwned(id: String)

    /**
     * Supprime les jeux plus proposés dont la fin (ou, à défaut, la dernière apparition) est antérieure à [before].
     * Les jeux récupérés sont gardés pour toujours : historique et total économisé.
     */
    @Query("DELETE FROM games WHERE available = 0 AND claimed = 0 AND COALESCE(endsAt, lastSeenAt) < :before")
    abstract suspend fun purgeOlderThan(before: Instant)

    @Query("DELETE FROM games WHERE id IN (:ids)")
    abstract suspend fun deleteAll(ids: List<String>)

    /** Écrit les lignes que calcule [merge] à partir de la base actuelle, en une transaction (import, W6). */
    @Transaction
    open suspend fun mergeImport(merge: (List<GameEntity>) -> List<GameEntity>) {
        upsertAll(merge(getAll()))
    }

    /**
     * Écrit les lignes et supprime les ids que calcule [merge] à partir de la base actuelle, puis purge, en une
     * transaction.
     */
    @Transaction
    open suspend fun mergeAndPurge(
        purgeBefore: Instant,
        merge: (List<GameEntity>) -> Pair<List<GameEntity>, List<String>>,
    ) {
        val (rows, deletedIds) = merge(getAll())
        upsertAll(rows)
        for (chunk in deletedIds.chunked(SQL_CHUNK)) deleteAll(chunk)
        purgeOlderThan(purgeBefore)
    }
}
