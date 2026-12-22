package app.inferscreen.ui.arbiter

import org.junit.Assert.assertEquals
import org.junit.Test

class SurfaceArbiterSwipeTargetTest {

    @Test
    fun `fresh arbiter swipeTarget forward lands on DECK`() {
        val a = SurfaceArbiter()
        assertEquals(Surface.DECK, a.swipeTarget(true))
    }

    @Test
    fun `fresh arbiter swipeTarget backward lands on COCKPIT`() {
        val a = SurfaceArbiter()
        assertEquals(Surface.COCKPIT, a.swipeTarget(false))
    }

    @Test
    fun `calling swipeTarget twice returns the same result`() {
        val a = SurfaceArbiter()
        val first = a.swipeTarget(true)
        val second = a.swipeTarget(true)
        assertEquals(first, second)
    }

    @Test
    fun `after one forward swipe target forward is COCKPIT and backward is OVERVIEW`() {
        val a = SurfaceArbiter()
        a.onSwipe(true, 0L)
        assertEquals(Surface.COCKPIT, a.swipeTarget(true))
        assertEquals(Surface.OVERVIEW, a.swipeTarget(false))
    }

    @Test
    fun `after three forward swipes target forward is DECK`() {
        val a = SurfaceArbiter()
        a.onSwipe(true, 0L)
        a.onSwipe(true, 0L)
        a.onSwipe(true, 0L)
        assertEquals(Surface.DECK, a.swipeTarget(true))
    }

    @Test
    fun `from VOICE swipeTarget is OVERVIEW in both directions`() {
        val a = SurfaceArbiter()
        a.onOpenSurface(Surface.VOICE, 0L)
        assertEquals(Surface.OVERVIEW, a.swipeTarget(true))
        assertEquals(Surface.OVERVIEW, a.swipeTarget(false))
    }

    @Test
    fun `swipeTarget does not move the arbiter off VOICE`() {
        val a = SurfaceArbiter()
        a.onOpenSurface(Surface.VOICE, 0L)
        a.swipeTarget(true)
        assertEquals(Surface.VOICE, a.evaluate(0L).surface)
    }
}
