package app.inferscreen.ui.cockpit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipePagerLogicTest {

    // startsDrag

    @Test
    fun `startsDrag over slop horizontal`() {
        assertTrue(SwipePagerLogic.startsDrag(20f, 0f, 16f))
    }

    @Test
    fun `startsDrag under slop`() {
        assertFalse(SwipePagerLogic.startsDrag(15f, 0f, 16f))
    }

    @Test
    fun `startsDrag equal dx dy`() {
        assertFalse(SwipePagerLogic.startsDrag(20f, 20f, 16f))
    }

    @Test
    fun `startsDrag dominant x`() {
        assertTrue(SwipePagerLogic.startsDrag(30f, 20f, 16f))
    }

    @Test
    fun `startsDrag negative dx`() {
        assertTrue(SwipePagerLogic.startsDrag(-40f, 5f, 16f))
    }

    // clampOffset

    @Test
    fun `clampOffset negative exceeds`() {
        assertEquals(-960f, SwipePagerLogic.clampOffset(-1200f, 960f))
    }

    @Test
    fun `clampOffset within range`() {
        assertEquals(500f, SwipePagerLogic.clampOffset(500f, 960f))
    }

    @Test
    fun `clampOffset positive exceeds`() {
        assertEquals(960f, SwipePagerLogic.clampOffset(1200f, 960f))
    }

    // commits

    @Test
    fun `commits by distance positive`() {
        // 300 >= 0.3 * 960 = 288
        assertTrue(SwipePagerLogic.commits(300f, 0f, 960f))
    }

    @Test
    fun `commits just under distance`() {
        // 287 < 288
        assertFalse(SwipePagerLogic.commits(287f, 0f, 960f))
    }

    @Test
    fun `commits by velocity`() {
        // velocity >= 700, dist >= 60, vx*dx > 0
        assertTrue(SwipePagerLogic.commits(100f, 800f, 960f))
    }

    @Test
    fun `commits velocity but under min distance`() {
        // dist=59 < 60
        assertFalse(SwipePagerLogic.commits(59f, 2000f, 960f))
    }

    @Test
    fun `commits opposing velocity`() {
        // vx*dx < 0
        assertFalse(SwipePagerLogic.commits(100f, -800f, 960f))
    }

    @Test
    fun `commits opposing velocity with large distance`() {
        // still opposing
        assertFalse(SwipePagerLogic.commits(400f, -800f, 960f))
    }

    @Test
    fun `commits velocity just under threshold`() {
        // vx=699 < 700
        assertFalse(SwipePagerLogic.commits(100f, 699f, 960f))
    }

    @Test
    fun `commits negative by distance`() {
        // |-300| >= 288
        assertTrue(SwipePagerLogic.commits(-300f, 0f, 960f))
    }

    @Test
    fun `commits negative by velocity`() {
        // vx=-800, dx=-100, vx*dx=80000>0
        assertTrue(SwipePagerLogic.commits(-100f, -800f, 960f))
    }

    // settleDurationMs

    @Test
    fun `settle duration zero velocity`() {
        // 480 / max(0, 400) * 1000 = 1200, clamped to 220
        assertEquals(220L, SwipePagerLogic.settleDurationMs(480f, 0f))
    }

    @Test
    fun `settle duration short remaining`() {
        // 24 / max(1000, 400) * 1000 = 24, clamped to 120
        assertEquals(120L, SwipePagerLogic.settleDurationMs(24f, 1000f))
    }

    @Test
    fun `settle duration exact`() {
        // 200 / 1000 * 1000 = 200
        assertEquals(200L, SwipePagerLogic.settleDurationMs(200f, 1000f))
    }

    @Test
    fun `settle duration negative values`() {
        // abs(-200) / max(1000, 400) * 1000 = 200
        assertEquals(200L, SwipePagerLogic.settleDurationMs(-200f, -1000f))
    }

    // isForward

    @Test
    fun `isForward negative offset`() {
        assertTrue(SwipePagerLogic.isForward(-10f))
    }

    @Test
    fun `isForward positive offset`() {
        assertFalse(SwipePagerLogic.isForward(10f))
    }

    @Test
    fun `isForward zero offset`() {
        assertFalse(SwipePagerLogic.isForward(0f))
    }
}
