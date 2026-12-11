package fr.freedrop.app.data.source

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

/** Jeux Epic gratuits : en cours (à notifier) et à venir (affichés à part, sans notification). */
data class EpicGames(val current: List<Game>, val upcoming: List<Game>)

/**
 * Lit la réponse de l'API officielle d'Epic (`freeGamesPromotions`), même logique que `epic_games()` de free_games.py.
 * Seules les promotions à 100 % (`discountPercentage == 0`) sont gardées.
 */
internal fun parseEpic(body: String, now: Instant): EpicGames {
    val elements = SourceJson.decodeFromString<EpicResponse>(body).data?.catalog?.searchStore?.elements.orEmpty()
    val current = mutableListOf<Game>()
    val upcoming = mutableListOf<Game>()
    for (element in elements) {
        val promotions = element.promotions ?: continue
        for (offer in promotions.promotionalOffers.freeOffers()) {
            val start = parseDate(offer.startDate)
            val end = parseDate(offer.endDate)
            if (!isUpcoming(start, now) && !isExpired(end, now)) {
                element.toGame(offer, start, end)?.let { current += it }
            }
        }
        for (offer in promotions.upcomingPromotionalOffers.freeOffers()) {
            val start = parseDate(offer.startDate)
            if (isUpcoming(start, now)) {
                element.toGame(offer, start, parseDate(offer.endDate))?.let { upcoming += it }
            }
        }
    }
    return EpicGames(current, upcoming)
}

private fun List<EpicOfferBlock>.freeOffers() =
    flatMap { it.promotionalOffers }.filter { it.discountSetting?.discountPercentage == 0 }

/**
 * Sans `id` Epic, le jeu est ignoré : deux jeux recevraient le même id (`epic:null:…`) et s'écraseraient en base,
 * état « récupéré » / « ignoré » compris.
 */
private fun EpicElement.toGame(offer: EpicOffer, start: Instant?, end: Instant?): Game? {
    val epicId = id?.takeIf(String::isNotBlank) ?: return null
    val slug = (catalogNs?.mappings.orEmpty() + offerMappings.orEmpty())
        .firstNotNullOfOrNull { it.pageSlug?.takeIf(String::isNotBlank) }
        ?: productSlug?.substringBefore('/')?.takeIf(String::isNotBlank)
    val image = listOf("OfferImageWide", "DieselStoreFrontWide", "Thumbnail")
        .firstNotNullOfOrNull { type -> keyImages.firstOrNull { it.type == type && !it.url.isNullOrBlank() }?.url }
        ?: keyImages.firstOrNull { !it.url.isNullOrBlank() }?.url
    val gameTitle = title?.takeIf(String::isNotBlank) ?: "Jeu Epic"
    return Game(
        id = "${Source.EPIC.idPrefix}$epicId:${offer.startDate ?: offer.endDate ?: "sans-date"}",
        source = Source.EPIC,
        title = gameTitle,
        store = Store.EPIC,
        url = if (slug != null) "https://store.epicgames.com/fr/p/$slug" else "https://store.epicgames.com/fr/free-games",
        imageUrl = image,
        startsAt = start,
        endsAt = end,
        worth = price?.totalPrice?.toWorth(),
        description = cleanDescription(description, gameTitle),
        claimUrl = namespace?.takeIf(String::isNotBlank)?.let { epicPurchaseUrl(it, epicId) },
    )
}

/**
 * Page de commande d'Epic pour l'offre (espace de noms, id) : un toucher sur « Passer la commande » ajoute le jeu.
 * Demande d'être connecté à Epic dans le navigateur (sinon erreur 400 « Account id is missing »), vérifié en W0.
 */
internal fun epicPurchaseUrl(namespace: String, offerId: String) =
    "https://store.epicgames.com/purchase?offers=1-$namespace-$offerId"

/**
 * Prix habituel (`originalPrice`, avant la promotion) : texte d'Epic (« 19,99 € ») et montant en centimes.
 * Rien si le prix est nul ou absent (offres « mystère », jeux gratuits pour toujours).
 */
private fun EpicTotalPrice.toWorth(): Worth? {
    val amount = originalPrice?.takeIf { it > 0 } ?: return null
    val text = fmtPrice?.originalPrice?.trim()?.takeIf { it.isNotEmpty() && it != "0" } ?: return null
    // Montant en unités de la plus petite division de la devise ; seuls les centimes (2 décimales) sont additionnés.
    val cents = amount.takeIf { (currencyInfo?.decimals ?: 2) == 2 }
    return Worth(text, cents, currencyCode?.takeIf { cents != null && it.isNotBlank() })
}

// --- Format JSON d'Epic (seuls les champs utiles ; tout est facultatif pour résister aux changements) ---

@Serializable
private class EpicResponse(val data: EpicData? = null)

@Serializable
private class EpicData(@SerialName("Catalog") val catalog: EpicCatalog? = null)

@Serializable
private class EpicCatalog(val searchStore: EpicSearchStore? = null)

@Serializable
private class EpicSearchStore(val elements: List<EpicElement> = emptyList())

@Serializable
private class EpicElement(
    val id: String? = null,
    val namespace: String? = null,
    val title: String? = null,
    val description: String? = null,
    val productSlug: String? = null,
    val catalogNs: EpicCatalogNs? = null,
    val offerMappings: List<EpicMapping>? = null,
    val keyImages: List<EpicImage> = emptyList(),
    val promotions: EpicPromotions? = null,
    val price: EpicPrice? = null,
)

@Serializable
private class EpicPrice(val totalPrice: EpicTotalPrice? = null)

@Serializable
private class EpicTotalPrice(
    val originalPrice: Long? = null,
    val currencyCode: String? = null,
    val currencyInfo: EpicCurrencyInfo? = null,
    val fmtPrice: EpicFmtPrice? = null,
)

@Serializable
private class EpicCurrencyInfo(val decimals: Int? = null)

@Serializable
private class EpicFmtPrice(val originalPrice: String? = null)

@Serializable
private class EpicCatalogNs(val mappings: List<EpicMapping>? = null)

@Serializable
private class EpicMapping(val pageSlug: String? = null)

@Serializable
private class EpicImage(val type: String? = null, val url: String? = null)

@Serializable
private class EpicPromotions(
    val promotionalOffers: List<EpicOfferBlock> = emptyList(),
    val upcomingPromotionalOffers: List<EpicOfferBlock> = emptyList(),
)

@Serializable
private class EpicOfferBlock(val promotionalOffers: List<EpicOffer> = emptyList())

@Serializable
private class EpicOffer(
    val startDate: String? = null,
    val endDate: String? = null,
    val discountSetting: EpicDiscount? = null,
)

@Serializable
private class EpicDiscount(val discountPercentage: Int? = null)
