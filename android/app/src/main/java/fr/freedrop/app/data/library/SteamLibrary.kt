package fr.freedrop.app.data.library

import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.Secrets
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.LibraryDao
import fr.freedrop.app.data.db.LibraryGame
import fr.freedrop.app.data.source.HttpGet
import fr.freedrop.app.data.source.HttpStatusException
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceJson
import fr.freedrop.app.data.source.titleKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.util.logging.Level
import java.util.logging.Logger

/** Pourquoi la bibliothèque Steam n'a pas pu être lue ; le texte affiché est choisi par l'interface. */
enum class LibraryError {
    /** Identifiant ou clé manquant. */
    NOT_SET,
    /** Identifiant illisible, ou profil inconnu de Steam. */
    PROFILE_NOT_FOUND,
    /** Steam ne renvoie pas la liste : profil ou « Détails des jeux » non publics. */
    PRIVATE,
    /** Clé Web API refusée (401 / 403). */
    KEY_REJECTED,
    NETWORK,
    /** Réponse inattendue (format changé, page de maintenance…). */
    UNREADABLE,
}

/** État de la bibliothèque pour Réglages › Ma bibliothèque. */
data class LibraryStatus(
    /** Identifiant Steam saisi (nom personnalisé, SteamID64 ou lien du profil), null si aucun. */
    val profile: String? = null,
    /** Clé saisie dans l'appli (jamais réaffichée). */
    val keyInSettings: Boolean = false,
    /** Le build local contient une clé (jamais les APK de la CI). */
    val keyInBuild: Boolean = false,
    /** Dernière lecture réussie et nombre de jeux trouvés. */
    val readAt: Instant? = null,
    val count: Int? = null,
    /** Erreur de la dernière tentative, null si elle a réussi. */
    val error: LibraryError? = null,
) {
    val configured: Boolean get() = profile != null && (keyInSettings || keyInBuild)
}

/**
 * Jeux possédés, pour la comparaison avec les offres : par appid quand l'offre en a un (offre Steam), sinon par titre
 * normalisé ([titleKey]), quelle que soit la boutique (un jeu possédé sur Steam n'est pas utile sur Epic).
 */
class OwnedGames(games: List<LibraryGame>) {
    private val appIds = games.mapTo(HashSet()) { it.appId }
    private val titles = games.mapTo(HashSet()) { titleKey(it.title) }

    fun owns(game: GameEntity): Boolean {
        val appId = steamAppId(game.id, game.url)
        return if (appId != null) appId in appIds else titleKey(game.title) in titles
    }

    /** [game] avec sa colonne `owned` recalculée ; une correction de l'utilisateur l'emporte toujours. */
    fun mark(game: GameEntity): GameEntity = game.copy(owned = !game.ownedRejected && owns(game))
}

private val STEAM_ID_APP = Regex("""^${Source.STEAM.idPrefix}App_(\d+)$""")
private val STEAM_URL_APP = Regex("""store\.steampowered\.com/app/(\d+)""")

/** Appid Steam d'une offre : id de la source Steam (`steam:App_N`), sinon lien vers la page Steam du jeu. */
internal fun steamAppId(id: String, url: String): Int? =
    (STEAM_ID_APP.find(id) ?: STEAM_URL_APP.find(url))?.groupValues?.get(1)?.toIntOrNull()

private val PROFILE_URL = Regex("""(?:https?://)?(?:www\.)?steamcommunity\.com/(id|profiles)/([^/?#]+).*""")
private val STEAM_ID64 = Regex("""7656\d{13}""")
private val VANITY = Regex("""[A-Za-z0-9_.-]{2,32}""")

/**
 * Page XML du profil (répond sans clé) d'après ce que l'utilisateur a saisi : lien du profil, SteamID64 ou nom
 * personnalisé. Null si la saisie ne ressemble à rien de tout ça.
 */
internal fun profileXmlUrl(input: String): String? {
    val text = input.filterNot(Char::isWhitespace)
    val url = PROFILE_URL.matchEntire(text)
    val (path, value) = when {
        url != null -> url.groupValues[1] to url.groupValues[2]
        STEAM_ID64.matches(text) -> "profiles" to text
        VANITY.matches(text) -> "id" to text
        else -> return null
    }
    return "https://steamcommunity.com/$path/${URLEncoder.encode(value, "UTF-8")}/?xml=1"
}

private val XML_STEAM_ID = Regex("""<steamID64>(\d{17})</steamID64>""")
private val XML_ERROR = Regex("""<response>\s*<error>""")

/** SteamID64 lu dans la page XML du profil ; null si Steam répond que le profil n'existe pas. */
internal fun parseProfileXml(body: String): String? {
    XML_STEAM_ID.find(body)?.let { return it.groupValues[1] }
    if (XML_ERROR.containsMatchIn(body)) return null
    throw IllegalArgumentException("Page de profil Steam inattendue")
}

internal fun ownedGamesUrl(key: String, steamId: String): String =
    "https://api.steampowered.com/IPlayerService/GetOwnedGames/v1/?key=${URLEncoder.encode(key, "UTF-8")}" +
        "&steamid=$steamId&include_appinfo=1&include_played_free_games=1"

/** Jeux de `GetOwnedGames` ; null si Steam ne donne pas la liste (réponse vide : profil ou détails privés). */
internal fun parseOwnedGames(body: String): List<LibraryGame>? {
    val response = SourceJson.decodeFromString<OwnedGamesResponse>(body).response
    if (response.gameCount == null) return null
    return response.games.map { LibraryGame(it.appid, it.name) }
}

@Serializable
private class OwnedGamesResponse(val response: OwnedGamesList = OwnedGamesList())

@Serializable
private class OwnedGamesList(@SerialName("game_count") val gameCount: Int? = null, val games: List<OwnedGame> = emptyList())

@Serializable
private class OwnedGame(val appid: Int, val name: String = "")

/** Délai minimal entre deux lectures automatiques (« une fois par jour », avec une marge pour le Worker). */
private val READ_EVERY: Duration = Duration.ofHours(23)

/**
 * Bibliothèque Steam de l'utilisateur (W1) : lue avec sa clé Web API, gardée en base, puis comparée aux offres
 * (colonne `owned` des jeux). Une lecture qui échoue garde la bibliothèque précédente : une panne ne fait pas
 * réapparaître les jeux possédés.
 */
class SteamLibrary(
    private val get: HttpGet,
    private val dao: LibraryDao,
    private val repository: GameRepository,
    private val settings: AppSettings,
    private val secrets: Secrets,
    private val buildKey: String,
    private val clock: () -> Instant = Instant::now,
) {
    private val mutex = Mutex()

    val status: Flow<LibraryStatus> = combine(settings.library, secrets.steamKey) { state, key ->
        state.copy(keyInSettings = key != null, keyInBuild = buildKey.isNotBlank())
    }

    /** Clé saisie dans les Réglages, sinon celle du build local. */
    private suspend fun key(): String? = secrets.steamKey.first() ?: buildKey.takeIf(String::isNotBlank)

    /** Lit la bibliothèque maintenant ; renvoie l'erreur, null si la lecture a réussi. */
    suspend fun read(): LibraryError? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val profile = settings.library.first().profile
            val key = key()
            val error = if (profile == null || key == null) LibraryError.NOT_SET else fetchAndStore(profile, key)
            if (error == null) repository.applyLibrary()
            settings.recordLibraryRead(clock(), dao.getAll().size.takeIf { error == null }, error)
            error
        }
    }

    /** Enregistre l'identifiant saisi, et la clé si elle a été saisie (vide : la clé enregistrée est gardée). */
    suspend fun setCredentials(profile: String, key: String) {
        settings.setSteamProfile(profile)
        if (key.isNotBlank()) secrets.setSteamKey(key)
    }

    /** Lecture automatique (Worker) : au plus une fois par jour, et seulement si l'identifiant et la clé sont là. */
    suspend fun readIfDue() {
        val status = status.first()
        val last = status.readAt
        if (status.configured && (last == null || Duration.between(last, clock()) >= READ_EVERY)) read()
    }

    /** « Oublier » : identifiant, clé et bibliothèque effacés, plus aucun jeu tenu pour possédé. */
    suspend fun forget() = mutex.withLock {
        withContext(Dispatchers.IO) {
            settings.clearLibrary()
            secrets.setSteamKey("")
            dao.clear()
            repository.applyLibrary()
        }
    }

    private suspend fun fetchAndStore(profile: String, key: String): LibraryError? {
        val profileUrl = profileXmlUrl(profile) ?: return LibraryError.PROFILE_NOT_FOUND
        return try {
            val steamId = parseProfileXml(get(profileUrl, mapOf("Accept" to "text/xml")))
                ?: return LibraryError.PROFILE_NOT_FOUND
            val games = parseOwnedGames(get(ownedGamesUrl(key, steamId), emptyMap())) ?: return LibraryError.PRIVATE
            dao.replaceAll(games)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.log(Level.WARNING, "Bibliothèque Steam illisible", e) // l'URL de la clé n'est jamais dans le message
            libraryError(e)
        }
    }
}

private val log: Logger = Logger.getLogger("FreeDrop.SteamLibrary")

internal fun libraryError(e: Exception): LibraryError = when (e) {
    is HttpStatusException -> if (e.code == 401 || e.code == 403) LibraryError.KEY_REJECTED else LibraryError.NETWORK
    is IOException -> LibraryError.NETWORK
    is SerializationException, is IllegalArgumentException -> LibraryError.UNREADABLE
    else -> LibraryError.UNREADABLE
}
