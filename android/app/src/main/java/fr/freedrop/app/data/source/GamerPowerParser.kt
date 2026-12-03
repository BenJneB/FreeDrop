package fr.freedrop.app.data.source

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Mots qui font garder un jeu GamerPower (même liste que `GAMERPOWER_KEEP` de free_games.py). */
private val KEEP = listOf("steam", "gog", "prime", "amazon", "luna", "ubisoft")
private val AMAZON = listOf("prime", "amazon", "luna")

/**
 * Lit la réponse de GamerPower, même logique que `gamerpower_games()` de free_games.py :
 * offres actives seulement, Epic ignoré (déjà couvert par l'API officielle) sauf offre Amazon Prime / Luna,
 * puis seulement Steam, GOG, Amazon et Ubisoft.
 */
internal fun parseGamerPower(body: String): List<Game> =
    SourceJson.decodeFromString<List<GamerPowerGiveaway>>(body).mapNotNull { g ->
        if (g.status != "Active") return@mapNotNull null
        val text = "${g.platforms} ${g.title.orEmpty()} ${g.description.orEmpty()}".lowercase()
        val isAmazon = AMAZON.any { it in text }
        if ("epic games store" in g.platforms.lowercase() && !isAmazon) return@mapNotNull null
        if (KEEP.none { it in text }) return@mapNotNull null
        val url = g.openGiveawayUrl?.takeIf(String::isNotBlank)
            ?: g.gamerpowerUrl?.takeIf(String::isNotBlank)
            ?: return@mapNotNull null
        Game(
            id = "gp:${g.id}",
            title = (g.title ?: "Jeu gratuit").replace(" Giveaway", "").trim(),
            store = storeLabel(g.platforms, text),
            url = url,
            imageUrl = g.image?.takeIf(String::isNotBlank) ?: g.thumbnail?.takeIf(String::isNotBlank),
            startsAt = null,
            endsAt = parseDate(g.endDate),
        )
    }

/** Nom de la boutique, d'après les plateformes et le texte de l'offre (`store_label` de free_games.py). */
internal fun storeLabel(platforms: String, text: String): String {
    val p = "$platforms $text".lowercase()
    if (AMAZON.any { it in p }) return "Amazon Prime (Luna)"
    listOf("gog" to "GOG", "steam" to "Steam", "ubisoft" to "Ubisoft", "epic" to "Epic Games Store")
        .firstOrNull { (key, _) -> key in p }
        ?.let { return it.second }
    return platforms.ifBlank { "PC" }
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
