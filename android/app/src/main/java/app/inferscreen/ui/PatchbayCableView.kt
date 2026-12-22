package app.inferscreen.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs

/** Draws every cord in the panel, ported from the mockup's `drawCables()` -- a transparent
 *  overlay sized to the whole panel, positioned over [PatchbayPresenter]'s strips+footer (the
 *  masthead never has jacks, so nothing draws there regardless of this view's bounds). Jack
 *  positions are queried live via `getLocationInWindow` each draw, mirroring the mockup's own
 *  live `getBoundingClientRect()` -- into caller-owned buffers, so it adapts to layout without
 *  the presenter precomputing pixel coordinates.
 *
 *  Every field onDraw touches ([measure]/[pos]/[tan]/[jackLoc]/[outLoc]/[selfLoc]/[geom]/
 *  [lastGeom]) is allocated once in the constructor and only mutated per frame (an audit of
 *  onDraw and its drawCord/drawSevered helpers found no per-frame allocation).
 *
 *  The cords never move, but re-stroking every antialiased cubic on each of the 5fps glint
 *  ticks dominated the panel's draw time, so the static part (every cord and every severed
 *  stub) is rendered into a cached [Bitmap], rebuilt only when the jack geometry, the visuals
 *  or the theme actually change. The glint dots, the only moving part, go on top per tick.
 *  Pixels are identical either way. */
class PatchbayCableView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val jackViews = arrayOfNulls<JackView>(MAX_JACKS)
    private val jackVisuals = arrayOfNulls<JackVisual>(MAX_JACKS)
    private var jackCount = 0
    private var outJack: JackView? = null

    private val jackLoc = IntArray(2)
    private val outLoc = IntArray(2)
    private val selfLoc = IntArray(2)
    private val cordBuf = FloatArray(8)
    private val measure = PathMeasure()
    private val pos = FloatArray(2)
    private val tan = FloatArray(2)

    // Static layer cache: one path per jack (the glint is measured along the plugged ones),
    // plus the geometry that produced it, so a jack that actually moved can dirty the cache.
    private var cordBitmap: Bitmap? = null
    private var cordCanvas: Canvas? = null
    private var cordsDirty = true
    private val cordPaths = Array(MAX_JACKS) { Path() }
    private val cordIsPlug = BooleanArray(MAX_JACKS)
    private val geom = FloatArray(MAX_JACKS * 2 + 2)
    private val lastGeom = FloatArray(MAX_JACKS * 2 + 2)
    private var lastGeomCount = -1

    private val cordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND
    }
    private val mutedCordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND
    }
    // Two distinct severed-stub colours -- DEAD_QUIET (one seat not answering) must never look
    // like DEAD_ALARM (the seat's own host is unreachable), or the panel can't tell an operator
    // which one it's looking at. See SeatSemantics' class doc.
    private val quietCutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND
    }
    private val alarmCutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND
    }
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private var animating = false
    private var glintPhase = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            glintPhase = (glintPhase + PHASE_STEP) % 1f
            invalidate()
            if (animating) handler.postDelayed(this, FRAME_INTERVAL_MS)
        }
    }

    fun setTheme(theme: PanelTheme) {
        cordPaint.color = theme.brass
        mutedCordPaint.color = theme.mutedBody
        quietCutPaint.color = theme.inert
        alarmCutPaint.color = theme.oxide
        glintPaint.color = theme.signal
        cordsDirty = true
        invalidate()
    }

    /** Called after the strips rebuild -- never from onDraw. [views]/[visuals] must be the same
     *  size; entries beyond [MAX_JACKS] are silently dropped (a 1GB panel will never show that
     *  many jacks at once, but this keeps the fixed-size buffers a hard ceiling, not a crash). */
    fun setJacks(views: List<JackView>, visuals: List<JackVisual>, out: JackView) {
        jackCount = minOf(views.size, MAX_JACKS)
        for (i in 0 until jackCount) {
            jackViews[i] = views[i]
            jackVisuals[i] = visuals[i]
        }
        outJack = out
        cordsDirty = true
        setAnimated(hasSignal())
        invalidate()
    }

    private fun hasSignal(): Boolean {
        for (i in 0 until jackCount) {
            if (jackVisuals[i] == JackVisual.PLUG) return true
        }
        return false
    }

    /** Honours the system "reduce motion" signal (`ANIMATOR_DURATION_SCALE == 0f`) by never
     *  starting the glint loop at all -- cords still render, just static, the same discipline
     *  the mockup's `@media (prefers-reduced-motion:no-preference)` guard applies. */
    private fun setAnimated(shouldAnimate: Boolean) {
        val reduceMotion = Settings.Global.getFloat(
            context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
        val effective = shouldAnimate && !reduceMotion
        if (effective == animating) return
        animating = effective
        handler.removeCallbacks(tickRunnable)
        if (animating) handler.post(tickRunnable) else invalidate()
    }

    /** Stops the animation loop unconditionally -- called from [PatchbayPresenter.unmount] and
     *  as a defence-in-depth backstop from [onDetachedFromWindow]. */
    fun stopAnimation() {
        animating = false
        handler.removeCallbacks(tickRunnable)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // The cached bitmap deliberately outlives a detach: the view can be re-attached, and
        // rebuilding the layer then would be pure waste. Only onSizeChanged recycles it.
        stopAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        cordBitmap?.recycle()
        val layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cordBitmap = layer
        cordCanvas = Canvas(layer)
        cordsDirty = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val out = outJack ?: return
        val layer = cordCanvas ?: return
        val layerBitmap = cordBitmap ?: return
        getLocationInWindow(selfLoc)
        out.getLocationInWindow(outLoc)
        geom[2 * jackCount] = outLoc[0] - selfLoc[0] + out.width / 2f
        geom[2 * jackCount + 1] = outLoc[1] - selfLoc[1] + out.height / 2f
        for (i in 0 until jackCount) {
            val jack = jackViews[i] ?: continue
            jack.getLocationInWindow(jackLoc)
            geom[2 * i] = jackLoc[0] - selfLoc[0] + jack.width / 2f
            geom[2 * i + 1] = jackLoc[1] - selfLoc[1] + jack.height / 2f
        }
        if (geometryMoved()) cordsDirty = true
        if (cordsDirty) rebuildCords(layer)
        canvas.drawBitmap(layerBitmap, 0f, 0f, null)
        if (!animating) return
        for (i in 0 until jackCount) {
            if (!cordIsPlug[i]) continue
            measure.setPath(cordPaths[i], false)
            val len = measure.length
            if (len > 0f) {
                measure.getPosTan(len * glintPhase, pos, tan)
                canvas.drawCircle(pos[0], pos[1], GLINT_RADIUS, glintPaint)
            }
        }
    }

    /** Half a pixel of slack: jack centres are an integer origin plus a fractional centre, so
     *  a wobble below the visible half pixel is not worth re-rendering the whole layer. */
    private fun geometryMoved(): Boolean {
        if (jackCount != lastGeomCount) return true
        val end = 2 * jackCount + 2
        for (i in 0 until end) {
            if (abs(geom[i] - lastGeom[i]) > 0.5f) return true
        }
        return false
    }

    /** Re-strokes the static layer: every cord and every severed stub, exactly what the old
     *  per-tick draw produced, into the cached bitmap instead of onto the screen. */
    private fun rebuildCords(layer: Canvas) {
        cordBitmap?.eraseColor(Color.TRANSPARENT)
        val outX = geom[2 * jackCount]
        val outY = geom[2 * jackCount + 1]
        for (i in 0 until jackCount) {
            val visual = jackVisuals[i]
            if (visual == null) {
                cordIsPlug[i] = false
                continue
            }
            // UNLIT draws nothing for the same reason EMPTY does: "not patched in" means there is
            // no cord to draw, not a quieter cut (a severed stub would still claim a fault).
            when (visual) {
                JackVisual.PLUG -> {
                    plugCordInto(i, outX, outY)
                    layer.drawPath(cordPaths[i], cordPaint)
                    cordIsPlug[i] = true
                }
                JackVisual.PLUG_MUTED -> {
                    plugCordInto(i, outX, outY)
                    layer.drawPath(cordPaths[i], mutedCordPaint)
                    cordIsPlug[i] = false
                }
                JackVisual.DEAD_QUIET -> {
                    severedStubInto(i)
                    layer.drawPath(cordPaths[i], quietCutPaint)
                    cordIsPlug[i] = false
                }
                JackVisual.DEAD_ALARM -> {
                    severedStubInto(i)
                    layer.drawPath(cordPaths[i], alarmCutPaint)
                    cordIsPlug[i] = false
                }
                JackVisual.EMPTY, JackVisual.UNLIT -> cordIsPlug[i] = false
            }
        }
        for (i in 0 until 2 * jackCount + 2) lastGeom[i] = geom[i]
        lastGeomCount = jackCount
        cordsDirty = false
    }

    private fun plugCordInto(i: Int, outX: Float, outY: Float) {
        CableGeometry.plugCordInto(cordBuf, geom[2 * i], geom[2 * i + 1], outX, outY)
        trace(i)
    }

    private fun severedStubInto(i: Int) {
        CableGeometry.severedStubInto(cordBuf, geom[2 * i], geom[2 * i + 1])
        trace(i)
    }

    private fun trace(i: Int) {
        val p = cordPaths[i]
        p.reset()
        p.moveTo(cordBuf[0], cordBuf[1])
        p.cubicTo(cordBuf[2], cordBuf[3], cordBuf[4], cordBuf[5], cordBuf[6], cordBuf[7])
    }

    private companion object {
        const val MAX_JACKS = 48
        const val FRAME_INTERVAL_MS = 200L // 5fps -- well under the 10fps ceiling, glint only.
        const val PHASE_STEP = 0.06f
        const val GLINT_RADIUS = 3f
    }
}
