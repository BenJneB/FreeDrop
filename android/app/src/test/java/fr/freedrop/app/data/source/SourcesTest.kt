package fr.freedrop.app.data.source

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

    private val epic = parseEpic(fixture("epic.json"), NOW)
    private val gamerPower = parseGamerPower(fixture("gamerpower.json"))

    private fun List<Game>.byTitle(title: String) = single { it.title == title }

    // --- Epic ---

    @Test
    fun `epic garde seulement les offres a 0 pourcent en cours`() {
        assertEquals(listOf("Jeu Gratuit", "Sans Slug", "Slug Produit"), epic.current.map { it.title })
    }

    @Test
    fun `epic offre a 0 pourcent complete`() {
        val game = epic.current.byTitle("Jeu Gratuit")
        assertEquals("epic:e1:2026-11-26T16:00:00.000Z", game.id)
        assertEquals("Epic Games Store", game.store)
        assertEquals("https://store.epicgames.com/fr/p/jeu-gratuit", game.url) // catalogNs avant offerMappings et productSlug
        assertEquals("https://img.example/e1-wide.jpg", game.imageUrl) // OfferImageWide avant Thumbnail
        assertEquals(Instant.parse("2026-12-10T16:00:00Z"), game.endsAt)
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

    // --- GamerPower ---

    @Test
    fun `gamerpower filtre les boutiques et les offres inactives`() {
        assertEquals(
            listOf("Jeu Steam (Steam)", "Jeu GOG", "Jeu Prime", "JEU GRATUIT", "Jeu Ubisoft"),
            gamerPower.map { it.title },
        )
    }

    @Test
    fun `gamerpower offre steam complete`() {
        val game = gamerPower.byTitle("Jeu Steam (Steam)")
        assertEquals("gp:101", game.id)
        assertEquals("Steam", game.store)
        assertEquals("https://www.gamerpower.com/open/101", game.url)
        assertEquals("https://img.example/101.jpg", game.imageUrl)
        assertEquals(Instant.parse("2026-12-10T23:59:00Z"), game.endsAt)
    }

    @Test
    fun `gamerpower end_date N_A donne une fin inconnue`() {
        val game = gamerPower.byTitle("Jeu GOG")
        assertEquals("GOG", game.store)
        assertNull(game.endsAt)
        assertEquals("https://img.example/102-thumb.jpg", game.imageUrl) // image vide : vignette
    }

    @Test
    fun `gamerpower epic ignore sauf offre amazon prime`() {
        assertTrue(gamerPower.none { it.title == "Jeu Epic" })
        assertEquals("Amazon Prime (Luna)", gamerPower.byTitle("Jeu Prime").store)
    }

    @Test
    fun `gamerpower sans lien direct utilise la page gamerpower`() {
        val game = gamerPower.byTitle("Jeu Ubisoft")
        assertEquals("Ubisoft", game.store)
        assertEquals("https://www.gamerpower.com/108", game.url)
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

    private fun fakeHttp(epicBody: () -> String, gamerPowerBody: () -> String): (String) -> String = { url ->
        when (url) {
            EPIC_URL -> epicBody()
            GAMERPOWER_URL -> gamerPowerBody()
            else -> error("URL inattendue : $url")
        }
    }

    @Test
    fun `doublon de titre garde la premiere source`() {
        val result = GameSources(fakeHttp({ fixture("epic.json") }, { fixture("gamerpower.json") })).fetchAll(NOW)
        val gratuits = result.games.filter { it.title.lowercase() == "jeu gratuit" }
        assertEquals(1, gratuits.size)
        assertEquals("Epic Games Store", gratuits.single().store)
        assertEquals(3 + 5 - 1, result.games.size)
        assertEquals(listOf("Jeu Futur"), result.upcoming.map { it.title })
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `une source en panne ne bloque pas l'autre`() {
        val result = GameSources(
            fakeHttp({ throw IOException("HTTP 503") }, { fixture("gamerpower.json") }),
        ).fetchAll(NOW)
        assertEquals(5, result.games.size)
        assertEquals(listOf("Epic : HTTP 503"), result.errors)
    }

    @Test
    fun `un json inattendu est une erreur de source, pas un plantage`() {
        val result = GameSources(fakeHttp({ fixture("epic.json") }, { "<html>maintenance</html>" })).fetchAll(NOW)
        assertEquals(3, result.games.size)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors.single().startsWith("GamerPower : "))
    }
}
