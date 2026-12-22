package app.inferscreen.ui.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LumaDownsamplerTest {

    @Test
    fun `signed-byte handling -- 0xFF bytes read as luma 255, never -1 or 127`() {
        // A raw byte of 0xFF is -1 as a signed Kotlin Byte. Without "and 0xFF" this would sum to
        // -1 (or, with a naive abs/half-fix, 127) instead of the correct 255 -- and every bright
        // pixel in a real frame would go negative, silently inverting the detector.
        val plane = ByteArray(4) { 0xFF.toByte() }
        val frame = downsampleLuma(plane, width = 2, height = 2, rowStride = 2, pixelStride = 1, gridW = 1, gridH = 1)
        assertEquals(255, frame.luma[0])
    }

    @Test
    fun `rowStride greater than width -- padding bytes are never sampled`() {
        // 2x2 image, row-padded to 4 bytes/row. Real pixels are 10; the padding bytes hold a
        // wildly different value (200) that must never enter the average.
        val plane = byteArrayOf(10, 10, 200.toByte(), 200.toByte(), 10, 10, 200.toByte(), 200.toByte())
        val frame = downsampleLuma(plane, width = 2, height = 2, rowStride = 4, pixelStride = 1, gridW = 1, gridH = 1)
        assertEquals(10, frame.luma[0])
    }

    @Test
    fun `pixelStride greater than 1 -- interleaved filler bytes are skipped`() {
        // 2 real pixels (50, 60) interleaved with filler bytes (200) that must never be sampled.
        val plane = byteArrayOf(50, 200.toByte(), 60, 200.toByte())
        val frame = downsampleLuma(plane, width = 2, height = 1, rowStride = 4, pixelStride = 2, gridW = 1, gridH = 1)
        assertEquals(55, frame.luma[0]) // (50 + 60) / 2, integer division
    }

    @Test
    fun `uniform input produces a uniform output across every cell`() {
        val plane = ByteArray(16) { 42 }
        val frame = downsampleLuma(plane, width = 4, height = 4, rowStride = 4, pixelStride = 1, gridW = 2, gridH = 2)
        assertEquals(4, frame.luma.size)
        assertTrue(frame.luma.all { it == 42 })
    }

    @Test
    fun `a known left-right split pattern pins the exact per-cell averages, not just no-throw`() {
        // 4x2 image: left half (x < 2) is 0, right half (x >= 2) is 100, both rows identical.
        val row = byteArrayOf(0, 0, 100, 100)
        val plane = row + row
        val frame = downsampleLuma(plane, width = 4, height = 2, rowStride = 4, pixelStride = 1, gridW = 2, gridH = 1)
        assertEquals(listOf(0, 100), frame.luma.toList())
    }

    @Test
    fun `degenerate -- non-positive width, height, gridW or gridH each return a correctly-sized all-zero frame without throwing`() {
        val plane = ByteArray(16) { 99 }
        val zeroWidth = downsampleLuma(plane, width = 0, height = 4, rowStride = 4, pixelStride = 1, gridW = 3, gridH = 2)
        assertEquals(3 * 2, zeroWidth.luma.size)
        assertTrue(zeroWidth.luma.all { it == 0 })

        val zeroHeight = downsampleLuma(plane, width = 4, height = 0, rowStride = 4, pixelStride = 1, gridW = 3, gridH = 2)
        assertTrue(zeroHeight.luma.all { it == 0 })

        val zeroGridW = downsampleLuma(plane, width = 4, height = 4, rowStride = 4, pixelStride = 1, gridW = 0, gridH = 2)
        assertEquals(0, zeroGridW.luma.size)

        val zeroGridH = downsampleLuma(plane, width = 4, height = 4, rowStride = 4, pixelStride = 1, gridW = 3, gridH = 0)
        assertEquals(0, zeroGridH.luma.size)
    }

    @Test
    fun `degenerate -- a negative grid dimension never throws, and the frame reports itself invalid`() {
        val plane = ByteArray(16) { 99 }
        val frame = downsampleLuma(plane, width = 4, height = 4, rowStride = 4, pixelStride = 1, gridW = -1, gridH = 2)
        assertTrue("a negative grid dimension can never describe a real, sample-bearing frame", !frame.isValid())
    }

    @Test
    fun `a short, truncated yPlane yields black (0) cells rather than throwing -- NOT presence-equivalent to a real dark frame`() {
        // Only the first 2 of the 16 bytes a 4x4 plane would need are present. The
        // "idx in yPlane.indices" guard means every out-of-range sample is simply skipped, so a
        // cell with zero in-range samples reads 0 (count == 0 falls back to 0), not an exception.
        // Documented, not changed: a previously-real frame diffed against these zeroed cells
        // would read as large motion, since 0 looks nothing like a plausible ambient luma value.
        val truncated = byteArrayOf(10, 10)
        val frame = downsampleLuma(truncated, width = 4, height = 4, rowStride = 4, pixelStride = 1, gridW = 2, gridH = 2)
        assertEquals(4, frame.luma.size)
        // Cell (0,0) covers indices 0,1,4,5 -- only 0 and 1 exist in the truncated plane, so it
        // is NOT all-zero (it averages the two real samples it can reach).
        assertEquals(10, frame.luma[0])
        // Every other cell has zero in-range samples and reads black.
        assertEquals(listOf(10, 0, 0, 0), frame.luma.toList())
    }
}
