package fr.freedrop.app.data

import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class SelectToNotifyTest {

    private val now = Instant.parse("2026-12-03T10:00:00Z")

    private fun entity(id: String, startsAt: String? = null, endsAt: String? = null) = GameEntity(
        id = id, title = id, source = Source.GAMERPOWER, store = Store.STEAM, url = "https://example.com", imageUrl = null,
        startsAt = startsAt?.let(Instant::parse), endsAt = endsAt?.let(Instant::parse),
        firstSeenAt = now, lastSeenAt = now, available = true,
    )

    @Test
    fun `seuls les jeux en cours sont notifies, pas les jeux a venir ni expires`() {
        val selected = selectToNotify(
            listOf(
                entity("sans-dates"),
                entity("en-cours", startsAt = "2026-12-01T16:00:00Z", endsAt = "2026-12-08T16:00:00Z"),
                entity("a-venir", startsAt = "2026-12-10T16:00:00Z", endsAt = "2026-12-17T16:00:00Z"),
                entity("expire", endsAt = "2026-12-03T09:59:00Z"),
                entity("demarre-maintenant", startsAt = "2026-12-03T10:00:00Z"),
            ),
            now,
        )
        assertEquals(listOf("sans-dates", "en-cours", "demarre-maintenant"), selected.map { it.id })
    }

    @Test
    fun `rappel seulement pour les jeux en cours qui finissent dans les 24 h`() {
        val selected = selectToRemind(
            listOf(
                entity("sans-fin"),
                entity("dans-23h", endsAt = "2026-12-04T09:00:00Z"),
                entity("dans-24h-pile", endsAt = "2026-12-04T10:00:00Z"),
                entity("dans-25h", endsAt = "2026-12-04T11:00:00Z"),
                entity("expire", endsAt = "2026-12-03T10:00:00Z"),
                entity("a-venir-court", startsAt = "2026-12-03T12:00:00Z", endsAt = "2026-12-04T08:00:00Z"),
            ),
            now,
        )
        assertEquals(listOf("dans-23h", "dans-24h-pile"), selected.map { it.id })
    }
}
