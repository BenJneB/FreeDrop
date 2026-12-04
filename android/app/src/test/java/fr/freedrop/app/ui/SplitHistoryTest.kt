package fr.freedrop.app.ui

import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import org.junit.Assert.assertEquals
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
    ) = GameEntity(
        id = id, title = id, source = Source.GAMERPOWER, store = Store.STEAM, url = "https://example.com", imageUrl = null,
        startsAt = startsAt?.let(Instant::parse), endsAt = endsAt?.let(Instant::parse),
        firstSeenAt = now, lastSeenAt = Instant.parse(lastSeenAt), available = available,
        claimed = claimed, dismissed = dismissed,
    )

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
