package fr.freedrop.app.data.source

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

/** Les sources interrogées. [idPrefix] est le début de l'id des jeux qu'elles renvoient. */
enum class Source(val label: String, val idPrefix: String) {
    EPIC("Epic", "epic:"),
    GAMERPOWER("GamerPower", "gp:"),
    ;

    companion object {
        fun ofGameId(id: String): Source? = entries.firstOrNull { id.startsWith(it.idPrefix) }
    }
}

/** Résultat d'une vérification : jeux en cours dédoublonnés, jeux Epic à venir, et sources en erreur. */
data class FetchResult(
    val games: List<Game>,
    val upcoming: List<Game>,
    /** Une ligne par source en panne, ex. "Epic : HTTP 503". Vide si tout va bien. */
    val errors: List<String>,
    /** Sources qui ont répondu : seules leurs listes font foi pour savoir si un jeu n'est plus proposé. */
    val succeeded: Set<Source> = Source.entries.toSet(),
)

/**
 * Interroge Epic puis GamerPower. Une source en panne n'empêche jamais l'autre de répondre.
 * [get] télécharge une URL et renvoie le corps (remplaçable dans les tests).
 * Appels bloquants : à lancer hors du thread principal.
 */
class GameSources(private val get: (url: String) -> String = OkHttpGet()) {

    fun fetchAll(now: Instant = Instant.now()): FetchResult {
        val errors = mutableListOf<String>()
        val succeeded = mutableSetOf<Source>()
        fun <T> attempt(source: Source, block: () -> T): T? = try {
            block().also { succeeded += source }
        } catch (e: Exception) { // réseau, HTTP, JSON inattendu…
            log.log(Level.WARNING, "Source ${source.label} en erreur", e) // détail complet dans logcat
            errors += "${source.label} : ${shortError(e)}"
            null
        }

        val epic = attempt(Source.EPIC) { parseEpic(get(EPIC_URL), now) }
        val gamerPower = attempt(Source.GAMERPOWER) { parseGamerPower(get(GAMERPOWER_URL)) }
        return FetchResult(
            games = dedupeByTitle(epic?.current.orEmpty() + gamerPower.orEmpty()),
            upcoming = epic?.upcoming.orEmpty(),
            errors = errors,
            succeeded = succeeded,
        )
    }
}

private val log: Logger = Logger.getLogger("FreeDrop.GameSources")

/**
 * Libellé court d'une erreur de source, pour l'utilisateur. Le message brut d'une erreur JSON contient un extrait
 * de la réponse et ferait des centaines de caractères.
 */
internal fun shortError(e: Exception): String = when {
    e is IOException && e.message?.startsWith("HTTP ") == true -> e.message!!
    e is UnknownHostException -> "pas de réseau"
    e is InterruptedIOException -> "délai dépassé" // SocketTimeoutException, callTimeout d'OkHttp
    e is IOException -> "erreur réseau"
    e is SerializationException || e is IllegalArgumentException -> "réponse illisible"
    else -> "erreur inattendue"
}

/** Téléchargement HTTP avec OkHttp et un User-Agent explicite. */
private class OkHttpGet : (String) -> String {
    private val client = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun invoke(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return response.body.string()
        }
    }

    companion object {
        const val USER_AGENT = "FreeDrop/1.0 (Android)"
    }
}
