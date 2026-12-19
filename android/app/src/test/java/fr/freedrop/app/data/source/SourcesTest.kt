package fr.freedrop.app.data.source

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

private val NOW = Instant.parse("2026-12-03T12:00:00Z")

private fun fixture(name: String): String =
    requireNotNull(SourcesTest::class.java.getResource("/$name")) { "fixture $name absente" }.readText()

class SourcesTest {

    @Test
    fun `user-agent avec version et page du projet`() {
        assertEquals(
            "FreeDrop/0.2.7 (Android; +https://github.com/proprio/depot)",
            userAgent("0.2.7", "proprio/depot"),
        )
    }

    private val epic = parseEpic(fixture("epic.json"), NOW)
    private val gamerPower = parseGamerPower(fixture("gamerpower.json"))

    private fun List<Game>.byTitle(title: String) = single { it.title == title }

    // --- Epic ---

    @Test
    fun `epic - page de commande directe si l'espace de noms est connu`() {
        assertEquals("https://store.epicgames.com/purchase?offers=1-ns1-e1", epic.current.byTitle("Jeu Gratuit").claimUrl)
        assertEquals(null, epic.current.byTitle("Sans Slug").claimUrl)
    }

    @Test
    fun `epic garde seulement les offres a 0 pourcent en cours`() {
        assertEquals(listOf("Jeu Gratuit", "Sans Slug", "Slug Produit"), epic.current.map { it.title })
    }

    @Test
    fun `epic offre a 0 pourcent complete`() {
        val game = epic.current.byTitle("Jeu Gratuit")
        assertEquals("epic:e1:2026-11-26T16:00:00.000Z", game.id)
        assertEquals(Store.EPIC, game.store)
        assertEquals("https://store.epicgames.com/fr/p/jeu-gratuit", game.url) // catalogNs avant offerMappings et productSlug
        assertEquals("https://img.example/e1-wide.jpg", game.imageUrl) // OfferImageWide avant Thumbnail
        assertEquals(Instant.parse("2026-12-10T16:00:00Z"), game.endsAt)
    }

    @Test
    fun `epic prix habituel et description`() {
        val game = epic.current.byTitle("Jeu Gratuit")
        assertEquals(Worth("19,99\u00A0€", 1999, "EUR"), game.worth)
        assertEquals("Un jeu de réflexion.", game.description)
    }

    @Test
    fun `epic prix nul ou absent et description egale au titre ignores`() {
        val sansSlug = epic.current.byTitle("Sans Slug")
        assertNull(sansSlug.worth)
        assertNull(sansSlug.description) // « Sans Slug » avec une espace insécable : même texte que le titre
        assertNull(epic.upcoming.single().worth)
    }

    @Test
    fun `epic offre a -50 pourcent ignoree`() {
        assertTrue(epic.current.none { it.title == "Jeu Soldé" })
        assertTrue(epic.upcoming.none { it.title == "Jeu Soldé" })
    }

    @Test
    fun `epic offre future dans a venir seulement`() {
        assertTrue(epic.current.none { it.title == "Jeu Futur" || it.title == "Pas Encore" })
        val futur = epic.upcoming.single()
        assertEquals("Jeu Futur", futur.title)
        assertEquals(Instant.parse("2026-12-10T16:00:00Z"), futur.startsAt)
        assertEquals("https://img.example/e3-wide.jpg", futur.imageUrl)
    }

    @Test
    fun `epic offre expiree ou sans promotion ignoree`() {
        assertTrue(epic.current.none { it.title == "Promo Expirée" || it.title == "Mystery Game" })
    }

    @Test
    fun `epic slug manquant renvoie vers la page des jeux gratuits`() {
        val game = epic.current.byTitle("Sans Slug")
        assertEquals("https://store.epicgames.com/fr/free-games", game.url)
        assertNull(game.imageUrl)
    }

    @Test
    fun `epic slug produit coupe avant la barre oblique`() {
        val game = epic.current.byTitle("Slug Produit")
        assertEquals("https://store.epicgames.com/fr/p/slug-produit", game.url)
        assertEquals("https://img.example/e6-other.jpg", game.imageUrl) // aucun type connu : première image
    }

    @Test
    fun `epic element sans id ignore, offre sans date de debut garde un id distinct`() {
        val body = """
            {"data":{"Catalog":{"searchStore":{"elements":[
              {"title":"Sans Id","promotions":{"promotionalOffers":[{"promotionalOffers":[
                {"startDate":"2026-12-01T16:00:00.000Z","endDate":"2026-12-10T16:00:00.000Z","discountSetting":{"discountPercentage":0}}]}]}},
              {"id":"e9","title":"Sans Debut","promotions":{"promotionalOffers":[{"promotionalOffers":[
                {"endDate":"2026-12-10T16:00:00.000Z","discountSetting":{"discountPercentage":0}}]}]}}
            ]}}}}
        """.trimIndent()
        val games = parseEpic(body, NOW).current
        assertEquals(listOf("epic:e9:2026-12-10T16:00:00.000Z"), games.map { it.id })
    }

    // --- GamerPower ---

    private fun giveaway(id: Long?, title: String, description: String, platforms: String) =
        """{"id":${id ?: "null"},"title":"$title","description":"$description","platforms":"$platforms",
            "status":"Active","open_giveaway_url":"https://example.com/$id"}"""

    private fun epicGiveaway(id: Long, title: String, worth: String) =
        """{"id":$id,"title":"$title","worth":"$worth","platforms":"PC, Epic Games Store",
            "status":"Active","open_giveaway_url":"https://example.com/$id"}"""

    @Test
    fun `gamerpower sans id ignore`() {
        val games = parseGamerPower("[${giveaway(null, "A", "Free on Steam.", "PC, Steam")}]")
        assertTrue(games.isEmpty())
    }

    @Test
    fun `gamerpower boutique reconnue en mots entiers seulement`() {
        val games = parseGamerPower(
            "[" + listOf(
                giveaway(1, "Primeval", "A primeval lunar world, Prime Video tie-in.", "PC, Steam"),
                giveaway(2, "Steampunk", "A steampunk adventure.", "PC, Itch.io"),
                giveaway(3, "Lunaire", "Epic adventure on the lunar surface.", "PC, Epic Games Store"),
            ).joinToString(",") + "]",
        )
        // « Steampunk » n'est pas Steam : sa plateforme itch.io compte ; « Lunaire » reste une offre Epic.
        assertEquals(
            listOf("Primeval" to Store.STEAM, "Steampunk" to Store.ITCH, "Lunaire" to Store.EPIC),
            games.map { it.title to it.store },
        )
    }

    @Test
    fun `gamerpower filtre les boutiques et les offres inactives`() {
        assertEquals(
            listOf("Jeu Steam", "Jeu GOG", "Jeu Epic", "Jeu Prime", "Jeu Itch", "JEU GRATUIT", "Jeu Ubisoft"),
            gamerPower.map { it.title },
        )
    }

    @Test
    fun `gamerpower offre steam complete`() {
        val game = gamerPower.byTitle("Jeu Steam")
        assertEquals("gp:101", game.id)
        assertEquals(Store.STEAM, game.store)
        assertEquals("https://www.gamerpower.com/open/101", game.url)
        assertEquals("https://img.example/101.jpg", game.imageUrl)
        assertEquals(Instant.parse("2026-12-10T23:59:00Z"), game.endsAt)
    }

    @Test
    fun `gamerpower valeur et description`() {
        val game = gamerPower.byTitle("Jeu Steam")
        assertEquals(Worth("$19.99", 1999, "USD"), game.worth)
        assertEquals("Grab it for free on Steam!", game.description)
        assertNull(gamerPower.byTitle("Jeu GOG").worth) // champ absent
    }

    @Test
    fun `gamerpower valeur lue en dollars, N_A ignore, autre format affiche sans montant`() {
        assertNull(parseWorth("N/A"))
        assertNull(parseWorth(""))
        assertNull(parseWorth("$0.00"))
        assertEquals(Worth("$4.99", 499, "USD"), parseWorth(" $4.99 "))
        assertEquals(Worth("$20", 2000, "USD"), parseWorth("$20"))
        assertEquals(Worth("$2.5", 250, "USD"), parseWorth("$2.5"))
        assertEquals(Worth("€9.99"), parseWorth("€9.99"))
    }

    @Test
    fun `gamerpower end_date N_A donne une fin inconnue`() {
        val game = gamerPower.byTitle("Jeu GOG")
        assertEquals(Store.GOG, game.store)
        assertNull(game.endsAt)
        assertEquals("https://img.example/102-thumb.jpg", game.imageUrl) // image vide : vignette
    }

    @Test
    fun `gamerpower epic sous sa boutique sauf offre amazon prime`() {
        assertEquals(Store.EPIC, gamerPower.byTitle("Jeu Epic").store)
        assertEquals(Store.AMAZON, gamerPower.byTitle("Jeu Prime").store)
    }

    @Test
    fun `gamerpower offre epic lue avec son prix`() {
        val epic = parseGamerPower("[" + epicGiveaway(1, "Skull and Bones Deluxe Edition (Epic Games) Giveaway", "$39.99") + "]").single()
        assertEquals("Skull and Bones Deluxe Edition" to Store.EPIC, epic.title to epic.store)
        assertEquals(Worth("$39.99", 3999, "USD"), epic.worth)
    }

    @Test
    fun `prix complete sans ajouter d'offre ni remplacer un prix connu`() {
        fun game(id: String, title: String, store: Store, worth: Worth?) =
            Game(id, Source.EPIC, title, store, "https://example.com/$id", null, null, null, worth)
        val euros = Worth("19,99 €", 1999, "EUR")
        val dollars = Worth("$9.99", 999, "USD")
        val games = listOf(
            game("a", "Sans Prix", Store.EPIC, null),
            game("b", "Avec Prix", Store.EPIC, euros),
            game("c", "Sans Prix", Store.STEAM, null), // autre boutique : pas le même jeu
        )
        val extra = listOf(
            game("gp:1", "SANS PRIX™", Store.EPIC, dollars),
            game("gp:2", "Avec Prix", Store.EPIC, Worth("$1.00", 100, "USD")),
            game("gp:3", "Inconnu", Store.EPIC, dollars),
        )
        val merged = dedupe(games, complements = extra)
        assertEquals(listOf(dollars, euros, null), merged.map { it.worth })
        assertEquals(listOf("a", "b", "c"), merged.map { it.id })
    }

    @Test
    fun `gamerpower sans lien direct utilise la page gamerpower`() {
        val game = gamerPower.byTitle("Jeu Ubisoft")
        assertEquals(Store.UBISOFT, game.store)
        assertEquals("https://www.gamerpower.com/108", game.url)
    }

    // --- Erreurs ---

    @Test
    fun `erreurs de source typees`() {
        assertEquals(SourceError.Http(503), sourceError(HttpStatusException(503)))
        assertEquals(SourceError.NoNetwork, sourceError(java.net.UnknownHostException("store.epicgames.com")))
        assertEquals(SourceError.Timeout, sourceError(java.net.SocketTimeoutException("timeout")))
        assertEquals(SourceError.Network, sourceError(IOException("connection reset")))
        assertEquals(SourceError.Unreadable, sourceError(kotlinx.serialization.SerializationException("x".repeat(500))))
        assertEquals(SourceError.Unexpected, sourceError(IllegalStateException()))
    }

    // --- Dates ---

    @Test
    fun `dates illisibles ou absentes donnent null`() {
        assertNull(parseDate(null))
        assertNull(parseDate(""))
        assertNull(parseDate("N/A"))
        assertNull(parseDate("bientôt"))
        assertEquals(Instant.parse("2026-12-03T15:00:00Z"), parseDate("2026-12-03T16:00:00+01:00"))
    }

    // --- Ensemble des sources ---

    /** Epic et GamerPower (jeux PC) d'après les fonctions données ; Steam et les autres listes GamerPower vides. */
    private fun fakeHttp(epicBody: () -> String, gamerPowerBody: () -> String): HttpGet = { url, _ ->
        when (url) {
            EPIC_URL -> epicBody()
            GAMERPOWER_URL -> gamerPowerBody()
            GAMERPOWER_LOOT_URL -> "[]"
            STEAM_GAMES_URL, STEAM_DLC_URL -> STEAM_EMPTY
            else -> error("URL inattendue : $url")
        }
    }

    private fun GameSources.fetchAllBlocking() = runBlocking { fetchAll(NOW) }

    @Test
    fun `meme titre sur deux boutiques - deux offres`() {
        val result = GameSources(fakeHttp({ fixture("epic.json") }, { fixture("gamerpower.json") })).fetchAllBlocking()
        val gratuits = result.games.filter { it.title.lowercase() == "jeu gratuit" }
        assertEquals(listOf(Store.EPIC, Store.STEAM), gratuits.map { it.store })
        assertEquals(3 + 6, result.games.size)
        assertEquals(listOf("Jeu Futur"), result.upcoming.map { it.title })
        assertTrue(result.errors.isEmpty())
        assertEquals(Source.entries.toSet() - Source.ITAD, result.queried) // pas de clé IsThereAnyDeal
    }

    @Test
    fun `prix epic manquant complete par gamerpower, sans offre epic en plus`() {
        val gamerPowerBody = "[" + listOf(
            epicGiveaway(1, "Sans Slug (Epic Games) Giveaway", "$9.99"),
            epicGiveaway(2, "Jeu Gratuit (Epic Games) Giveaway", "$1.00"),
            epicGiveaway(3, "Seulement Chez GamerPower (Epic Games) Giveaway", "$4.99"),
        ).joinToString(",") + "]"
        val result = GameSources(fakeHttp({ fixture("epic.json") }, { gamerPowerBody })).fetchAllBlocking()
        assertEquals(listOf("Jeu Gratuit", "Sans Slug", "Slug Produit"), result.games.map { it.title })
        assertEquals(Worth("$9.99", 999, "USD"), result.games.byTitle("Sans Slug").worth)
        assertEquals(1999L, result.games.byTitle("Jeu Gratuit").worth?.cents) // prix d'Epic gardé
        assertTrue(result.games.all { it.source == Source.EPIC })
    }

    @Test
    fun `une source en panne ne bloque pas l'autre`() {
        val result = GameSources(
            fakeHttp({ throw HttpStatusException(503) }, { fixture("gamerpower.json") }),
        ).fetchAllBlocking()
        assertEquals(6, result.games.size)
        assertEquals(mapOf(Source.EPIC to SourceError.Http(503)), result.errors)
        assertTrue(!result.allFailed)
    }

    @Test
    fun `un json inattendu est une erreur de source, pas un plantage`() {
        val result = GameSources(fakeHttp({ fixture("epic.json") }, { "<html>maintenance</html>" })).fetchAllBlocking()
        assertEquals(3, result.games.size)
        assertEquals(mapOf(Source.GAMERPOWER to SourceError.Unreadable), result.errors)
    }
}
