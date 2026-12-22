package app.inferscreen.net.cockpit

import org.junit.Assert.assertEquals
import org.junit.Test

/** Idea 27 slice G1: `deviceInfo.ts:270-271,347`'s fast-poll cadence, ported to [FastPollWindow]. */
class FastPollWindowTest {

    @Test
    fun `before any requestFastPoll, delay is always the steady cadence`() {
        val w = FastPollWindow()
        assertEquals(5000L, w.delayMs(nowMs = 0L, steadyPollMs = 5000L))
        assertEquals(5000L, w.delayMs(nowMs = 999_999L, steadyPollMs = 5000L))
    }

    @Test
    fun `requestFastPoll arms the fast cadence for exactly FAST_POLL_WINDOW_MS`() {
        val w = FastPollWindow()
        w.requestFastPoll(nowMs = 1000L)
        assertEquals(FastPollWindow.FAST_POLL_MS, w.delayMs(nowMs = 1000L, steadyPollMs = 5000L))
        assertEquals(FastPollWindow.FAST_POLL_MS, w.delayMs(nowMs = 1000L + FastPollWindow.FAST_POLL_WINDOW_MS - 1, steadyPollMs = 5000L))
        assertEquals(5000L, w.delayMs(nowMs = 1000L + FastPollWindow.FAST_POLL_WINDOW_MS, steadyPollMs = 5000L))
    }

    @Test
    fun `a second requestFastPoll re-arms the window from its own nowMs`() {
        val w = FastPollWindow()
        w.requestFastPoll(nowMs = 0L)
        w.requestFastPoll(nowMs = 10_000L)
        assertEquals(FastPollWindow.FAST_POLL_MS, w.delayMs(nowMs = 10_000L + FastPollWindow.FAST_POLL_WINDOW_MS - 1, steadyPollMs = 5000L))
        assertEquals(5000L, w.delayMs(nowMs = 10_000L + FastPollWindow.FAST_POLL_WINDOW_MS, steadyPollMs = 5000L))
    }
}
