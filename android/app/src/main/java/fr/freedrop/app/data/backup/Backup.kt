package fr.freedrop.app.data.backup

import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.data.source.dedupeKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.format.DateTimeParseException

/** Version du format d'export ; un fichier d'une version plus récente est refusé. */
const val BACKUP_VERSION = 1

/** Taille maximale d'un fichier importé : bien au-delà d'un vrai export (quelques centaines de Ko), sous l'OOM. */
private const val MAX_IMPORT_BYTES = 16 * 1024 * 1024

internal val BackupJson = Json {
    prettyPrint = true
    ignoreUnknownKeys = true // champs ajoutés par une version future du même format
    encodeDefaults = true
}

/** Résultat d'un import. */
sealed interface ImportResult {
    /** [added] jeux ajoutés, [updated] dont l'état a avancé, [skipped] illisibles (boutique ou type inconnus). */
    data class Done(val added: Int, val updated: Int, val skipped: Int) : ImportResult

    /** Fichier écrit par une version plus récente de l'appli. */
    data class TooNew(val version: Int) : ImportResult

    /** Pas un export FreeDrop (JSON invalide, trop gros, champ manquant). */
    data object Unreadable : ImportResult
}

/**
 * Export et import (W6) : tous les jeux de la base (pour retrouver le même historique) et les réglages, sauf les clés
 * IsThereAnyDeal et Steam (rangées dans le DataStore `secrets`, jamais exportées) et la bibliothèque Steam (relue).
 */
class Backup(
    private val repository: GameRepository,
    private val settings: AppSettings,
    private val clock: () -> Instant = Instant::now,
) {
    suspend fun export(out: OutputStream) = withContext(Dispatchers.IO) {
        val file = BackupFile(
            version = BACKUP_VERSION,
            exportedAt = clock().toString(),
            games = repository.allGamesForBackup().map(GameEntity::toBackup),
            settings = BackupSettings.from(
                settings.prefs.first(), settings.barStores.first(), settings.library.first().profile,
            ),
        )
        out.write(BackupJson.encodeToString(BackupFile.serializer(), file).toByteArray())
    }

    /** Fusionne les jeux (voir [mergeBackup]) et remplace les réglages. */
    suspend fun import(input: InputStream): ImportResult = withContext(Dispatchers.IO) {
        val file = input.readAtMost(MAX_IMPORT_BYTES)?.let(::parseBackup) ?: return@withContext ImportResult.Unreadable
        if (file.version > BACKUP_VERSION) return@withContext ImportResult.TooNew(file.version)
        val games = file.games.map { it.toEntity() }
        val merge = repository.importGames(games.filterNotNull())
        file.settings.let { settings.restore(it.toPrefs(), it.barStores(), it.steamProfile) }
        ImportResult.Done(merge.added, merge.updated, skipped = games.count { it == null })
    }
}

/** Contenu du flux, ou null s'il dépasse [limit] octets (`readNBytes` n'existe qu'à partir d'Android 13). */
private fun InputStream.readAtMost(limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val read = read(buffer)
        if (read < 0) return out.toByteArray()
        out.write(buffer, 0, read)
        if (out.size() > limit) return null
    }
}

/** Fichier lu ; null si ce n'est pas un export FreeDrop (JSON invalide, champ manquant, version absurde). */
internal fun parseBackup(bytes: ByteArray): BackupFile? {
    val file = try {
        BackupJson.decodeFromString(BackupFile.serializer(), bytes.decodeToString())
    } catch (_: SerializationException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    return file.takeIf { it.app == APP_NAME && it.version >= 1 }
}

/** Lignes à écrire après un import, et combien de jeux ajoutés ou dont l'état a avancé. */
data class BackupMerge(val rows: List<GameEntity>, val added: Int, val updated: Int)

/**
 * Fusionne des jeux importés avec la base :
 * - un jeu déjà en base (même id, sinon même offre d'une autre source : [dedupeKey]) garde ses données et prend
 *   l'état le plus avancé : récupéré l'emporte sur ignoré, ignoré sur rien ; « Ce n'est pas le cas » est gardé ;
 * - un jeu absent est ajouté avec son état, mais tenu pour plus proposé et déjà notifié et rappelé : la prochaine
 *   vérification dira s'il est encore en cours (et le rendra visible sans le notifier une seconde fois).
 */
internal fun mergeBackup(existing: List<GameEntity>, imported: List<GameEntity>): BackupMerge {
    val byId = existing.associateBy { it.id }
    val byKey = existing.groupBy { dedupeKey(it.title, it.store) }
    val rows = LinkedHashMap<String, GameEntity>() // une ligne par id, même si deux jeux importés y mènent
    for (game in imported) {
        // Ligne visée : même id, sinon même offre en base ; une fusion déjà faite pour elle repart de son résultat.
        val targetId = game.id.takeIf { it in rows || it in byId }
            ?: byKey[dedupeKey(game.title, game.store)]?.firstOrNull()?.id
        val old = targetId?.let { rows[it] ?: byId[it] }
        if (old == null) {
            rows[game.id] = game.copy(available = false, notified = true, reminded = true)
            continue
        }
        val claimed = old.claimed || game.claimed
        val merged = old.copy(
            claimed = claimed,
            claimedAt = if (old.claimed) old.claimedAt else game.claimedAt.takeIf { claimed },
            dismissed = !claimed && (old.dismissed || game.dismissed),
            ownedRejected = old.ownedRejected || game.ownedRejected,
            owned = old.owned && !game.ownedRejected,
        )
        if (merged != old) rows[old.id] = merged
    }
    val updated = rows.keys.count { it in byId }
    return BackupMerge(rows.values.toList(), added = rows.size - updated, updated = updated)
}

private const val APP_NAME = "FreeDrop"

@Serializable
internal data class BackupFile(
    /** Marque un export FreeDrop (un autre JSON est refusé). */
    val app: String = APP_NAME,
    val version: Int,
    val exportedAt: String,
    val games: List<BackupGame>,
    val settings: BackupSettings,
)

/** Une ligne de la base. Boutique, source et type par leur nom d'enum ; dates en ISO-8601. */
@Serializable
internal data class BackupGame(
    val id: String,
    val source: String,
    val title: String,
    val store: String,
    val url: String,
    val imageUrl: String? = null,
    val startsAt: String? = null,
    val endsAt: String? = null,
    val firstSeenAt: String,
    val lastSeenAt: String,
    val claimed: Boolean = false,
    val claimedAt: String? = null,
    val dismissed: Boolean = false,
    val ownedRejected: Boolean = false,
    val worth: String? = null,
    val worthCents: Long? = null,
    val currency: String? = null,
    val description: String? = null,
    val kind: String = Kind.GAME.name,
    val drmFree: Boolean = false,
    val rating: Int? = null,
    val ratingChecked: Boolean = false,
    val claimUrl: String? = null,
) {
    /** null si la boutique, la source ou le type sont inconnus de cette version, ou une date illisible. */
    fun toEntity(): GameEntity? {
        return GameEntity(
            id = id,
            source = Source.entries.find { it.name == source } ?: return null,
            title = title,
            store = Store.entries.find { it.name == store } ?: return null,
            url = url,
            imageUrl = imageUrl,
            startsAt = startsAt?.let { parseInstant(it) ?: return null },
            endsAt = endsAt?.let { parseInstant(it) ?: return null },
            firstSeenAt = parseInstant(firstSeenAt) ?: return null,
            lastSeenAt = parseInstant(lastSeenAt) ?: return null,
            available = false,
            claimed = claimed,
            claimedAt = claimedAt?.let(::parseInstant).takeIf { claimed },
            dismissed = dismissed,
            ownedRejected = ownedRejected,
            worth = worth,
            worthCents = worthCents,
            currency = currency,
            description = description,
            kind = Kind.entries.find { it.name == kind } ?: return null,
            drmFree = drmFree,
            rating = rating?.takeIf { it in 0..100 },
            ratingChecked = ratingChecked,
            claimUrl = claimUrl,
        )
    }
}

private fun parseInstant(text: String): Instant? = try {
    Instant.parse(text)
} catch (_: DateTimeParseException) {
    null
}

internal fun GameEntity.toBackup() = BackupGame(
    id = id,
    source = source.name,
    title = title,
    store = store.name,
    url = url,
    imageUrl = imageUrl,
    startsAt = startsAt?.toString(),
    endsAt = endsAt?.toString(),
    firstSeenAt = firstSeenAt.toString(),
    lastSeenAt = lastSeenAt.toString(),
    claimed = claimed,
    claimedAt = claimedAt?.toString(),
    dismissed = dismissed,
    ownedRejected = ownedRejected,
    worth = worth,
    worthCents = worthCents,
    currency = currency,
    description = description,
    kind = kind.name,
    drmFree = drmFree,
    rating = rating,
    ratingChecked = ratingChecked,
    claimUrl = claimUrl,
)

/**
 * Réglages exportés : ceux de [UserPrefs], les boutons de la barre et l'identifiant Steam (public). Les valeurs hors
 * des choix proposés sont ramenées aux valeurs par défaut à la lecture des réglages, comme pour un fichier abîmé.
 */
@Serializable
internal data class BackupSettings(
    val hiddenStores: List<String> = emptyList(),
    val shownStores: List<String> = emptyList(),
    val kinds: List<String>? = null,
    val checkIntervalHours: Int? = null,
    val remindersEnabled: Boolean? = null,
    val primeReminder: Boolean? = null,
    val minRating: Int? = null,
    val excludedKeywords: List<String> = emptyList(),
    val reminderHours: Int? = null,
    val quietEnabled: Boolean? = null,
    val quietStart: Int? = null,
    val quietEnd: Int? = null,
    val digestEnabled: Boolean? = null,
    val digestHour: Int? = null,
    val barStores: List<String>? = null,
    val steamProfile: String? = null,
) {
    /** Champ absent du fichier : valeur par défaut. */
    fun toPrefs(): UserPrefs {
        val defaults = UserPrefs()
        return UserPrefs(
            hiddenStores = hiddenStores.mapNotNullTo(HashSet(), ::storeNamed),
            shownStores = shownStores.mapNotNullTo(HashSet(), ::storeNamed),
            kinds = kinds?.mapNotNullTo(HashSet()) { name -> Kind.entries.find { it.name == name } } ?: defaults.kinds,
            checkIntervalHours = checkIntervalHours ?: defaults.checkIntervalHours,
            remindersEnabled = remindersEnabled ?: defaults.remindersEnabled,
            primeReminder = primeReminder ?: defaults.primeReminder,
            minRating = minRating,
            excludedKeywords = excludedKeywords.map(String::trim).filterTo(HashSet(), String::isNotEmpty),
            reminderHours = reminderHours ?: defaults.reminderHours,
            quietEnabled = quietEnabled ?: defaults.quietEnabled,
            quietStart = quietStart ?: defaults.quietStart,
            quietEnd = quietEnd ?: defaults.quietEnd,
            digestEnabled = digestEnabled ?: defaults.digestEnabled,
            digestHour = digestHour ?: defaults.digestHour,
        )
    }

    /** null : champ absent, boutons par défaut. */
    fun barStores(): List<Store>? = barStores?.mapNotNull(::storeNamed)

    companion object {
        fun from(prefs: UserPrefs, barStores: List<Store>, steamProfile: String?) = BackupSettings(
            hiddenStores = prefs.hiddenStores.map { it.name }.sorted(),
            shownStores = prefs.shownStores.map { it.name }.sorted(),
            kinds = prefs.kinds.map { it.name }.sorted(),
            checkIntervalHours = prefs.checkIntervalHours,
            remindersEnabled = prefs.remindersEnabled,
            primeReminder = prefs.primeReminder,
            minRating = prefs.minRating,
            excludedKeywords = prefs.excludedKeywords.sorted(),
            reminderHours = prefs.reminderHours,
            quietEnabled = prefs.quietEnabled,
            quietStart = prefs.quietStart,
            quietEnd = prefs.quietEnd,
            digestEnabled = prefs.digestEnabled,
            digestHour = prefs.digestHour,
            barStores = barStores.map { it.name },
            steamProfile = steamProfile,
        )
    }
}

private fun storeNamed(name: String): Store? = Store.entries.find { it.name == name }
