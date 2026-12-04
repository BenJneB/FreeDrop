package fr.freedrop.app.data

import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class UserPrefsTest {

    private val now = Instant.parse("2026-12-04T10:00:00Z")
    private val prefs = UserPrefs(hiddenStores = setOf(Store.GOG))

    private fun game(store: Store, claimed: Boolean = false) = GameEntity(
        id = "$store-$claimed", source = Source.GAMERPOWER, title = "Jeu", store = store, url = "https://example.com", imageUrl = null,
        startsAt = null, endsAt = null, firstSeenAt = now, lastSeenAt = now, available = false, claimed = claimed,
    )

    @Test
    fun `historique - boutique suivie, tout est montre`() {
        assertTrue(prefs.showsInHistory(game(Store.STEAM)))
        assertTrue(prefs.showsInHistory(game(Store.STEAM, claimed = true)))
    }

    @Test
    fun `petites boutiques decochees par defaut et cochables, les autres suivies par defaut`() {
        val defaults = UserPrefs()
        assertTrue(defaults.follows(Store.STEAM))
        assertTrue(defaults.follows(Store.GOOGLE_PLAY))
        assertFalse(defaults.follows(Store.ITCH))
        assertFalse(defaults.follows(Store.OTHER))
        assertTrue(UserPrefs(shownStores = setOf(Store.ITCH)).follows(Store.ITCH))
    }

    @Test
    fun `types - jeux PC seuls par defaut`() {
        val defaults = UserPrefs()
        assertTrue(defaults.shows(game(Store.STEAM)))
        assertFalse(defaults.shows(game(Store.STEAM).copy(kind = Kind.DLC)))
        assertFalse(defaults.shows(game(Store.GOOGLE_PLAY).copy(kind = Kind.ANDROID)))
        assertTrue(UserPrefs(kinds = setOf(Kind.ANDROID)).shows(game(Store.GOOGLE_PLAY).copy(kind = Kind.ANDROID)))
        // Un DLC récupéré reste dans l'historique même si le type est décoché.
        assertTrue(defaults.showsInHistory(game(Store.STEAM, claimed = true).copy(kind = Kind.DLC)))
    }

    @Test
    fun `historique - boutique decochee, seuls les jeux recuperes restent`() {
        assertFalse(prefs.showsInHistory(game(Store.GOG)))
        assertTrue(prefs.showsInHistory(game(Store.GOG, claimed = true)))
    }
}
