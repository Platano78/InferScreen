package app.inferscreen.ui.cockpit

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.VelocityTracker
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/** Idea 27, slice D/E: activity_main.xml's root -- claims ONLY a clear horizontal fling (the
 *  three-stop HOME/DECK/AGENTS cycle, either direction, and a swipe off VOICE back to HOME) so host taps,
 *  art pokes and the PTT band's own press-and-hold stay untouched. An onInterceptTouchEvent
 *  alone can't do this: intercepting the gesture BEFORE it reaches a child requires
 *  onInterceptTouchEvent, which only a ViewGroup has -- hence this being the activity's root
 *  FrameLayout subclass rather than a touch listener bolted onto it.
 *
 *  [holdKeyBounds] is screen-space (matches [MotionEvent.getRawX]/[getRawY]) -- a gesture whose
 *  ACTION_DOWN lands inside it is never intercepted, checked once per gesture (not re-checked on
 *  every MOVE) so a finger that starts on the key and drifts off it still can't be stolen.
 *
 *  Renamed from `pttBandBounds` by the voice port: the footer band it named no longer exists, and
 *  what it now excludes is the voice instrument's machined TALK key. Same mechanism, same reason
 *  (a press-and-hold must not be read as a fling), different piece of hardware. */
class CockpitSwipeRoot @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    /** MainActivity refreshes this whenever the voice surface's TALK key moves, and clears it
     *  whenever that surface is not the one showing. Null excludes nothing. */
    var holdKeyBounds: Rect? = null

    /** Fired once per confirmed horizontal fling -- `true` means a swipe LEFT (content dragged
     *  leftward, `dx < 0`), which MainActivity/SurfaceArbiter treat as "next" in the 3-stop
     *  cycle; `false` means swipe RIGHT, "previous" (owner ruling: "Swipe left = next, right =
     *  previous, wrapping"). MainActivity re-evaluates the surface synchronously from here, same
     *  discipline as every other deliberate user action (poke, PTT press). */
    var onHorizontalFling: ((forward: Boolean) -> Unit)? = null

    /** Wired by a later batch (MainActivity). Until then it is null and the fallback path calls
     *  onHorizontalFling on release instead of animating a page swap. */
    var pagerHost: PagerHost? = null

    // gesture state: all allocated once, no per-MOVE allocation

    private var downInHoldKey = false
    private var downX = 0f
    private var downY = 0f
    private var pointerId = -1
    private var pointerIndex = 0
    private var dragging = false
    private var settling = false
    private var neighbourForward = false
    private var page: View? = null
    private var neighbour: View? = null
    private var dragOriginX = 0f
    private var baseOffset = 0f
    private var offset = 0f
    private var widthPx = 0f
    private var velocityTracker: VelocityTracker? = null
    private var commitPending: Boolean? = null
    private var suppressEnd = false

    private val slopPx = ViewConfiguration.get(context).scaledTouchSlop * 2f
    private val animator = ValueAnimator.ofFloat(0f, 0f).apply {
        interpolator = DecelerateInterpolator()
        addUpdateListener { animation ->
            val v = animation.animatedValue as Float
            page?.translationX = v
            neighbour?.translationX = v + (if (neighbourForward) widthPx else -widthPx)
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (suppressEnd) return
                commitPending?.let { commit ->
                    if (commit) {
                        pagerHost?.commit(neighbourForward)
                    } else {
                        neighbour?.let { pagerHost?.abandonNeighbour(it) }
                    }
                }
                resetDrag()
                commitPending = null
            }
        })
    }

    /** Host implements this to supply the current page, its neighbour, and lifecycle hooks. */
    interface PagerHost {
        /** The view of the screen on show, or null when the current screen is not a swipe stop. */
        fun currentPage(): View?
        /** Make the neighbour of the current screen visible and return it, or null if there is none. */
        fun showNeighbour(forward: Boolean): View?
        /** The drag ended without a commit, or the direction flipped: hide the neighbour again. */
        fun abandonNeighbour(neighbour: View)
        /** Commit: apply the screen change for real. The root resets all translations right after
         *  this returns. */
        fun commit(forward: Boolean)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downInHoldKey = holdKeyBounds?.contains(
                    ev.rawX.toInt(),
                    ev.rawY.toInt(),
                ) == true
                if (downInHoldKey) return false

                downX = ev.x
                downY = ev.y
                pointerId = ev.getPointerId(0)
                pointerIndex = 0

                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()
                velocityTracker?.addMovement(ev)

                // Interrupt a settling animation: cancel WITHOUT running its end action.
                if (settling) {
                    suppressEnd = true
                    animator.cancel()
                    suppressEnd = false
                    settling = false
                    beginRegrab(ev)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (downInHoldKey) return false
                if (dragging) return true

                velocityTracker?.addMovement(ev)

                if (startDragIfClear(ev)) return true
            }
        }
        return false
    }

    /** The one drag-start rule, shared by the intercept path (a child took DOWN) and the
     *  onTouchEvent path (no child took DOWN, so this root is the touch target and Android never
     *  calls onInterceptTouchEvent again -- the scene presenter). Single pointer, displacement from
     *  the recorded DOWN past the slop and clearly horizontal. Begins the drag when it holds. */
    private fun startDragIfClear(ev: MotionEvent): Boolean {
        if (ev.pointerCount != 1) return false
        val dx = ev.x - downX
        val dy = ev.y - downY
        if (!SwipePagerLogic.startsDrag(dx, dy, slopPx)) return false
        beginDrag(ev, dx)
        return true
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (downInHoldKey) return false

        velocityTracker?.addMovement(ev)

        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && !startDragIfClear(ev)) return true

                val evX = primaryX(ev)
                val dx = evX - dragOriginX
                offset = SwipePagerLogic.clampOffset(baseOffset + dx, widthPx)

                page?.translationX = offset
                neighbour?.translationX = offset + (if (neighbourForward) widthPx else -widthPx)

                // Direction flip: finger crossed back over the start.
                if (page != null && offset != 0f && SwipePagerLogic.isForward(offset) != neighbourForward) {
                    neighbour?.let { old ->
                        old.translationX = 0f
                        old.setLayerType(View.LAYER_TYPE_NONE, null)
                        pagerHost?.abandonNeighbour(old)
                    }
                    neighbourForward = SwipePagerLogic.isForward(offset)
                    neighbour = pagerHost?.showNeighbour(neighbourForward)
                    neighbour?.setLayerType(View.LAYER_TYPE_NONE, null)
                    neighbour?.translationX = offset + (if (neighbourForward) widthPx else -widthPx)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) return true
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.getXVelocity(pointerId) ?: 0f
                handleUp(vx, ev.x)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return true
                handleUp(0f, 0f)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (dragging && ev.actionIndex == pointerIndex) {
                    handleUp(0f, primaryX(ev))
                    return true
                }
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Ignore extra fingers; keep following the original pointer.
                return false
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        suppressEnd = true
        animator.cancel()
        suppressEnd = false
        resetDrag()
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    // internal helpers

    /** Re-grab a settling page: suppress the animator end, keep all state, continue dragging. */
    private fun beginRegrab(ev: MotionEvent) {
        dragging = true
        baseOffset = page!!.translationX
        dragOriginX = ev.x
        offset = baseOffset
        commitPending = null
        settling = false
    }

    /** Begin the finger-tracking drag. Called from ACTION_MOVE (normal). */
    private fun beginDrag(ev: MotionEvent, dx: Float) {
        dragging = true
        page = pagerHost?.currentPage()
        widthPx = width.toFloat()
        neighbourForward = SwipePagerLogic.isForward(dx)
        neighbour = if (page != null) pagerHost?.showNeighbour(neighbourForward) else null

        if (page != null) {
            page!!.setLayerType(View.LAYER_TYPE_NONE, null)
            baseOffset = 0f
            dragOriginX = ev.x
            offset = SwipePagerLogic.clampOffset(baseOffset + (ev.x - dragOriginX), widthPx)
            if (neighbour != null) {
                neighbour!!.setLayerType(View.LAYER_TYPE_NONE, null)
                neighbour!!.translationX = offset + (if (neighbourForward) widthPx else -widthPx)
            }
            page!!.translationX = offset
        }
    }

    /** Called on release (ACTION_UP, ACTION_CANCEL, or pointer lift). */
    private fun handleUp(vx: Float, evX: Float) {
        dragging = false

        if (page != null && neighbour != null) {
            val commit = SwipePagerLogic.commits(offset, vx, widthPx)
            startSettle(commit, vx)
        } else {
            // Fallback when no page or no neighbour: always use onHorizontalFling.
            if (SwipePagerLogic.commits(offset, vx, widthPx)) {
                onHorizontalFling?.invoke(SwipePagerLogic.isForward(offset))
            }
            resetDrag()
        }
    }

    /** Start the decelerating settle animation (commit or return-to-rest). */
    private fun startSettle(commit: Boolean, vx: Float) {
        commitPending = commit
        settling = true
        val target = if (commit) {
            if (neighbourForward) -widthPx else widthPx
        } else {
            0f
        }
        val remaining = abs(target - offset)
        val duration = SwipePagerLogic.settleDurationMs(remaining, vx)

        animator.duration = duration
        animator.setFloatValues(offset, target)
        animator.start()
    }

    /** Reset all state after commit or abandon. */
    private fun resetDrag() {
        page?.translationX = 0f
        neighbour?.translationX = 0f
        page?.setLayerType(View.LAYER_TYPE_NONE, null)
        neighbour?.setLayerType(View.LAYER_TYPE_NONE, null)
        settling = false
        dragging = false
        page = null
        neighbour = null
    }

    private fun primaryX(ev: MotionEvent): Float {
        return if (pointerIndex >= 0 && pointerIndex < ev.pointerCount) {
            ev.getX(pointerIndex)
        } else {
            ev.x
        }
    }
}
