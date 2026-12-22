package app.inferscreen.ui.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import app.inferscreen.ui.GLOW_RING_COUNT
import app.inferscreen.ui.rimRingAlpha

/** The ARM throw switch (`.toggle-btn` / `.toggle-track` / `.toggle-knob`): a recessed track, a
 *  sliding metal knob, and a small lamp that lights amber at the armed position.
 *
 *  The design language says the knob's position is driven by a `data-armed` ATTRIBUTE rather
 *  than a class, "so it reads like reading a physical switch state". [isArmed] is that
 *  attribute: one field, read straight onto the knob's y and the lamp's colour, with no
 *  animation state or intermediate representation in between that could disagree with it.
 *
 *  [isAvailable] false dims the whole control to the reference's own `opacity: 0.45` and refuses
 *  the touch -- both, never one. An ARM switch that could be thrown while there is nothing to
 *  arm would be the inert-control defect this codebase already logged once. */
class ThrowSwitchView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Fired on a tap with the position the user is asking for. The host decides whether it
     *  takes -- the switch does not latch itself, because whether the latch actually engages
     *  depends on a mic permission this view knows nothing about. [isArmed] is set back by the
     *  host once the answer is known, so a refused arm visibly springs back to OFF. */
    var onToggle: ((wantArmed: Boolean) -> Unit)? = null

    var isArmed: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var isAvailable: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = 0x99000000.toInt()
    }
    private val trackInsetPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobLipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF }
    private val lampPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lampGlowPaints = Array(GLOW_RING_COUNT) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = InstrumentTokens.AMBER
            alpha = rimRingAlpha(it, GLOW_RING_COUNT, LAMP_GLOW_PEAK_ALPHA)
        }
    }
    private val lampGlowRadii = FloatArray(GLOW_RING_COUNT)
    private val labelPaint = Engraver.nomPaint(density, LABEL_SIZE_DP).apply {
        textAlign = Paint.Align.CENTER
    }

    private val trackRect = RectF()
    private val knobRect = RectF()
    private var lampCx = 0f
    private var lampCy = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val cx = w / 2f
        val trackW = TRACK_W_DP * density
        val trackTop = TRACK_TOP_DP * density
        trackRect.set(cx - trackW / 2f, trackTop, cx + trackW / 2f, trackTop + TRACK_H_DP * density)
        // `.toggle-lamp { top: -11px; width: 6px }` relative to the track, so its centre sits
        // 11 - 3 = 8 above the track's top edge.
        lampCx = cx
        lampCy = trackTop - (LAMP_OFFSET_DP - LAMP_D_DP / 2f) * density

        // `linear-gradient(180deg, rgba(0,0,0,.55), rgba(0,0,0,.22) 14%, rgba(0,0,0,.4))`.
        trackPaint.shader = LinearGradient(
            0f, trackRect.top, 0f, trackRect.bottom,
            intArrayOf(0x8C000000.toInt(), 0x38000000, 0x66000000),
            floatArrayOf(0f, 0.14f, 1f),
            Shader.TileMode.CLAMP,
        )
        // `inset 0 2px 4px rgba(0,0,0,0.65)` -- the track's own depth.
        trackInsetPaint.shader = LinearGradient(
            0f, trackRect.top, 0f, trackRect.top + 4f * density,
            0xA6000000.toInt(), 0x00000000, Shader.TileMode.CLAMP,
        )
        // `linear-gradient(180deg, metal-hi, metal-mid 60%, metal-low)`.
        knobPaint.shader = LinearGradient(
            0f, trackRect.top, 0f, trackRect.top + KNOB_H_DP * density,
            intArrayOf(InstrumentTokens.METAL_HI, InstrumentTokens.METAL_MID, InstrumentTokens.METAL_LOW),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP,
        )
        val step = (LAMP_D_DP / 2f * density) / GLOW_RING_COUNT
        for (i in 0 until GLOW_RING_COUNT) {
            lampGlowRadii[i] = LAMP_D_DP / 2f * density + step * (i + 0.5f)
            lampGlowPaints[i].strokeWidth = step
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (trackRect.isEmpty) return
        val save = canvas.save()
        if (!isAvailable) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), UNAVAILABLE_ALPHA)

        Engraver.drawEngraved(
            canvas, LABEL, width / 2f, LABEL_BASELINE_DP * density,
            labelPaint, InstrumentTokens.ENGRAVE_OFFSET_DP * density,
        )

        // The lamp: `--lamp-off` unlit, amber with a halo when armed. The halo is concentric
        // stroked rings on the ramp PanelMaterial already gates, not a blur -- same reason the
        // jacks' halos are, one screen over.
        if (isArmed) {
            for (i in 0 until GLOW_RING_COUNT) {
                canvas.drawCircle(lampCx, lampCy, lampGlowRadii[i], lampGlowPaints[i])
            }
        }
        lampPaint.color = if (isArmed) InstrumentTokens.AMBER else InstrumentTokens.LAMP_OFF
        canvas.drawCircle(lampCx, lampCy, LAMP_D_DP / 2f * density, lampPaint)

        val r = InstrumentTokens.RADIUS_DP * density
        canvas.drawRoundRect(trackRect, r, r, trackPaint)
        canvas.drawRoundRect(trackRect, r, r, trackInsetPaint)
        canvas.drawRoundRect(trackRect, r, r, trackBorderPaint)

        // `.toggle-knob { left: 2px; top: 34px }`, `[data-armed=true] { top: 2px }` -- the two
        // printed positions, read straight off the attribute.
        val inset = KNOB_INSET_DP * density
        val knobTop = trackRect.top + (if (isArmed) KNOB_INSET_DP else KNOB_OFF_TOP_DP) * density
        knobRect.set(
            trackRect.left + inset, knobTop,
            trackRect.right - inset, knobTop + KNOB_H_DP * density,
        )
        val kr = KNOB_RADIUS_DP * density
        canvas.drawRoundRect(knobRect, kr, kr, knobPaint)
        canvas.drawRect(knobRect.left, knobRect.top, knobRect.right, knobRect.top + density, knobLipPaint)

        canvas.restoreToCount(save)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isAvailable) return false
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> true
            MotionEvent.ACTION_UP -> {
                performClick()
                onToggle?.invoke(!isArmed)
                true
            }
            else -> false
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private companion object {
        const val LABEL = "ARM"
        const val LABEL_SIZE_DP = 8f
        const val LABEL_BASELINE_DP = 10f

        /** `.toggle-track { width: 22px; height: 58px }`. */
        const val TRACK_W_DP = 22f
        const val TRACK_H_DP = 58f
        const val TRACK_TOP_DP = 26f

        /** `.toggle-knob { width: 16px; height: 22px; border-radius: 3px; left: 2px }` -- the
         *  2px inset is what makes 22 - 2*2 = 18 read as 16 plus the track's own 1px border. */
        const val KNOB_H_DP = 22f
        const val KNOB_INSET_DP = 2f
        const val KNOB_RADIUS_DP = 3f

        /** `.toggle-knob { top: 34px }` at rest. */
        const val KNOB_OFF_TOP_DP = 34f

        /** `.toggle-lamp { top: -11px; width: 6px; height: 6px }`. */
        const val LAMP_D_DP = 6f
        const val LAMP_OFFSET_DP = 11f

        /** `box-shadow: 0 0 6px rgba(255,158,61,0.85)` on the lit lamp. */
        const val LAMP_GLOW_PEAK_ALPHA = 217

        /** `#armSwitch[aria-disabled="true"] { opacity: 0.45 }`. */
        const val UNAVAILABLE_ALPHA = 115
    }
}
