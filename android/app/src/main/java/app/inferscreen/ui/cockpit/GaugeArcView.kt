package app.inferscreen.ui.cockpit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Idea 27 slice G6: `GaugeArc.tsx`'s radial instrument gauge, ported from stacked SVG circles
 *  to stacked `Canvas.drawArc` calls -- same three-band scale (neutral/amber/red, same 0.75/0.90
 *  thresholds `SessionGrid.tsx`/`UsageRail.tsx` use everywhere else) with the value arc painted
 *  over it in the tone its own tip lands in (`GaugeArc.tsx:9-11`).
 *
 *  Angle convention ported directly: `GaugeArc.tsx`'s SVG group rotates the whole 270° sweep by
 *  135° so the gap sits centered at the bottom (`GaugeArc.tsx:15-16,70`) -- [START_ANGLE_DEG]
 *  is that same 135, Android's `drawArc` using the identical "0deg = 3 o'clock, clockwise"
 *  convention the SVG comment documents, so no angle-space conversion is needed beyond the one
 *  rotation offset.
 *
 *  DEVIATION, stated not silently dropped: the reference's 8 tick marks and 0/50/100 scale-anchor
 *  labels (`GaugeArc.tsx:90-101`) are NOT drawn here. That is a genuine size constraint, not an
 *  effort cut -- team lead's own placement is "onto the cockpit session ROWS", and this view
 *  renders at ~34dp embedded in a ~30dp-tall row (the reference's own gauge is 100-200px in a
 *  dedicated grid cell, `SessionGrid.tsx`'s `GAUGE_SIZE` table). At 34dp, 8 tick marks plus three
 *  two-digit labels would be sub-pixel clutter, not scale information -- legibility, not laziness.
 *  The band/value arcs (the part that actually reads a value) are ported in full.
 *
 *  Zero-alloc [onDraw]: [oval] and [paint] are fields, mutated in place every draw, never
 *  reallocated -- same discipline as [app.inferscreen.ui.arbiter.ArtFrameView.onDraw]. */
class GaugeArcView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** `GaugeArc.tsx:26`. */
    enum class Tone { NEUTRAL, AMBER, RED }

    private var value: Double? = null
    private var tone: Tone = Tone.NEUTRAL

    private val oval = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** [value] is 0..1 or null (draws an empty face -- `GaugeArc.tsx:41-42,58`'s own
     *  `value === null ? 0 : ...` only affects the VALUE arc; the band scale always draws). */
    fun setReading(value: Double?, tone: Tone) {
        this.value = value
        this.tone = tone
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val strokeW = minOf(w, h) * STROKE_FRACTION
        oval.set(strokeW / 2f, strokeW / 2f, w - strokeW / 2f, h - strokeW / 2f)
        paint.strokeWidth = strokeW

        paint.strokeCap = Paint.Cap.BUTT
        paint.color = BAND_NEUTRAL
        canvas.drawArc(oval, START_ANGLE_DEG, SWEEP_DEG * AMBER_FROM, false, paint)
        paint.color = BAND_AMBER
        canvas.drawArc(oval, START_ANGLE_DEG + SWEEP_DEG * AMBER_FROM, SWEEP_DEG * (RED_FROM - AMBER_FROM), false, paint)
        paint.color = BAND_RED
        canvas.drawArc(oval, START_ANGLE_DEG + SWEEP_DEG * RED_FROM, SWEEP_DEG * (1f - RED_FROM), false, paint)

        val v = value ?: return
        val pct = v.toFloat().coerceIn(0f, 1f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = strokeColorFor(tone)
        canvas.drawArc(oval, START_ANGLE_DEG, SWEEP_DEG * pct, false, paint)
    }

    private fun strokeColorFor(tone: Tone): Int = when (tone) {
        Tone.NEUTRAL -> TONE_NEUTRAL
        Tone.AMBER -> TONE_AMBER
        Tone.RED -> TONE_RED
    }

    companion object {
        /** `GaugeArc.tsx:21`. */
        private const val SWEEP_DEG = 270f
        /** `GaugeArc.tsx:70`'s `rotate(135 50 50)`. */
        private const val START_ANGLE_DEG = 135f
        /** `GaugeArc.tsx:23-24`. */
        private const val AMBER_FROM = 0.75f
        private const val RED_FROM = 0.9f
        private const val STROKE_FRACTION = 0.16f

        /** `GaugeArc.tsx:28-32` `TONE_STROKE`. */
        private val TONE_NEUTRAL = Color.parseColor("#E7E5E4")
        private val TONE_AMBER = Color.parseColor("#FBBF24")
        private val TONE_RED = Color.parseColor("#F87171")
        /** `GaugeArc.tsx:34-38` `BAND_STROKE`. */
        private val BAND_NEUTRAL = Color.parseColor("#3F3C38")
        private val BAND_AMBER = Color.parseColor("#78530F")
        private val BAND_RED = Color.parseColor("#7F1D1D")
    }
}

/** `GaugeArc.tsx:12`'s `ctxTone` (`SessionGrid.tsx:12-17`), extracted pure for [GaugeArcView]'s
 *  caller ([CockpitSurfaceView]) so tone selection is testable without inflating a view. Same
 *  0.75/0.90 thresholds as [GaugeArcView]'s own band scale, by construction (both read the
 *  reference's identical constants). */
fun gaugeToneFor(v: Double?): GaugeArcView.Tone = when {
    v == null -> GaugeArcView.Tone.NEUTRAL
    v >= 0.9 -> GaugeArcView.Tone.RED
    v >= 0.75 -> GaugeArcView.Tone.AMBER
    else -> GaugeArcView.Tone.NEUTRAL
}
