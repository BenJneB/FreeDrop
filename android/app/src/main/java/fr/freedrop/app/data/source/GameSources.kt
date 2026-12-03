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

/** Résultat d'une vérification : jeux en cours dédoublonnés, jeux Epic à venir, et sources en erreur. */
data class FetchResult(
    val games: List<Game>,
    val upcoming: List<Game>,
    /** Une ligne par source en panne, ex. "Epic : HTTP 503". Vide si tout va bien. */
    val errors: List<String>,
)

/**
 * Interroge Epic puis GamerPower. Une source en panne n'empêche jamais l'autre de répondre.
 * [get] télécharge une URL et renvoie le corps (remplaçable dans les tests).
 * Appels bloquants : à lancer hors du thread principal.
 */
class GameSources(private val get: (url: String) -> String = OkHttpGet()) {

    fun fetchAll(now: Instant = Instant.now()): FetchResult {
        val errors = mutableListOf<String>()
        fun <T> attempt(name: String, block: () -> T): T? = try {
            block()
        } catch (e: Exception) { // réseau, HTTP, JSON inattendu…
            errors += "$name : ${e.message ?: e::class.simpleName}"
            null
        }

        val epic = attempt("Epic") { parseEpic(get(EPIC_URL), now) }
        val gamerPower = attempt("GamerPower") { parseGamerPower(get(GAMERPOWER_URL)) }
        return FetchResult(
            games = dedupeByTitle(epic?.current.orEmpty() + gamerPower.orEmpty()),
            upcoming = epic?.upcoming.orEmpty(),
            errors = errors,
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
