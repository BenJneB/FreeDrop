package fr.freedrop.app.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Duration
import java.time.Instant

/** Requêtes SQL du DAO, sur une vraie base SQLite en mémoire. */
@RunWith(RobolectricTestRunner::class)
class GameDaoTest {

    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val dao = db.gameDao()
    private val now = Instant.parse("2026-12-04T10:00:00Z")

    @After
    fun tearDown() = db.close()

    private fun game(
        id: String,
        endsAt: Instant? = null,
        lastSeenAt: Instant = now,
        available: Boolean = false,
        claimed: Boolean = false,
    ) = GameEntity(
        id = id, source = Source.GAMERPOWER, title = id, store = Store.STEAM, url = "https://example.com",
        imageUrl = null, startsAt = null, endsAt = endsAt, firstSeenAt = lastSeenAt, lastSeenAt = lastSeenAt,
        available = available, claimed = claimed,
    )

    private fun ids() = runBlocking { dao.getAll().map { it.id }.sorted() }

    @Test
    fun `purge - garde les jeux recuperes, les jeux encore proposes et les jeux recents`() = runBlocking {
        val old = now - Duration.ofDays(200)
        dao.upsertAll(
            listOf(
                game("vieux-termine", endsAt = old),
                game("vieux-sans-fin", lastSeenAt = old),
                game("vieux-recupere", endsAt = old, claimed = true),
                game("vieux-encore-propose", lastSeenAt = old, available = true),
                game("recent", endsAt = now - Duration.ofDays(10)),
            ),
        )
        dao.purgeOlderThan(now - Duration.ofDays(180))
        assertEquals(listOf("recent", "vieux-encore-propose", "vieux-recupere"), ids())
    }

    @Test
    fun `markNotified marque aussi rappele un jeu qui finit avant la limite`() = runBlocking {
        val cutoff = now + Duration.ofHours(24)
        dao.upsertAll(
            listOf(
                game("finit-bientot", endsAt = now + Duration.ofHours(5), available = true),
                game("finit-plus-tard", endsAt = now + Duration.ofDays(3), available = true),
                game("sans-fin", available = true),
                game("pas-concerne", endsAt = now + Duration.ofHours(5), available = true),
            ),
        )
        dao.markNotified(listOf("finit-bientot", "finit-plus-tard", "sans-fin"), remindCutoff = cutoff)
        val byId = dao.getAll().associateBy { it.id }
        assertEquals(listOf(true, true, true, false), listOf("finit-bientot", "finit-plus-tard", "sans-fin", "pas-concerne").map { byId.getValue(it).notified })
        assertEquals(listOf(true, false, false, false), listOf("finit-bientot", "finit-plus-tard", "sans-fin", "pas-concerne").map { byId.getValue(it).reminded })
    }
}
