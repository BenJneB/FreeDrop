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
private val OTHER_STORES = listOf("gog" to "GOG", "steam" to "Steam", "ubisoft" to "Ubisoft", "epic" to "Epic Games Store")
    .map { (key, label) -> Regex("""\b$key\b""") to label }

/**
 * Lit la réponse de GamerPower, même logique que `gamerpower_games()` de free_games.py :
 * offres actives seulement, Epic ignoré (déjà couvert par l'API officielle) sauf offre Amazon Prime / Luna,
 * puis seulement Steam, GOG, Amazon et Ubisoft.
 */
internal fun parseGamerPower(body: String): List<Game> =
    SourceJson.decodeFromString<List<GamerPowerGiveaway>>(body).mapNotNull { g ->
        if (g.status != "Active") return@mapNotNull null
        val id = g.id ?: return@mapNotNull null // sans id, deux offres s'écraseraient en base (`gp:null`)
        val platforms = g.platforms.lowercase()
        val platformsAndTitle = "$platforms ${g.title.orEmpty().lowercase()}"
        val text = "$platformsAndTitle ${g.description.orEmpty().lowercase()}"
        val isAmazon = AMAZON.containsMatchIn(text) || PRIME.containsMatchIn(platformsAndTitle)
        if ("epic games store" in platforms && !isAmazon) return@mapNotNull null
        val store = storeLabel(platforms, text, isAmazon) ?: return@mapNotNull null // ni Steam, GOG, Amazon, Ubisoft
        if (store == "Epic Games Store") return@mapNotNull null
        val url = g.openGiveawayUrl?.takeIf(String::isNotBlank)
            ?: g.gamerpowerUrl?.takeIf(String::isNotBlank)
            ?: return@mapNotNull null
        Game(
            id = "${Source.GAMERPOWER.idPrefix}$id",
            title = (g.title ?: "Jeu gratuit").replace(" Giveaway", "").trim(),
            store = store,
            url = url,
            imageUrl = g.image?.takeIf(String::isNotBlank) ?: g.thumbnail?.takeIf(String::isNotBlank),
            startsAt = null,
            endsAt = parseDate(g.endDate),
        )
    }

/**
 * Nom de la boutique (`store_label` de free_games.py), ou null si aucune boutique reconnue. Textes en minuscules.
 * Les plateformes priment sur le texte : une offre Steam qui cite GOG dans sa description reste Steam.
 */
private fun storeLabel(platforms: String, text: String, isAmazon: Boolean): String? {
    if (isAmazon) return "Amazon Prime (Luna)"
    return OTHER_STORES.firstOrNull { (re, _) -> re.containsMatchIn(platforms) }?.second
        ?: OTHER_STORES.firstOrNull { (re, _) -> re.containsMatchIn(text) }?.second
}

@Serializable
private class GamerPowerGiveaway(
    val id: Long? = null,
    val title: String? = null,
    val description: String? = null,
    val platforms: String = "",
    val status: String = "Active",
    val image: String? = null,
    val thumbnail: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("open_giveaway_url") val openGiveawayUrl: String? = null,
    @SerialName("gamerpower_url") val gamerpowerUrl: String? = null,
)
