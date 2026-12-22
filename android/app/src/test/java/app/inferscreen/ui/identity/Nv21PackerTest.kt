package app.inferscreen.ui.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Nv21PackerTest {

    @Test
    fun `no padding, pixelStride 1 -- Y then interleaved V,U`() {
        val y = byteArrayOf(10, 20, 30, 40) // 2x2, rowStride 2
        val u = byteArrayOf(100) // 1x1 chroma, rowStride 1, pixelStride 1
        val v = byteArrayOf(200.toByte())
        val nv21 = packNv21(
            yPlane = y, yRowStride = 2, yPixelStride = 1,
            uPlane = u, uRowStride = 1, uPixelStride = 1,
            vPlane = v, vRowStride = 1, vPixelStride = 1,
            width = 2, height = 2,
        )
        assertEquals(listOf(10, 20, 30, 40, 200, 100), nv21.map { it.toInt() and 0xFF })
    }

    @Test
    fun `Y rowStride greater than width -- padding bytes never sampled`() {
        // 2x2 image, Y rows padded to 4 bytes/row. Real pixels are 10/20/30/40; the padding
        // bytes hold 200, a wildly different value that must never end up in the output.
        val padByte = 200.toByte()
        val y = byteArrayOf(10, 20, padByte, padByte, 30, 40, padByte, padByte)
        val u = byteArrayOf(50)
        val v = byteArrayOf(60)
        val nv21 = packNv21(
            yPlane = y, yRowStride = 4, yPixelStride = 1,
            uPlane = u, uRowStride = 1, uPixelStride = 1,
            vPlane = v, vRowStride = 1, vPixelStride = 1,
            width = 2, height = 2,
        )
        assertEquals(listOf(10, 20, 30, 40, 60, 50), nv21.map { it.toInt() and 0xFF })
    }

    @Test
    fun `chroma pixelStride 2 -- interleaved filler bytes are skipped for both U and V`() {
        // 4x2 luma -> 2x1 chroma. U and V planes each carry their real sample followed by a
        // filler byte (pixelStride 2), the classic semi-planar interleave shape.
        val y = ByteArray(8) { 5 }
        val u = byteArrayOf(11, 99.toByte(), 22, 99.toByte()) // two chroma samples, pixelStride 2
        val v = byteArrayOf(33, 88.toByte(), 44, 88.toByte())
        val nv21 = packNv21(
            yPlane = y, yRowStride = 4, yPixelStride = 1,
            uPlane = u, uRowStride = 4, uPixelStride = 2,
            vPlane = v, vRowStride = 4, vPixelStride = 2,
            width = 4, height = 2,
        )
        val chroma = nv21.drop(8).map { it.toInt() and 0xFF }
        assertEquals(listOf(33, 11, 44, 22), chroma) // V,U pairs for chroma cell (0,0) then (1,0)
    }

    @Test
    fun `0xFF bytes read as 255, never -1`() {
        val y = byteArrayOf(0xFF.toByte())
        val nv21 = packNv21(
            yPlane = y, yRowStride = 1, yPixelStride = 1,
            uPlane = ByteArray(0), uRowStride = 1, uPixelStride = 1,
            vPlane = ByteArray(0), vRowStride = 1, vPixelStride = 1,
            width = 1, height = 1,
        )
        assertEquals(255, nv21[0].toInt() and 0xFF)
    }

    @Test
    fun `a truncated plane reads 0 for out-of-range samples instead of throwing`() {
        val y = byteArrayOf(10) // only 1 of the 4 bytes a 2x2 plane needs
        val nv21 = packNv21(
            yPlane = y, yRowStride = 2, yPixelStride = 1,
            uPlane = ByteArray(0), uRowStride = 1, uPixelStride = 1,
            vPlane = ByteArray(0), vRowStride = 1, vPixelStride = 1,
            width = 2, height = 2,
        )
        assertEquals(listOf(10, 0, 0, 0), nv21.take(4).map { it.toInt() and 0xFF })
    }

    @Test
    fun `degenerate width or height returns an empty array without throwing`() {
        assertTrue(packNv21(ByteArray(0), 0, 1, ByteArray(0), 0, 1, ByteArray(0), 0, 1, 0, 4).isEmpty())
        assertTrue(packNv21(ByteArray(0), 0, 1, ByteArray(0), 0, 1, ByteArray(0), 0, 1, 4, 0).isEmpty())
    }

    @Test
    fun `output length is width times height plus twice the chroma cell count, for odd dimensions too`() {
        val y = ByteArray(9) { 1 } // 3x3
        val u = ByteArray(4) { 2 } // 2x2 chroma (ceil(3/2))
        val v = ByteArray(4) { 3 }
        val nv21 = packNv21(
            yPlane = y, yRowStride = 3, yPixelStride = 1,
            uPlane = u, uRowStride = 2, uPixelStride = 1,
            vPlane = v, vRowStride = 2, vPixelStride = 1,
            width = 3, height = 3,
        )
        assertEquals(9 + 2 * 4, nv21.size)
    }
}
