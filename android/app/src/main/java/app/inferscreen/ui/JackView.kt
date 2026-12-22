package app.inferscreen.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** One jack -- a well, ring-coloured by [JackVisual]. No label here: a sibling TextView owns
 *  that (see [PatchbayPresenter]'s jack cell).
 *
 *  The MATERIAL is the mockup's, not a flat approximation of it: the hole is a radial gradient
 *  (`radial-gradient(circle at 40% 36%, ...)` on `.hole`), a plugged jack carries a recessed
 *  inner lip and a halo (`inset 0 0 4px var(--well-lip)` and `0 0 10px signal@50%` on
 *  `.jk.plug .hole`), and every one of those numbers lives in [PanelMaterial] beside the CSS it
 *  came from. An earlier pass rendered all of this as flat fill and the panel read as black.
 *
 *  The zero-allocation rule is UNCHANGED and is what constrains how the material is built, not
 *  whether it exists. Every Paint is allocated once in the constructor and only ever
 *  RECOLOURED; the gradient shader needs pixel coordinates, so it is built in [onSizeChanged]
 *  (and rebuilt by [applyTheme]/[setVisual], which change its colours) -- never in onDraw. The
 *  halo is a fixed number of pre-coloured, pre-sized Paints drawn as plain circles, so onDraw
 *  neither allocates nor mutates a Paint: see [PanelMaterial]'s doc for why it is strokes rather
 *  than a BlurMaskFilter, which a hardware-accelerated canvas is free to ignore. */
class JackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var visual: JackVisual = JackVisual.EMPTY

    /** The hole itself. Carries the radial-gradient shader; the fill colour it falls back to
     *  before the first [onSizeChanged] is the well. */
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
    private val severedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND
    }

    /** One Paint per halo ring and one per inner-lip ring, each carrying its OWN alpha from the
     *  ramp. Separate Paints rather than one mutated per ring on purpose: mutating a shared
     *  Paint inside onDraw is exactly what [drawDashedRing] refuses to do, and the cost is a
     *  handful of small objects allocated once per jack, never per frame. */
    private val glowPaints = Array(GLOW_RING_COUNT) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    }
    private val insetPaints = Array(INSET_RING_COUNT) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    }
    private val glowRadii = FloatArray(GLOW_RING_COUNT)
    private val insetRadii = FloatArray(INSET_RING_COUNT)

    /** Reused by every dashed-ring draw, mutated via [RectF.set] and never replaced -- an arc
     *  needs bounds, and allocating them per-draw would break this view's zero-allocation rule. */
    private val ringOval = RectF()

    private val maxGlowPx = GLOW_MAX_DP * resources.displayMetrics.density
    private val maxInsetPx = INSET_MAX_DP * resources.displayMetrics.density

    private var centerX = 0f
    private var centerY = 0f
    /** Radius of the hole -- the ring straddles it. Zero until the first [onSizeChanged]. */
    private var coreRadius = 0f

    private var edgeColor = 0
    private var wellColor = 0
    private var wellLipColor = 0
    private var plugColor = 0
    private var plugDeepColor = 0
    private var signalColor = 0
    private var mutedColor = 0
    private var quietFaultColor = 0
    private var alarmColor = 0
    private var unlitColor = 0

    /** Called from bind time (render()), never from onDraw. */
    fun setVisual(visual: JackVisual) {
        this.visual = visual
        applyMaterialForVisual()
        invalidate()
    }

    fun applyTheme(theme: PanelTheme) {
        edgeColor = theme.edge
        wellColor = theme.well
        wellLipColor = theme.wellLip
        plugColor = theme.brass
        plugDeepColor = theme.plugDeep
        signalColor = theme.signal
        mutedColor = theme.mutedBody
        // DEAD_QUIET (one seat not answering, non-alarm) reads `inert`, matching Classic's own
        // non-alarm treatment of per-seat UNREACHABLE/UNKNOWN. DEAD_ALARM (the seat's HOST is
        // itself unreachable) reads `oxide`, the semantic alarm token every theme keeps warm-red
        // -- see SeatSemantics' class doc: these two must never share a colour, or the panel
        // can't tell an operator whether one seat is quiet or a whole host is down.
        quietFaultColor = theme.inert
        alarmColor = theme.oxide
        // UNLIT (a bench host, expected to be off) also reads `inert`, but with no severed slash
        // at all -- the shape, not the colour, is what separates "not patched in" from "one seat
        // not answering". The SAME reasoning separates UNLIT from EMPTY, and there it is
        // load-bearing rather than merely tidy: inert vs EMPTY's `edge` measures CIE76 dE 3.9 on
        // Bantam and 4.1 on Daylight, under this project's own 6.0 floor, so on those two themes
        // the colour alone says nothing at all. The dashed ring ([RingForm]) is what carries it.
        unlitColor = theme.inert
        applyMaterialForVisual()
        invalidate()
    }

    /** Geometry only -- radii and stroke widths, which depend on the view's size and nothing
     *  else. Split from [applyMaterialForVisual] (colours, which depend on the theme and the
     *  visual) so a theme switch never has to recompute pixels and a resize never has to
     *  re-derive colours. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        centerX = w / 2f
        centerY = h / 2f
        coreRadius = (minOf(w, h) / 2f) - ringPaint.strokeWidth
        if (coreRadius <= 0f) return

        // The halo starts where the ring's OUTER edge ends, so it never dims the ring itself.
        val ringOuter = coreRadius + ringPaint.strokeWidth / 2f
        val glowStep = rimExtentPx(ringOuter, maxGlowPx) / GLOW_RING_COUNT
        for (i in 0 until GLOW_RING_COUNT) {
            // Radius at the MIDPOINT of ring i's annulus, stroke width one full step: the rings
            // tile the halo edge to edge with no gap and no overlap, so the alphas the ramp
            // hands back are the alphas that reach the screen (overlapping strokes would
            // compound and brighten the seams).
            glowRadii[i] = ringOuter + glowStep * (i + 0.5f)
            glowPaints[i].strokeWidth = glowStep
        }
        val insetStep = rimExtentPx(coreRadius * INSET_FRACTION, maxInsetPx) / INSET_RING_COUNT
        for (i in 0 until INSET_RING_COUNT) {
            insetRadii[i] = coreRadius - insetStep * (i + 0.5f)
            insetPaints[i].strokeWidth = insetStep
        }
        applyMaterialForVisual()
    }

    /** Colour first, then alpha, on every ramped Paint: `Paint.setColor` carries the colour's
     *  own alpha and would otherwise wipe the ramp. */
    private fun applyMaterialForVisual() {
        when (visual) {
            JackVisual.PLUG -> ringPaint.color = plugColor
            JackVisual.PLUG_MUTED -> ringPaint.color = mutedColor
            JackVisual.EMPTY -> ringPaint.color = edgeColor
            JackVisual.UNLIT -> ringPaint.color = unlitColor
            JackVisual.DEAD_QUIET -> { ringPaint.color = quietFaultColor; severedPaint.color = quietFaultColor }
            JackVisual.DEAD_ALARM -> { ringPaint.color = alarmColor; severedPaint.color = alarmColor }
        }
        holePaint.color = wellColor
        for (i in 0 until GLOW_RING_COUNT) {
            glowPaints[i].color = signalColor
            glowPaints[i].alpha = rimRingAlpha(i, GLOW_RING_COUNT, GLOW_PEAK_ALPHA)
        }
        for (i in 0 until INSET_RING_COUNT) {
            insetPaints[i].color = wellLipColor
            insetPaints[i].alpha = rimRingAlpha(i, INSET_RING_COUNT, INSET_PEAK_ALPHA)
        }
        holePaint.shader = if (coreRadius > 0f) buildHoleShader() else null
    }

    /** The mockup's `radial-gradient(circle at 40% 36%, ...)`, expressed against the hole's own
     *  radius. In the CSS the gradient's origin sits at 40%/36% of a box the hole exactly fills,
     *  i.e. offset from the hole's centre by ([HOLE_ORIGIN_DX], [HOLE_ORIGIN_DY]) radii, and its
     *  default `farthest-corner` sizing puts the 100% stop at [HOLE_GRADIENT_RADIUS] radii --
     *  which is why the stop positions below can be copied straight from the CSS instead of
     *  being re-derived. The off-centre origin is the whole effect: it is a highlight, and a
     *  centred one would read as a flat disc. */
    private fun buildHoleShader(): RadialGradient {
        val gx = centerX + HOLE_ORIGIN_DX * coreRadius
        val gy = centerY + HOLE_ORIGIN_DY * coreRadius
        val gr = HOLE_GRADIENT_RADIUS * coreRadius
        return when (visual) {
            // `signal 0 30%, brass 32%, plug-deep 74%` -- a lit core in the metal.
            JackVisual.PLUG -> RadialGradient(
                gx, gy, gr,
                intArrayOf(signalColor, signalColor, plugColor, plugDeepColor, plugDeepColor),
                PLUG_STOPS, Shader.TileMode.CLAMP,
            )
            // Same body, no lit core: a STALE seat is still plugged, but nothing says it is
            // carrying. Losing the core (not just the halo) is what makes that legible at 2m.
            JackVisual.PLUG_MUTED -> RadialGradient(
                gx, gy, gr,
                intArrayOf(mutedColor, mutedColor, plugDeepColor, plugDeepColor),
                MUTED_STOPS, Shader.TileMode.CLAMP,
            )
            // `well 0 46%, well-lip 48%` -- an empty hole with a dark lip, the mockup's default
            // `.hole`, which `.jk.dead` also keeps (only its border colour changes).
            else -> RadialGradient(
                gx, gy, gr,
                intArrayOf(wellColor, wellColor, wellLipColor, wellLipColor),
                WELL_STOPS, Shader.TileMode.CLAMP,
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (coreRadius <= 0f) return
        val cx = centerX
        val cy = centerY
        val r = coreRadius
        // Outward from the ring, so it can only ever sit UNDER everything the jack itself draws.
        // This is the part that leaves the view's bounds -- see PatchbayPresenter's clipChildren
        // notes for the ancestors that have to allow it through.
        if (glowsFor(visual)) {
            for (i in 0 until GLOW_RING_COUNT) canvas.drawCircle(cx, cy, glowRadii[i], glowPaints[i])
        }
        canvas.drawCircle(cx, cy, r, holePaint)
        // Before the ring, never after: the lip is inside the hole, and drawing it over the
        // ring's inner half would muddy the one edge that carries the jack's state colour.
        if (visual == JackVisual.PLUG || visual == JackVisual.PLUG_MUTED) {
            for (i in 0 until INSET_RING_COUNT) canvas.drawCircle(cx, cy, insetRadii[i], insetPaints[i])
        }
        if (ringFormFor(visual) == RingForm.DASHED) drawDashedRing(canvas, cx, cy, r)
        else canvas.drawCircle(cx, cy, r, ringPaint)
        if (visual == JackVisual.DEAD_QUIET || visual == JackVisual.DEAD_ALARM) {
            val d = r * 0.9f
            canvas.drawLine(cx - d, cy - d * 0.4f, cx + d, cy + d * 0.4f, severedPaint)
        }
    }

    /** The dash is [DASH_COUNT] discrete arcs, NOT a DashPathEffect on [ringPaint]. Two reasons,
     *  in order:
     *   1. Correctness that can be guaranteed from here. A DashPathEffect under a
     *      hardware-accelerated canvas has a long history of being silently dropped on
     *      drawCircle -- the ring would render SOLID, i.e. look exactly like the EMPTY it exists
     *      to differ from, and the defect would stay invisible until someone stood at the wall.
     *      drawArc involves no path effect that can be dropped. (The halo is built on the same
     *      reasoning one step further -- see [PanelMaterial].)
     *   2. [ringPaint] is shared by every other visual, so a pathEffect could not live on it
     *      without being set and cleared inside onDraw -- a per-draw Paint mutation this view
     *      forbids.
     *  Radius and stroke width are [ringPaint]'s own, unchanged: a dashed ring sits exactly where
     *  the solid one did, so nothing shifts position. [DASH_COUNT] is calibrated for the 20dp
     *  overview jack, the smaller of the two sizes this view is used at and the one where the
     *  pattern is tightest; the 60dp detail jack simply gets proportionally longer dashes. */
    private fun drawDashedRing(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        ringOval.set(cx - r, cy - r, cx + r, cy + r)
        var start = 0f
        while (start < 360f) {
            canvas.drawArc(ringOval, start, DASH_SWEEP_DEG, false, ringPaint)
            start += DASH_STEP_DEG
        }
    }

    private companion object {
        const val DASH_COUNT = 6
        const val DASH_STEP_DEG = 360f / DASH_COUNT
        const val DASH_SWEEP_DEG = DASH_STEP_DEG / 2f // 50% duty -- dash and gap the same length

        // `circle at 40% 36%` of a box the hole fills: (0.40 - 0.5) * 2 = -0.20 radii across,
        // (0.36 - 0.5) * 2 = -0.28 radii up. Up and to the left, like the panel's own sheen.
        const val HOLE_ORIGIN_DX = -0.20f
        const val HOLE_ORIGIN_DY = -0.28f
        // CSS `farthest-corner` from that origin: hypot(0.60, 0.64) box-widths = 0.8775 of the
        // box, which is 1.755 of the hole's radius. Carrying it is what lets the stop positions
        // below stay the CSS's own numbers.
        const val HOLE_GRADIENT_RADIUS = 1.755f

        val PLUG_STOPS = floatArrayOf(0f, 0.30f, 0.32f, 0.74f, 1f)
        val MUTED_STOPS = floatArrayOf(0f, 0.32f, 0.74f, 1f)
        val WELL_STOPS = floatArrayOf(0f, 0.46f, 0.48f, 1f)
    }
}
