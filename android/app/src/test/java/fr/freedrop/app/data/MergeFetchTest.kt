package fr.freedrop.app.data

import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.FetchResult
import fr.freedrop.app.data.source.Game
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.data.source.Worth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MergeFetchTest {

    private val before = Instant.parse("2026-12-01T10:00:00Z")
    private val now = Instant.parse("2026-12-03T10:00:00Z")

    private fun game(id: String, title: String = id, startsAt: Instant? = null) =
        Game(id, sourceOf(id), title, Store.STEAM, "https://example.com/$id", null, startsAt, endsAt = null)

    private fun entity(id: String, available: Boolean = true) = GameEntity(
        id = id, source = sourceOf(id), title = "Ancien titre", store = Store.STEAM, url = "https://old", imageUrl = null,
        startsAt = null, endsAt = null, firstSeenAt = before, lastSeenAt = before, available = available,
        notified = true, claimed = true, dismissed = false, reminded = true,
    )

    @Test
    fun `nouveau jeu cree avec un etat local vierge`() {
        val rows = mergeFetch(emptyList(), FetchResult(listOf(game("gp:1")), emptyList()), now).rows
        val row = rows.single()
        assertEquals(now, row.firstSeenAt)
        assertTrue(row.available)
        assertFalse(row.notified || row.claimed || row.dismissed)
    }

    @Test
    fun `jeu deja connu mis a jour sans perdre son etat local`() {
        val rows = mergeFetch(listOf(entity("gp:1")), FetchResult(listOf(game("gp:1", "Nouveau")), emptyList()), now).rows
        val row = rows.single()
        assertEquals("Nouveau", row.title)
        assertEquals(before, row.firstSeenAt)
        assertEquals(now, row.lastSeenAt)
        assertTrue(row.notified && row.claimed && row.reminded)
    }

    @Test
    fun `note deja cherchee gardee`() {
        val existing = entity("gp:1").copy(rating = 87, ratingChecked = true)
        val row = mergeFetch(listOf(existing), FetchResult(listOf(game("gp:1")), emptyList()), now).rows.single()
        assertEquals(87, row.rating)
        assertTrue(row.ratingChecked)
    }

    @Test
    fun `correction de l'utilisateur gardee (jeu pas possede)`() {
        val existing = entity("gp:1").copy(owned = true, ownedRejected = true)
        val row = mergeFetch(listOf(existing), FetchResult(listOf(game("gp:1")), emptyList()), now).rows.single()
        assertTrue(row.ownedRejected)
    }

    @Test
    fun `prix et description recopies depuis la source`() {
        val fetched = game("gp:1").copy(worth = Worth("$4.99", 499, "USD"), description = "Un jeu.")
        val row = mergeFetch(listOf(entity("gp:1")), FetchResult(listOf(fetched), emptyList()), now).rows.single()
        assertEquals("$4.99", row.worth)
        assertEquals(499L, row.worthCents)
        assertEquals("USD", row.currency)
        assertEquals("Un jeu.", row.description)
    }

    @Test
    fun `jeu absent d'une source qui a repondu n'est plus propose`() {
        val rows = mergeFetch(listOf(entity("gp:1")), FetchResult(emptyList(), emptyList()), now).rows
        assertFalse(rows.single().available)
    }

    @Test
    fun `source en panne ne retire pas ses jeux`() {
        val result = FetchResult(listOf(game("epic:9:x")), emptyList(), mapOf(Source.GAMERPOWER to SourceError.Http(503)))
        val rows = mergeFetch(listOf(entity("gp:1")), result, now).rows
        assertEquals(listOf("epic:9:x"), rows.map { it.id }) // gp:1 n'est pas touché
    }

    // --- Plusieurs sources pour une même offre (V6) ---

    /** Ligne encore proposée, notifiée mais pas récupérée, au titre [title]. */
    private fun shown(id: String, title: String) =
        entity(id).copy(title = title, claimed = false, firstSeenAt = before)

    @Test
    fun `offre reprise par une source prioritaire - etat repris, ancienne ligne retiree, pas un nouveau jeu`() {
        // GamerPower proposait le jeu ; Steam direct le propose maintenant (le dédoublonnage a écarté GamerPower).
        val merge = mergeFetch(listOf(shown("gp:1", "Doom Eternal")), FetchResult(listOf(game("steam:App_1", "DOOM™ Eternal")), emptyList()), now)
        val byId = merge.rows.associateBy { it.id }
        assertTrue(byId.getValue("steam:App_1").notified) // pas de seconde notification
        assertEquals(before, byId.getValue("steam:App_1").firstSeenAt)
        // Supprimée, pas « plus proposée » : sinon le jeu en cours apparaîtrait aussi dans « Terminés ».
        assertEquals(listOf("gp:1"), merge.deletedIds)
        assertFalse("gp:1" in byId)
        assertEquals(0, merge.newGames)
    }

    @Test
    fun `offre recuperee reprise par une source prioritaire - pas deux fois dans Recuperes`() {
        val merge = mergeFetch(listOf(shown("gp:1", "Doom Eternal").copy(claimed = true)), FetchResult(listOf(game("steam:App_1", "Doom Eternal")), emptyList()), now)
        assertTrue(merge.rows.single().claimed)
        assertEquals(listOf("gp:1"), merge.deletedIds)
    }

    @Test
    fun `ancienne ligne terminee d'une offre de nouveau proposee - supprimee sauf si recuperee`() {
        val existing = listOf(
            shown("gp:1", "Doom Eternal").copy(available = false),
            shown("gp:2", "Doom Eternal").copy(available = false, claimed = true), // historique gardé
            shown("gp:3", "Autre jeu").copy(available = false), // pas de nouveau : reste dans « Terminés »
        )
        val merge = mergeFetch(existing, FetchResult(listOf(game("steam:App_1", "Doom Eternal")), emptyList()), now)
        assertEquals(listOf("gp:1"), merge.deletedIds)
    }

    @Test
    fun `ancienne ligne remplacee retiree meme si sa source est en panne`() {
        val result = FetchResult(
            listOf(game("steam:App_1", "Doom Eternal")), emptyList(), mapOf(Source.GAMERPOWER to SourceError.Timeout),
        )
        val merge = mergeFetch(listOf(shown("gp:1", "Doom Eternal")), result, now)
        assertEquals(listOf("gp:1"), merge.deletedIds)
        assertTrue(merge.rows.single { it.id == "steam:App_1" }.available)
    }

    @Test
    fun `source prioritaire en panne - le doublon d'une source moins prioritaire n'est pas repris`() {
        // Steam est en panne : sa ligne reste proposée ; GamerPower renvoie le même jeu, qu'il ne faut pas réafficher.
        val existing = listOf(shown("steam:App_1", "Doom Eternal"), shown("gp:1", "Doom Eternal").copy(available = false))
        val result = FetchResult(
            listOf(game("gp:1", "Doom Eternal")), emptyList(), mapOf(Source.STEAM to SourceError.Http(502)),
        )
        val rows = mergeFetch(existing, result, now).rows
        assertTrue(rows.none { it.id == "gp:1" && it.available })
        assertTrue(rows.none { it.id == "steam:App_1" }) // ni retirée ni modifiée
    }

    @Test
    fun `type de contenu et DRM-Free recopies`() {
        val fetched = game("gp:1").copy(kind = fr.freedrop.app.data.source.Kind.DLC, drmFree = true)
        val row = mergeFetch(emptyList(), FetchResult(listOf(fetched), emptyList()), now).rows.single()
        assertEquals(fr.freedrop.app.data.source.Kind.DLC, row.kind)
        assertTrue(row.drmFree)
    }

    @Test
    fun `date de recuperation gardee`() {
        val at = Instant.parse("2026-12-01T10:00:00Z")
        val existing = entity("gp:1").copy(claimed = true, claimedAt = at)
        val row = mergeFetch(listOf(existing), FetchResult(listOf(game("gp:1")), emptyList()), now).rows.single()
        assertEquals(at, row.claimedAt)
    }

    @Test
    fun `page de commande recopiee, et gardee si la source ne la donne plus`() {
        val fetched = game("epic:1").copy(claimUrl = "https://store.epicgames.com/purchase?offers=1-ns-1")
        assertEquals(fetched.claimUrl, mergeFetch(emptyList(), FetchResult(listOf(fetched), emptyList()), now).rows.single().claimUrl)
        val existing = entity("epic:1").copy(claimUrl = fetched.claimUrl)
        val row = mergeFetch(listOf(existing), FetchResult(listOf(game("epic:1")), emptyList()), now).rows.single()
        assertEquals(fetched.claimUrl, row.claimUrl)
    }

    @Test
    fun `jeux a venir enregistres avec leur date de debut`() {
        val start = Instant.parse("2026-12-10T16:00:00Z")
        val rows = mergeFetch(emptyList(), FetchResult(emptyList(), listOf(game("epic:2:s", startsAt = start))), now).rows
        assertEquals(start, rows.single().startsAt)
    }
}

/** Source d'après le préfixe d'un id de test (`epic:`, `gp:`). */
private fun sourceOf(id: String): Source = Source.entries.first { id.startsWith(it.idPrefix) }
