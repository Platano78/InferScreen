package app.inferscreen.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeClock(var nowMs: Long) : ElapsedClock {
    override fun elapsedRealtimeMs(): Long = nowMs
}

class AgeClockTest {

    @Test
    fun `age grows by elapsed real time, never by wall clock`() {
        val clock = FakeClock(0)
        val anchor = AgeAnchor(clock, receivedAtElapsedMs = 0)
        clock.nowMs = 5000
        val reading = anchor.currentAgeS(fieldAgeS = 2.0) as AgeReading.Known
        assertEquals(7.0, reading.ageS, 0.001)
    }

    @Test
    fun `null field age is unknown, not zero`() {
        val anchor = AgeAnchor(FakeClock(0), receivedAtElapsedMs = 0)
        assertTrue(anchor.currentAgeS(null) is AgeReading.Unknown)
    }

    @Test
    fun `negative field age renders clock unsynced, not a negative number`() {
        val anchor = AgeAnchor(FakeClock(0), receivedAtElapsedMs = 0)
        assertTrue(anchor.currentAgeS(-3.0) is AgeReading.ClockUnsynced)
    }

    @Test
    fun `no elapsed time yet still reports the field's own age`() {
        val anchor = AgeAnchor(FakeClock(100), receivedAtElapsedMs = 100)
        val reading = anchor.currentAgeS(4.0) as AgeReading.Known
        assertEquals(4.0, reading.ageS, 0.001)
    }
}
