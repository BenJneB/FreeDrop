package fr.freedrop.app.data.source

import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.library.steamAppId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.util.logging.Level
import java.util.logging.Logger

/** Recherche par titre de la boutique Steam (sans clé) : sert à trouver l'appid d'une offre d'une autre boutique. */
internal fun steamSearchUrl(title: String): String =
    "https://store.steampowered.com/api/storesearch/?cc=fr&l=french&term=${URLEncoder.encode(title, "UTF-8")}"

/** Avis des joueurs de plusieurs jeux en une requête (`IStoreBrowseService/GetItems`, sans clé). */
internal fun steamReviewsUrl(appIds: List<Int>): String {
    val ids = appIds.joinToString(",") { """{"appid":$it}""" }
    val input = """{"ids":[$ids],"context":{"language":"french","country_code":"FR"},"data_request":{"include_reviews":true}}"""
    return "https://api.steampowered.com/IStoreBrowseService/GetItems/v1/?input_json=${URLEncoder.encode(input, "UTF-8")}"
}

/** En dessous, Steam lui-même n'affiche pas de note : trop peu d'avis pour qu'elle veuille dire quelque chose. */
private const val MIN_REVIEWS = 10

/** Appid du jeu de la recherche dont le titre normalisé est exactement [title] (« Démo », « Soundtrack » écartés). */
internal fun parseSteamSearch(body: String, title: String): Int? {
    val key = titleKey(title)
    return SourceJson.decodeFromString<StoreSearch>(body).items
        .firstOrNull { it.type == "app" && titleKey(it.name) == key }?.id
}

/** % d'avis positifs par appid ; un jeu inconnu ou avec trop peu d'avis est absent. */
internal fun parseSteamReviews(body: String): Map<Int, Int> =
    SourceJson.decodeFromString<GetItemsResponse>(body).response.storeItems.mapNotNull { item ->
        val summary = item.reviews?.summaryFiltered ?: return@mapNotNull null
        val percent = summary.percentPositive ?: return@mapNotNull null
        if (summary.reviewCount < MIN_REVIEWS) null else item.id to percent
    }.toMap()

/**
 * Note des joueurs Steam des offres (W2) : appid de l'offre (offre Steam, lien vers Steam), sinon trouvé par la
 * recherche Steam sur le titre exact, puis avis de tous les jeux en une requête. Ne lit jamais IsThereAnyDeal (W0).
 */
class SteamRatings(private val get: HttpGet) {

    /** Recherches lues au plus 4 à la fois (appels bloquants). */
    private val searches = Dispatchers.IO.limitedParallelism(4)

    /**
     * Note de chaque jeu (null : inconnue, à ne plus chercher). Un jeu absent de la réponse n'a pas pu être cherché
     * (réseau) : il le sera à la vérification suivante. Ne lève pas d'exception réseau.
     */
    suspend fun ratings(games: List<GameEntity>): Map<String, Int?> = coroutineScope {
        // id → appid (null : aucun jeu Steam de ce titre) ; un jeu dont la recherche a échoué est absent.
        val appIds = HashMap<String, Int?>()
        games.map { game -> async(searches) { game.id to findAppId(game) } }.awaitAll()
            .forEach { (id, result) -> result.onSuccess { appIds[id] = it } }
        val reviews = HashMap<Int, Int>()
        for (chunk in appIds.values.filterNotNull().distinct().chunked(REVIEWS_PER_REQUEST)) {
            // Avis illisibles : seuls les jeux sans appid sont notés (note inconnue), les autres seront recherchés.
            reviews += attempt { parseSteamReviews(get(steamReviewsUrl(chunk), emptyMap())) }.getOrNull()
                ?: return@coroutineScope appIds.filterValues { it == null }
        }
        appIds.mapValues { (_, appId) -> appId?.let(reviews::get) }
    }

    private fun findAppId(game: GameEntity): Result<Int?> =
        steamAppId(game.id, game.url)?.let { Result.success(it) }
            ?: attempt { parseSteamSearch(get(steamSearchUrl(game.title), emptyMap()), game.title) }

    private fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.log(Level.INFO, "Note Steam illisible", e)
        Result.failure(e)
    }

    private companion object {
        const val REVIEWS_PER_REQUEST = 50
    }
}

private val log: Logger = Logger.getLogger("FreeDrop.SteamRatings")

@Serializable
private class StoreSearch(val items: List<StoreSearchItem> = emptyList())

@Serializable
private class StoreSearchItem(val type: String = "", val name: String = "", val id: Int = 0)

@Serializable
private class GetItemsResponse(val response: StoreItems = StoreItems())

@Serializable
private class StoreItems(@SerialName("store_items") val storeItems: List<StoreItem> = emptyList())

@Serializable
private class StoreItem(val id: Int = 0, val reviews: Reviews? = null)

@Serializable
private class Reviews(@SerialName("summary_filtered") val summaryFiltered: ReviewSummary? = null)

@Serializable
private class ReviewSummary(
    @SerialName("review_count") val reviewCount: Int = 0,
    @SerialName("percent_positive") val percentPositive: Int? = null,
)
