package fr.freedrop.app.data.source

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Recherche officielle de Steam : promotions (`specials=1`) dont le prix final est nul (`maxprice=free`).
 * `category1=998` : jeux ; `category1=21` : DLC. Pas de compte ni de clé ; la réponse est du JSON contenant le HTML
 * de la liste. La recherche ne donne ni date de fin ni description : la date de fin vient de GamerPower quand il
 * propose la même offre (voir [dedupe]).
 */
private const val STEAM_SEARCH =
    "https://store.steampowered.com/search/results/?maxprice=free&specials=1&infinite=1&cc=fr&l=french&count=100"
const val STEAM_GAMES_URL = "$STEAM_SEARCH&category1=998"
const val STEAM_DLC_URL = "$STEAM_SEARCH&category1=21"

/** Une ligne de résultat : de `<a href="…" … class="search_result_row …">` à `</a>`. */
private val ROW = Regex("""<a\s+href="([^"]+)"[^>]*class="[^"]*search_result_row[^"]*"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
private val ITEM_KEY = Regex("""data-ds-itemkey="([^"]+)"""")
private val TITLE = Regex("""<span class="title">(.*?)</span>""", RegexOption.DOT_MATCHES_ALL)
private val IMAGE = Regex("""<div class="search_capsule"><img src="([^"]+)"""")
private val DISCOUNT = Regex("""data-discount="(\d+)"""")
private val ORIGINAL_PRICE = Regex("""discount_original_price">([^<]+)<""")
/** « 2,99€ », « 19,99 € », « 1 234,50€ » (prix français, `cc=fr`). */
private val EUROS = Regex("""^(\d+(?:[\s  ]\d{3})*),(\d{2})\s*€$""")

/** Lit une réponse de la recherche Steam ; [kind] : jeux ou DLC, selon l'URL interrogée. */
internal fun parseSteam(body: String, kind: Kind): List<Game> {
    val html = SourceJson.decodeFromString<SteamSearch>(body).resultsHtml
    return ROW.findAll(html).mapNotNull { row ->
        val (href, inner) = row.destructured
        val tag = row.value.substringBefore('>')
        // App_123, Sub_456 (paquet), Bundle_789 : stable d'une vérification à l'autre.
        val itemKey = ITEM_KEY.find(tag)?.groupValues?.get(1)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        // Promotion à 100 % seulement (un jeu gratuit pour toujours n'est pas « offert »).
        if (DISCOUNT.find(inner)?.groupValues?.get(1) != "100") return@mapNotNull null
        val title = TITLE.find(inner)?.groupValues?.get(1)?.let(::unescapeHtml)?.trim()?.takeIf(String::isNotEmpty)
            ?: return@mapNotNull null
        Game(
            id = "${Source.STEAM.idPrefix}$itemKey",
            source = Source.STEAM,
            title = title,
            store = Store.STEAM,
            url = unescapeHtml(href).substringBefore("?snr="),
            imageUrl = IMAGE.find(inner)?.groupValues?.get(1)?.let(::unescapeHtml),
            startsAt = null,
            endsAt = null,
            worth = ORIGINAL_PRICE.find(inner)?.groupValues?.get(1)?.let(::parseEuros),
            kind = kind,
        )
    }.toList()
}

/** « 2,99€ » → 299 centimes d'euro ; un autre format est affiché tel quel, sans compter dans le total. */
internal fun parseEuros(price: String): Worth? {
    val text = unescapeHtml(price).trim().takeIf(String::isNotEmpty) ?: return null
    val match = EUROS.matchEntire(text) ?: return Worth(text)
    val (units, cents) = match.destructured
    val amount = units.filter(Char::isDigit).toLongOrNull()?.takeIf { it < Long.MAX_VALUE / 100 } ?: return Worth(text)
    return (amount * 100 + cents.toLong()).takeIf { it > 0 }?.let { Worth(text, it, "EUR") }
}

private val ENTITY = Regex("""&(#\d+|#x[0-9a-fA-F]+|amp|lt|gt|quot|apos|nbsp);""")

/** Entités HTML courantes (`&amp;`, `&quot;`, `&#39;`, `&#x2013;`…) ; une entité inconnue reste telle quelle. */
internal fun unescapeHtml(text: String): String = ENTITY.replace(text) { match ->
    when (val name = match.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> "\u00A0"
        else -> {
            val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            code?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: match.value
        }
    }
}

@Serializable
private class SteamSearch(@SerialName("results_html") val resultsHtml: String = "")
