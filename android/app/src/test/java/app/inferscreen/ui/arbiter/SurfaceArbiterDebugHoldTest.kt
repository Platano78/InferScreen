package app.inferscreen.ui.arbiter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SurfaceArbiterDebugHoldTest {

    private fun attentionArbiter() = SurfaceArbiter().apply {
        onPresence(true, 0L)
        onSessionsAttention(true)
    }

    @Test
    fun `without a hold attention still wins as before`() {
        val d = attentionArbiter().evaluate(1_000L)
        assertEquals(Surface.COCKPIT, d.surface)
        assertEquals("attention", d.reason)
    }

    @Test
    fun `hold blocks attention`() {
        val a = attentionArbiter()
        a.onDebugHold(Surface.OVERVIEW, 600_000L, 0L)
        val d = a.evaluate(1_000L)
        assertEquals(Surface.OVERVIEW, d.surface)
        assertEquals("debug_hold", d.reason)
    }

    @Test
    fun `hold blocks ask alarm and idle art`() {
        val a = SurfaceArbiter()
        a.onPresence(false, 0L)
        a.onFetchResult(true)
        a.onCacheAvailable(true)
        a.onLuma(100.0)
        a.onHostAlarm(true)
        a.onPendingAsk(true)
        a.onDebugHold(Surface.DECK, 10_000L, 0L)
        assertEquals(Surface.DECK, a.evaluate(5_000L).surface)
    }

    @Test
    fun `hold expires on elapsed time and attention resumes`() {
        val a = attentionArbiter()
        a.onDebugHold(Surface.OVERVIEW, 10_000L, 0L)
        assertEquals(Surface.OVERVIEW, a.evaluate(9_999L).surface)
        assertEquals(Surface.COCKPIT, a.evaluate(10_000L).surface)
        assertNull(a.debugHoldRemainingMs(10_000L))
    }

    @Test
    fun `remaining counts down`() {
        val a = SurfaceArbiter()
        a.onDebugHold(Surface.COCKPIT, 10_000L, 1_000L)
        assertEquals(7_000L, a.debugHoldRemainingMs(4_000L))
    }

    @Test
    fun `swipe clears the hold and steps from the held surface`() {
        val a = attentionArbiter()
        a.onDebugHold(Surface.DECK, 600_000L, 0L)
        assertEquals(Surface.COCKPIT, a.swipeTarget(true))
        a.onSwipe(true, 1_000L)
        assertNull(a.debugHoldRemainingMs(1_000L))
        assertEquals(Surface.COCKPIT, a.evaluate(1_000L).surface)
        assertEquals("swipe", a.evaluate(1_000L).reason)
    }

    @Test
    fun `release clears the hold`() {
        val a = attentionArbiter()
        a.onDebugHold(Surface.OVERVIEW, 600_000L, 0L)
        a.onDebugRelease()
        assertNull(a.debugHoldRemainingMs(1L))
        assertEquals(Surface.COCKPIT, a.evaluate(1_000L).surface)
    }

    @Test
    fun `new hold replaces the old one`() {
        val a = SurfaceArbiter()
        a.onDebugHold(Surface.DECK, 600_000L, 0L)
        a.onDebugHold(Surface.VOICE, 600_000L, 0L)
        assertEquals(Surface.VOICE, a.evaluate(1L).surface)
    }
}
