package app.inferscreen.ui.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** The VU meter: an ivory face recessed into a metal housing bay, its printed scale, its needle,
 *  and the glass over the top.
 *
 *  The scale geometry is [VuMeterGeometry] -- the reference's own viewBox, pivot and radius,
 *  used as the scale-free coordinate system an SVG viewBox is, so this draws the reference's
 *  numbers rather than numbers derived from them. This view is laid out to the HOUSING box (it
 *  paints the bay too); [VoiceInstrumentLayout.meterFace] puts the face inside it.
 *
 *  🔴 [setLevel] is the ONLY thing that moves the needle, and the only thing that calls it is a
 *  measured mic frame ([app.inferscreen.voice.AudioLevel]). There is no timer here.
 *  Two decorations from the reference are deliberately NOT ported for exactly that reason: its
 *  `instrumentNeedleDrift` keyframes, which nudge the needle a fraction of a degree at idle "so
 *  the gauge reads as live", and its 10s specular sweep across the glass. The first is a moving
 *  reading with no input behind it, which is the same lie as a fabricated number; the second is
 *  honest but is a permanent repaint loop on a 331MB-free device, bought for a reflection.
 *
 *  Zero-allocation [onDraw]: every Paint is a field, the two size-dependent shaders are built in
 *  [onSizeChanged], and the needle's own gradient is built once in the constructor because it
 *  lives in viewBox units and the canvas scale carries it. */
class VuMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density

    private var level = 0f

    private val housingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val housingLipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = InstrumentTokens.CREAM }
    private val faceGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val faceInsetPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ARC_INK
        strokeWidth = VuMeterGeometry.ARC_STROKE
    }
    private val redZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = InstrumentTokens.AMBER_DEEP
        alpha = VuMeterGeometry.RED_ZONE_ALPHA
        strokeWidth = VuMeterGeometry.RED_ZONE_STROKE
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = VuMeterGeometry.TICK_STROKE
    }
    private val labelPaint = Engraver.nomPaint(1f, LABEL_SIZE_VB).apply {
        color = LABEL_INK
        textAlign = Paint.Align.CENTER
        letterSpacing = 0f
    }
    /** Cached once: see [Engraver.baselineOffset]'s note on why this must not be per-draw. */
    private val labelBaselineDy = Engraver.baselineOffset(labelPaint)

    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pivotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pivotEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x80000000.toInt()
        strokeWidth = 1f
    }

    private val rect = RectF()
    private val arcOval = RectF()
    private val face = RectF()

    private var scale = 0f
    private var originX = 0f
    private var originY = 0f

    init {
        // `#needle { background: linear-gradient(180deg, amber 0%, ink 34%, ink 100%) }`, drawn
        // in the needle's own local space (tip at -NEEDLE_LEN, hub at 0) so the canvas rotation
        // carries it. Built once: it depends on nothing that changes.
        needlePaint.shader = LinearGradient(
            0f, -VuMeterGeometry.NEEDLE_LEN, 0f, 0f,
            intArrayOf(InstrumentTokens.AMBER, InstrumentTokens.INK, InstrumentTokens.INK),
            floatArrayOf(0f, 0.34f, 1f),
            Shader.TileMode.CLAMP,
        )
        // `#needlePivot { radial-gradient(circle at 35% 30%, metal-hi, metal-low 75%) }`, same
        // reasoning: viewBox units, built once.
        pivotPaint.shader = RadialGradient(
            VuMeterGeometry.PIVOT_X - VuMeterGeometry.PIVOT_CAP_R * 0.3f,
            VuMeterGeometry.PIVOT_Y - VuMeterGeometry.PIVOT_CAP_R * 0.4f,
            VuMeterGeometry.PIVOT_CAP_R,
            intArrayOf(InstrumentTokens.METAL_HI, InstrumentTokens.METAL_LOW),
            floatArrayOf(0f, 0.75f),
            Shader.TileMode.CLAMP,
        )
        arcOval.set(
            VuMeterGeometry.PIVOT_X - VuMeterGeometry.ARC_R,
            VuMeterGeometry.PIVOT_Y - VuMeterGeometry.ARC_R,
            VuMeterGeometry.PIVOT_X + VuMeterGeometry.ARC_R,
            VuMeterGeometry.PIVOT_Y + VuMeterGeometry.ARC_R,
        )
    }

    /** 0..1 on the dial's printed VU scale. Nothing else may call this. */
    fun setLevel(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (clamped == level) return
        level = clamped
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        val housing = Box(0f, 0f, w.toFloat(), h.toFloat())
        val f = VoiceInstrumentLayout.meterFace(housing, density)
        face.set(f.left, f.top, f.right, f.bottom)

        housingPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            InstrumentTokens.METAL_MID, InstrumentTokens.METAL_LOW, Shader.TileMode.CLAMP,
        )
        // `inset 0 1px 0 rgba(255,255,255,0.15)` on the bay's top lip.
        housingLipPaint.color = 0x26FFFFFF

        // `radial-gradient(120% 90% at 50% 120%, rgba(255,158,61,0.14), transparent 60%)` -- the
        // warm bloom coming up from under the face, as if the dial were lit from below.
        faceGlowPaint.shader = RadialGradient(
            face.centerX(), face.top + face.height() * 1.2f, face.width() * 1.2f,
            intArrayOf(FACE_GLOW, FACE_GLOW and 0x00FFFFFF),
            floatArrayOf(0f, 0.6f),
            Shader.TileMode.CLAMP,
        )
        // `inset 0 3px 8px rgba(0,0,0,0.45)` -- the face sitting down inside its bay.
        faceInsetPaint.shader = LinearGradient(
            0f, face.top, 0f, face.top + 8f * density,
            0x73000000, 0x00000000, Shader.TileMode.CLAMP,
        )
        // `.meter-glass`: `linear-gradient(115deg, white .35, white .05 18%, transparent 34%,
        // transparent 72%, black .05)` at `opacity .65`. ADAPTATION: the reference composites it
        // with `mix-blend-mode: screen`; a PorterDuff SCREEN xfermode needs its own saveLayer to
        // be reliable under hardware acceleration, so the alphas are pre-multiplied by the 0.65
        // and drawn SRC_OVER instead. Over a cream face the two are visually the same reflection;
        // over a dark one they would not be, which is why this note exists rather than a silent
        // swap.
        val gdx = Math.sin(Math.toRadians(115.0)).toFloat()
        val gdy = -Math.cos(Math.toRadians(115.0)).toFloat()
        val glen = Math.abs(face.width() * gdx) + Math.abs(face.height() * gdy)
        glassPaint.shader = LinearGradient(
            face.centerX() - gdx * glen / 2f, face.centerY() - gdy * glen / 2f,
            face.centerX() + gdx * glen / 2f, face.centerY() + gdy * glen / 2f,
            intArrayOf(0x39FFFFFF, 0x08FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x08000000),
            floatArrayOf(0f, 0.18f, 0.34f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )

        // Uniform scale, so the arc stays circular: the face's 2.35 aspect and the viewBox's
        // 2.333 are close but not equal, and stretching the shorter axis would quietly turn the
        // dial into an ellipse.
        scale = minOf(face.width() / VuMeterGeometry.VIEWBOX_W, face.height() / VuMeterGeometry.VIEWBOX_H)
        originX = face.left + (face.width() - VuMeterGeometry.VIEWBOX_W * scale) / 2f
        originY = face.top + (face.height() - VuMeterGeometry.VIEWBOX_H * scale) / 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rect.isEmpty || scale <= 0f) return
        val r = InstrumentTokens.RADIUS_DP * density
        canvas.drawRoundRect(rect, r, r, housingPaint)
        canvas.drawRect(rect.left, rect.top, rect.right, rect.top + density, housingLipPaint)

        val rg = InstrumentTokens.RADIUS_GLASS_DP * density
        canvas.drawRoundRect(face, rg, rg, facePaint)
        canvas.drawRoundRect(face, rg, rg, faceGlowPaint)
        canvas.drawRoundRect(face, rg, rg, faceInsetPaint)

        val save = canvas.save()
        canvas.clipRect(face)
        canvas.translate(originX, originY)
        canvas.scale(scale, scale)
        drawScale(canvas)
        drawNeedle(canvas)
        canvas.restoreToCount(save)

        canvas.drawRoundRect(face, rg, rg, glassPaint)
    }

    /** The printed face: rim arc, red zone, tick ladder, three labels. All in viewBox units. */
    private fun drawScale(canvas: Canvas) {
        // `M 46 104 A 94 94 0 0 1 234 104` -- the 180 degree rim, verbatim.
        canvas.drawArc(arcOval, 180f, 180f, false, arcPaint)

        val redStart = VuMeterGeometry.redZoneStartDeg()
        val redSweep = VuMeterGeometry.SWEEP_START_DEG + VuMeterGeometry.SWEEP_DEG - redStart
        // drawArc measures from 3 o'clock, positive clockwise on screen; the tick frame
        // measures from 9 o'clock, positive counterclockwise in maths terms. y growing downward
        // reconciles them into a plain offset: drawArc angle = tick angle - 180.
        canvas.drawArc(arcOval, redStart - 180f, redSweep, false, redZonePaint)

        for (i in 0 until VuMeterGeometry.TICK_COUNT) {
            val t = VuMeterGeometry.tickAngleDeg(i)
            val major = VuMeterGeometry.isMajorTick(i)
            tickPaint.color = if (major) InstrumentTokens.INK else TICK_INK
            tickPaint.strokeWidth =
                if (major) VuMeterGeometry.TICK_STROKE_MAJOR else VuMeterGeometry.TICK_STROKE
            val len = if (major) VuMeterGeometry.TICK_LEN_MAJOR else VuMeterGeometry.TICK_LEN
            canvas.drawLine(
                VuMeterGeometry.arcX(t, VuMeterGeometry.ARC_R),
                VuMeterGeometry.arcY(t, VuMeterGeometry.ARC_R),
                VuMeterGeometry.arcX(t, VuMeterGeometry.ARC_R - len),
                VuMeterGeometry.arcY(t, VuMeterGeometry.ARC_R - len),
                tickPaint,
            )
        }

        val labelR = VuMeterGeometry.ARC_R - VuMeterGeometry.LABEL_INSET
        for (i in VuMeterGeometry.LABELS.indices) {
            val t = VuMeterGeometry.labelAngleDeg(i)
            canvas.drawText(
                VuMeterGeometry.LABELS[i],
                VuMeterGeometry.arcX(t, labelR),
                VuMeterGeometry.arcY(t, labelR) + labelBaselineDy,
                labelPaint,
            )
        }
    }

    /** `transform: rotate(-45deg + level * 90deg)` about `50% 100%` of the needle, i.e. the
     *  pivot -- ported as the identical rotation of the canvas, so the number in
     *  [VuMeterGeometry.needleAngleDeg] is the number the reference applies. */
    private fun drawNeedle(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(VuMeterGeometry.PIVOT_X, VuMeterGeometry.PIVOT_Y)
        canvas.rotate(VuMeterGeometry.needleAngleDeg(level) - 90f)
        val halfW = VuMeterGeometry.NEEDLE_WIDTH / 2f
        canvas.drawRoundRect(
            -halfW, -VuMeterGeometry.NEEDLE_LEN, halfW, 0f,
            halfW, halfW, needlePaint,
        )
        canvas.restoreToCount(save)
        canvas.drawCircle(
            VuMeterGeometry.PIVOT_X, VuMeterGeometry.PIVOT_Y, VuMeterGeometry.PIVOT_CAP_R, pivotPaint,
        )
        canvas.drawCircle(
            VuMeterGeometry.PIVOT_X, VuMeterGeometry.PIVOT_Y, VuMeterGeometry.PIVOT_CAP_R, pivotEdgePaint,
        )
    }

    private companion object {
        /** `.gaugeArc { stroke: rgba(36,31,26,0.22) }`. */
        const val ARC_INK = 0x38241F1A

        /** `.gaugeTick { stroke: rgba(36,31,26,0.4) }`. */
        const val TICK_INK = 0x66241F1A

        /** `.gaugeLabel { fill: rgba(36,31,26,0.62) }`. */
        const val LABEL_INK = 0x9E241F1A.toInt()

        /** `.gaugeLabel { font-size: 7.5px }`, in viewBox units. */
        const val LABEL_SIZE_VB = 7.5f

        /** The face's own under-glow, `rgba(255,158,61,0.14)`. */
        const val FACE_GLOW = 0x24FF9E3D
    }
}
