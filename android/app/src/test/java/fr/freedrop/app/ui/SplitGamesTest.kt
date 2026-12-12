package fr.freedrop.app.ui

import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class SplitGamesTest {

    private val now = Instant.parse("2026-12-03T10:00:00Z")

    private fun entity(id: String, startsAt: String? = null, endsAt: String? = null, store: Store = Store.STEAM) = GameEntity(
        id = id, title = id, source = Source.GAMERPOWER, store = store, url = "https://example.com", imageUrl = null,
        startsAt = startsAt?.let(Instant::parse), endsAt = endsAt?.let(Instant::parse),
        firstSeenAt = now, lastSeenAt = now, available = true,
    )

    @Test
    fun `en cours tries par fin, a venir a part, expires ecartes`() {
        val state = splitGames(
            listOf(
                entity("sans-fin"),
                entity("fin-lointaine", endsAt = "2026-12-20T00:00:00Z"),
                entity("expire", endsAt = "2026-12-02T00:00:00Z"),
                entity("fin-proche", startsAt = "2026-11-26T16:00:00Z", endsAt = "2026-12-04T00:00:00Z"),
                entity("a-venir-2", startsAt = "2026-12-17T16:00:00Z", endsAt = "2026-12-24T16:00:00Z"),
                entity("a-venir-1", startsAt = "2026-12-10T16:00:00Z", endsAt = "2026-12-17T16:00:00Z"),
            ),
            now,
        )
        assertEquals(listOf("fin-proche", "fin-lointaine", "sans-fin"), state.current.map { it.id })
        assertEquals(listOf("a-venir-1", "a-venir-2"), state.upcoming.map { it.id })
    }

    @Test
    fun `barre du bas - boutiques avec offres, ordre de Store, nombre d'offres en cours`() {
        val state = splitGames(
            listOf(
                entity("indiegala", store = Store.INDIEGALA),
                entity("steam-1"),
                entity("steam-2"),
                entity("epic-a-venir", startsAt = "2026-12-10T16:00:00Z", store = Store.EPIC),
                entity("gog-expire", endsAt = "2026-12-02T00:00:00Z", store = Store.GOG),
            ),
            now,
        )
        assertEquals(listOf(Store.EPIC to 0, Store.STEAM to 2, Store.INDIEGALA to 1), state.barStores().toList())
        assertEquals(emptyMap<Store, Int>(), HomeState().barStores())
    }
}
