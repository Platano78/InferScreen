package app.inferscreen.net.cockpit

/** Idea 27 slice G1: `deviceInfo.ts:270-271`'s `FAST_POLL_MS`/`FAST_POLL_WINDOW_MS` -- ported
 *  literally (1s cadence for 15s after an action fires, closing the real-state gap
 *  `router-control.sh switch` leaves per `deviceInfo.ts:266-269`'s own comment). Pure and
 *  Android-free so [DeviceInfoClient]'s cadence choice is unit-testable without a poll loop;
 *  mirrors `deviceInfo.ts:277-280`'s module-level `fastUntil`/`requestFastPoll` exactly, just as
 *  a small stateful class instead of a module closure. Callers own the clock (elapsedRealtime,
 *  matching every other timer in this app -- never wall-clock) and pass "now" explicitly rather
 *  than this class reading it itself, so a test can drive it deterministically. */
class FastPollWindow {
    private var fastUntilMs: Long = 0L

    /** `deviceInfo.ts:278-280`'s `requestFastPoll()`. Idempotent to call repeatedly -- each call
     *  simply re-arms the window from `nowMs`, same as the reference reassigning `fastUntil`. */
    fun requestFastPoll(nowMs: Long) {
        fastUntilMs = nowMs + FAST_POLL_WINDOW_MS
    }

    /** `deviceInfo.ts:347`'s `Date.now() < fastUntil ? FAST_POLL_MS : POLL_MS`. */
    fun delayMs(nowMs: Long, steadyPollMs: Long): Long =
        if (nowMs < fastUntilMs) FAST_POLL_MS else steadyPollMs

    companion object {
        /** `deviceInfo.ts:270`. */
        const val FAST_POLL_MS = 1000L
        /** `deviceInfo.ts:271`. */
        const val FAST_POLL_WINDOW_MS = 15000L
    }
}
