package app.inferscreen.ui.arbiter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pages hide when they cannot work: with no cockpit URL the swipe cycle is HOME alone. */
class SurfaceArbiterPagesTest {

    @Test
    fun `swipeOrder with a cockpit url is the full order`() {
        assertEquals(SurfaceArbiter.SWIPE_SURFACE_ORDER, SurfaceArbiter.swipeOrder(true))
    }

    @Test
    fun `swipeOrder without a cockpit url is HOME alone`() {
        assertEquals(listOf(Surface.OVERVIEW), SurfaceArbiter.swipeOrder(false))
    }

    @Test
    fun `wayfinding is null for a cycle of one`() {
        val one = SurfaceArbiter.swipeOrder(false)
        assertNull(surfaceWayfindingText(Surface.OVERVIEW, one))
        assertNull(surfaceWayfindingText(Surface.DECK, one))
    }

    @Test
    fun `wayfinding still numbers the full cycle`() {
        assertEquals("1/3  HOME", surfaceWayfindingText(Surface.OVERVIEW, SurfaceArbiter.swipeOrder(true)))
    }

    private fun room(): SurfaceArbiter = SurfaceArbiter().apply {
        onFetchResult(true); onCacheAvailable(true); onLuma(50.0); onPresence(false, 0)
    }

    @Test
    fun `a swipe with no cockpit url stays on HOME both ways`() {
        val a = room().apply { setCockpitConfigured(false) }
        assertEquals(Surface.OVERVIEW, a.swipeTarget(true))
        assertEquals(Surface.OVERVIEW, a.swipeTarget(false))
        a.onSwipe(true, 0)
        assertEquals(Surface.OVERVIEW, a.evaluate(0).surface)
        a.onSwipe(false, 1)
        assertEquals(Surface.OVERVIEW, a.evaluate(1).surface)
    }

    @Test
    fun `opening DECK or COCKPIT is refused with no cockpit url`() {
        val a = room().apply { setCockpitConfigured(false) }
        a.onOpenSurface(Surface.DECK, 0)
        assertEquals(Surface.OVERVIEW, a.evaluate(0).surface)
        a.onOpenSurface(Surface.COCKPIT, 1)
        assertEquals(Surface.OVERVIEW, a.evaluate(1).surface)
    }

    @Test
    fun `VOICE still opens and swipes back to HOME with no cockpit url`() {
        val a = room().apply { setCockpitConfigured(false) }
        a.onOpenSurface(Surface.VOICE, 0)
        assertEquals(Surface.VOICE, a.evaluate(0).surface)
        a.onSwipe(true, 1)
        assertEquals(Surface.OVERVIEW, a.evaluate(1).surface)
    }

    @Test
    fun `removing the cockpit url while on DECK drops back to HOME`() {
        val a = room()
        a.onSwipe(true, 0)
        assertEquals(Surface.DECK, a.evaluate(0).surface)
        a.setCockpitConfigured(false)
        assertEquals(Surface.OVERVIEW, a.evaluate(1).surface)
    }

    @Test
    fun `adding the cockpit url restores the three stop cycle`() {
        val a = room().apply { setCockpitConfigured(false); setCockpitConfigured(true) }
        assertEquals(Surface.DECK, a.swipeTarget(true))
        assertEquals(Surface.COCKPIT, a.swipeTarget(false))
    }

    @Test
    fun `the default arbiter keeps the full cycle`() {
        assertEquals(Surface.DECK, room().swipeTarget(true))
    }
}
