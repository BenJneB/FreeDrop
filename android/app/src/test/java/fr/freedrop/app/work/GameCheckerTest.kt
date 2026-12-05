package fr.freedrop.app.work

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.db.AppDatabase
import fr.freedrop.app.data.db.CheckOrigin
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.GAMERPOWER_LOOT_URL
import fr.freedrop.app.data.source.GAMERPOWER_URL
import fr.freedrop.app.data.source.STEAM_DLC_URL
import fr.freedrop.app.data.source.STEAM_EMPTY
import fr.freedrop.app.data.source.STEAM_GAMES_URL
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.HttpStatusException
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import fr.freedrop.app.data.source.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Une vérification complète (sources → base → notifications), avec une vraie base en mémoire, de vrais réglages
 * et un faux [GameNotifier]. Epic est en panne ; GamerPower renvoie les offres de [offers].
 */
@RunWith(RobolectricTestRunner::class)
class GameCheckerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val settings by lazy {
        AppSettings(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("test.preferences_pb") })
    }

    private var now = Instant.parse("2026-12-04T10:00:00Z")
    private val clock = { now }

    /** Offres renvoyées par GamerPower : titre → boutique, et fin de l'offre (null : « N/A »). */
    private var offers = mapOf<String, Pair<String, Instant?>>()

    /** Liste « objets » de GamerPower (DLC). */
    private var lootJson = "[]"

    private val notifier = FakeNotifier()
    private val checker by lazy {
        val sources = GameSources({ url, _ ->
            when (url) {
                GAMERPOWER_URL -> gamerPowerJson()
                GAMERPOWER_LOOT_URL -> lootJson
                STEAM_GAMES_URL, STEAM_DLC_URL -> STEAM_EMPTY
                else -> throw HttpStatusException(503) // Epic
            }
        })
        val repository = GameRepository(db.gameDao(), sources, db.checkLogDao(), settings.prefs, clock)
        GameChecker(repository, notifier, settings, clock)
    }

    @After
    fun tearDown() {
        db.close()
        scope.cancel()
    }

    private fun gamerPowerJson(): String = offers.entries.mapIndexed { i, (title, offer) ->
        val (platform, end) = offer
        val endDate = end?.let { DATE.format(it.atOffset(ZoneOffset.UTC)) } ?: "N/A"
        """{"id": ${i + 1}, "title": "$title", "platforms": "PC, $platform", "status": "Active",
           "end_date": "$endDate", "open_giveaway_url": "https://example.com/$i"}"""
    }.joinToString(prefix = "[", postfix = "]")

    /** Une vérification a déjà eu lieu : la suivante n'est plus la toute première (silencieuse). */
    private fun notFirstCheck() = runBlocking { settings.recordCheck(now - Duration.ofDays(1), background = false) }

    private fun check(origin: CheckOrigin = CheckOrigin.PULL) = runBlocking { checker.check(origin) }

    private fun journal() = runBlocking { db.checkLogDao().observeAll().first() }

    private fun stored(): Map<String, GameEntity> = runBlocking { db.gameDao().getAll().associateBy { it.title } }

    @Test
    fun `un nouveau jeu est annonce une seule fois`() {
        notFirstCheck()
        offers = mapOf("Jeu A" to ("Steam" to null))
        check()
        check()
        assertEquals(listOf("Jeu A" to false), notifier.shown)
        assertTrue(stored().getValue("Jeu A").notified)
    }

    @Test
    fun `boutique non suivie - marque sans notification, meme une fois recochee`() = runBlocking {
        notFirstCheck()
        settings.setStoreFollowed(Store.GOG, false)
        offers = mapOf("Jeu Steam" to ("Steam" to null), "Jeu GOG" to ("GOG" to null))
        check()
        assertEquals(listOf("Jeu Steam" to false), notifier.shown)
        assertTrue(stored().getValue("Jeu GOG").notified)

        settings.setStoreFollowed(Store.GOG, true)
        check()
        assertEquals(listOf("Jeu Steam" to false), notifier.shown)
    }

    @Test
    fun `toute premiere verification silencieuse`() {
        offers = mapOf("Jeu A" to ("Steam" to null))
        check()
        assertEquals(emptyList<Pair<String, Boolean>>(), notifier.shown)
        assertTrue(stored().getValue("Jeu A").notified)

        offers = offers + ("Jeu B" to ("Steam" to null))
        check()
        assertEquals(listOf("Jeu B" to false), notifier.shown) // les vérifications suivantes notifient
    }

    @Test
    fun `rappel quand la fin approche, une seule fois`() {
        notFirstCheck()
        offers = mapOf("Jeu A" to ("Steam" to now + Duration.ofHours(30)))
        check()
        assertEquals(listOf("Jeu A" to false), notifier.shown)

        now += Duration.ofHours(10) // fin dans 20 h
        check()
        check()
        assertEquals(listOf("Jeu A" to false, "Jeu A" to true), notifier.shown)
    }

    @Test
    fun `jeu annonce moins de 24 h avant la fin - pas de rappel en plus`() {
        notFirstCheck()
        offers = mapOf("Jeu A" to ("Steam" to now + Duration.ofHours(5)))
        check()
        now += Duration.ofHours(1)
        check()
        assertEquals(listOf("Jeu A" to false), notifier.shown)
    }

    @Test
    fun `affichage interrompu - seuls les jeux montres sont marques`() {
        notFirstCheck()
        offers = mapOf("Jeu A" to ("Steam" to null), "Jeu B" to ("Steam" to null), "Jeu C" to ("Steam" to null))
        notifier.failAfter = 1
        try {
            check()
            fail("l'erreur d'affichage doit remonter")
        } catch (_: IllegalStateException) {
        }
        val shownFirst = notifier.shown.map { it.first }
        assertEquals(1, shownFirst.size)
        assertEquals(shownFirst.toSet(), stored().values.filter { it.notified }.map { it.title }.toSet())

        notifier.failAfter = null
        check()
        assertEquals(setOf("Jeu A", "Jeu B", "Jeu C"), notifier.shown.map { it.first }.toSet())
        assertEquals(3, notifier.shown.size) // aucun jeu montré deux fois
    }

    @Test
    fun `notifications bloquees - rien n'est marque, annonce une fois autorisees`() = runBlocking {
        notFirstCheck()
        offers = mapOf("Jeu A" to ("Steam" to null))
        notifier.allowed = false
        check()
        assertEquals(false, stored().getValue("Jeu A").notified)

        notifier.allowed = true
        checker.notifyPending()
        assertEquals(listOf("Jeu A" to false), notifier.shown)
    }

    @Test
    fun `journal - origine, source en panne et nouveaux jeux de chaque verification`() {
        notFirstCheck()
        offers = mapOf("Jeu A" to ("Steam" to null), "Jeu B" to ("GOG" to null))
        check(CheckOrigin.BACKGROUND)
        now += Duration.ofHours(1)
        offers = offers + ("Jeu C" to ("Steam" to null))
        check(CheckOrigin.OPEN)
        check(CheckOrigin.BUTTON)

        val entries = journal() // du plus récent au plus ancien
        assertEquals(listOf(CheckOrigin.BUTTON, CheckOrigin.OPEN, CheckOrigin.BACKGROUND), entries.map { it.origin })
        assertEquals(listOf(0, 1, 2), entries.map { it.newGames })
        assertEquals(now, entries.first().at)
        assertTrue(entries.all { it.errors == mapOf(Source.EPIC to SourceError.Http(503)) })
    }

    @Test
    fun `type de contenu non coche - marque sans notification`() = runBlocking {
        notFirstCheck()
        offers = mapOf("Jeu A" to ("Steam" to null))
        lootJson = """[{"id": 99, "title": "Pack Steam Giveaway", "platforms": "PC, Steam", "type": "DLC",
            "status": "Active", "open_giveaway_url": "https://example.com/99"}]"""
        check()
        assertEquals(listOf("Jeu A" to false), notifier.shown)
        assertTrue(stored().getValue("Pack").notified)
    }

    @Test
    fun `rappel prime gaming - une fois par mois, seulement s'il est active`() = runBlocking {
        notFirstCheck()
        check()
        assertEquals(0, notifier.primeReminders)
        settings.setPrimeReminder(true)
        check()
        check()
        assertEquals(1, notifier.primeReminders)
        now = Instant.parse("2027-01-01T10:00:00Z")
        check()
        assertEquals(2, notifier.primeReminders)
    }

    @Test
    fun `source en panne depuis 24 h - une notification par panne`() = runBlocking {
        checker.check(CheckOrigin.BACKGROUND) // Epic en panne : début de la panne
        now += Duration.ofHours(23)
        checker.check(CheckOrigin.BACKGROUND)
        assertEquals(emptyList<List<Source>>(), notifier.sourcesDown)

        now += Duration.ofHours(2)
        notifier.allowed = false // sans permission : retentée à la vérification suivante
        checker.check(CheckOrigin.BACKGROUND)
        notifier.allowed = true
        checker.check(CheckOrigin.BACKGROUND)
        now += Duration.ofHours(6)
        checker.check(CheckOrigin.BACKGROUND)
        assertEquals(listOf(listOf(Source.EPIC)), notifier.sourcesDown)
    }

    /** Note les notifications affichées : (titre, rappel). [failAfter] : échoue après ce nombre d'affichages. */
    private class FakeNotifier : GameNotifier {
        var allowed = true
        var failAfter: Int? = null
        val shown = mutableListOf<Pair<String, Boolean>>()

        override fun canNotify(channel: String) = allowed
        override suspend fun prepare(games: List<GameEntity>) = games.map { Prepared(it, image = null) }
        override fun show(item: Prepared, reminder: Boolean, grouped: Boolean) {
            failAfter?.let { check(shown.size < it) { "affichage impossible" } }
            shown += item.game.title to reminder
        }
        override fun showSummary(games: List<GameEntity>) = Unit
        override fun cancelOrphanSummary(removed: Collection<String>) = Unit
        var primeReminders = 0
        override fun notifyPrimeGaming(): Boolean = allowed.also { if (it) primeReminders++ }
        val sourcesDown = mutableListOf<List<Source>>()
        override fun notifySourcesDown(sources: List<Source>): Boolean = allowed.also { if (it) sourcesDown += sources }
    }

    private companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
