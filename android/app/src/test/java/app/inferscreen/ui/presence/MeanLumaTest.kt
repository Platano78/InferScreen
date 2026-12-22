package app.inferscreen.ui.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for [LumaFrame.meanLuma] -- the JVM half of "verify the instrument moves for a known
 *  lighting change", which is precisely the check the old `avgISO` HAL-log instrument never had
 *  (it reported only four distinct values across 14 samples, flat under both a dark and a bright
 *  screen). The load-bearing test below is the one that would have caught that: it asserts the
 *  metric is strictly monotonic across a known brightness sweep, not merely "doesn't throw". */
class MeanLumaTest {

    // The load-bearing test in this file: proves meanLuma() actually MOVES with scene brightness,
    // fed through the real downsampleLuma path (not a hand-built LumaFrame), across a sweep of
    // uniform-brightness synthetic Y-planes. A flat or non-monotonic result here would mean the
    // new instrument has the same defect as the avgISO one it replaces.
    @Test
    fun `monotonic response -- meanLuma increases strictly across a uniform-brightness sweep`() {
        val levels = listOf(0, 10, 50, 128, 200, 255)
        val means = levels.map { level ->
            val plane = ByteArray(16) { level.toByte() }
            val frame = downsampleLuma(plane, width = 4, height = 4, rowStride = 4, pixelStride = 1, gridW = 2, gridH = 2)
            frame.meanLuma()
        }
        for (i in levels.indices) {
            // Integer division inside downsampleLuma can round a level down by less than 1, so
            // compare within a tight tolerance rather than requiring exact equality.
            assertTrue("level ${levels[i]} -> mean ${means[i]}", kotlin.math.abs(means[i] - levels[i]) < 1.0)
        }
        for (i in 1 until means.size) {
            assertTrue("means must strictly increase: ${means[i - 1]} !< ${means[i]}", means[i - 1] < means[i])
        }
    }

    @Test
    fun `non-uniform frame -- known cell values produce the exact expected mean`() {
        val frame = LumaFrame(2, 2, intArrayOf(0, 10, 20, 30))
        assertEquals(15.0, frame.meanLuma(), 0.0)
    }

    // Closes a real gap: every other test in this file feeds either a uniform frame (mean ==
    // median == the level) or {0,10,20,30} (mean 15.0, median ALSO 15.0), so an implementation
    // that quietly returned the MEDIAN instead of the mean would have passed all of them. A
    // skewed distribution -- one outlier far from three identical low cells -- gives mean and
    // median sharply different values (25.0 vs 0.0), so this rules out both "returns the median"
    // and "returns the mode" in addition to confirming the true mean.
    @Test
    fun `skewed frame -- mean and median differ sharply, ruling out a median-in-disguise implementation`() {
        val frame = LumaFrame(2, 2, intArrayOf(0, 0, 0, 100))
        assertEquals(25.0, frame.meanLuma(), 0.0) // median of this set is 0.0 -- would fail here if swapped in
    }

    @Test
    fun `invalid frame -- mismatched w or h against luma size returns 0_0, never throws`() {
        val mismatched = LumaFrame(2, 2, intArrayOf(1, 2, 3)) // size 3, w*h expects 4
        assertEquals(0.0, mismatched.meanLuma(), 0.0)
    }

    @Test
    fun `invalid frame -- a negative dimension returns 0_0, never throws`() {
        val negative = LumaFrame(-1, 2, intArrayOf())
        assertEquals(0.0, negative.meanLuma(), 0.0)
    }

    @Test
    fun `empty grid -- zero-sized luma returns 0_0, never divides by zero`() {
        val empty = LumaFrame(0, 0, intArrayOf())
        assertEquals(0.0, empty.meanLuma(), 0.0)
    }

    @Test
    fun `signed-byte handling -- a plane of 0xFF bytes reaches meanLuma as 255_0, never negative`() {
        // Same defect class LumaDownsamplerTest guards for downsampleLuma itself: a sign bug
        // anywhere on this path would silently invert the whole idea-12 instrument.
        val plane = ByteArray(16) { 0xFF.toByte() }
        val frame = downsampleLuma(plane, width = 4, height = 4, rowStride = 4, pixelStride = 1, gridW = 2, gridH = 2)
        assertEquals(255.0, frame.meanLuma(), 0.0)
    }
}
