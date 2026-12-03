package fr.freedrop.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class AppSettingsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        AppSettings(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("test.preferences_pb") })
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `assistant a faire tant qu'il n'est pas termine`() = runBlocking {
        assertFalse(settings.onboardingDone.first())
        settings.setOnboardingDone()
        assertTrue(settings.onboardingDone.first())
    }

    @Test
    fun `une verification de l'appli ne compte pas comme verification en arriere-plan`() = runBlocking {
        assertEquals(CheckTimes(), settings.checkTimes.first())

        val background = Instant.parse("2026-12-03T06:00:00Z")
        settings.recordCheck(background, background = true)
        assertEquals(CheckTimes(any = background, background = background), settings.checkTimes.first())

        val inApp = Instant.parse("2026-12-03T10:00:00Z")
        settings.recordCheck(inApp, background = false)
        assertEquals(CheckTimes(any = inApp, background = background), settings.checkTimes.first())
    }

    @Test
    fun `reglages par defaut puis modifies`() = runBlocking {
        assertEquals(UserPrefs(), settings.prefs.first())
        assertTrue(settings.prefs.first().follows("Steam"))

        settings.setStoreFollowed("Steam", false)
        settings.setStoreFollowed("GOG", false)
        settings.setStoreFollowed("GOG", true)
        settings.setCheckIntervalHours(12)
        settings.setRemindersEnabled(false)

        val prefs = settings.prefs.first()
        assertEquals(setOf("Steam"), prefs.hiddenStores)
        assertFalse(prefs.follows("Steam"))
        assertTrue(prefs.follows("GOG"))
        assertEquals(12, prefs.checkIntervalHours)
        assertFalse(prefs.remindersEnabled)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `frequence non proposee refusee`(): Unit = runBlocking {
        settings.setCheckIntervalHours(1)
    }
}
