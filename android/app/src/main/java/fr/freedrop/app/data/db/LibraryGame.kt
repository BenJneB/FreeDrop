package fr.freedrop.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

/** Un jeu de la bibliothèque Steam de l'utilisateur (W1), tel que la dernière lecture l'a renvoyé. */
@Entity(tableName = "steam_library")
data class LibraryGame(
    @PrimaryKey val appId: Int,
    val title: String,
)

@Dao
abstract class LibraryDao {

    @Query("SELECT * FROM steam_library")
    abstract suspend fun getAll(): List<LibraryGame>

    @Query("SELECT COUNT(*) FROM steam_library")
    abstract suspend fun count(): Int

    @Query("DELETE FROM steam_library")
    abstract suspend fun clear()

    @Upsert
    abstract suspend fun upsertAll(games: List<LibraryGame>)

    /** Remplace toute la bibliothèque par [games], en une transaction (jamais vide à mi-chemin). */
    @Transaction
    open suspend fun replaceAll(games: List<LibraryGame>) {
        clear()
        upsertAll(games)
    }
}
