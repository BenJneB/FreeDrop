package fr.freedrop.app.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class NotifyScheduleTest {

    private val zone = ZoneId.of("Europe/Brussels")
    private fun t(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone)

    private val night = QuietHours(22, 8)

    @Test
    fun `plage a cheval sur minuit`() {
        assertTrue(night.contains(t(4, 22)))
        assertTrue(night.contains(t(5, 3)))
        assertTrue(night.contains(t(5, 7, 59)))
        assertFalse(night.contains(t(5, 8)))
        assertFalse(night.contains(t(4, 21, 59)))
    }

    @Test
    fun `plage dans la journee`() {
        val lunch = QuietHours(12, 14)
        assertTrue(lunch.contains(t(4, 13)))
        assertFalse(lunch.contains(t(4, 14)))
        assertFalse(lunch.contains(t(4, 3)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `plage vide refusee`() {
        QuietHours(8, 8)
    }

    @Test
    fun `prochaine fin et prochain debut, toujours apres maintenant`() {
        assertEquals(t(5, 8), night.nextEnd(t(5, 3)))
        assertEquals(t(5, 8), night.nextEnd(t(4, 23)))
        assertEquals(t(6, 8), night.nextEnd(t(5, 8)))
        assertEquals(t(4, 22), night.nextStart(t(4, 10)))
        assertEquals(t(5, 22), night.nextStart(t(4, 22)))
    }

    @Test
    fun `passage avant les heures calmes - 30 min avant le debut`() {
        assertEquals(t(4, 21, 30), beforeQuiet(night, t(4, 10)))
        assertEquals(t(5, 21, 30), beforeQuiet(night, t(4, 21, 30)))
        assertEquals(t(5, 21, 30), beforeQuiet(night, t(4, 23)))
    }

    @Test
    fun `resume - heure choisie, repoussee a la fin des heures calmes`() {
        assertEquals(t(4, 18), nextDigest(18, night, t(4, 10)))
        assertEquals(t(5, 18), nextDigest(18, night, t(4, 18)))
        assertEquals(t(5, 8), nextDigest(23, night, t(4, 10)))
        assertEquals(t(4, 23), nextDigest(23, null, t(4, 10)))
    }
}
