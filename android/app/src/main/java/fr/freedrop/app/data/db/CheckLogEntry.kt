package fr.freedrop.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.TypeConverter
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import kotlinx.coroutines.flow.Flow
import java.time.Instant

/** Nombre de vérifications gardées dans le journal : les plus anciennes sont supprimées à chaque ajout. */
const val CHECK_LOG_SIZE = 50

/**
 * Ce qui a lancé une vérification. Le nom de la constante est enregistré en base (table `check_log`) : ne pas
 * renommer.
 */
enum class CheckOrigin {
    /** Ouverture de l'appli (sauf si la dernière vérification date de moins de 5 min : rien n'est alors lancé). */
    OPEN,
    /** L'utilisateur a tiré l'accueil vers le bas. */
    PULL,
    /** Vérification périodique du Worker. */
    BACKGROUND,
    /** Bouton « Vérifier maintenant » des Réglages. */
    BUTTON,
}

/**
 * Une vérification du journal (écran « Journal », version 4 de la base) : sert surtout à voir si le téléphone laisse
 * tourner les vérifications en arrière-plan. [newGames] : jeux arrivés en base lors de cette vérification (en cours
 * et à venir, toutes boutiques). Les vérifications qui échouent sur une erreur de la base ne sont pas notées.
 */
@Entity(tableName = "check_log")
data class CheckLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Instant,
    val origin: CheckOrigin,
    /** Sources en panne et leur erreur ; vide si toutes ont répondu. */
    val errors: Map<Source, SourceError>,
    val newGames: Int,
    /** Aucune source interrogée n'a répondu (colonne ajoutée en version 6 : les sources interrogées varient). */
    @ColumnInfo(defaultValue = "0") val allFailed: Boolean = false,
)

@Dao
abstract class CheckLogDao {

    /** Les vérifications gardées, de la plus récente à la plus ancienne. */
    @Query("SELECT * FROM check_log ORDER BY id DESC")
    abstract fun observeAll(): Flow<List<CheckLogEntry>>

    @Insert
    protected abstract suspend fun insert(entry: CheckLogEntry)

    @Query("DELETE FROM check_log WHERE id NOT IN (SELECT id FROM check_log ORDER BY id DESC LIMIT :keep)")
    protected abstract suspend fun keepLatest(keep: Int)

    /** Ajoute [entry] et ne garde que les [CHECK_LOG_SIZE] dernières vérifications. */
    @Transaction
    open suspend fun record(entry: CheckLogEntry) {
        insert(entry)
        keepLatest(CHECK_LOG_SIZE)
    }
}

/**
 * Erreurs des sources stockées en texte : « EPIC=http:503,GAMERPOWER=timeout ». Une source ou une erreur inconnue
 * (écrite par une version plus récente de l'appli) est ignorée ou lue comme [SourceError.Unexpected].
 */
class SourceErrorsConverter {
    @TypeConverter
    fun toText(errors: Map<Source, SourceError>): String =
        errors.entries.joinToString(",") { (source, error) -> "${source.name}=${encodeSourceError(error)}" }

    @TypeConverter
    fun fromText(text: String): Map<Source, SourceError> = text.split(',').filter { it.isNotEmpty() }
        .mapNotNull { item ->
            val source = Source.entries.find { it.name == item.substringBefore('=') } ?: return@mapNotNull null
            source to decodeSourceError(item.substringAfter('='))
        }
        .toMap()
}

/** Erreur en texte court (« http:503 », « timeout »), pour le journal et l'état des sources (réglages). */
internal fun encodeSourceError(error: SourceError): String = when (error) {
    is SourceError.Http -> "http:${error.code}"
    SourceError.NoNetwork -> "no_network"
    SourceError.Timeout -> "timeout"
    SourceError.Network -> "network"
    SourceError.Unreadable -> "unreadable"
    SourceError.Unexpected -> "unexpected"
}

/** Inverse de [encodeSourceError] ; un code inconnu (version plus récente de l'appli) donne [SourceError.Unexpected]. */
internal fun decodeSourceError(code: String): SourceError = when (code) {
    "no_network" -> SourceError.NoNetwork
    "timeout" -> SourceError.Timeout
    "network" -> SourceError.Network
    "unreadable" -> SourceError.Unreadable
    else -> if (code.startsWith("http:")) {
        code.substringAfter(':').toIntOrNull()?.let(SourceError::Http) ?: SourceError.Unexpected
    } else {
        SourceError.Unexpected
    }
}
