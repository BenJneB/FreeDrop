package fr.freedrop.app.data.source

import fr.freedrop.app.BuildConfig
import kotlinx.coroutines.CancellationException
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
const val GAMERPOWER_LOOT_URL = "https://www.gamerpower.com/api/giveaways?type=loot&platform=pc"

/** Lecture JSON tolérante : champs inconnus ignorés, `null` sur un champ non nul → valeur par défaut. */
internal val SourceJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

/**
 * Les sources interrogées, **par ordre de priorité** : quand deux sources proposent le même jeu, la première gagne
 * (officielles, puis IsThereAnyDeal, puis GamerPower ; voir [dedupe]). [idPrefix] est le début de l'id des jeux
 * qu'elles renvoient. Le nom de la constante est enregistré en base (colonnes `source`, journal) : ne pas renommer.
 */
enum class Source(val label: String, val idPrefix: String) {
    EPIC("Epic", "epic:"),
    STEAM("Steam", "steam:"),
    /** Interrogée seulement avec une clé d'API (Réglages › Sources ou build local). */
    ITAD("IsThereAnyDeal", "itad:"),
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

/**
 * Résultat d'une vérification : jeux en cours dédoublonnés, jeux Epic à venir, sources interrogées et sources en
 * erreur.
 */
data class FetchResult(
    val games: List<Game>,
    val upcoming: List<Game>,
    /** Erreur de chaque source en panne, ex. EPIC → Http(503). Vide si tout va bien. */
    val errors: Map<Source, SourceError> = emptyMap(),
    /** Sources interrogées : toutes, sauf IsThereAnyDeal sans clé. */
    val queried: Set<Source> = Source.entries.toSet(),
) {
    /**
     * Vrai si [source] a répondu : seule sa liste fait foi pour savoir si un de ses jeux n'est plus proposé.
     * Une source non interrogée (IsThereAnyDeal sans clé) compte comme ayant répondu « rien » : ses jeux sont retirés.
     */
    fun answered(source: Source): Boolean = source !in errors

    /** Aucune source interrogée n'a répondu : la vérification n'a rien appris (ni notée, ni considérée comme réussie). */
    val allFailed: Boolean get() = queried.all { it in errors }
}

/** Un téléchargement : URL et en-têtes en plus de ceux de l'appli → corps de la réponse (appel bloquant). */
typealias HttpGet = (url: String, headers: Map<String, String>) -> String

/**
 * Interroge toutes les sources en parallèle. Une source en panne n'empêche jamais les autres de répondre ; une source
 * faite de plusieurs listes (Steam : jeux et DLC ; GamerPower : jeux et objets) est en panne dès qu'une de ses
 * listes l'est (sinon les jeux de la liste manquante seraient retirés à tort).
 * Toutes les listes sont lues quels que soient les réglages : le filtre (boutiques, types) se fait à l'affichage et
 * aux notifications, comme pour les boutiques ; cocher un type n'annonce donc pas d'un coup ses offres en cours.
 * [get] est remplaçable dans les tests ; [itadKey] : clé IsThereAnyDeal, null = source non interrogée.
 */
class GameSources(private val get: HttpGet, private val itadKey: suspend () -> String? = { null }) {

    suspend fun fetchAll(now: Instant): FetchResult = coroutineScope {
        val key = itadKey()
        val queried = Source.entries.filter { it != Source.ITAD || key != null }.toSet()
        val results = queried.associateWith { source ->
            async(Dispatchers.IO) { attempt(source) { fetch(source, key, now) } }
        }.mapValues { it.value.await() }
        val answers = results.values.mapNotNull { it.getOrNull() }
        FetchResult(
            // Ordre de [Source] : à doublon égal, la source prioritaire est vue en premier.
            games = withoutPaidItch(
                dedupe(Source.entries.flatMap { results[it]?.getOrNull()?.current.orEmpty() }, answers.flatMap { it.complements }),
            ),
            upcoming = answers.flatMap { it.upcoming },
            errors = results.mapNotNull { (source, result) -> result.exceptionOrNull()?.let { source to sourceError(it) } }.toMap(),
            queried = queried,
        )
    }

    /** Pages itch.io lues au plus 4 à la fois (appels bloquants : la limite par hôte d'OkHttp ne s'applique pas). */
    private val itchPages = Dispatchers.IO.limitedParallelism(4)

    /**
     * Écarte les offres itch.io dont la page montre un prix (voir [itchPageIsFree]) : une page par offre itch.io, en
     * parallèle. Page illisible ou injoignable : l'offre est gardée (une panne d'itch.io ne vide pas la liste).
     */
    private suspend fun withoutPaidItch(games: List<Game>): List<Game> = coroutineScope {
        val paid = games.filter { it.store == Store.ITCH }.map { game ->
            async(itchPages) {
                val free = try {
                    // Page HTML : l'en-tête Accept par défaut de l'appli (JSON) ne convient pas.
                    itchPageIsFree(get(game.url, mapOf("Accept" to "text/html")))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.log(Level.INFO, "Page itch.io illisible : ${game.url}", e)
                    null
                }
                game.id.takeIf { free == false }
            }
        }.mapNotNullTo(HashSet()) { it.await() }
        games.filter { it.id !in paid }
    }

    private fun fetch(source: Source, itadKey: String?, now: Instant): SourceGames = when (source) {
        Source.EPIC -> parseEpic(get(EPIC_URL, emptyMap()), now).let { SourceGames(it.current, it.upcoming) }
        Source.STEAM -> SourceGames(
            parseSteam(get(STEAM_GAMES_URL, emptyMap()), Kind.GAME) + parseSteam(get(STEAM_DLC_URL, emptyMap()), Kind.DLC),
        )
        Source.ITAD -> {
            val headers = mapOf(ITAD_KEY_HEADER to requireNotNull(itadKey))
            SourceGames(parseItadGiveaways(get(ITAD_GIVEAWAYS_URL, headers)) + parseItadDeals(get(ITAD_DEALS_URL, headers)))
        }
        Source.GAMERPOWER -> {
            // Offres Epic : déjà couvertes par l'API d'Epic, elles ne font que la compléter (voir [dedupe]).
            val (epic, offers) = (
                parseGamerPower(get(GAMERPOWER_URL, emptyMap()), Kind.GAME) +
                    parseGamerPower(get(GAMERPOWER_LOOT_URL, emptyMap()), Kind.DLC)
                ).partition { it.store == Store.EPIC }
            SourceGames(offers, complements = epic)
        }
    }

    /**
     * Jeux d'une source : en cours, à venir (Epic seulement), et offres qui ne servent qu'à compléter les autres
     * (GamerPower pour Epic, voir [dedupe]).
     */
    private class SourceGames(
        val current: List<Game>,
        val upcoming: List<Game> = emptyList(),
        val complements: List<Game> = emptyList(),
    )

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
class OkHttpGet(private val client: () -> OkHttpClient) : HttpGet {
    override fun invoke(url: String, headers: Map<String, String>): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", APP_USER_AGENT)
            .header("Accept", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        client().newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
            return response.body.string()
        }
    }
}

/** User-Agent de toutes les requêtes de l'appli (sources, GitHub, téléchargement des mises à jour). */
internal val APP_USER_AGENT = userAgent(BuildConfig.VERSION_NAME, BuildConfig.GITHUB_REPOSITORY)
