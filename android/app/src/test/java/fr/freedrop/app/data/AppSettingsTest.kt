package fr.freedrop.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.work.QuietHours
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
import java.time.Duration
import java.time.Instant

class AppSettingsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settingsStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("test.preferences_pb") }
    }
    private val settings by lazy { AppSettings(settingsStore) }
    private val secrets by lazy {
        Secrets(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("secrets.preferences_pb") })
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
        assertTrue(settings.prefs.first().follows(Store.STEAM))

        settings.setStoreFollowed(Store.STEAM, false)
        settings.setStoreFollowed(Store.GOG, false)
        settings.setStoreFollowed(Store.GOG, true)
        settings.setCheckIntervalHours(12)
        settings.setRemindersEnabled(false)

        val prefs = settings.prefs.first()
        assertEquals(setOf(Store.STEAM), prefs.hiddenStores)
        assertFalse(prefs.follows(Store.STEAM))
        assertTrue(prefs.follows(Store.GOG))
        assertEquals(12, prefs.checkIntervalHours)
        assertFalse(prefs.remindersEnabled)
    }

    @Test
    fun `petites boutiques et types de contenus`() = runBlocking {
        assertFalse(settings.prefs.first().follows(Store.ITCH))
        settings.setStoreFollowed(Store.ITCH, true)
        settings.setKindEnabled(Kind.DLC, true)
        settings.setKindEnabled(Kind.GAME, false)
        val prefs = settings.prefs.first()
        assertTrue(prefs.follows(Store.ITCH))
        assertEquals(setOf(Kind.DLC), prefs.kinds)

        settings.setStoreFollowed(Store.ITCH, false)
        assertFalse(settings.prefs.first().follows(Store.ITCH))
    }

    @Test
    fun `panne d'une source - signalee apres 24 h, une fois, sauf sans reseau`() = runBlocking {
        val start = Instant.parse("2026-12-04T06:00:00Z")
        val queried = setOf(Source.EPIC, Source.STEAM, Source.GAMERPOWER)
        settings.recordSources(start, queried, mapOf(Source.EPIC to SourceError.Http(503), Source.STEAM to SourceError.NoNetwork))
        // Aucune source n'a répondu : sans doute le réseau, la panne de GamerPower ne commence pas là.
        settings.recordSources(start, queried, queried.associateWith { SourceError.Timeout }, allFailed = true)
        val later = start + Duration.ofHours(24)
        assertEquals(listOf(Source.EPIC), settings.sourcesToAlert(later, queried))
        assertEquals(emptyList<Source>(), settings.sourcesToAlert(later, setOf(Source.STEAM))) // pas interrogée

        settings.setSourcesAlerted(listOf(Source.EPIC))
        assertEquals(emptyList<Source>(), settings.sourcesToAlert(later, queried))
        // Une réponse clôt la panne : la suivante sera signalée à son tour.
        settings.recordSources(later, queried, emptyMap())
        settings.recordSources(later, queried, mapOf(Source.EPIC to SourceError.Timeout))
        assertEquals(emptyList<Source>(), settings.sourcesToAlert(later + Duration.ofHours(23), queried))
        assertEquals(listOf(Source.EPIC), settings.sourcesToAlert(later + Duration.ofHours(24), queried))
    }

    @Test
    fun `etat des sources - derniere reponse gardee pendant une panne`() = runBlocking {
        val first = Instant.parse("2026-12-04T06:00:00Z")
        val second = Instant.parse("2026-12-04T12:00:00Z")
        settings.recordSources(first, setOf(Source.EPIC, Source.STEAM), emptyMap())
        settings.recordSources(second, setOf(Source.EPIC, Source.STEAM), mapOf(Source.STEAM to SourceError.Timeout))

        val status = settings.sourceStatus.first()
        assertEquals(SourceStatus(second, null), status[Source.EPIC])
        assertEquals(SourceStatus(first, SourceError.Timeout), status[Source.STEAM])
        assertEquals(SourceStatus(), status[Source.ITAD]) // jamais interrogée
    }

    @Test
    fun `boutons de la barre - Epic Prime Ubisoft par defaut, choix garde dans l'ordre, 3 au plus`() = runBlocking {
        assertEquals(listOf(Store.EPIC, Store.AMAZON, Store.UBISOFT), settings.barStores.first())
        settings.setBarStores(listOf(Store.STEAM, Store.EPIC, Store.GOG, Store.ITCH))
        assertEquals(listOf(Store.STEAM, Store.EPIC, Store.GOG), settings.barStores.first())
        settings.setBarStores(emptyList())
        assertEquals(emptyList<Store>(), settings.barStores.first())
    }

    @Test
    fun `cle isthereanydeal saisie puis effacee, dans les secrets`() = runBlocking {
        assertEquals(null, secrets.itadKey.first())
        secrets.setItadKey("  abc  ")
        assertEquals("abc", secrets.itadKey.first())
        secrets.setItadKey("")
        assertEquals(null, secrets.itadKey.first())
    }

    @Test
    fun `cle isthereanydeal rangee avant W6 dans les reglages deplacee dans les secrets`() = runBlocking {
        settingsStore.edit { it[stringPreferencesKey("itad_api_key")] = "ancienne" }
        assertEquals("ancienne", settings.legacyItadKey())
        secrets.moveItadKeyFrom(settings)
        assertEquals("ancienne", secrets.itadKey.first())
        assertEquals(null, settings.legacyItadKey())
        // Une clé déjà dans les secrets n'est pas écrasée par une ancienne restée en place.
        settingsStore.edit { it[stringPreferencesKey("itad_api_key")] = "plus-ancienne" }
        secrets.moveItadKeyFrom(settings)
        assertEquals("ancienne", secrets.itadKey.first())
        assertEquals(null, settings.legacyItadKey())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `frequence non proposee refusee`(): Unit = runBlocking {
        settings.setCheckIntervalHours(1)
    }

    @Test
    fun `seuil de note et mots exclus enregistres`() = runBlocking {
        settings.setMinRating(80)
        settings.addKeyword(" Demo ")
        settings.addKeyword("demo") // déjà là, à la casse près
        settings.addKeyword("Soundtrack")
        settings.addKeyword("  ")
        var prefs = settings.prefs.first()
        assertEquals(80, prefs.minRating)
        assertEquals(setOf("Demo", "Soundtrack"), prefs.excludedKeywords)

        settings.setMinRating(null)
        settings.removeKeyword("Demo")
        prefs = settings.prefs.first()
        assertEquals(null, prefs.minRating)
        assertEquals(setOf("Soundtrack"), prefs.excludedKeywords)
    }

    @Test
    fun `rappel, heures calmes et resume enregistres`() = runBlocking {
        var prefs = settings.prefs.first()
        assertEquals(24, prefs.reminderHours)
        assertEquals(null, prefs.quiet)
        assertEquals(false, prefs.digestEnabled)

        settings.setReminderHours(6)
        settings.setQuietHours(enabled = true, start = 23, end = 7)
        settings.setDigest(enabled = true, hour = 19)
        prefs = settings.prefs.first()
        assertEquals(Duration.ofHours(6), prefs.remindBefore)
        assertEquals(QuietHours(23, 7), prefs.quiet)
        assertEquals(19, prefs.digestHour)

        // Désactivées, les heures calmes gardent leur plage ; une plage vide vaut « pas d'heures calmes ».
        settings.setQuietHours(enabled = false, start = 23, end = 7)
        assertEquals(23, settings.prefs.first().quietStart)
        assertEquals(null, settings.prefs.first().quiet)
        settings.setQuietHours(enabled = true, start = 5, end = 5)
        assertEquals(null, settings.prefs.first().quiet)
    }

    @Test
    fun `reactiver le resume repart de zero`() = runBlocking {
        settings.setDigest(enabled = true, hour = 18)
        settings.setDigestShownAt(Instant.parse("2026-12-04T18:00:00Z"))
        settings.setDigest(enabled = true, hour = 20) // changement d'heure : on garde
        assertEquals(Instant.parse("2026-12-04T18:00:00Z"), settings.digestShownAt())
        settings.setDigest(enabled = false, hour = 20)
        settings.setDigest(enabled = true, hour = 20)
        assertEquals(null, settings.digestShownAt())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `delai de rappel non propose refuse`(): Unit = runBlocking {
        settings.setReminderHours(12)
    }
}
