package fr.freedrop.app.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.SourceError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

/** Journal des vérifications : limite de taille et lecture des erreurs stockées en texte. */
@RunWith(RobolectricTestRunner::class)
class CheckLogTest {

    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val dao = db.checkLogDao()
    private val converter = SourceErrorsConverter()

    @After
    fun tearDown() = db.close()

    @Test
    fun `seules les 50 dernieres verifications sont gardees`() = runBlocking {
        repeat(CHECK_LOG_SIZE + 5) { i ->
            dao.record(CheckLogEntry(at = Instant.ofEpochSecond(i.toLong()), origin = CheckOrigin.BACKGROUND, errors = emptyMap(), newGames = i))
        }
        val entries = dao.observeAll().first()
        assertEquals(CHECK_LOG_SIZE, entries.size)
        assertEquals((CHECK_LOG_SIZE + 4 downTo 5).toList(), entries.map { it.newGames })
    }

    @Test
    fun `erreurs - aller-retour en texte`() {
        val errors = mapOf(Source.EPIC to SourceError.Http(503), Source.GAMERPOWER to SourceError.Timeout)
        assertEquals("EPIC=http:503,GAMERPOWER=timeout", converter.toText(errors))
        assertEquals(errors, converter.fromText(converter.toText(errors)))
        for (error in listOf(SourceError.NoNetwork, SourceError.Network, SourceError.Unreadable, SourceError.Unexpected)) {
            assertEquals(mapOf(Source.EPIC to error), converter.fromText(converter.toText(mapOf(Source.EPIC to error))))
        }
        assertEquals(emptyMap<Source, SourceError>(), converter.fromText(""))
    }

    @Test
    fun `erreurs - source ou code inconnus d'une version plus recente`() {
        assertEquals(
            mapOf(Source.EPIC to SourceError.Unexpected),
            converter.fromText("EPIC=quota,HUMBLE=http:500"),
        )
    }
}
