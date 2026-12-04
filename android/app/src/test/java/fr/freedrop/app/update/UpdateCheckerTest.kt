package fr.freedrop.app.update

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import fr.freedrop.app.data.source.HttpStatusException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Duration
import java.time.Instant

private const val REPO = "proprio/depot"
private val RELEASE = requireNotNull(UpdateCheckerTest::class.java.getResource("/github-release.json")).readText()

class UpdateCheckerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val store by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("test.preferences_pb") }
    }

    /** Réponse de GitHub, modifiable entre deux appels ; [calls] compte les requêtes. */
    private var response: () -> String = { RELEASE }
    private var calls = 0
    private var now = Instant.parse("2026-12-04T12:00:00Z")

    private fun checker(currentVersionCode: Int = 41, enabled: Boolean = true) = UpdateChecker(
        store = store,
        get = { url, _ ->
            assertEquals("https://api.github.com/repos/$REPO/releases/latest", url)
            calls++
            response()
        },
        repository = REPO,
        currentVersionCode = currentVersionCode,
        enabled = enabled,
        clock = { now },
    )

    @After
    fun tearDown() = scope.cancel()

    // --- Lecture de la Release ---

    @Test
    fun `release lue - versionCode de la premiere ligne, nom du tag, lien de l'apk`() {
        assertEquals(
            AvailableUpdate(
                versionCode = 42,
                versionName = "0.2.42",
                apkUrl = "https://github.com/$REPO/releases/download/android-v0.2.42/freedrop-0.2.42.apk",
            ),
            parseRelease(RELEASE, REPO),
        )
    }

    @Test
    fun `release sans ligne versionCode ignoree (releases d'avant la v2)`() {
        assertNull(parseRelease(RELEASE.replace("versionCode: 42", "Appli Android"), REPO))
    }

    @Test
    fun `pre-version, apk absent ou hors du depot ignores`() {
        assertNull(parseRelease(RELEASE.replace("\"prerelease\": false", "\"prerelease\": true"), REPO))
        assertNull(parseRelease(RELEASE.replace("freedrop-0.2.42.apk\"", "freedrop-0.2.42.zip\""), REPO))
        assertNull(parseRelease(RELEASE, "autre/depot"))
    }

    // --- Recherche ---

    @Test
    fun `version plus recente proposee, puis plus rien une fois installee`() = runBlocking {
        assertEquals(42, checker().check()?.versionCode)
        assertEquals(42, checker().available.first()?.versionCode)
        assertNull(checker(currentVersionCode = 42).available.first())
    }

    @Test
    fun `meme version ou depot sans release - a jour, et l'ancienne proposition est effacee`() = runBlocking {
        checker().check()
        assertNull(checker(currentVersionCode = 42).check())
        response = { throw HttpStatusException(404) }
        assertNull(checker().check())
        assertNull(checker().available.first())
    }

    @Test(expected = HttpStatusException::class)
    fun `github en panne - erreur remontee`(): Unit = runBlocking {
        response = { throw HttpStatusException(503) }
        checker().check()
    }

    @Test
    fun `apk de developpement - ni requete ni proposition`() = runBlocking {
        val dev = checker(enabled = false)
        assertNull(dev.check())
        dev.checkIfDue { error("pas de notification") }
        assertEquals(0, calls)
    }

    // --- Arrière-plan ---

    @Test
    fun `une recherche par jour au plus et une seule notification par version`() = runBlocking {
        val notified = mutableListOf<Int>()
        val notify = { u: AvailableUpdate -> notified += u.versionCode; true }
        checker().checkIfDue(notify)
        now += Duration.ofHours(6)
        checker().checkIfDue(notify) // trop tôt : pas de requête
        assertEquals(1, calls)
        now += Duration.ofHours(18)
        checker().checkIfDue(notify) // nouvelle requête, même version : pas de 2e notification
        assertEquals(2, calls)
        assertEquals(listOf(42), notified)
    }

    @Test
    fun `notification non affichee - retentee a la recherche suivante`() = runBlocking {
        var shown = false
        checker().checkIfDue { shown }
        shown = true
        now += Duration.ofDays(1)
        var notified = 0
        checker().checkIfDue { notified++; true }
        assertEquals(1, notified)
    }

    @Test
    fun `version incompatible - plus de notification ni de bouton installer`() = runBlocking {
        checker().check()
        checker().markIncompatible(42)
        assertTrue(checker().available.first()!!.incompatible)
        now += Duration.ofDays(1)
        checker().checkIfDue { error("pas de notification") }
    }
}
