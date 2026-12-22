package app.inferscreen.ui.cockpit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The HOME corner hold that opens VOICE (owner ruling 2026-12-18): press and hold inside the
 *  bottom-right corner for 600 ms. Pure timing and geometry; MainActivity peeks the touch stream
 *  and feeds this, so it can neither swallow a tap nor race a page drag. Panel is 960x480 here,
 *  corner 96 px, slop 10 px (device values come from density and ViewConfiguration). */
class CornerHoldGestureTest {

    private val w = 960f
    private val h = 480f
    private val corner = 96f
    private val slop = 10f

    private fun gesture() = CornerHoldGesture()

    private fun CornerHoldGesture.pressInCorner(at: Long = 0L): Boolean = down(900f, 440f, at, w, h, corner, slop)

    @Test
    fun `the hold time is 600 ms`() {
        assertEquals(600L, CornerHoldGesture.HOLD_MS)
    }

    @Test
    fun `inCorner is true inside the bottom-right square and on its edges`() {
        assertTrue(CornerHoldGesture.inCorner(900f, 440f, w, h, corner))
        assertTrue(CornerHoldGesture.inCorner(w - corner, h - corner, w, h, corner))
        assertTrue(CornerHoldGesture.inCorner(w, h, w, h, corner))
    }

    @Test
    fun `inCorner is false outside it`() {
        assertFalse(CornerHoldGesture.inCorner(w - corner - 1f, 440f, w, h, corner))
        assertFalse(CornerHoldGesture.inCorner(900f, h - corner - 1f, w, h, corner))
        assertFalse(CornerHoldGesture.inCorner(10f, 10f, w, h, corner))
        assertFalse(CornerHoldGesture.inCorner(10f, 440f, w, h, corner))
        assertFalse(CornerHoldGesture.inCorner(900f, 10f, w, h, corner))
    }

    @Test
    fun `a press outside the corner never arms`() {
        val g = gesture()
        assertFalse(g.down(400f, 240f, 0L, w, h, corner, slop))
        assertFalse(g.fire(5_000L))
    }

    @Test
    fun `a press inside the corner arms`() {
        val g = gesture()
        assertTrue(g.pressInCorner())
    }

    @Test
    fun `held for less than 600 ms does not fire`() {
        val g = gesture()
        g.pressInCorner(1_000L)
        assertFalse(g.fire(1_599L))
    }

    @Test
    fun `held for 600 ms fires once`() {
        val g = gesture()
        g.pressInCorner(1_000L)
        assertTrue(g.fire(1_600L))
        assertFalse(g.fire(1_700L))
    }

    @Test
    fun `an early check does not spend the arm`() {
        val g = gesture()
        g.pressInCorner(0L)
        assertFalse(g.fire(100L))
        assertTrue(g.fire(600L))
    }

    @Test
    fun `lifting the finger before 600 ms cancels it`() {
        val g = gesture()
        g.pressInCorner(0L)
        g.up()
        assertFalse(g.fire(700L))
    }

    @Test
    fun `moving within the slop keeps it armed`() {
        val g = gesture()
        g.pressInCorner(0L)
        g.move(905f, 445f)
        assertTrue(g.fire(600L))
    }

    @Test
    fun `moving beyond the slop cancels it`() {
        val g = gesture()
        g.pressInCorner(0L)
        g.move(900f - 11f, 440f)
        assertFalse(g.fire(600L))
    }

    @Test
    fun `slop is measured as distance, so a diagonal drift counts`() {
        val g = gesture()
        g.pressInCorner(0L)
        g.move(900f + 8f, 440f + 8f)
        assertFalse(g.fire(600L))
    }

    @Test
    fun `a page drag starting cancels it`() {
        val g = gesture()
        g.pressInCorner(0L)
        g.dragStarted()
        assertFalse(g.fire(600L))
    }

    @Test
    fun `a second finger cancels it`() {
        val g = gesture()
        g.pressInCorner(0L)
        g.pointerDown()
        assertFalse(g.fire(600L))
    }

    @Test
    fun `a new press after a cancel arms afresh and times from its own down`() {
        val g = gesture()
        g.pressInCorner(0L)
        g.up()
        g.pressInCorner(5_000L)
        assertFalse(g.fire(5_599L))
        assertTrue(g.fire(5_600L))
    }

    @Test
    fun `a press outside after an armed one disarms it`() {
        val g = gesture()
        g.pressInCorner(0L)
        g.down(10f, 10f, 100L, w, h, corner, slop)
        assertFalse(g.fire(1_000L))
    }

    @Test
    fun `a fire is refused when the surface is not HOME`() {
        val g = gesture()
        g.pressInCorner(0L)
        assertFalse(g.fire(600L, eligible = false))
    }
}
