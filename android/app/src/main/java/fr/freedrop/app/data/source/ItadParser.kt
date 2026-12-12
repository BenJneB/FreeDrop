package fr.freedrop.app.data.source

import kotlinx.serialization.Serializable
import java.net.URI
import java.net.URLEncoder

/*
 * API officielle d'IsThereAnyDeal (https://docs.isthereanydeal.com), clé obligatoire (en-tête `ITAD-API-Key`).
 * Conditions : citer IsThereAnyDeal (Réglages › Sources) et ne pas modifier les URL (liens affiliés) : elles sont
 * gardées telles quelles.
 */
private const val ITAD_API = "https://api.isthereanydeal.com"

/** Offres gratuites en cours, toutes boutiques (50 = maximum par page, bien au-delà du nombre habituel). */
const val ITAD_GIVEAWAYS_URL = "$ITAD_API/giveaways/v1?limit=50"

/** Promotions dont le prix est nul (prix en euros pour la France). */
val ITAD_DEALS_URL = "$ITAD_API/deals/v2?country=FR&limit=200&filter=" +
    URLEncoder.encode("""{"price":{"max":0}}""", "UTF-8")

const val ITAD_KEY_HEADER = "ITAD-API-Key"

/**
 * Boutique d'après le nom donné par IsThereAnyDeal (« Steam », « GOG », « Epic Game Store », « itch.io »…), ou, si
 * l'offre n'en a pas (constaté : « Die Young: Prologue », lien freebies.indiegala.com), d'après l'adresse du lien.
 */
internal fun itadStore(name: String?, url: String? = null): Store =
    if (name.isNullOrBlank()) url?.let(::storeOfUrl) ?: Store.OTHER else storeOfName(name)

private fun storeOfName(name: String): Store {
    val shop = name.lowercase()
    return when {
        "epic" in shop -> Store.EPIC
        "steam" in shop -> Store.STEAM
        "gog" in shop -> Store.GOG
        "amazon" in shop || "prime gaming" in shop -> Store.AMAZON
        "ubisoft" in shop -> Store.UBISOFT
        "itch" in shop -> Store.ITCH
        "indiegala" in shop -> Store.INDIEGALA
        else -> Store.OTHER
    }
}

/** Boutique d'après l'hôte du lien (sous-domaines compris : freebies.indiegala.com, auteur.itch.io), sinon null. */
private fun storeOfUrl(url: String): Store? {
    val host = runCatching { URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
    fun on(domain: String) = host == domain || host.endsWith(".$domain")
    return when {
        on("epicgames.com") -> Store.EPIC
        on("steampowered.com") -> Store.STEAM
        on("gog.com") -> Store.GOG
        on("gaming.amazon.com") || on("luna.amazon.com") -> Store.AMAZON
        on("ubisoft.com") || on("ubi.com") -> Store.UBISOFT
        on("itch.io") -> Store.ITCH
        on("indiegala.com") -> Store.INDIEGALA
        else -> null
    }
}

/** Type d'après les jeux de l'offre : DLC seulement si tous en sont (un pack de jeux reste un jeu). */
private fun kindOf(types: List<String?>): Kind =
    if (types.isNotEmpty() && types.all { it == "dlc" }) Kind.DLC else Kind.GAME

private fun ItadAssets?.image(): String? =
    this?.run { listOf(banner600, banner400, banner300, boxart).firstOrNull { !it.isNullOrBlank() } }

/**
 * `/giveaways/v1` : une offre par giveaway. Avec un seul jeu, son titre (« State of Mind ») ; sinon le titre de
 * l'offre (« Pack X - Free on GOG »).
 */
internal fun parseItadGiveaways(body: String): List<Game> =
    SourceJson.decodeFromString<List<ItadGiveaway>>(body).mapNotNull { g ->
        val id = g.id ?: return@mapNotNull null
        val url = g.url?.takeIf(String::isNotBlank) ?: g.details?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        val single = g.games.singleOrNull()
        val title = single?.title?.takeIf(String::isNotBlank) ?: g.title?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        Game(
            id = "${Source.ITAD.idPrefix}g$id",
            source = Source.ITAD,
            title = title.trim(),
            store = itadStore(g.shop?.name, url),
            url = url,
            imageUrl = g.games.firstNotNullOfOrNull { it.assets.image() },
            startsAt = null,
            endsAt = parseDate(g.expiry),
            description = g.note?.let { cleanDescription(it, title) },
            kind = kindOf(g.games.map { it.type }),
            drmFree = g.games.isNotEmpty() && g.games.all { it.drmFree == true },
        )
    }

/** `/deals/v2` filtré sur prix nul : promotions à 100 % (prix habituel connu). */
internal fun parseItadDeals(body: String): List<Game> =
    SourceJson.decodeFromString<ItadDeals>(body).list.mapNotNull { item ->
        val deal = item.deal ?: return@mapNotNull null
        if ((deal.price?.amountInt ?: return@mapNotNull null) != 0L) return@mapNotNull null
        val id = item.id ?: return@mapNotNull null
        val title = item.title?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        val url = deal.url?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        Game(
            // Un jeu peut être offert sur une boutique puis une autre : l'id compte la boutique.
            id = "${Source.ITAD.idPrefix}d$id:${deal.shop?.id ?: 0}",
            source = Source.ITAD,
            title = title.trim(),
            store = itadStore(deal.shop?.name, url),
            url = url,
            imageUrl = item.assets.image(),
            startsAt = null,
            endsAt = parseDate(deal.expiry),
            worth = deal.regular?.toWorth(),
            kind = kindOf(listOf(item.type)),
            drmFree = deal.drm.any { "drm free" in it.name.orEmpty().lowercase() },
        )
    }

/** Prix habituel (« 19,99 € » pour l'euro) ; centimes comptés seulement pour une devise à 2 décimales connue. */
private fun ItadPrice.toWorth(): Worth? {
    val cents = amountInt?.takeIf { it > 0 } ?: return null
    val code = currency?.takeIf { it.length == 3 } ?: return null
    return Worth(formatPrice(cents, code), cents, code)
}

/** « 19,99 € », « $19.99 », ou « 19.99 GBP » pour une autre devise. */
internal fun formatPrice(cents: Long, currency: String): String {
    val units = cents / 100
    val rest = (cents % 100).toString().padStart(2, '0')
    return when (currency) {
        "EUR" -> "$units,$rest €"
        "USD" -> "$$units.$rest"
        else -> "$units.$rest $currency"
    }
}

// --- Format JSON d'IsThereAnyDeal (seuls les champs utiles, tous facultatifs) ---

@Serializable
private class ItadShop(val id: Long? = null, val name: String? = null)

@Serializable
private class ItadAssets(
    val banner300: String? = null,
    val banner400: String? = null,
    val banner600: String? = null,
    val boxart: String? = null,
)

@Serializable
private class ItadGiveawayGame(
    val title: String? = null,
    val type: String? = null,
    val assets: ItadAssets? = null,
    val drmFree: Boolean? = null,
)

@Serializable
private class ItadGiveaway(
    val id: Long? = null,
    val title: String? = null,
    val shop: ItadShop? = null,
    val url: String? = null,
    val details: String? = null,
    val expiry: String? = null,
    val note: String? = null,
    val games: List<ItadGiveawayGame> = emptyList(),
)

@Serializable
private class ItadPrice(val amountInt: Long? = null, val currency: String? = null)

@Serializable
private class ItadDrm(val name: String? = null)

@Serializable
private class ItadDeal(
    val shop: ItadShop? = null,
    val price: ItadPrice? = null,
    val regular: ItadPrice? = null,
    val expiry: String? = null,
    val url: String? = null,
    val drm: List<ItadDrm> = emptyList(),
)

@Serializable
private class ItadDealItem(
    val id: String? = null,
    val title: String? = null,
    val type: String? = null,
    val assets: ItadAssets? = null,
    val deal: ItadDeal? = null,
)

@Serializable
private class ItadDeals(val list: List<ItadDealItem> = emptyList())
