package fr.freedrop.app.data.source

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Boutiques reconnues, en mots entiers : une simple sous-chaîne prenait « primeval », « lunar » ou « steampunk »
 * pour Amazon ou Steam. Ces mots sont cherchés dans les plateformes, le titre et la description.
 * « prime » seul est trop courant (« Prime Video », « prime time ») : il ne compte que dans les plateformes ou le titre,
 * ailleurs il faut « Prime Gaming ».
 */
private val AMAZON = Regex("""\b(amazon|luna|prime gaming)\b""")
private val PRIME = Regex("""\bprime\b""")
private val OTHER_STORES = listOf(
    "gog" to Store.GOG, "steam" to Store.STEAM, "ubisoft" to Store.UBISOFT, "epic" to Store.EPIC,
    "itch\\.io" to Store.ITCH, "indiegala" to Store.INDIEGALA,
).map { (key, store) -> Regex("""\b$key\b""") to store }

/** Titre GamerPower sans la mention finale « Giveaway » / « Key Giveaway » ni la boutique entre parenthèses. */
private val TITLE_SUFFIX = Regex("""(?:^|\s+)(?:keys?\s+)?giveaway$""", RegexOption.IGNORE_CASE)
private val STORE_IN_TITLE = Regex(
    """\s*\((steam|gog|epic games|epic games store|itch\.io|indiegala|mobile|ubisoft|amazon|prime gaming|stove|drm-free)\)$""",
    RegexOption.IGNORE_CASE,
)

/**
 * « … Pack Steam Key Giveaway » : dans la liste des objets (DLC), GamerPower écrit la boutique sans parenthèses en fin
 * de titre. Pas ailleurs : un jeu peut s'appeler « … Steam ».
 */
private val STORE_AT_END = Regex("""\s+(steam|gog|epic games|itch\.io|indiegala|ubisoft)$""", RegexOption.IGNORE_CASE)

internal fun cleanGamerPowerTitle(title: String?, kind: Kind = Kind.GAME): String {
    var text = title?.trim().orEmpty().replace(TITLE_SUFFIX, "").replace(STORE_IN_TITLE, "")
    if (kind == Kind.DLC) text = text.replace(STORE_AT_END, "")
    text = text.trim()
    return text.ifEmpty { "Jeu gratuit" }
}

/**
 * Lit une liste de GamerPower (même logique que `gamerpower_games()` de free_games.py) : offres actives seulement,
 * Epic écarté (voir [storeOf]). [kind] : type des offres de cette liste (jeux PC, jeux Android, DLC et objets).
 * Les offres d'une boutique non reconnue sont gardées sous [Store.OTHER] (décochée par défaut).
 */
internal fun parseGamerPower(body: String, kind: Kind = Kind.GAME): List<Game> =
    SourceJson.decodeFromString<List<GamerPowerGiveaway>>(body).mapNotNull { g ->
        if (g.status != "Active") return@mapNotNull null
        // La liste Android contient aussi des bonus de jeux multiplateformes : seuls les jeux sont des « jeux Android ».
        if (kind == Kind.ANDROID && !g.type.equals("Game", ignoreCase = true)) return@mapNotNull null
        val id = g.id ?: return@mapNotNull null // sans id, deux offres s'écraseraient en base (`gp:null`)
        val store = (if (kind == Kind.ANDROID) Store.GOOGLE_PLAY else storeOf(g)) ?: return@mapNotNull null
        val url = g.openGiveawayUrl?.takeIf(String::isNotBlank)
            ?: g.gamerpowerUrl?.takeIf(String::isNotBlank)
            ?: return@mapNotNull null
        val title = cleanGamerPowerTitle(g.title, kind)
        Game(
            id = "${Source.GAMERPOWER.idPrefix}$id",
            source = Source.GAMERPOWER,
            title = title,
            store = store,
            url = url,
            imageUrl = g.image?.takeIf(String::isNotBlank) ?: g.thumbnail?.takeIf(String::isNotBlank),
            startsAt = null,
            endsAt = parseDate(g.endDate),
            worth = parseWorth(g.worth),
            description = cleanDescription(g.description, title),
            kind = kind,
            drmFree = DRM_FREE.containsMatchIn(g.platforms.lowercase()),
        )
    }

private val DRM_FREE = Regex("""\bdrm-free\b""")

/** « $19.99 » : un montant en dollars, avec ou sans centimes. */
private val DOLLARS = Regex("""^\$(\d+)(?:\.(\d{1,2}))?$""")

/**
 * Champ `worth` de GamerPower : « $19.99 », ou « N/A » (rien). Un autre format est affiché tel quel, sans compter
 * dans le total économisé.
 */
internal fun parseWorth(worth: String?): Worth? {
    val text = worth?.trim()?.takeIf { it.isNotEmpty() && !it.equals("N/A", ignoreCase = true) } ?: return null
    val match = DOLLARS.matchEntire(text) ?: return Worth(text)
    val (units, decimals) = match.destructured
    // Montant démesuré (hors des Long) : affiché tel quel, sans faire échouer toute la source.
    val dollars = units.toLongOrNull()?.takeIf { it <= Long.MAX_VALUE / 100 - 1 } ?: return Worth(text)
    val cents = dollars * 100 + decimals.padEnd(2, '0').toLong()
    return if (cents > 0) Worth(text, cents, "USD") else null
}

/**
 * Boutique de l'offre (`store_label` de free_games.py), ou null si l'offre est écartée :
 * - Amazon Prime / Luna d'abord, même listée sur l'Epic Games Store ;
 * - sinon, toute offre Epic est écartée (déjà couverte par l'API officielle) : « Epic Games Store » dans les
 *   plateformes, ou « epic » comme seule boutique reconnue ;
 * - sinon Steam, GOG, Ubisoft, itch.io ou IndieGala, les plateformes primant sur le texte (une offre Steam qui cite
 *   GOG dans sa description reste Steam) ; aucune boutique reconnue : [Store.OTHER].
 */
private fun storeOf(g: GamerPowerGiveaway): Store? {
    val platforms = g.platforms.lowercase()
    val platformsAndTitle = "$platforms ${g.title.orEmpty().lowercase()}"
    val text = "$platformsAndTitle ${g.description.orEmpty().lowercase()}"
    if (AMAZON.containsMatchIn(text) || PRIME.containsMatchIn(platformsAndTitle)) return Store.AMAZON
    if ("epic games store" in platforms) return null
    val store = OTHER_STORES.firstOrNull { (re, _) -> re.containsMatchIn(platforms) }?.second
        ?: OTHER_STORES.firstOrNull { (re, _) -> re.containsMatchIn(platformsAndTitle) }?.second
        ?: OTHER_STORES.firstOrNull { (re, _) -> re.containsMatchIn(text) }?.second
    return when (store) {
        Store.EPIC -> null
        null -> Store.OTHER
        else -> store
    }
}

@Serializable
private class GamerPowerGiveaway(
    val id: Long? = null,
    val title: String? = null,
    val description: String? = null,
    val worth: String? = null,
    val platforms: String = "",
    val status: String = "Active",
    /** « Game », « DLC », « Early Access ». */
    val type: String? = null,
    val image: String? = null,
    val thumbnail: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("open_giveaway_url") val openGiveawayUrl: String? = null,
    @SerialName("gamerpower_url") val gamerpowerUrl: String? = null,
)
