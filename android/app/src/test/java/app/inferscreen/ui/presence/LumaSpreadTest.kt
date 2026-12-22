package app.inferscreen.ui.presence

import org.junit.Assert.assertEquals
import org.junit.Test

/** Tests for [LumaFrame.stdDevLuma], [LumaFrame.minLuma] and [LumaFrame.maxLuma] -- the
 *  AE-robust half of the idea-12 instrument. Device-verified 2026-08-28: on this LEGACY-HAL
 *  target every AE/exposure CaptureResult key comes back null on every frame, so [MeanLumaTest]'s
 *  mean alone cannot be told apart from "AE absorbed the change". These three carry the signal
 *  instead, since AE holds the frame mean roughly constant but does not compensate for a
 *  brightness gradient across the frame. */
class LumaSpreadTest {

    @Test
    fun `known frame -- stdDevLuma matches a hand-computed population standard deviation`() {
        // Cells 0, 10, 20, 30: mean 15.0, deviations -15/-5/5/15, squared 225/25/25/225 sum 500,
        // divided by N=4 (population, not N-1 sample), sqrt(125) ~= 11.1803399.
        val frame = LumaFrame(2, 2, intArrayOf(0, 10, 20, 30))
        assertEquals(11.1803399, frame.stdDevLuma(), 1e-6)
    }

    @Test
    fun `uniform frame -- stdDevLuma is exactly 0_0`() {
        val frame = LumaFrame(2, 2, intArrayOf(42, 42, 42, 42))
        assertEquals(0.0, frame.stdDevLuma(), 0.0)
    }

    @Test
    fun `skewed frame -- stdDevLuma widens even though the mean of a paired AE-compensated frame could hold flat`() {
        // {0,0,0,100}: mean 25.0 (as in MeanLumaTest), stddev sqrt(1875) ~= 43.3012702 -- large,
        // even though a uniform frame at the same mean (25,25,25,25) would read 0.0. This is the
        // exact pairing the AE-robust metric exists for: same mean, very different spread.
        val frame = LumaFrame(2, 2, intArrayOf(0, 0, 0, 100))
        assertEquals(43.3012702, frame.stdDevLuma(), 1e-6)
    }

    @Test
    fun `invalid or empty frame -- stdDevLuma, minLuma and maxLuma all return their safe zero value, never throw`() {
        val mismatched = LumaFrame(2, 2, intArrayOf(1, 2, 3)) // size 3, w*h expects 4
        assertEquals(0.0, mismatched.stdDevLuma(), 0.0)
        assertEquals(0, mismatched.minLuma())
        assertEquals(0, mismatched.maxLuma())

        val negative = LumaFrame(-1, 2, intArrayOf())
        assertEquals(0.0, negative.stdDevLuma(), 0.0)
        assertEquals(0, negative.minLuma())
        assertEquals(0, negative.maxLuma())

        val empty = LumaFrame(0, 0, intArrayOf())
        assertEquals(0.0, empty.stdDevLuma(), 0.0)
        assertEquals(0, empty.minLuma())
        assertEquals(0, empty.maxLuma())
    }

    @Test
    fun `minLuma and maxLuma find the correct cell even when it is neither the first nor the last element`() {
        val frame = LumaFrame(2, 2, intArrayOf(50, 5, 200, 30))
        assertEquals(5, frame.minLuma())
        assertEquals(200, frame.maxLuma())
    }
}
