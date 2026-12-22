package app.inferscreen.ui.arbiter

import org.junit.Assert.assertEquals
import org.junit.Test

/** [SurfaceArbiter.onOpenSurface]: the input the HOME corner hold uses to enter VOICE, now that
 *  VOICE is not a swipe stop. It sets the manual surface the way a swipe does. */
class SurfaceArbiterOpenSurfaceTest {

    private fun room(): SurfaceArbiter = SurfaceArbiter().apply {
        onFetchResult(true)
        onCacheAvailable(true)
        onLuma(50.0)
        onPresence(false, 0)
    }

    @Test
    fun `opening VOICE lands on VOICE with the swipe reason`() {
        val a = room()
        a.onOpenSurface(Surface.VOICE, 0)
        val d = a.evaluate(0)
        assertEquals(Surface.VOICE, d.surface)
        assertEquals("swipe", d.reason)
    }

    @Test
    fun `an opened VOICE expires after IDLE_MS of continuous absence, like a swipe`() {
        val a = room()
        a.onOpenSurface(Surface.VOICE, 0)
        assertEquals(Surface.VOICE, a.evaluate(SurfaceArbiter.IDLE_MS - 1).surface)
        assertEquals(Surface.ART, a.evaluate(SurfaceArbiter.IDLE_MS).surface)
    }

    @Test
    fun `opening restarts the absence clock when absent, like a swipe`() {
        val a = room()
        a.onOpenSurface(Surface.VOICE, SurfaceArbiter.IDLE_MS + 5)
        assertEquals(Surface.VOICE, a.evaluate(SurfaceArbiter.IDLE_MS + 6).surface)
    }

    @Test
    fun `a swipe forward from VOICE goes to OVERVIEW`() {
        val a = room()
        a.onOpenSurface(Surface.VOICE, 0)
        a.onSwipe(true, 1)
        assertEquals(Surface.OVERVIEW, a.evaluate(1).surface)
    }

    @Test
    fun `a swipe backward from VOICE goes to OVERVIEW too`() {
        val a = room()
        a.onOpenSurface(Surface.VOICE, 0)
        a.onSwipe(false, 1)
        assertEquals(Surface.OVERVIEW, a.evaluate(1).surface)
    }

    @Test
    fun `after leaving VOICE the cycle resumes from HOME`() {
        val a = room()
        a.onOpenSurface(Surface.VOICE, 0)
        a.onSwipe(false, 1)
        a.onSwipe(true, 2)
        assertEquals(Surface.DECK, a.evaluate(2).surface)
    }

    @Test
    fun `opening a surface ends a debug hold, like a swipe`() {
        val a = room()
        a.onDebugHold(Surface.DECK, 600_000L, 0L)
        a.onOpenSurface(Surface.VOICE, 1)
        assertEquals(Surface.VOICE, a.evaluate(1).surface)
    }

    @Test
    fun `a swipe off a debug-held VOICE also lands on OVERVIEW`() {
        val a = room()
        a.onDebugHold(Surface.VOICE, 600_000L, 0L)
        assertEquals(Surface.OVERVIEW, a.swipeTarget(true))
        assertEquals(Surface.OVERVIEW, a.swipeTarget(false))
    }

    @Test
    fun `opening ART or ASK is refused, they are not manual surfaces`() {
        val a = room()
        a.onOpenSurface(Surface.ART, 0)
        a.onOpenSurface(Surface.ASK, 0)
        assertEquals(Surface.OVERVIEW, a.evaluate(0).surface)
    }

    @Test
    fun `opening OVERVIEW returns to the resting stop`() {
        val a = room()
        a.onOpenSurface(Surface.VOICE, 0)
        a.onOpenSurface(Surface.OVERVIEW, 1)
        assertEquals(Surface.OVERVIEW, a.evaluate(1).surface)
    }

    @Test
    fun `attention never forces DECK even after opening it`() {
        val a = room()
        a.onOpenSurface(Surface.DECK, 0)
        a.onSessionsAttention(true)
        assertEquals(Surface.DECK, a.evaluate(0).surface)
    }
}
