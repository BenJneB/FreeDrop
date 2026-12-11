package fr.freedrop.app.data.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Migrations de la base : une base d'une version précédente, créée d'après son schéma exporté (app/schemas), est
 * ouverte par l'appli. Room applique les migrations puis vérifie que le schéma obtenu est celui attendu (sinon
 * il lève une exception) ; les données doivent être gardées.
 * (MigrationTestHelper n'est pas utilisable ici : sous Robolectric il ne trouve pas les schémas dans les assets.)
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var room: AppDatabase? = null

    @After
    fun tearDown() {
        room?.close()
        context.deleteDatabase(DB)
    }

    /** Crée la base telle qu'en [version], puis y exécute [fill]. */
    private fun createDatabase(version: Int, fill: (SupportSQLiteDatabase) -> Unit) {
        val schema = Json.parseToJsonElement(File("schemas/${AppDatabase::class.qualifiedName}/$version.json").readText())
        // Toutes les tables de cette version (« games », puis « check_log » à partir de la version 4).
        val createSql = schema.jsonObject.getValue("database").jsonObject.getValue("entities").jsonArray.map {
            val entity = it.jsonObject
            entity.getValue("createSql").jsonPrimitive.content
                .replace("\${TABLE_NAME}", entity.getValue("tableName").jsonPrimitive.content)
        }
        val callback = object : SupportSQLiteOpenHelper.Callback(version) {
            override fun onCreate(db: SupportSQLiteDatabase) = createSql.forEach(db::execSQL)
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context).name(DB).callback(callback).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { fill(it.writableDatabase) }
    }

    private fun insert(db: SupportSQLiteDatabase, id: String, store: String, claimed: Boolean) = db.execSQL(
        "INSERT INTO games (id, title, store, url, imageUrl, startsAt, endsAt, firstSeenAt, lastSeenAt, available, " +
            "notified, claimed, dismissed) VALUES (?, 'Jeu', ?, 'https://example.com', NULL, NULL, 1000, 1, 2, 1, 1, ?, 0)",
        arrayOf<Any>(id, store, if (claimed) 1 else 0),
    )

    /** Ouvre la base avec l'appli (migrations + vérification du schéma) et renvoie les jeux par id. */
    private fun openWithApp(): Map<String, GameEntity> = runBlocking {
        val db = Room.databaseBuilder(context, AppDatabase::class.java, DB).build().also { room = it }
        db.gameDao().getAll().associateBy { it.id }
    }

    @Test
    fun `version 1 - reminded a faux, source remplie, etat garde`() {
        createDatabase(1) {
            insert(it, "gp:7", "Amazon Prime (Luna)", claimed = true)
            insert(it, "epic:abc:2026-12-01", "Epic Games Store", claimed = false)
        }
        val games = openWithApp()
        val amazon = games.getValue("gp:7")
        assertEquals(Source.GAMERPOWER, amazon.source)
        assertEquals(Store.AMAZON, amazon.store)
        assertTrue(amazon.claimed && amazon.notified)
        assertFalse(amazon.reminded)
        assertEquals(Source.EPIC, games.getValue("epic:abc:2026-12-01").source)
    }

    @Test
    fun `version 2 - source remplie d'apres le prefixe de l'id, rappel garde`() {
        createDatabase(2) {
            insert(it, "gp:1", "Steam", claimed = false)
            it.execSQL("UPDATE games SET reminded = 1")
        }
        val game = openWithApp().getValue("gp:1")
        assertEquals(Source.GAMERPOWER, game.source)
        assertEquals(Store.STEAM, game.store)
        assertTrue(game.reminded)
    }

    @Test
    fun `version 3 - jeux gardes, journal vide`() {
        createDatabase(3) {
            insert(it, "gp:1", "Steam", claimed = true)
            it.execSQL("UPDATE games SET source = 'GAMERPOWER'")
        }
        val game = openWithApp().getValue("gp:1")
        assertTrue(game.claimed)
        assertEquals(Source.GAMERPOWER, game.source)
        assertEquals(0, runBlocking { room!!.checkLogDao().observeAll().first() }.size)
    }

    @Test
    fun `version 4 - jeux gardes, prix et description vides jusqu'a la prochaine verification`() {
        createDatabase(4) {
            insert(it, "epic:e1:2026-12-01", "Epic Games Store", claimed = true)
            it.execSQL("UPDATE games SET source = 'EPIC'")
        }
        val game = openWithApp().getValue("epic:e1:2026-12-01")
        assertTrue(game.claimed)
        assertNull(game.worth)
        assertNull(game.worthCents)
        assertNull(game.description)
    }

    @Test
    fun `version 5 - jeux PC sans DRM-Free, journal - panne totale reconnue`() {
        createDatabase(5) {
            insert(it, "gp:1", "Steam", claimed = true)
            it.execSQL("UPDATE games SET source = 'GAMERPOWER'")
            val log = "INSERT INTO check_log (at, origin, errors, newGames) VALUES (1, 'BACKGROUND', ?, 0)"
            it.execSQL(log, arrayOf("EPIC=http:503,GAMERPOWER=timeout"))
            it.execSQL(log, arrayOf("EPIC=http:503"))
            it.execSQL(log, arrayOf(""))
        }
        val game = openWithApp().getValue("gp:1")
        assertTrue(game.claimed)
        assertEquals(Kind.GAME, game.kind)
        assertFalse(game.drmFree)
        val log = runBlocking { room!!.checkLogDao().observeAll().first() }.sortedBy { it.id }
        assertEquals(listOf(true, false, false), log.map { it.allFailed })
    }

    @Test
    fun `version 6 - jeux Android (Google Play) supprimes, meme recuperes, les autres gardes`() {
        createDatabase(6) {
            insert(it, "gp:1", "Steam", claimed = true)
            insert(it, "gp:2", "Google Play", claimed = true)
            insert(it, "gp:3", "Autres boutiques", claimed = false)
            it.execSQL("UPDATE games SET source = 'GAMERPOWER'")
            it.execSQL("UPDATE games SET kind = 'ANDROID' WHERE id = 'gp:3'")
        }
        assertEquals(setOf("gp:1"), openWithApp().keys)
    }

    @Test
    fun `version 7 - jeux gardes, aucun possede, bibliotheque vide`() {
        createDatabase(7) {
            insert(it, "gp:1", "Steam", claimed = true)
            it.execSQL("UPDATE games SET source = 'GAMERPOWER'")
        }
        val game = openWithApp().getValue("gp:1")
        assertTrue(game.claimed)
        assertFalse(game.owned || game.ownedRejected)
        assertTrue(runBlocking { room!!.libraryDao().getAll() }.isEmpty())
    }

    @Test
    fun `version 8 - jeux gardes, note pas encore cherchee`() {
        createDatabase(8) {
            insert(it, "gp:1", "Steam", claimed = true)
            it.execSQL("UPDATE games SET source = 'GAMERPOWER', owned = 1")
        }
        val game = openWithApp().getValue("gp:1")
        assertTrue(game.claimed && game.owned)
        assertNull(game.rating)
        assertFalse(game.ratingChecked)
    }

    @Test
    fun `version 9 - jeux gardes, sans page de commande`() {
        createDatabase(9) {
            insert(it, "gp:1", "Steam", claimed = true)
            it.execSQL("UPDATE games SET source = 'GAMERPOWER', rating = 87, ratingChecked = 1")
        }
        val game = openWithApp().getValue("gp:1")
        assertTrue(game.claimed)
        assertEquals(87, game.rating)
        assertNull(game.claimUrl)
    }

    @Test
    fun `version 10 - jeux recuperes gardes, date de recuperation inconnue`() {
        createDatabase(10) {
            insert(it, "gp:1", "Steam", claimed = true)
            it.execSQL("UPDATE games SET source = 'GAMERPOWER'")
        }
        val game = openWithApp().getValue("gp:1")
        assertTrue(game.claimed)
        assertNull(game.claimedAt)
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
