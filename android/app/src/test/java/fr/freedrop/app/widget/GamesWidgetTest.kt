package fr.freedrop.app.widget

import android.content.Context
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasText
import androidx.test.core.app.ApplicationProvider
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.ui.remainingText
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Duration
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class GamesWidgetTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val now = Instant.parse("2026-12-04T10:00:00Z")

    private fun game(id: String, store: Store, endsAt: Instant?) = GameEntity(
        id = id, title = id, source = Source.GAMERPOWER, store = store, url = "https://example.com/$id",
        imageUrl = null, startsAt = null, endsAt = endsAt, firstSeenAt = now, lastSeenAt = now, available = true,
    )

    @Test
    fun `chaque jeu affiche son titre, sa boutique en court et le temps restant`() = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable {
            WidgetContent(
                listOf(
                    game("Jeu Epic", Store.EPIC, now + Duration.ofDays(3) + Duration.ofHours(2)),
                    game("Jeu Steam", Store.STEAM, null),
                ),
                now,
            )
        }
        onNode(hasText("FreeDrop")).assertExists()
        onNode(hasText("2 jeux")).assertExists()
        onNode(hasText("Jeu Epic")).assertExists()
        onNode(hasText("Epic · encore 3 j")).assertExists()
        onNode(hasText("Steam · date de fin inconnue")).assertExists()
    }

    @Test
    fun `liste vide et chargement ont leur message`() {
        runGlanceAppWidgetUnitTest {
            setContext(context)
            provideComposable { WidgetContent(emptyList(), now) }
            onNode(hasText("Aucun jeu gratuit en ce moment.")).assertExists()
            onNode(hasText("jeux")).assertDoesNotExist()
        }
        runGlanceAppWidgetUnitTest {
            setContext(context)
            provideComposable { WidgetContent(null, now) }
            onNode(hasText("Chargement…")).assertExists()
        }
    }

    @Test
    fun `un seul jeu est au singulier`() = runGlanceAppWidgetUnitTest {
        setContext(context)
        provideComposable { WidgetContent(listOf(game("Seul", Store.GOG, null)), now) }
        onNode(hasText("1 jeu")).assertExists()
    }

    @Test
    fun `temps restant en jours, en heures, puis bientot`() {
        val res = context.resources
        assertEquals("encore 2 j", remainingText(res, now + Duration.ofHours(50), now))
        assertEquals("encore 5 h", remainingText(res, now + Duration.ofMinutes(5 * 60 + 30), now))
        assertEquals("se termine bientôt", remainingText(res, now + Duration.ofMinutes(40), now))
        assertEquals("date de fin inconnue", remainingText(res, null, now))
    }
}
