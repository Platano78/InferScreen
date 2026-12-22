package app.inferscreen.ui.cockpit

import kotlin.math.hypot

/** The HOME corner hold that opens VOICE (owner ruling 2026-12-18: voice left the swipe cycle).
 *  Press and hold inside the bottom-right square for [HOLD_MS].
 *
 *  Pure timing and geometry, no Android types, so the whole rule is JVM-testable: MainActivity
 *  peeks the touch stream in `dispatchTouchEvent` (the same non-consuming pattern as its header
 *  long press) and feeds the events here, then asks [fire] when its delayed callback runs. Because
 *  the activity never consumes the stream, a tap outside the corner, or on the presenter inside
 *  it, behaves exactly as before; and because any movement past [slopPx], a second finger, or the
 *  pager starting a drag ([dragStarted]) cancels the arm, a hold can never race a page swipe.
 *
 *  Coordinates are whatever space the caller uses consistently (the activity passes decor-view
 *  pixels); [fire] takes the caller's monotonic clock. */
class CornerHoldGesture {
    private var armed = false
    private var downX = 0f
    private var downY = 0f
    private var downAtMs = 0L
    private var slopPx = 0f

    /** A new primary press. Always resets any earlier arm; returns whether THIS press armed. */
    fun down(x: Float, y: Float, nowMs: Long, widthPx: Float, heightPx: Float, cornerPx: Float, slopPx: Float): Boolean {
        armed = inCorner(x, y, widthPx, heightPx, cornerPx)
        downX = x
        downY = y
        downAtMs = nowMs
        this.slopPx = slopPx
        return armed
    }

    /** Finger moved: past the slop (as a distance, so a diagonal drift counts) the hold is off. */
    fun move(x: Float, y: Float) {
        if (armed && hypot(x - downX, y - downY) > slopPx) armed = false
    }

    fun up() { armed = false }

    /** The page pager took the gesture as a horizontal drag. */
    fun dragStarted() { armed = false }

    /** A second finger touched down: not a hold. */
    fun pointerDown() { armed = false }

    /** True exactly once, when armed and [HOLD_MS] has elapsed since the press and the caller says
     *  the surface is eligible (HOME). An early call leaves the arm intact so the delayed callback
     *  can still succeed; an ineligible call spends it. */
    fun fire(nowMs: Long, eligible: Boolean = true): Boolean {
        if (!armed) return false
        if (nowMs - downAtMs < HOLD_MS) return false
        armed = false
        return eligible
    }

    companion object {
        const val HOLD_MS = 600L

        /** The corner is the bottom-right [cornerPx] square, edges included. */
        fun inCorner(x: Float, y: Float, widthPx: Float, heightPx: Float, cornerPx: Float): Boolean =
            x >= widthPx - cornerPx && x <= widthPx && y >= heightPx - cornerPx && y <= heightPx
    }
}
