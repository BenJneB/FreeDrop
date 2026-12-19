package fr.freedrop.app.ui

import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SplitHistoryTest {

    private val now = Instant.parse("2026-12-03T10:00:00Z")

    private fun entity(
        id: String,
        endsAt: String? = null,
        startsAt: String? = null,
        available: Boolean = true,
        claimed: Boolean = false,
        dismissed: Boolean = false,
        lastSeenAt: String = "2026-12-03T10:00:00Z",
        worthCents: Long? = null,
        currency: String? = null,
        owned: Boolean = false,
        store: Store = Store.STEAM,
    ) = GameEntity(
        id = id, title = id, source = Source.GAMERPOWER, store = store, url = "https://example.com", imageUrl = null,
        startsAt = startsAt?.let(Instant::parse), endsAt = endsAt?.let(Instant::parse),
        firstSeenAt = now, lastSeenAt = Instant.parse(lastSeenAt), available = available,
        claimed = claimed, dismissed = dismissed, worthCents = worthCents, currency = currency, owned = owned,
    )

    @Test
    fun `filtre par boutique - toutes les sections et le total, boutiques presentes seulement`() {
        val history = splitHistory(
            listOf(
                entity("epic-recupere", claimed = true, worthCents = 3999, currency = "USD", store = Store.EPIC),
                entity("steam-recupere", claimed = true, worthCents = 999, currency = "EUR"),
                entity("epic-ignore", dismissed = true, store = Store.EPIC),
                entity("gog-termine", available = false, store = Store.GOG),
            ),
            now,
        )
        assertEquals(listOf(Store.EPIC, Store.STEAM, Store.GOG), history.stores) // ordre de Store
        val epic = history.filteredBy(Store.EPIC)
        assertEquals(listOf("epic-recupere"), epic.claimed.map { it.id })
        assertEquals(listOf("epic-ignore"), epic.dismissed.map { it.id })
        assertTrue(epic.ended.isEmpty() && epic.owned.isEmpty())
        assertEquals(Savings(mapOf("EUR" to 3999L), approximate = true), epic.saved)
        assertEquals(Savings(mapOf("EUR" to 999L), approximate = false), history.filteredBy(Store.STEAM).saved)
        assertEquals(history, history.filteredBy(null))
    }

    @Test
    fun `annuler propose tant que la date de fin n'est pas passee`() {
        assertTrue(entity("en-cours", endsAt = "2026-12-10T10:00:00Z", claimed = true).canUnclaim(now))
        assertTrue(entity("sans-fin", claimed = true).canUnclaim(now))
        assertTrue(entity("retire-par-la-source", available = false, claimed = true).canUnclaim(now))
        assertFalse(entity("expire", endsAt = "2026-12-01T10:00:00Z", claimed = true).canUnclaim(now))
    }

    @Test
    fun `jeux possedes - dans leur section seulement, sauf s'ils ont ete recuperes`() {
        val history = splitHistory(
            listOf(
                entity("en-cours", owned = true),
                entity("ignore", owned = true, dismissed = true),
                entity("termine", owned = true, available = false),
                entity("recupere", owned = true, claimed = true, worthCents = 999, currency = "EUR"),
            ),
            now,
        )
        assertEquals(listOf("en-cours", "ignore", "termine"), history.owned.map { it.id }.sorted())
        assertEquals(listOf("recupere"), history.claimed.map { it.id })
        assertTrue(history.dismissed.isEmpty() && history.ended.isEmpty())
        assertFalse(history.isEmpty())
    }

    @Test
    fun `total economise en euros, dollars comptes un pour un, autre devise a part, recuperes seulement`() {
        val history = splitHistory(
            listOf(
                entity("a", claimed = true, worthCents = 1999, currency = "USD"),
                entity("b", claimed = true, worthCents = 1999, currency = "EUR"),
                entity("c", claimed = true, worthCents = 6496, currency = "EUR", available = false),
                entity("d", claimed = true, worthCents = 1298, currency = "USD"),
                entity("e", claimed = true, worthCents = 500, currency = "GBP"),
                entity("sans-valeur", claimed = true),
                entity("non-recupere", worthCents = 9999, currency = "EUR"),
                entity("ignore", dismissed = true, worthCents = 9999, currency = "EUR"),
            ),
            now,
        )
        assertEquals(listOf("EUR" to 11792L, "GBP" to 500L), history.saved.totals.toList())
        assertTrue(history.saved.approximate)
    }

    @Test
    fun `total sans dollars exact`() {
        val saved = savings(listOf(entity("a", claimed = true, worthCents = 1999, currency = "EUR")))
        assertEquals(mapOf("EUR" to 1999L), saved.totals)
        assertFalse(saved.approximate)
    }

    @Test
    fun `montants formates selon la devise`() {
        // Les espaces des formats français varient selon la version de Java / Android (insécable ou fine).
        fun plain(text: String) = text.replace('\u00A0', ' ').replace('\u202F', ' ')
        assertEquals("84,95 €", plain(formatMoney(8495, "EUR")))
        assertEquals("1 234,50 €", plain(formatMoney(123450, "EUR")))
        assertEquals("5,00 XYZ", plain(formatMoney(500, "XYZ")))
    }

    @Test
    fun `recuperes, ignores et termines, du plus recent au plus ancien`() {
        val history = splitHistory(
            listOf(
                entity("en-cours", endsAt = "2026-12-10T00:00:00Z"),
                entity("recupere-ancien", endsAt = "2026-11-01T00:00:00Z", available = false, claimed = true),
                entity("recupere-en-cours", endsAt = "2026-12-10T00:00:00Z", claimed = true),
                entity("ignore-en-cours", endsAt = "2026-12-08T00:00:00Z", dismissed = true),
                entity("ignore-termine", endsAt = "2026-12-01T00:00:00Z", available = false, dismissed = true),
                entity("expire-pas-encore-retire", endsAt = "2026-12-02T00:00:00Z"),
                entity("retire-sans-fin", available = false, lastSeenAt = "2026-11-20T00:00:00Z"),
                entity("a-venir", startsAt = "2026-12-10T00:00:00Z", endsAt = "2026-12-17T00:00:00Z"),
                entity("a-venir-retire", startsAt = "2026-12-10T00:00:00Z", endsAt = "2026-12-17T00:00:00Z", available = false),
            ),
            now,
        )
        assertEquals(listOf("recupere-en-cours", "recupere-ancien"), history.claimed.map { it.id })
        assertEquals(listOf("ignore-en-cours"), history.dismissed.map { it.id })
        assertEquals(
            listOf("expire-pas-encore-retire", "ignore-termine", "retire-sans-fin"),
            history.ended.map { it.id },
        )
    }

    @Test
    fun `historique vide sans jeux termines ni marques`() {
        assertTrue(splitHistory(listOf(entity("en-cours")), now).isEmpty())
    }
}
