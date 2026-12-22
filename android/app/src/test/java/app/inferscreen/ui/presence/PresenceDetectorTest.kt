package app.inferscreen.ui.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

private const val W = 4
private const val H = 4
private const val CELLS = W * H

private fun uniform(v: Int) = LumaFrame(W, H, IntArray(CELLS) { v })

/** A subset of cells (indices 0..5) simulates a person occupying part of the frame; the rest
 *  stay at the ambient level. Alternating [hot] between calls keeps frame-to-frame delta
 *  nonzero across consecutive probes -- a real approaching person keeps producing motion,
 *  unlike a single still frame repeated (which would correctly read zero motion against
 *  itself). */
private fun motionFrame(hot: Int, ambient: Int = 50) = LumaFrame(W, H, IntArray(CELLS) { i -> if (i < 6) hot else ambient })

/** [tuning] uses tiny, hand-picked numbers so each test states its own expectations directly
 *  rather than depending on [PresenceTuning]'s production defaults. */
private val tuning = PresenceTuning(cellThreshold = 10, enterFraction = 0.2, enterConsecutive = 2, holdMs = 1000)

class PresenceDetectorTest {

    @Test
    fun `a uniform brightness jump across every cell -- a light switching on -- never triggers PRESENT`() {
        val detector = PresenceDetector(tuning)
        detector.submit(uniform(50), elapsedMs = 0) // establishes the baseline (first frame)
        // Every cell jumps by the same amount, repeatedly -- the median subtraction must absorb
        // this every time, not just once.
        var state = detector.submit(uniform(120), elapsedMs = 1000)
        assertEquals(PresenceState.ABSENT, state)
        assertEquals(0.0, detector.motionScore, 1e-9)
        state = detector.submit(uniform(200), elapsedMs = 2000)
        assertEquals(PresenceState.ABSENT, state)
        assertEquals(0.0, detector.motionScore, 1e-9)
    }

    @Test
    fun `a localized change over a subset of cells triggers PRESENT only after enterConsecutive probes`() {
        val detector = PresenceDetector(tuning)
        detector.submit(uniform(50), elapsedMs = 0)

        val first = detector.submit(motionFrame(200), elapsedMs = 1000)
        assertEquals("must not trigger on the first above-threshold probe", PresenceState.ABSENT, first)

        val second = detector.submit(motionFrame(150), elapsedMs = 2000)
        assertEquals("must trigger on the enterConsecutive-th probe", PresenceState.PRESENT, second)
    }

    @Test
    fun `hysteresis -- a single noisy quiet probe does not flap PRESENT back to ABSENT`() {
        val detector = PresenceDetector(tuning)
        detector.submit(uniform(50), elapsedMs = 0)
        detector.submit(motionFrame(200), elapsedMs = 1000)
        assertEquals(PresenceState.PRESENT, detector.submit(motionFrame(150), elapsedMs = 2000))

        // One quiet probe, well inside holdMs -- must still read PRESENT. "Quiet" here means no
        // further change from the last frame (motionFrame(150) again).
        val afterOneQuietProbe = detector.submit(motionFrame(150), elapsedMs = 2200)
        assertEquals(PresenceState.PRESENT, afterOneQuietProbe)

        // Motion resumes -- the hold clock must reset, not carry over toward the old deadline.
        assertEquals(PresenceState.PRESENT, detector.submit(motionFrame(200), elapsedMs = 2400))
    }

    @Test
    fun `hysteresis -- returns ABSENT only once quiet has held for holdMs`() {
        val detector = PresenceDetector(tuning)
        detector.submit(uniform(50), elapsedMs = 0)
        detector.submit(motionFrame(200), elapsedMs = 1000)
        assertEquals(PresenceState.PRESENT, detector.submit(motionFrame(150), elapsedMs = 2000))

        // Quiet starts at 2200 (no further change from motionFrame(150)).
        detector.submit(motionFrame(150), elapsedMs = 2200)
        // Still short of holdMs (1000ms) since quiet started at 2200.
        assertEquals(PresenceState.PRESENT, detector.submit(motionFrame(150), elapsedMs = 2900))
        // Now holdMs has elapsed since the FIRST quiet probe (2200 -> 3300 is >= 1000ms).
        assertEquals(PresenceState.ABSENT, detector.submit(motionFrame(150), elapsedMs = 3300))
    }

    @Test
    fun `first frame has no predecessor -- motionScore is 0 and state is ABSENT`() {
        val detector = PresenceDetector(tuning)
        val state = detector.submit(uniform(77), elapsedMs = 0)
        assertEquals(PresenceState.ABSENT, state)
        assertEquals(0.0, detector.motionScore, 1e-9)
    }

    @Test
    fun `degenerate input -- empty grid does not throw and is ignored`() {
        val detector = PresenceDetector(tuning)
        val empty = LumaFrame(0, 0, IntArray(0))
        val state = detector.submit(empty, elapsedMs = 0)
        assertEquals(PresenceState.ABSENT, state)
    }

    @Test
    fun `degenerate input -- mismatched luma size does not throw and is ignored`() {
        val detector = PresenceDetector(tuning)
        val mismatched = LumaFrame(4, 4, IntArray(3))
        assertFalse(mismatched.isValid())
        val state = detector.submit(mismatched, elapsedMs = 0)
        assertEquals(PresenceState.ABSENT, state)
        // A later, valid frame still works normally -- one bad frame doesn't wedge the detector.
        detector.submit(uniform(50), elapsedMs = 100)
        assertEquals(0.0, detector.motionScore, 1e-9)
    }
}
