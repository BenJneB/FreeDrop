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

    @Test
    fun `jeux a venir enregistres avec leur date de debut`() {
        val start = Instant.parse("2026-12-10T16:00:00Z")
        val rows = mergeFetch(emptyList(), FetchResult(emptyList(), listOf(game("epic:2:s", startsAt = start))), now).rows
        assertEquals(start, rows.single().startsAt)
    }
}

/** Source d'après le préfixe d'un id de test (`epic:`, `gp:`). */
private fun sourceOf(id: String): Source = Source.entries.first { id.startsWith(it.idPrefix) }
