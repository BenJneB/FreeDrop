package fr.freedrop.app.data.source

import fr.freedrop.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

const val EPIC_URL =
    "https://store-site-backend-static-ipv4.ak.epicgames.com/freeGamesPromotions?locale=fr&country=FR&allowCountries=FR"
const val GAMERPOWER_URL = "https://www.gamerpower.com/api/giveaways?type=game&platform=pc"

/** Lecture JSON tolérante : champs inconnus ignorés, `null` sur un champ non nul → valeur par défaut. */
internal val SourceJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

/**
 * Les sources interrogées. [idPrefix] est le début de l'id des jeux qu'elles renvoient.
 * Le nom de la constante est enregistré en base (colonne `source`) : ne pas renommer.
 */
enum class Source(val label: String, val idPrefix: String) {
    EPIC("Epic", "epic:"),
    GAMERPOWER("GamerPower", "gp:"),
}

/** Pourquoi une source n'a pas répondu ; le texte affiché est choisi par l'interface (strings.xml). */
sealed interface SourceError {
    /** Réponse HTTP hors 2xx. */
    data class Http(val code: Int) : SourceError
    data object NoNetwork : SourceError
    data object Timeout : SourceError
    data object Network : SourceError
    /** JSON inattendu (format changé, page de maintenance…). */
    data object Unreadable : SourceError
    data object Unexpected : SourceError
}

/** Résultat d'une vérification : jeux en cours dédoublonnés, jeux Epic à venir, et sources en erreur. */
data class FetchResult(
    val games: List<Game>,
    val upcoming: List<Game>,
    /** Erreur de chaque source en panne, ex. EPIC → Http(503). Vide si tout va bien. */
    val errors: Map<Source, SourceError> = emptyMap(),
) {
    /** Vrai si [source] a répondu : seule sa liste fait foi pour savoir si un de ses jeux n'est plus proposé. */
    fun answered(source: Source): Boolean = source !in errors
}

/** Vrai si aucune source n'a répondu : la vérification n'a rien appris (ni notée, ni considérée comme réussie). */
fun allSourcesFailed(errors: Map<Source, SourceError>): Boolean = errors.size == Source.entries.size

/**
 * Interroge Epic et GamerPower en parallèle. Une source en panne n'empêche jamais l'autre de répondre.
 * [get] télécharge une URL et renvoie le corps (appel bloquant, remplaçable dans les tests).
 */
class GameSources(private val get: (url: String) -> String) {

    suspend fun fetchAll(now: Instant): FetchResult = coroutineScope {
        val epic = async(Dispatchers.IO) { attempt(Source.EPIC) { parseEpic(get(EPIC_URL), now) } }
        val gamerPower = async(Dispatchers.IO) { attempt(Source.GAMERPOWER) { parseGamerPower(get(GAMERPOWER_URL)) } }
        val epicResult = epic.await()
        val gamerPowerResult = gamerPower.await()
        FetchResult(
            games = dedupeByTitle(epicResult.getOrNull()?.current.orEmpty() + gamerPowerResult.getOrNull().orEmpty()),
            upcoming = epicResult.getOrNull()?.upcoming.orEmpty(),
            errors = buildMap {
                epicResult.exceptionOrNull()?.let { put(Source.EPIC, sourceError(it)) }
                gamerPowerResult.exceptionOrNull()?.let { put(Source.GAMERPOWER, sourceError(it)) }
            },
        )
    }

    private fun <T> attempt(source: Source, block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: Exception) { // réseau, HTTP, JSON inattendu…
        log.log(Level.WARNING, "Source ${source.label} en erreur", e) // détail complet dans logcat
        Result.failure(e)
    }
}

private val log: Logger = Logger.getLogger("FreeDrop.GameSources")

/** Réponse HTTP hors 2xx. */
internal class HttpStatusException(val code: Int) : IOException("HTTP $code")

/** Type d'une erreur de source (le message brut d'une erreur JSON contient un long extrait de la réponse). */
internal fun sourceError(e: Throwable): SourceError = when (e) {
    is HttpStatusException -> SourceError.Http(e.code)
    is UnknownHostException -> SourceError.NoNetwork
    is InterruptedIOException -> SourceError.Timeout // SocketTimeoutException, callTimeout d'OkHttp
    is IOException -> SourceError.Network
    is SerializationException, is IllegalArgumentException -> SourceError.Unreadable
    else -> SourceError.Unexpected
}

/** User-Agent envoyé aux sources : nom, version et page du projet (usage habituel envers les API publiques). */
internal fun userAgent(version: String, repository: String): String =
    "FreeDrop/$version (Android; +https://github.com/$repository)"

/** Le client HTTP de l'appli, partagé par les sources et par Coil (un seul pool de connexions). */
fun newHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .callTimeout(30, TimeUnit.SECONDS)
    .build()

/**
 * Téléchargement HTTP avec un User-Agent explicite. [client] n'est demandé qu'au premier appel,
 * déjà hors du thread principal.
 */
class OkHttpGet(private val client: () -> OkHttpClient) : (String) -> String {
    override fun invoke(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", APP_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        client().newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            return response.body.string()
        }
    }
}

/** User-Agent de toutes les requêtes de l'appli (sources, GitHub, téléchargement des mises à jour). */
internal val APP_USER_AGENT = userAgent(BuildConfig.VERSION_NAME, BuildConfig.GITHUB_REPOSITORY)
