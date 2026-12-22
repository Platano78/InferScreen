package app.inferscreen.ui.arbiter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The swipe pager tells you nothing about where you are; this is the label it flashes instead.
 *  The order under test is the arbiter's OWN cycle constant, so a change to the swipe order that
 *  forgot to update the label fails here rather than on the wall. */
class SurfaceWayfindingTest {

    private val order = SurfaceArbiter.SWIPE_SURFACE_ORDER

    @Test
    fun `first stop reads 1 of 3 HOME`() {
        assertEquals("1/3  HOME", surfaceWayfindingText(Surface.OVERVIEW, order))
    }

    @Test
    fun `the middle stop reads 2 of 3 DECK`() {
        assertEquals("2/3  DECK", surfaceWayfindingText(Surface.DECK, order))
    }

    @Test
    fun `last stop reads 3 of 3 AGENTS`() {
        assertEquals("3/3  AGENTS", surfaceWayfindingText(Surface.COCKPIT, order))
    }

    @Test
    fun `a surface the swipe cannot reach has no indicator at all`() {
        assertNull(surfaceWayfindingText(Surface.ART, order))
        assertNull(surfaceWayfindingText(Surface.ASK, order))
        // VOICE left the cycle: it is entered by the corner hold, so it never claims a position.
        assertNull(surfaceWayfindingText(Surface.VOICE, order))
    }

    @Test
    fun `an empty or foreign order shows nothing rather than guessing`() {
        assertNull(surfaceWayfindingText(Surface.DECK, emptyList()))
        assertNull(surfaceWayfindingText(Surface.DECK, listOf(Surface.OVERVIEW, Surface.VOICE)))
    }

    @Test
    fun `the cycle is the three swipe stops, in swipe order`() {
        assertEquals(listOf(Surface.OVERVIEW, Surface.DECK, Surface.COCKPIT), order)
    }
}
