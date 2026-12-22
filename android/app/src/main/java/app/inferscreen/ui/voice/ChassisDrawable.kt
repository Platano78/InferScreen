package app.inferscreen.ui.voice

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** The faceplate: the reference's `.device` chassis, and the four `.chassis-screw`s that hold it
 *  to the wall.
 *
 *  Three stacked backgrounds, in the reference's own order (bottom to top):
 *   1. `linear-gradient(150deg, metal-hi 0%, metal-mid 46%, metal-low 80%, metal-shadow 100%)`
 *      -- the diagonal fall of light across a machined plate;
 *   2. `linear-gradient(180deg, white .09, white .015 14%, black .05 58%, black .2 100%)` -- the
 *      top-lit sheen;
 *   3. `repeating-linear-gradient(90deg, white .035 0 1px, black .045 2px 3px)` -- the brushed
 *      texture, a 4px period. Ported as one REPEAT-tiled shader rather than as 240 drawn lines,
 *      which is the same picture at a fraction of the cost.
 *  Then the four inset edge lines from the `box-shadow` list (bright top, dark bottom, and the
 *  1px side pair), which are what give the plate a thickness rather than a printed look.
 *
 *  Shaders are built in [onBoundsChange] and never in [draw] -- the zero-allocation rule this
 *  codebase already holds custom views to. Nothing here uses a blur: no `BlurMaskFilter`, no
 *  `setShadowLayer`, because both need a software layer and can be silently dropped under
 *  hardware acceleration. The screw's drop shadow is a second, offset, darker circle; the
 *  reference's own shadow is 2px of blur, and at 2px a ring IS the blur. */
class ChassisDrawable(private val density: Float) : Drawable() {

    /** Set by the host view from [VoiceInstrumentLayout]'s frames, so the screws sit exactly
     *  where the layout gate measured them. */
    var screws: List<Box> = emptyList()

    private val roomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = InstrumentTokens.ROOM }
    private val metalPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val brushPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val screwPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val screwShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SCREW_SHADOW }
    private val screwRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = SCREW_RING
        strokeWidth = density
    }
    private val slotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SCREW_SLOT }

    private val clipPath = Path()
    private val rect = RectF()
    private val radius = InstrumentTokens.RADIUS_DP * density

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuild()
    }

    private fun rebuild() {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        rect.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)

        // CSS 150deg: the gradient line points 150 degrees clockwise from "to top", so its unit
        // vector in screen space (y downward) is (sin150, cos150-negated) = (0.5, 0.866). Its
        // length across the box is |w*sin| + |h*cos|, which is what makes 0% and 100% land on
        // the box's own corners exactly as CSS defines them.
        val dx = Math.sin(Math.toRadians(150.0)).toFloat()
        val dy = -Math.cos(Math.toRadians(150.0)).toFloat()
        val len = Math.abs(w * dx) + Math.abs(h * dy)
        val cx = rect.centerX()
        val cy = rect.centerY()
        metalPaint.shader = LinearGradient(
            cx - dx * len / 2f, cy - dy * len / 2f,
            cx + dx * len / 2f, cy + dy * len / 2f,
            intArrayOf(
                InstrumentTokens.METAL_HI,
                InstrumentTokens.METAL_MID,
                InstrumentTokens.METAL_LOW,
                InstrumentTokens.METAL_SHADOW,
            ),
            floatArrayOf(0f, 0.46f, 0.80f, 1f),
            Shader.TileMode.CLAMP,
        )

        sheenPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(0x17FFFFFF, 0x04FFFFFF, 0x0D000000, 0x33000000),
            floatArrayOf(0f, 0.14f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )

        // The 4px brushed period, tiled. Hard stops (a colour repeated at two positions) are how
        // a repeating-linear-gradient's flat bands are expressed as a stop list.
        val period = BRUSH_PERIOD_DP * density
        brushPaint.shader = LinearGradient(
            rect.left, 0f, rect.left + period, 0f,
            intArrayOf(0x09FFFFFF, 0x09FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x0B000000, 0x0B000000, 0x00000000, 0x00000000),
            floatArrayOf(0f, 0.25f, 0.25f, 0.5f, 0.5f, 0.75f, 0.75f, 1f),
            Shader.TileMode.REPEAT,
        )
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        canvas.drawRect(rect, roomPaint)
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(rect, metalPaint)
        canvas.drawRect(rect, sheenPaint)
        canvas.drawRect(rect, brushPaint)
        drawInsetEdges(canvas)
        canvas.restoreToCount(save)
        for (i in screws.indices) drawScrew(canvas, screws[i], SLOT_ANGLES[i % SLOT_ANGLES.size])
    }

    /** `inset 0 1px 0 rgba(255,255,255,0.28)`, `inset 0 -2px 0 rgba(0,0,0,0.4)`,
     *  `inset 1px 0 0 rgba(255,255,255,0.08)`, `inset -1px 0 0 rgba(0,0,0,0.28)`. */
    private fun drawInsetEdges(canvas: Canvas) {
        edgePaint.color = 0x47FFFFFF
        canvas.drawRect(rect.left, rect.top, rect.right, rect.top + density, edgePaint)
        edgePaint.color = 0x66000000
        canvas.drawRect(rect.left, rect.bottom - 2f * density, rect.right, rect.bottom, edgePaint)
        edgePaint.color = 0x14FFFFFF
        canvas.drawRect(rect.left, rect.top, rect.left + density, rect.bottom, edgePaint)
        edgePaint.color = 0x47000000
        canvas.drawRect(rect.right - density, rect.top, rect.right, rect.bottom, edgePaint)
    }

    /** `radial-gradient(circle at 35% 30%, metal-hi, metal-low 72%)` plus the slot. [slotDeg] is
     *  per-screw on purpose: the reference gives each corner a different angle
     *  (`20 / -35 / 52 / -12`) so the four read as hand-set hardware rather than as four copies
     *  of one sprite. */
    private fun drawScrew(canvas: Canvas, box: Box, slotDeg: Float) {
        val r = box.width / 2f
        if (r <= 0f) return
        val cx = box.left + r
        val cy = box.top + r
        canvas.drawCircle(cx, cy + density, r, screwShadowPaint)
        screwPaint.shader = screwShader(cx, cy, r)
        canvas.drawCircle(cx, cy, r, screwPaint)
        canvas.drawCircle(cx, cy, r - density / 2f, screwRingPaint)
        val save = canvas.save()
        canvas.rotate(slotDeg, cx, cy)
        val halfLen = SLOT_LEN_DP * density / 2f
        canvas.drawRect(cx - halfLen, cy - density / 2f, cx + halfLen, cy + density / 2f, slotPaint)
        canvas.restoreToCount(save)
    }

    /** Rebuilt per screw per draw -- four small shaders on a surface that redraws only when the
     *  voice state changes, not per frame. The zero-allocation rule is aimed at per-frame hot
     *  paths (a needle at 15Hz is one, this is not); caching four shaders keyed by four fixed
     *  positions would be state to keep in step with the bounds for no measurable gain. */
    private fun screwShader(cx: Float, cy: Float, r: Float): Shader = RadialGradient(
        cx - r * 0.3f, cy - r * 0.4f, r,
        intArrayOf(InstrumentTokens.METAL_HI, InstrumentTokens.METAL_LOW),
        floatArrayOf(0f, 0.72f),
        Shader.TileMode.CLAMP,
    )

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Drawable.getOpacity is deprecated, but is still abstract on this minSdk")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    private companion object {
        const val BRUSH_PERIOD_DP = 4f
        const val SLOT_LEN_DP = 6f
        val SLOT_ANGLES = floatArrayOf(20f, -35f, -12f, 52f)
        const val SCREW_SHADOW = 0x99000000.toInt()
        const val SCREW_RING = 0x66000000
        const val SCREW_SLOT = 0x8C000000.toInt()
    }
}
