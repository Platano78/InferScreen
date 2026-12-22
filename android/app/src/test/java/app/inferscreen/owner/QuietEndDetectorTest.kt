package app.inferscreen.owner

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietEndDetectorTest {
    // 2026-10-05 is a Monday; 2026-10-10 a Saturday.
    private fun t(d: Int, h: Int, m: Int, s: Int = 0) = LocalDateTime.of(2026, 10, d, h, m, s)

    @Test fun firesOnceAtSeventeenThirty() {
        val d = QuietEndDetector()
        assertFalse(d.onTick(t(5, 17, 29, 58)))
        assertFalse(d.onTick(t(5, 17, 29, 59)))
        assertTrue(d.onTick(t(5, 17, 30, 0)))
        assertFalse(d.onTick(t(5, 17, 30, 1)))
        assertFalse(d.onTick(t(5, 18, 0)))
    }

    @Test fun appStartedAfterTheEndDoesNotFire() {
        val d = QuietEndDetector()
        assertFalse(d.onTick(t(5, 17, 31)))
        assertFalse(d.onTick(t(5, 17, 32)))
    }

    @Test fun weekendNeverFires() {
        val d = QuietEndDetector()
        var fired = 0
        for (h in 0..23) for (m in listOf(0, 29, 30, 31)) if (d.onTick(t(10, h, m))) fired++
        assertEquals(0, fired)
    }

    @Test fun nextWeekdayFiresAgain() {
        val d = QuietEndDetector()
        d.onTick(t(5, 17, 29)); assertTrue(d.onTick(t(5, 17, 30)))
        d.onTick(t(6, 17, 29)); assertTrue(d.onTick(t(6, 17, 30)))
    }

    @Test fun enteringQuietNeverFires() {
        val d = QuietEndDetector()
        assertFalse(d.onTick(t(5, 7, 59, 59)))
        assertFalse(d.onTick(t(5, 8, 0)))
        assertFalse(d.onTick(t(5, 8, 1)))
    }

    @Test fun fridayEveningIntoWeekendDoesNotRefireSameDate() {
        val d = QuietEndDetector()
        d.onTick(t(9, 17, 29)) // Friday
        assertTrue(d.onTick(t(9, 17, 30)))
        assertFalse(d.onTick(t(9, 23, 59)))
        assertFalse(d.onTick(t(10, 0, 0)))
    }
}
