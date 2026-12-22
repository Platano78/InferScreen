package app.inferscreen.ui.cockpit

import kotlin.math.abs

/** Pure-Kotlin decision logic for the finger-tracking swipe pager.
 *  Zero Android imports so it unit tests on the JVM. */
object SwipePagerLogic {

    const val DOMINANCE = 1.3f
    const val COMMIT_FRACTION = 0.30f
    const val COMMIT_VELOCITY_PX_PER_S = 700f
    const val COMMIT_MIN_DISTANCE_PX = 60f
    const val SETTLE_MIN_MS = 120L
    const val SETTLE_MAX_MS = 220L
    const val SETTLE_MIN_SPEED_PX_PER_S = 400f

    /** True when the finger has moved far enough and mostly horizontally to begin a drag. */
    fun startsDrag(dx: Float, dy: Float, slopPx: Float): Boolean {
        return abs(dx) >= slopPx && abs(dx) >= DOMINANCE * abs(dy)
    }

    /** Clamp a pixel offset to the valid drag range. */
    fun clampOffset(dx: Float, widthPx: Float): Float {
        return dx.coerceIn(-widthPx, widthPx)
    }

    /** True when the finger release should commit to the neighbour screen. */
    fun commits(dx: Float, vx: Float, widthPx: Float): Boolean {
        val dist = abs(dx)
        val opposing = abs(vx) >= COMMIT_VELOCITY_PX_PER_S && vx * dx < 0f
        val byDistance = dist >= COMMIT_FRACTION * widthPx
        val byVelocity = abs(vx) >= COMMIT_VELOCITY_PX_PER_S &&
            dist >= COMMIT_MIN_DISTANCE_PX &&
            vx * dx > 0f
        return !opposing && (byDistance || byVelocity)
    }

    /** Estimated scroll duration in ms for a settling animation. */
    fun settleDurationMs(remainingPx: Float, vx: Float): Long {
        val raw = (abs(remainingPx) / maxOf(abs(vx), SETTLE_MIN_SPEED_PX_PER_S) * 1000f).toLong()
        return raw.coerceIn(SETTLE_MIN_MS, SETTLE_MAX_MS)
    }

    /** True when the finger is moving leftward (toward the next screen). */
    fun isForward(offset: Float): Boolean {
        return offset < 0f
    }
}
