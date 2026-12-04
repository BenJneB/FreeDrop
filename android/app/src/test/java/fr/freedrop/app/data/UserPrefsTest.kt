package fr.freedrop.app.data

import fr.freedrop.app.data.db.GameEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class UserPrefsTest {

    private val now = Instant.parse("2026-12-04T10:00:00Z")
    private val prefs = UserPrefs(hiddenStores = setOf("GOG"))

    private fun game(store: String, claimed: Boolean = false) = GameEntity(
        id = "$store-$claimed", title = "Jeu", store = store, url = "https://example.com", imageUrl = null,
        startsAt = null, endsAt = null, firstSeenAt = now, lastSeenAt = now, available = false, claimed = claimed,
    )

    @Test
    fun `historique - boutique suivie, tout est montre`() {
        assertTrue(prefs.showsInHistory(game("Steam")))
        assertTrue(prefs.showsInHistory(game("Steam", claimed = true)))
    }

    @Test
    fun `historique - boutique decochee, seuls les jeux recuperes restent`() {
        assertFalse(prefs.showsInHistory(game("GOG")))
        assertTrue(prefs.showsInHistory(game("GOG", claimed = true)))
    }
}
