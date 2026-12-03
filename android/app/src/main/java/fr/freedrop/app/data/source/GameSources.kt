package fr.freedrop.app.data.source

import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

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
            errors += "${source.label} : ${e.message ?: e::class.simpleName}"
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
