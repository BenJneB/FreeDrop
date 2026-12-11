package fr.freedrop.app.data.backup

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.freedrop.app.data.AppSettings
import fr.freedrop.app.data.GameRepository
import fr.freedrop.app.data.Secrets
import fr.freedrop.app.data.db.AppDatabase
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.source.GameSources
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.ui.savings
import fr.freedrop.app.ui.splitHistory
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
import java.io.ByteArrayOutputStream
import java.time.Instant

/** Export et import (W6) : format, fusion, aller-retour complet sur une vraie base. */
@RunWith(RobolectricTestRunner::class)
class BackupTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val now = Instant.parse("2026-12-11T10:00:00Z")

    @After
    fun tearDown() = scope.cancel()

    private fun game(
        id: String,
        title: String = id,
        claimed: Boolean = false,
        dismissed: Boolean = false,
        worthCents: Long? = null,
        currency: String? = "EUR",
        available: Boolean = true,
        endsAt: Instant? = null,
    ) = GameEntity(
        id = id, source = Source.EPIC, title = title, store = Store.EPIC, url = "https://example.com/$id",
        imageUrl = null, startsAt = null, endsAt = endsAt, firstSeenAt = now, lastSeenAt = now, available = available,
        claimed = claimed, claimedAt = now.takeIf { claimed }, dismissed = dismissed, worthCents = worthCents,
        worth = worthCents?.let { "$it" }, currency = currency.takeIf { worthCents != null }, kind = Kind.GAME,
        rating = 87, ratingChecked = true,
    )

    /** Une « installation » : base, réglages, secrets et sauvegarde neufs. */
    private inner class Install(name: String) {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val settings = AppSettings(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("$name.preferences_pb") })
        val secrets = Secrets(PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("$name-s.preferences_pb") })
        val repository = GameRepository(
            db.gameDao(), GameSources({ _, _ -> error("pas de source ici") }), db.checkLogDao(), settings.prefs,
            db.libraryDao(), clock = { now },
        )
        val backup = Backup(repository, settings, clock = { now })

        fun export(): ByteArray = runBlocking { ByteArrayOutputStream().also { backup.export(it) }.toByteArray() }
        fun import(bytes: ByteArray): ImportResult = runBlocking { backup.import(bytes.inputStream()) }
    }

    @Test
    fun `critere - export, base vide, import donnent le meme historique et le meme total`() = runBlocking {
        val old = Install("ancien")
        old.db.gameDao().upsertAll(
            listOf(
                game("a", claimed = true, worthCents = 1999),
                game("b", claimed = true, worthCents = 500, currency = "USD", available = false),
                game("c", dismissed = true, endsAt = now.plusSeconds(3600)),
                game("d", available = false, endsAt = now.minusSeconds(3600)),
            ),
        )
        old.settings.setMinRating(80)
        old.settings.addKeyword("Demo")
        old.settings.setStoreFollowed(Store.ITCH, true)
        old.settings.setSteamProfile("gabelogannewell")
        old.secrets.setItadKey("secrete")
        old.secrets.setSteamKey("secrete-aussi")
        val bytes = old.export()
        assertFalse("aucune clé dans l'export", bytes.decodeToString().contains("secrete"))

        val fresh = Install("nouveau")
        assertEquals(ImportResult.Done(added = 4, updated = 0, skipped = 0), fresh.import(bytes))

        val before = old.repository.allGames.first()
        val after = fresh.repository.allGames.first()
        assertEquals(savings(before.filter { it.claimed }), savings(after.filter { it.claimed }))
        val oldHistory = splitHistory(before, now)
        val newHistory = splitHistory(after, now)
        assertEquals(oldHistory.claimed.map { it.id }, newHistory.claimed.map { it.id })
        assertEquals(oldHistory.saved, newHistory.saved)
        assertEquals(before.first { it.id == "a" }.claimedAt, after.first { it.id == "a" }.claimedAt)
        assertEquals(old.settings.prefs.first(), fresh.settings.prefs.first())
        assertEquals("gabelogannewell", fresh.settings.library.first().profile)
        assertNull(fresh.secrets.itadKey.first())
        assertNull(fresh.secrets.steamKey.first())
        old.db.close()
        fresh.db.close()
    }

    @Test
    fun `import d'un fichier qui n'est pas un export, ou d'une version future`() {
        val install = Install("x")
        assertEquals(ImportResult.Unreadable, install.import("pas du json".toByteArray()))
        assertEquals(ImportResult.Unreadable, install.import("""{"app":"Autre","version":1}""".toByteArray()))
        val future = """{"app":"FreeDrop","version":2,"exportedAt":"x","games":[],"settings":{}}"""
        assertEquals(ImportResult.TooNew(2), install.import(future.toByteArray()))
        install.db.close()
    }

    @Test
    fun `jeu d'une boutique inconnue ignore, champs inconnus acceptes`() {
        val install = Install("x")
        val json = """
            {"app":"FreeDrop","version":1,"exportedAt":"2026-12-11T10:00:00Z","futur":true,"settings":{},"games":[
              {"id":"epic:1","source":"EPIC","title":"Un","store":"EPIC","url":"u","firstSeenAt":"2026-12-01T00:00:00Z",
               "lastSeenAt":"2026-12-01T00:00:00Z","claimed":true,"nouveau":1},
              {"id":"x:2","source":"EPIC","title":"Deux","store":"BOUTIQUE_FUTURE","url":"u",
               "firstSeenAt":"2026-12-01T00:00:00Z","lastSeenAt":"2026-12-01T00:00:00Z"}
            ]}
        """.trimIndent()
        assertEquals(ImportResult.Done(added = 1, updated = 0, skipped = 1), install.import(json.toByteArray()))
        install.db.close()
    }

    @Test
    fun `fusion - recupere l'emporte sur ignore, l'etat le plus avance est garde`() {
        val existing = listOf(
            game("ignore-en-base", dismissed = true),
            game("recupere-en-base", claimed = true),
            game("rien-en-base"),
        )
        val imported = listOf(
            game("ignore-en-base", claimed = true),
            game("recupere-en-base", dismissed = true),
            game("rien-en-base", dismissed = true),
        )
        val merge = mergeBackup(existing, imported)
        val rows = merge.rows.associateBy { it.id }
        assertTrue(rows.getValue("ignore-en-base").claimed)
        assertFalse(rows.getValue("ignore-en-base").dismissed)
        assertEquals(now, rows.getValue("ignore-en-base").claimedAt)
        assertFalse("récupéré en base : rien à écrire", "recupere-en-base" in rows)
        assertTrue(rows.getValue("rien-en-base").dismissed)
        assertEquals(BackupMerge(merge.rows, added = 0, updated = 2), merge)
    }

    @Test
    fun `fusion - meme offre sous un autre id, jeu nouveau tenu pour plus propose et deja notifie`() {
        val existing = listOf(game("itad:1", title = "Le Jeu"))
        val imported = listOf(game("epic:1", title = "Le Jeu", claimed = true), game("epic:2", title = "Autre"))
        val rows = mergeBackup(existing, imported).rows.associateBy { it.id }
        assertTrue(rows.getValue("itad:1").claimed)
        assertFalse("epic:1" in rows)
        val added = rows.getValue("epic:2")
        assertFalse(added.available)
        assertTrue(added.notified && added.reminded)
    }
}
