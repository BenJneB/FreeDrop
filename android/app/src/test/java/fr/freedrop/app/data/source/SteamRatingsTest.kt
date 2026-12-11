package fr.freedrop.app.data.source

import fr.freedrop.app.data.db.GameEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

/** Notes des joueurs Steam (W2) : recherche par titre, avis par lots, pannes. */
class SteamRatingsTest {

    private val now = Instant.parse("2026-12-09T10:00:00Z")

    private fun entity(id: String, title: String, url: String = "https://example.com/$id") = GameEntity(
        id = id, source = Source.GAMERPOWER, title = title, store = Store.EPIC, url = url, imageUrl = null,
        startsAt = null, endsAt = null, firstSeenAt = now, lastSeenAt = now, available = true,
    )

    private fun search(vararg items: Pair<Int, String>) = items.joinToString(prefix = """{"total":${items.size},"items":[""", postfix = "]}") {
        """{"type":"app","name":"${it.second}","id":${it.first}}"""
    }

    private fun reviews(vararg items: Triple<Int, Int, Int>) = items.joinToString(
        prefix = """{"response":{"store_items":[""", postfix = """,{"id":999,"success":15}]}}""",
    ) { (id, count, percent) ->
        """{"id":$id,"success":1,"reviews":{"summary_filtered":{"review_count":$count,"percent_positive":$percent}}}"""
    }

    @Test
    fun `recherche - titre exact seulement (demo et bande-son ecartees)`() {
        val body = search(3629010 to "Strange Antiquities Demo", 2885870 to "Strange Antiquities", 3833030 to "Strange Antiquities Soundtrack")
        assertEquals(2885870, parseSteamSearch(body, "STRANGE ANTIQUITIES™"))
        assertNull(parseSteamSearch(body, "Strange"))
        assertNull(parseSteamSearch("""{"total":0}""", "Jeu"))
    }

    @Test
    fun `avis - pourcentage positif, trop peu d'avis ou jeu inconnu ecartes`() {
        val body = reviews(Triple(1, 34174, 87), Triple(2, 9, 100), Triple(3, 10, 40))
        assertEquals(mapOf(1 to 87, 3 to 40), parseSteamReviews(body))
    }

    @Test
    fun `notes - appid de l'offre sans recherche, sinon recherche, inconnu si rien`() = runBlocking {
        val requests = java.util.Collections.synchronizedList(mutableListOf<String>()) // recherches en parallèle
        val ratings = SteamRatings { url, _ ->
            requests += url
            when {
                "storesearch" in url && "Portal" in url -> search(400 to "Portal")
                "storesearch" in url -> search()
                else -> reviews(Triple(10, 500, 95), Triple(400, 500, 98))
            }
        }
        val result = ratings.ratings(
            listOf(
                entity("steam:App_10", "Half-Life"),
                entity("gp:1", "Portal"),
                entity("gp:2", "Jeu introuvable"),
            ),
        )
        assertEquals(mapOf("steam:App_10" to 95, "gp:1" to 98, "gp:2" to null), result)
        assertEquals(2, requests.count { "storesearch" in it }) // pas de recherche pour l'offre Steam
    }

    @Test
    fun `pannes - recherche en panne = jeu a rechercher, avis en panne = seuls les inconnus notes`() = runBlocking {
        val ratings = SteamRatings { url, _ ->
            when {
                "storesearch" in url && "Panne" in url -> throw IOException()
                "storesearch" in url -> search()
                else -> throw HttpStatusException(503)
            }
        }
        val result = ratings.ratings(
            listOf(entity("steam:App_10", "Half-Life"), entity("gp:1", "Panne"), entity("gp:2", "Inconnu")),
        )
        assertEquals(mapOf("gp:2" to null), result)
        assertTrue("gp:1" !in result && "steam:App_10" !in result)
    }
}
