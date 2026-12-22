package app.inferscreen.owner

import app.inferscreen.owner.OwnerPresenceTracker.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AwayModeTest {
    private val since = 1_000_000L
    private fun a(s: State?, at: Long? = since, now: Long = since, f: Boolean? = null) = awayModeFor(s, at, now, f)

    @Test fun `constants are the proposed numbers`() {
        assertEquals(300_000L, AWAY_MODE_AFTER_MS)
        assertEquals(0.12f, AWAY_BRIGHTNESS, 0f)
    }

    @Test fun `UNKNOWN and no tracker never turn it on, however long`() {
        assertEquals(false to AwayReason.UNKNOWN, a(State.UNKNOWN, since, since + 10 * AWAY_MODE_AFTER_MS))
        assertEquals(false to AwayReason.UNKNOWN, a(null, since, since + 10 * AWAY_MODE_AFTER_MS))
        assertEquals(false to AwayReason.UNKNOWN, a(State.UNKNOWN, null, since + 10 * AWAY_MODE_AFTER_MS))
    }

    @Test fun `AWAY 4m59 is off, 5m00 is on`() {
        assertEquals(false to AwayReason.AWAY, a(State.AWAY, now = since + AWAY_MODE_AFTER_MS - 1_000))
        assertEquals(false to AwayReason.AWAY, a(State.AWAY, now = since + AWAY_MODE_AFTER_MS - 1))
        assertEquals(true to AwayReason.AWAY, a(State.AWAY, now = since + AWAY_MODE_AFTER_MS))
        assertEquals(true to AwayReason.AWAY, a(State.AWAY, now = since + 3 * AWAY_MODE_AFTER_MS))
    }

    @Test fun `AWAY without a start time is off`() {
        assertEquals(false to AwayReason.AWAY, a(State.AWAY, at = null, now = since + 10 * AWAY_MODE_AFTER_MS))
    }

    @Test fun `NEAR is off at once even after a long away`() {
        assertEquals(false to AwayReason.NEAR, a(State.NEAR, now = since + 10 * AWAY_MODE_AFTER_MS))
    }

    @Test fun `forced wins both ways`() {
        for (s in listOf<State?>(null, State.UNKNOWN, State.NEAR, State.AWAY)) {
            assertEquals(true to AwayReason.FORCED, a(s, f = true))
            assertEquals(false to AwayReason.FORCED, a(s, now = since + 10 * AWAY_MODE_AFTER_MS, f = false))
        }
    }

    @Test fun `brightness dims only in away mode without an alarm`() {
        assertEquals(AWAY_BRIGHTNESS, brightnessFor(true, false))
        assertNull(brightnessFor(true, true)) // the alarm wake restores the system brightness
        assertNull(brightnessFor(false, false))
        assertNull(brightnessFor(false, true))
    }

    @Test fun `log reason shows alarm for a wake, forced keeps its own`() {
        assertEquals(AwayReason.ALARM, awayLogReason(true, true, AwayReason.AWAY))
        assertEquals(AwayReason.AWAY, awayLogReason(true, false, AwayReason.AWAY))
        assertEquals(AwayReason.FORCED, awayLogReason(true, true, AwayReason.FORCED))
        assertEquals(AwayReason.NEAR, awayLogReason(false, true, AwayReason.NEAR))
    }

    @Test fun `log line format`() {
        assertEquals("away_mode=ON reason=away", awayLogLine(true, AwayReason.AWAY))
        assertEquals("away_mode=ON reason=alarm", awayLogLine(true, AwayReason.ALARM))
        assertEquals("away_mode=OFF reason=stop", awayLogLine(false, AwayReason.STOP))
        assertFalse(awayLogLine(false, AwayReason.NEAR).contains("ON"))
    }
}
