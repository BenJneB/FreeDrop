package fr.freedrop.app.ui

import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class StatsTest {

    private val now = Instant.parse("2026-12-11T10:00:00Z")

    private fun game(
        id: String,
        cents: Long?,
        currency: String? = "EUR",
        store: Store = Store.STEAM,
        claimedAt: String? = "2026-12-05T10:00:00Z",
        claimed: Boolean = true,
        firstSeenAt: String = "2026-01-01T10:00:00Z",
    ) = GameEntity(
        id = id, title = id, source = Source.GAMERPOWER, store = store, url = "https://example.com", imageUrl = null,
        startsAt = null, endsAt = null, firstSeenAt = Instant.parse(firstSeenAt), lastSeenAt = now, available = true,
        claimed = claimed, worthCents = cents, currency = currency, claimedAt = claimedAt?.let(Instant::parse),
    )

    private val games = listOf(
        game("A", 1999),
        game("B", 500, currency = "USD", store = Store.EPIC, claimedAt = "2026-11-20T10:00:00Z"),
        game("C", 300, currency = "GBP", store = Store.EPIC),
        game("D", null, store = Store.GOG),
        game("vieux", 1000, store = Store.EPIC, claimedAt = null, firstSeenAt = "2026-10-15T10:00:00Z"),
        game("trop-vieux", 700, claimedAt = "2025-11-30T10:00:00Z"),
        game("pas-recupere", 9999, claimed = false),
    )

    private val stats = stats(games, now, ZoneOffset.UTC)

    @Test
    fun `total egal a celui de l'historique`() {
        assertEquals(splitHistory(games, now).saved, stats.saved)
        assertEquals(6, stats.claimedCount)
    }

    @Test
    fun `douze mois, du plus ancien au mois en cours, date de recuperation sinon premiere apparition`() {
        assertEquals(12, stats.months.size)
        assertEquals(YearMonth.of(2026, 1), stats.months.first().month)
        assertEquals(YearMonth.of(2026, 12), stats.months.last().month)
        val byMonth = stats.months.associate { it.month to it.cents }
        assertEquals(1999L, byMonth[YearMonth.of(2026, 12)]) // la livre ne compte pas
        assertEquals(500L, byMonth[YearMonth.of(2026, 11)]) // dollars comptés comme des euros
        assertEquals(1000L, byMonth[YearMonth.of(2026, 10)])
        assertEquals(0L, byMonth[YearMonth.of(2026, 9)])
        assertNull(byMonth[YearMonth.of(2025, 11)]) // hors des 12 mois
    }

    @Test
    fun `par boutique, de la plus grosse economie a la plus petite, et plus belle economie`() {
        assertEquals(listOf(Store.STEAM to 2699L, Store.EPIC to 1500L), stats.byStore.map { it.store to it.cents })
        assertEquals("A", stats.best?.title)
    }

    @Test
    fun `aucun jeu recupere`() {
        val empty = stats(listOf(game("x", 100, claimed = false)), now, ZoneOffset.UTC)
        assertEquals(0, empty.claimedCount)
        assertEquals(12, empty.months.size)
        assertNull(empty.best)
    }
}
