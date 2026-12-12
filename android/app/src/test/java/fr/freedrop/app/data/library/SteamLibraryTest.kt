package fr.freedrop.app.data.library

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.Secrets
import fr.freedrop.app.data.UserPrefs
import fr.freedrop.app.data.db.AppDatabase
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.LibraryGame
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.HttpStatusException
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** Lecture de la bibliothèque Steam (W1) : formats de Steam, comparaison avec les offres, lecture complète. */
@RunWith(RobolectricTestRunner::class)
class SteamLibraryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val settings by lazy {
        AppSettings(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("settings.preferences_pb") })
    }
    private val secrets by lazy {
        Secrets(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("secrets.preferences_pb") })
    }
    private var now = Instant.parse("2026-12-09T10:00:00Z")

    /** Réponses de Steam, remplaçables par test ; [requests] : URL demandées. */
    private var profileXml = PROFILE_XML
    private var ownedGames: () -> String = { OWNED_JSON }
    private val requests = mutableListOf<String>()

    private val repository by lazy {
        GameRepository(
            db.gameDao(), GameSources({ _, _ -> error("pas de source ici") }), db.checkLogDao(), flowOf(UserPrefs()),
            db.libraryDao(), clock = { now },
        )
    }
    private val library by lazy {
        SteamLibrary(
            get = { url, _ ->
                requests += url
                if (url.startsWith("https://steamcommunity.com/")) profileXml else ownedGames()
            },
            dao = db.libraryDao(), repository = repository, settings = settings, secrets = secrets, buildKey = "",
            clock = { now },
        )
    }

    @After
    fun tearDown() {
        db.close()
        scope.cancel()
    }

    private fun entity(id: String, title: String, store: Store = Store.EPIC, rejected: Boolean = false) = GameEntity(
        id = id, source = Source.GAMERPOWER, title = title, store = store, url = "https://example.com/$id",
        imageUrl = null, startsAt = null, endsAt = null, firstSeenAt = now, lastSeenAt = now, available = true,
        ownedRejected = rejected,
    )

    private fun owned(): Map<String, Boolean> = runBlocking { db.gameDao().getAll().associate { it.id to it.owned } }

    // --- Formats et comparaison ---

    @Test
    fun `saisie - lien, SteamID64 ou nom personnalise`() {
        assertEquals("https://steamcommunity.com/id/gaben/?xml=1", profileXmlUrl(" gaben "))
        assertEquals(
            "https://steamcommunity.com/profiles/76561197960287930/?xml=1",
            profileXmlUrl("76561197960287930"),
        )
        assertEquals(
            "https://steamcommunity.com/profiles/76561197960287930/?xml=1",
            profileXmlUrl("https://steamcommunity.com/profiles/76561197960287930/"),
        )
        assertEquals("https://steamcommunity.com/id/gaben/?xml=1", profileXmlUrl("steamcommunity.com/id/gaben/games"))
        // Espace ajoutée par la correction automatique du clavier.
        assertEquals("https://steamcommunity.com/id/benj/?xml=1", profileXmlUrl("https://steam community.com/id/benj/"))
        assertNull(profileXmlUrl("pas-un-identifiant-!"))
        assertNull(profileXmlUrl(""))
    }

    @Test
    fun `page du profil - SteamID64, profil inconnu, page inattendue`() {
        assertEquals("76561197960287930", parseProfileXml(PROFILE_XML))
        assertNull(parseProfileXml(NOT_FOUND_XML))
        assertEquals(LibraryError.UNREADABLE, runCatching { parseProfileXml("<html></html>") }.exceptionOrNull()?.let {
            libraryError(it as Exception)
        })
    }

    @Test
    fun `jeux possedes - liste, ou null si Steam ne la donne pas`() {
        assertEquals(listOf(LibraryGame(10, "Portal"), LibraryGame(220, "Half-Life 2")), parseOwnedGames(OWNED_JSON))
        assertEquals(emptyList<LibraryGame>(), parseOwnedGames("""{"response":{"game_count":0}}"""))
        assertNull(parseOwnedGames("""{"response":{}}"""))
    }

    @Test
    fun `appid - id de la source Steam, sinon lien vers la page Steam`() {
        assertEquals(10, steamAppId("steam:App_10", "https://store.steampowered.com/app/10/Portal/"))
        assertEquals(220, steamAppId("gp:1", "https://store.steampowered.com/app/220/HalfLife_2/"))
        assertNull(steamAppId("steam:Sub_5", "https://store.steampowered.com/sub/5/"))
        assertNull(steamAppId("epic:x:2026", "https://store.epicgames.com/fr/p/portal"))
    }

    @Test
    fun `comparaison - appid quand l'offre en a un, sinon titre normalise toutes boutiques`() {
        val games = OwnedGames(listOf(LibraryGame(10, "Portal"), LibraryGame(220, "Half-Life 2")))
        assertTrue(games.owns(entity("steam:App_10", "Portal", Store.STEAM)))
        // Appid connu et absent : le titre ne compte pas (autre édition du jeu).
        assertFalse(games.owns(entity("steam:App_11", "Portal", Store.STEAM)))
        assertTrue(games.owns(entity("gp:1", "HALF-LIFE™ 2")))
        assertFalse(games.owns(entity("gp:2", "Half-Life 3")))
        assertFalse(games.mark(entity("gp:3", "Half-Life 2", rejected = true)).owned)
    }

    @Test
    fun `erreurs - cle refusee, reseau, reponse illisible`() {
        assertEquals(LibraryError.KEY_REJECTED, libraryError(HttpStatusException(401)))
        assertEquals(LibraryError.KEY_REJECTED, libraryError(HttpStatusException(403)))
        assertEquals(LibraryError.NETWORK, libraryError(HttpStatusException(503)))
        assertEquals(LibraryError.NETWORK, libraryError(IOException()))
        assertEquals(LibraryError.UNREADABLE, libraryError(IllegalArgumentException()))
    }

    // --- Lecture complète ---

    private fun configure() = runBlocking {
        db.gameDao().upsertAll(
            listOf(
                entity("steam:App_10", "Portal", Store.STEAM),
                entity("gp:1", "Half-Life 2"),
                entity("gp:2", "Autre jeu"),
                entity("gp:3", "Half-Life 2", Store.GOG, rejected = true),
            ),
        )
        library.setCredentials("gaben", "CLE")
    }

    @Test
    fun `lecture reussie - jeux possedes marques, etat note`() = runBlocking {
        configure()
        assertNull(library.read())
        assertEquals(mapOf("steam:App_10" to true, "gp:1" to true, "gp:2" to false, "gp:3" to false), owned())
        val status = library.status.first()
        assertEquals(2, status.count)
        assertEquals(now, status.readAt)
        assertNull(status.error)
        assertTrue(status.keyInSettings)
        assertTrue(requests.last().contains("steamid=76561197960287930"))
    }

    @Test
    fun `lecture echouee - bibliotheque precedente gardee, erreur notee`() = runBlocking {
        configure()
        library.read()
        ownedGames = { throw HttpStatusException(403) }
        assertEquals(LibraryError.KEY_REJECTED, library.read())
        assertEquals(true, owned()["gp:1"])
        val status = library.status.first()
        assertEquals(LibraryError.KEY_REJECTED, status.error)
        assertEquals(2, status.count)

        ownedGames = { """{"response":{}}""" }
        assertEquals(LibraryError.PRIVATE, library.read())
        profileXml = NOT_FOUND_XML
        assertEquals(LibraryError.PROFILE_NOT_FOUND, library.read())
    }

    @Test
    fun `sans identifiant ni cle - rien n'est demande a Steam`() = runBlocking {
        assertEquals(LibraryError.NOT_SET, library.read())
        library.readIfDue()
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `lecture automatique - au plus une fois par jour`() = runBlocking {
        configure()
        library.readIfDue()
        val afterFirst = requests.size
        assertEquals(2, afterFirst)
        now += Duration.ofHours(12)
        library.readIfDue()
        assertEquals(afterFirst, requests.size)
        now += Duration.ofHours(12)
        library.readIfDue()
        assertEquals(afterFirst + 2, requests.size)
    }

    @Test
    fun `oublier - plus aucun jeu possede, identifiant et cle effaces`() = runBlocking {
        configure()
        library.read()
        library.forget()
        assertFalse(owned().values.any { it })
        val status = library.status.first()
        assertNull(status.profile)
        assertFalse(status.keyInSettings)
        assertNull(status.readAt)
    }

    private companion object {
        const val PROFILE_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><profile>
	<steamID64>76561197960287930</steamID64>
	<steamID><![CDATA[Profil]]></steamID>
	<privacyState>public</privacyState></profile>"""
        const val NOT_FOUND_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<response><error><![CDATA[The specified profile could not be found.]]></error></response>"""
        const val OWNED_JSON = """{"response":{"game_count":2,"games":[
            {"appid":10,"name":"Portal","playtime_forever":12},
            {"appid":220,"name":"Half-Life 2","playtime_forever":0,"img_icon_url":"x"}]}}"""
    }
}
