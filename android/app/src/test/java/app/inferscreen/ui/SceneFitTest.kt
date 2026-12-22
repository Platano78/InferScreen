package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SceneFitTest {

    private val d = 0.001f

    private fun fit(vw: Int, vh: Int, fw: Int = 960, fh: Int = 480) = SceneFit.cover(vw, vh, fw, fh)

    @Test
    fun `the Echo view is the identity`() {
        val f = fit(960, 480)
        assertEquals(1f, f.scale, d)
        assertEquals(0f, f.offX, d)
        assertEquals(0f, f.offY, d)
    }

    @Test
    fun `a 2 to 1 screen scales the frame by 2_25 with no crop`() {
        val f = fit(2160, 1080)
        assertEquals(2.25f, f.scale, d)
        assertEquals(0f, f.offX, d)
        assertEquals(0f, f.offY, d)
    }

    @Test
    fun `a 16 by 10 tablet crops the width equally on both sides`() {
        val f = fit(2560, 1600)
        assertEquals(10f / 3f, f.scale, d)
        assertEquals(-320f, f.offX, d)
        assertEquals(0f, f.offY, d)
    }

    @Test
    fun `a 2_2 to 1 phone crops the height equally on both sides`() {
        val f = fit(3168, 1440)
        assertEquals(3.3f, f.scale, d)
        assertEquals(0f, f.offX, d)
        assertEquals(-72f, f.offY, d)
    }

    @Test
    fun `a zero sized view is the identity, never a divide by zero`() {
        assertEquals(SceneFit(1f, 0f, 0f), fit(0, 480))
        assertEquals(SceneFit(1f, 0f, 0f), fit(960, 0))
        assertEquals(SceneFit(1f, 0f, 0f), fit(960, 480, 0, 480))
        assertEquals(SceneFit(1f, 0f, 0f), fit(960, 480, 960, 0))
    }

    @Test
    fun `the scaled frame always covers the view, and is centred`() {
        val cases = listOf(
            intArrayOf(960, 480), intArrayOf(2160, 1080), intArrayOf(2560, 1600),
            intArrayOf(3168, 1440), intArrayOf(1080, 2400), intArrayOf(1920, 1200)
        )
        for (c in cases) {
            val f = fit(c[0], c[1])
            val w = 960 * f.scale
            val h = 480 * f.scale
            assertEquals(c[0].toFloat(), w + 2 * f.offX, d) // centred: left crop == right crop
            assertEquals(c[1].toFloat(), h + 2 * f.offY, d)
            assertEquals(true, w >= c[0] - d) // cover: no letterbox on either axis
            assertEquals(true, h >= c[1] - d)
        }
    }
}