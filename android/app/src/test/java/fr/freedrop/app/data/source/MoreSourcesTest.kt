package fr.freedrop.app.data.source

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

private val NOW = Instant.parse("2026-12-04T12:00:00Z")

private fun fixture(name: String): String =
    requireNotNull(MoreSourcesTest::class.java.getResource("/$name")) { "fixture $name absente" }.readText()

/** Sources ajoutées en V6 : Steam direct, IsThereAnyDeal, liste DLC de GamerPower, dédoublonnage, pages itch.io. */
class MoreSourcesTest {

    // --- Steam ---

    @Test
    fun `steam - reponse reelle de la recherche DLC`() {
        val games = parseSteam(fixture("steam-dlc.json"), Kind.DLC)
        assertEquals(
            listOf("World of Warships — Pack de démarrage : Ishizuchi", "Edge of Memories - Legacy Costume Pack"),
            games.map { it.title },
        )
        val pack = games[1]
        assertEquals("steam:App_3896600", pack.id)
        assertEquals(Source.STEAM, pack.source)
        assertEquals(Store.STEAM, pack.store)
        assertEquals(Kind.DLC, pack.kind)
        assertEquals("https://store.steampowered.com/app/3896600/Edge_of_Memories_Legacy_Costume_Pack/", pack.url)
        assertTrue(pack.imageUrl!!.endsWith("capsule_231x87.jpg?t=1796288552"))
        assertEquals(Worth("2,99€", 299, "EUR"), pack.worth)
        assertNull(pack.endsAt)
        assertNull(games[0].worth) // gratuit d'habitude : pas de prix barré
    }

    private fun steamRow(key: String, title: String, discount: String, original: String? = null) = """
        <a href="https://store.steampowered.com/app/1/X/?snr=1_7_7" data-ds-itemkey="$key" class="search_result_row ds_collapse_flag">
          <div class="search_capsule"><img src="https://img.example/$key.jpg?a=1&amp;b=2" ></div>
          <span class="title">$title</span>
          <div class="discount_block" data-discount="$discount">
            ${original?.let { "<div class=\"discount_original_price\">$it</div>" }.orEmpty()}
          </div>
        </a>
    """

    private fun steamBody(vararg rows: String): String =
        kotlinx.serialization.json.buildJsonObject {
            put("success", kotlinx.serialization.json.JsonPrimitive(1))
            put("results_html", kotlinx.serialization.json.JsonPrimitive(rows.joinToString("")))
        }.toString()

    @Test
    fun `steam - entites html, promotion a 100 pourcent seulement, prix en euros`() {
        val games = parseSteam(
            steamBody(
                steamRow("App_1", "Tom &amp; Jerry&#39;s &quot;Jeu&quot;", "100", "1&nbsp;234,50€"),
                steamRow("App_2", "Gratuit pour toujours", "0"),
                steamRow("", "Sans clé", "100"),
            ),
            Kind.GAME,
        )
        val game = games.single()
        assertEquals("Tom & Jerry's \"Jeu\"", game.title)
        assertEquals("https://img.example/App_1.jpg?a=1&b=2", game.imageUrl)
        assertEquals(123450L, game.worth?.cents)
        assertEquals(Kind.GAME, game.kind)
    }

    @Test
    fun `steam - prix illisible affiche sans total`() {
        assertEquals(Worth("19,99 €", 1999, "EUR"), parseEuros("19,99 €"))
        assertEquals(Worth("$9.99"), parseEuros("$9.99"))
        assertNull(parseEuros("0,00€"))
        assertNull(parseEuros(" "))
    }

    // --- IsThereAnyDeal ---

    @Test
    fun `itad giveaways - un jeu, un pack de DLC, une petite boutique, sans id ignore`() {
        val games = parseItadGiveaways(fixture("itad-giveaways.json"))
        assertEquals(listOf("State of Mind", "Pack de deux extensions - Free on Steam", "Petit jeu"), games.map { it.title })

        val som = games[0]
        assertEquals("itad:g16541", som.id)
        assertEquals(Source.ITAD, som.source)
        assertEquals(Store.GOG, som.store)
        // URL affiliée gardée telle quelle (conditions d'IsThereAnyDeal).
        assertEquals(
            "https://www.dpbolvw.net/click-6305441-15456889?url=https%3A%2F%2Fwww.gog.com%2Fen%2Fgame%2Fstate_of_mind",
            som.url,
        )
        assertEquals("https://assets.isthereanydeal.com/som/banner600.jpg", som.imageUrl)
        assertEquals(Instant.parse("2026-12-10T13:00:44Z"), som.endsAt)
        assertEquals(Kind.GAME, som.kind)
        assertTrue(som.drmFree)

        val pack = games[1]
        assertEquals(Store.STEAM, pack.store)
        assertEquals(Kind.DLC, pack.kind)
        assertNull(pack.endsAt)
        assertEquals("Offert pour l'anniversaire du jeu", pack.description)
        assertEquals("https://assets.isthereanydeal.com/a/banner300.jpg", pack.imageUrl)
        assertFalse(pack.drmFree)

        assertEquals(Store.ITCH, games[2].store)
    }

    @Test
    fun `itad deals - prix nul seulement, prix habituel, DRM Free`() {
        val games = parseItadDeals(fixture("itad-deals.json"))
        assertEquals(listOf("Jeu à zéro", "DLC sans DRM"), games.map { it.title })

        val zero = games[0]
        assertEquals("itad:d018d937f-0000-7000-8000-000000000001:16", zero.id)
        assertEquals(Store.EPIC, zero.store)
        assertEquals("https://itad.link/zero/", zero.url)
        assertEquals(Worth("24,99 €", 2499, "EUR"), zero.worth)
        assertEquals(Instant.parse("2026-12-08T16:00:00Z"), zero.endsAt)
        assertFalse(zero.drmFree)

        val dlc = games[1]
        assertEquals(Kind.DLC, dlc.kind)
        assertTrue(dlc.drmFree)
        assertNull(dlc.imageUrl)
    }

    @Test
    fun `itad - boutiques reconnues par leur nom`() {
        assertEquals(Store.EPIC, itadStore("Epic Game Store"))
        assertEquals(Store.STEAM, itadStore("Steam"))
        assertEquals(Store.INDIEGALA, itadStore("IndieGala Store"))
        assertEquals(Store.AMAZON, itadStore("Prime Gaming"))
        assertEquals(Store.OTHER, itadStore("Fanatical"))
        assertEquals(Store.OTHER, itadStore(null))
        // Sans nom de boutique : d'après le lien (sous-domaines compris) ; un nom inconnu n'est pas remplacé.
        assertEquals(Store.INDIEGALA, itadStore(null, "https://freebies.indiegala.com/die-young-prologue?ref=itad"))
        assertEquals(Store.ITCH, itadStore("", "https://auteur.itch.io/jeu"))
        assertEquals(Store.STEAM, itadStore(null, "https://store.steampowered.com/app/1/"))
        assertEquals(Store.OTHER, itadStore(null, "https://example.com/jeu"))
        assertEquals(Store.OTHER, itadStore(null, "pas une url"))
        assertEquals(Store.OTHER, itadStore("Fanatical", "https://www.fanatical.com/fr/game/x"))
    }

    // --- GamerPower : petites boutiques, DLC ---

    private fun giveaway(id: Int, title: String, platforms: String, type: String = "Game") =
        """{"id":$id,"title":"$title","platforms":"$platforms","type":"$type","status":"Active",
            "open_giveaway_url":"https://example.com/$id"}"""

    private fun list(vararg items: String) = items.joinToString(",", "[", "]")

    @Test
    fun `gamerpower - petites boutiques, DRM-Free, boutique inconnue et titre nettoye`() {
        val games = parseGamerPower(
            list(
                giveaway(1, "Die Young (IndieGala) Giveaway", "PC, DRM-Free"),
                giveaway(2, "Lonely in the Winter (itch.io) Giveaway", "PC, Itch.io, DRM-Free"),
                giveaway(3, "Dwarven Realms (Steam) Key Giveaway", "PC, Steam"),
                giveaway(4, "GigaBash (Stove) Giveaway", "PC"),
                giveaway(5, "Overclocked (GOG) Giveaway", "PC, GOG, DRM-Free"),
            ),
        )
        assertEquals(
            listOf(
                Triple("Die Young", Store.INDIEGALA, true),
                Triple("Lonely in the Winter", Store.ITCH, true),
                Triple("Dwarven Realms", Store.STEAM, false),
                Triple("GigaBash", Store.OTHER, false),
                Triple("Overclocked", Store.GOG, true),
            ),
            games.map { Triple(it.title, it.store, it.drmFree) },
        )
    }

    @Test
    fun `gamerpower - titre sans parenthese de boutique garde tel quel`() {
        assertEquals("Jeu (2019)", cleanGamerPowerTitle("Jeu (2019) Giveaway"))
        assertEquals("Edge of Memories - Legacy Costume Pack", cleanGamerPowerTitle("Edge of Memories - Legacy Costume Pack Steam Giveaway", Kind.DLC))
        assertEquals("RIDE 6 Welcome Bikes Pack", cleanGamerPowerTitle("RIDE 6 Welcome Bikes Pack Steam Key Giveaway", Kind.DLC))
        assertEquals("Jeu gratuit", cleanGamerPowerTitle(" Giveaway"))
        assertEquals("Jeu gratuit", cleanGamerPowerTitle(null))
        assertEquals("Full Steam", cleanGamerPowerTitle("Full Steam Giveaway")) // jeu : nom gardé
        assertEquals("Will Glow the Wisp", cleanGamerPowerTitle("Will Glow the Wisp (itchio) Giveaway"))
    }

    @Test
    fun `gamerpower - liste des objets - DLC, Epic sous sa boutique (complement seulement)`() {
        val games = parseGamerPower(
            list(
                giveaway(1, "World of Warships: Holiday Pack Giveaway", "PC", type = "DLC"),
                giveaway(2, "Edge of Memories - Legacy Costume Pack Steam Giveaway", "PC, Steam", type = "DLC"),
                giveaway(3, "Dominion Synergy Gift Pack Key Giveaway", "PC, Epic Games Store", type = "DLC"),
            ),
            Kind.DLC,
        )
        assertEquals(listOf(Store.OTHER, Store.STEAM, Store.EPIC), games.map { it.store })
        assertTrue(games.all { it.kind == Kind.DLC })
    }

    // --- Dédoublonnage entre sources ---

    private fun game(id: String, source: Source, title: String, store: Store = Store.STEAM) = Game(
        id = id, source = source, title = title, store = store, url = "https://example.com/$id",
        imageUrl = null, startsAt = null, endsAt = null,
    )

    @Test
    fun `dedoublonnage - titre normalise et boutique, source prioritaire completee par les autres`() {
        val end = Instant.parse("2026-12-10T23:59:00Z")
        val games = dedupe(
            listOf(
                game("gp:1", Source.GAMERPOWER, "DOOM: Eternal").copy(endsAt = end, description = "Shoot."),
                game("steam:App_1", Source.STEAM, "DOOM™ Eternal").copy(worth = Worth("39,99€", 3999, "EUR")),
                game("gp:2", Source.GAMERPOWER, "Doom Eternal", store = Store.GOG),
            ),
        )
        assertEquals(listOf("steam:App_1", "gp:2"), games.map { it.id })
        val steam = games[0]
        assertEquals("DOOM™ Eternal", steam.title)
        assertEquals(end, steam.endsAt) // date de fin reprise de GamerPower
        assertEquals("Shoot.", steam.description)
        assertEquals(3999L, steam.worth?.cents)
    }

    // --- Ensemble des sources ---

    private fun http(itadFails: Boolean = false, headers: MutableList<Map<String, String>> = mutableListOf()): HttpGet =
        { url, h ->
            synchronized(headers) { headers += h } // les sources sont interrogées en parallèle
            when (url) {
                EPIC_URL -> """{"data":{"Catalog":{"searchStore":{"elements":[]}}}}"""
                GAMERPOWER_URL -> list(giveaway(1, "Doom Eternal (Steam) Giveaway", "PC, Steam"))
                GAMERPOWER_LOOT_URL -> throw HttpStatusException(500)
                STEAM_GAMES_URL -> steamBody(steamRow("App_9", "DOOM Eternal", "100"))
                STEAM_DLC_URL -> STEAM_EMPTY
                ITAD_GIVEAWAYS_URL -> if (itadFails) throw HttpStatusException(403) else fixture("itad-giveaways.json")
                ITAD_DEALS_URL -> fixture("itad-deals.json")
                else -> error("URL inattendue : $url")
            }
        }

    @Test
    fun `itch io - page avec un prix ecartee, promotion totale ou prix libre gardee`() {
        assertEquals(true, itchPageIsFree("""<div class="sale_rate">100%</span> Off"""))
        assertEquals(true, itchPageIsFree("""<div class="buy_message"><span class="sub">Name your own price</span>"""))
        assertEquals(false, itchPageIsFree("""<div class="buy_message"><span itemprop="price" class="dollars">$3.00 USD"""))
        assertEquals(false, itchPageIsFree("""<span class="sale_rate">50%</span><span itemprop="price">$1.50"""))
        assertEquals(null, itchPageIsFree("<html>Page introuvable</html>"))
    }

    @Test
    fun `itch io - offre payante retiree, page injoignable ou offerte gardee`() {
        val http: HttpGet = { url, _ ->
            when (url) {
                EPIC_URL -> """{"data":{"Catalog":{"searchStore":{"elements":[]}}}}"""
                GAMERPOWER_URL -> list(
                    giveaway(1, "Payant (itch.io) Giveaway", "PC, Itch.io"),
                    giveaway(2, "Offert (itch.io) Giveaway", "PC, Itch.io"),
                    giveaway(3, "Injoignable (itch.io) Giveaway", "PC, Itch.io"),
                )
                GAMERPOWER_LOOT_URL -> "[]"
                STEAM_GAMES_URL, STEAM_DLC_URL -> STEAM_EMPTY
                "https://example.com/1" -> """<span itemprop="price">$3.00 USD</span>"""
                "https://example.com/2" -> """<span class="sale_rate">100%</span>"""
                "https://example.com/3" -> throw HttpStatusException(503)
                else -> error("URL inattendue : $url")
            }
        }
        val result = runBlocking { GameSources(http).fetchAll(NOW) }
        assertEquals(listOf("Offert", "Injoignable"), result.games.map { it.title })
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `une liste gamerpower en panne met toute la source en panne`() {
        val result = runBlocking { GameSources(http()).fetchAll(NOW) }
        assertEquals(mapOf(Source.GAMERPOWER to SourceError.Http(500)), result.errors)
        assertFalse(result.answered(Source.GAMERPOWER))
        assertEquals(listOf("steam:App_9"), result.games.map { it.id })
    }

    @Test
    fun `isthereanydeal interroge seulement avec une cle, envoyee en en-tete`() {
        val headers = mutableListOf<Map<String, String>>()
        val result = runBlocking { GameSources(http(headers = headers)) { "cle-secrete" }.fetchAll(NOW) }
        assertTrue(Source.ITAD in result.queried)
        assertTrue(result.games.any { it.id == "itad:g16541" })
        assertTrue(headers.count { it == mapOf(ITAD_KEY_HEADER to "cle-secrete") } == 2)
        assertTrue(headers.filter { ITAD_KEY_HEADER in it }.size == 2) // la clé ne part que chez IsThereAnyDeal

        val failing = runBlocking { GameSources(http(itadFails = true)) { "cle" }.fetchAll(NOW) }
        assertEquals(SourceError.Http(403), failing.errors[Source.ITAD])
        assertFalse(failing.allFailed)
    }

    @Test
    fun `toutes les sources interrogees en panne`() {
        val result = runBlocking { GameSources({ _, _ -> throw HttpStatusException(503) }).fetchAll(NOW) }
        assertTrue(result.allFailed) // IsThereAnyDeal, sans clé, ne compte pas
        assertEquals(Source.entries.toSet() - Source.ITAD, result.errors.keys)
    }
}
