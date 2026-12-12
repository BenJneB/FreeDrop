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
import fr.freedrop.app.data.db.LibraryGame
import fr.freedrop.app.data.source.GAMERPOWER_LOOT_URL
import fr.freedrop.app.data.source.GAMERPOWER_URL
import fr.freedrop.app.data.source.STEAM_DLC_URL
import fr.freedrop.app.data.source.STEAM_EMPTY
import fr.freedrop.app.data.source.STEAM_GAMES_URL
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.HttpStatusException
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import fr.freedrop.app.data.source.SteamRatings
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
import java.net.URLEncoder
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

    /** Note Steam de chaque titre (% d'avis positifs) ; un titre absent n'a pas de note. */
    private var ratingsByTitle = mapOf<String, Int>()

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
        // Notes Steam : la recherche par titre renvoie l'appid « rang dans ratingsByTitle + 1 », puis sa note.
        val ratings = SteamRatings { url, _ ->
            val titles = ratingsByTitle.keys.toList()
            if ("storesearch" in url) {
                val title = titles.firstOrNull { URLEncoder.encode(it, "UTF-8") in url }
                if (title == null) "{}" else """{"items":[{"type":"app","name":"$title","id":${titles.indexOf(title) + 1}}]}"""
            } else {
                titles.mapIndexed { i, t ->
                    """{"id":${i + 1},"reviews":{"summary_filtered":{"review_count":100,"percent_positive":${ratingsByTitle[t]}}}}"""
                }.joinToString(prefix = """{"response":{"store_items":[""", postfix = "]}}")
            }
        }
        val repository = GameRepository(
            db.gameDao(), sources, db.checkLogDao(), settings.prefs, db.libraryDao(), clock, ratings = ratings,
        )
        GameChecker(repository, notifier, settings, clock, zone = { ZoneOffset.UTC }, scheduler = scheduler)
    }

    /** Passages programmés (W3) : le dernier de chaque type. */
    private val scheduler = object : NotifyScheduler {
        val runs = mutableMapOf<NotifyRun, Instant>()
        override fun schedule(run: NotifyRun, at: Instant) {
            runs[run] = at
        }
        override fun cancel(run: NotifyRun) {
            runs.remove(run)
        }
    }

    private fun at(time: String) = Instant.parse(time)

    private fun runScheduled(run: NotifyRun) = runBlocking { checker.runScheduled(run) }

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
    fun `recupere - date notee, effacee par Annuler, gardee par la verification suivante`() = runBlocking {
        notFirstCheck()
        offers = mapOf("Jeu A" to ("Steam" to null))
        check()
        val id = stored().getValue("Jeu A").id
        db.gameDao().setClaimed(listOf(id), true, now)
        now += Duration.ofHours(1)
        check()
        assertEquals(now - Duration.ofHours(1), stored().getValue("Jeu A").claimedAt)
        db.gameDao().setClaimed(listOf(id), false, now)
        assertEquals(null, stored().getValue("Jeu A").claimedAt)
    }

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
    fun `jeu deja dans la bibliotheque Steam - marque sans notification, rien a l'accueil`() = runBlocking {
        notFirstCheck()
        db.libraryDao().replaceAll(listOf(LibraryGame(220, "Jeu Possédé")))
        offers = mapOf("Jeu Possédé" to ("Steam" to null), "Jeu Neuf" to ("Steam" to null))
        check()
        assertEquals(listOf("Jeu Neuf" to false), notifier.shown)
        val owned = stored().getValue("Jeu Possédé")
        assertTrue(owned.owned && owned.notified)
    }

    @Test
    fun `seuil de note - jeu mal note affiche avec sa note mais pas notifie, jeu sans note notifie`() = runBlocking {
        notFirstCheck()
        settings.setMinRating(80)
        ratingsByTitle = mapOf("Jeu Moyen" to 60, "Jeu Excellent" to 95)
        offers = mapOf(
            "Jeu Moyen" to ("Steam" to null), "Jeu Excellent" to ("Steam" to null), "Jeu Obscur" to ("Steam" to null),
        )
        check()
        assertEquals(setOf("Jeu Excellent", "Jeu Obscur"), notifier.shown.map { it.first }.toSet())
        val moyen = stored().getValue("Jeu Moyen")
        assertEquals(60, moyen.rating)
        assertTrue(moyen.notified && moyen.ratingChecked)
        assertEquals(null, stored().getValue("Jeu Obscur").rating)
        assertTrue(db.gameDao().observeVisible().first().any { it.title == "Jeu Moyen" })
    }

    @Test
    fun `mot exclu - ni notifie ni affiche`() = runBlocking {
        notFirstCheck()
        settings.addKeyword("Soundtrack")
        offers = mapOf("Jeu A Soundtrack" to ("Steam" to null), "Jeu A" to ("Steam" to null))
        check()
        assertEquals(listOf("Jeu A" to false), notifier.shown)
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
    fun `heures calmes - jeu trouve a 3 h annonce a la fin de la plage, pas avant`() = runBlocking {
        notFirstCheck()
        settings.setQuietHours(enabled = true, start = 22, end = 8)
        now = at("2026-12-05T03:00:00Z")
        offers = mapOf("Jeu A" to ("Steam" to null))
        check(CheckOrigin.BACKGROUND)
        assertEquals(emptyList<Pair<String, Boolean>>(), notifier.shown)
        assertEquals(false, stored().getValue("Jeu A").notified)
        assertEquals(at("2026-12-05T08:00:00Z"), scheduler.runs[NotifyRun.QUIET_END])

        now = at("2026-12-05T07:59:00Z")
        check(CheckOrigin.BACKGROUND)
        assertEquals(emptyList<Pair<String, Boolean>>(), notifier.shown)

        now = at("2026-12-05T08:00:00Z")
        runScheduled(NotifyRun.QUIET_END)
        assertEquals(listOf("Jeu A" to false), notifier.shown)
        assertEquals(at("2026-12-06T08:00:00Z"), scheduler.runs[NotifyRun.QUIET_END])
    }

    @Test
    fun `heures calmes - fin pendant la plage, rappel juste avant la plage`() = runBlocking {
        notFirstCheck()
        settings.setQuietHours(enabled = true, start = 22, end = 8)
        settings.setReminderHours(6)
        now = at("2026-12-04T12:00:00Z")
        offers = mapOf("Jeu A" to ("Steam" to at("2026-12-05T05:00:00Z"))) // fin à 5 h, en pleine plage
        check()
        assertEquals(at("2026-12-04T21:30:00Z"), scheduler.runs[NotifyRun.BEFORE_QUIET])

        now = at("2026-12-04T20:00:00Z") // 9 h avant la fin : trop tôt pour un rappel à 6 h, et hors de la marge
        check()
        assertEquals(listOf("Jeu A" to false), notifier.shown)

        now = at("2026-12-04T21:30:00Z")
        runScheduled(NotifyRun.BEFORE_QUIET)
        assertEquals(listOf("Jeu A" to false, "Jeu A" to true), notifier.shown)
    }

    @Test
    fun `heures calmes - passage avant la plage retarde dedans, le rappel part quand meme`() = runBlocking {
        notFirstCheck()
        settings.setQuietHours(enabled = true, start = 22, end = 8)
        settings.setReminderHours(6)
        now = at("2026-12-04T12:00:00Z")
        offers = mapOf(
            "Jeu A" to ("Steam" to at("2026-12-05T05:00:00Z")), // fin pendant la plage
            "Jeu B" to ("Steam" to at("2026-12-05T10:00:00Z")), // fin après la plage : rappel à son heure
        )
        check()

        now = at("2026-12-04T22:10:00Z") // passage de 21 h 30 repoussé par la veille d'Android
        runScheduled(NotifyRun.BEFORE_QUIET)
        // Annonces des deux jeux (ordre de la base), puis le rappel de Jeu A seulement.
        assertEquals(setOf("Jeu A" to false, "Jeu B" to false), notifier.shown.take(2).toSet())
        assertEquals(listOf("Jeu A" to true), notifier.shown.drop(2))
    }

    @Test
    fun `rappel reglable - 48 h avant la fin`() = runBlocking {
        notFirstCheck()
        settings.setReminderHours(48)
        offers = mapOf("Jeu A" to ("Steam" to now + Duration.ofHours(60)))
        check()
        now += Duration.ofHours(15) // fin dans 45 h : rappel à 48 h, pas encore à 24 h
        check()
        assertEquals(listOf("Jeu A" to false, "Jeu A" to true), notifier.shown)
    }

    @Test
    fun `resume quotidien - une notification a l'heure choisie, avec les nouveaux jeux du jour`() = runBlocking {
        notFirstCheck()
        settings.setDigest(enabled = true, hour = 18)
        offers = mapOf("Jeu A" to ("Steam" to null), "Jeu B" to ("Steam" to null))
        check() // 10 h : jeux retenus pour le résumé
        assertEquals(emptyList<Pair<String, Boolean>>(), notifier.shown)
        assertEquals(emptyList<List<String>>(), notifier.digests)
        assertEquals(at("2026-12-04T18:00:00Z"), scheduler.runs[NotifyRun.DIGEST])

        now = at("2026-12-04T18:00:00Z")
        runScheduled(NotifyRun.DIGEST)
        assertEquals(listOf(listOf("Jeu A", "Jeu B")), notifier.digests.map { it.sorted() })
        assertTrue(stored().getValue("Jeu A").notified)

        now = at("2026-12-05T09:00:00Z")
        offers = offers + ("Jeu C" to ("Steam" to null))
        check()
        assertEquals(1, notifier.digests.size)

        // Passage de 18 h retardé par Android : le résumé part à la vérification suivante.
        now = at("2026-12-05T19:30:00Z")
        check(CheckOrigin.BACKGROUND)
        assertEquals(listOf("Jeu C"), notifier.digests.last())
        assertEquals(emptyList<Pair<String, Boolean>>(), notifier.shown)
    }

    @Test
    fun `resume dont l'heure tombe pendant les heures calmes - repousse a la fin de la plage`() = runBlocking {
        settings.setQuietHours(enabled = true, start = 22, end = 8)
        settings.setDigest(enabled = true, hour = 23)
        runBlocking { checker.reschedule() }
        assertEquals(at("2026-12-05T08:00:00Z"), scheduler.runs[NotifyRun.DIGEST])

        settings.setDigest(enabled = false, hour = 23)
        settings.setQuietHours(enabled = false, start = 22, end = 8)
        runBlocking { checker.reschedule() }
        assertEquals(emptyMap<NotifyRun, Instant>(), scheduler.runs)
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
        val digests = mutableListOf<List<String>>()
        override fun showDigest(games: List<GameEntity>) = allowed.also { if (it) digests += games.map { g -> g.title } }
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
