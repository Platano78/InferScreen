package app.inferscreen.ui.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import app.inferscreen.ui.GLOW_RING_COUNT
import app.inferscreen.ui.rimRingAlpha

/** The four state lamps printed under the meter: IDLE / LISTEN / THINK / SPEAK (`.state-lamps`).
 *
 *  Each is the reference's `.lamp`: a 7px bulb over a 7px engraved caption, `--lamp-off` when
 *  unlit and amber with a halo when lit. The design language is explicit that "state changes are
 *  instant colour/shadow swaps, not animated fades (matches real panel-mount LEDs)", so there is
 *  no transition here at all -- [setBank] invalidates and the next frame is the new state. The
 *  reference's slow `instrumentLampBreathe` opacity cycle on the idle lamp is not ported: it is
 *  a lamp changing without the state changing, which on this panel would be motion that means
 *  nothing.
 *
 *  What lights is [VoiceLamps]' projection of the ONE voice state machine -- this view holds no
 *  state of its own beyond the bank it was last handed. The halo is concentric stroked rings on
 *  [rimRingAlpha]'s already-gated ramp, never a blur. */
class LampBankView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density

    private var bank = LampBank(LampState.OFF, LampState.OFF, LampState.OFF, LampState.OFF)

    private val bulbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bulbWellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
    private val glowPaints = Array(GLOW_RING_COUNT) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            alpha = rimRingAlpha(it, GLOW_RING_COUNT, GLOW_PEAK_ALPHA)
        }
    }
    private val glowRadii = FloatArray(GLOW_RING_COUNT)
    private val labelPaint = Engraver.nomPaint(density, LABEL_SIZE_DP).apply {
        textAlign = Paint.Align.CENTER
    }

    /** Cached once: see [Engraver.baselineOffset]'s note on why this must not be per-draw. */
    private val labelBaseline =
        (BULB_D_DP + LABEL_GAP_DP) * density - labelPaint.fontMetrics.ascent

    fun setBank(value: LampBank) {
        if (value == bank) return
        bank = value
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val radius = BULB_D_DP / 2f * density
        val step = radius / GLOW_RING_COUNT
        for (i in 0 until GLOW_RING_COUNT) {
            glowRadii[i] = radius + step * (i + 0.5f)
            glowPaints[i].strokeWidth = step
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0) return
        val states = listOf(bank.idle, bank.listen, bank.think, bank.speak)
        val gap = GAP_DP * density
        val cell = (width - gap * (LABELS.size - 1)) / LABELS.size
        val bulbR = BULB_D_DP / 2f * density
        val bulbCy = bulbR
        for (i in LABELS.indices) {
            val cx = i * (cell + gap) + cell / 2f
            val state = states[i]
            if (state != LampState.OFF) {
                val lit = litColor(state)
                for (ring in 0 until GLOW_RING_COUNT) {
                    glowPaints[ring].color = lit
                    glowPaints[ring].alpha = rimRingAlpha(ring, GLOW_RING_COUNT, GLOW_PEAK_ALPHA)
                    canvas.drawCircle(cx, bulbCy, glowRadii[ring], glowPaints[ring])
                }
                bulbPaint.color = lit
            } else {
                bulbPaint.color = InstrumentTokens.LAMP_OFF
            }
            canvas.drawCircle(cx, bulbCy, bulbR, bulbPaint)
            // `inset 0 1px 1px rgba(0,0,0,0.6)` -- the bulb sitting in its own bezel.
            if (state == LampState.OFF) {
                canvas.drawCircle(cx, bulbCy - density * 0.5f, bulbR * 0.6f, bulbWellPaint)
            }
            Engraver.drawEngraved(
                canvas, LABELS[i], cx, labelBaseline, labelPaint,
                InstrumentTokens.ENGRAVE_OFFSET_DP * density,
            )
        }
    }

    private fun litColor(state: LampState): Int =
        if (state == LampState.FAULT) InstrumentTokens.AMBER_DEEP else InstrumentTokens.AMBER

    private companion object {
        val LABELS = listOf("IDLE", "LISTEN", "THINK", "SPEAK")

        /** `.lamp .bulb { width: 7px; height: 7px }`. */
        const val BULB_D_DP = 7f

        /** `.lamp { gap: 4px }` between bulb and caption; `.state-lamps { gap: 10px }` between
         *  lamps. */
        const val LABEL_GAP_DP = 4f
        const val GAP_DP = 10f

        /** `.lamp .nom { font-size: 7px }`. */
        const val LABEL_SIZE_DP = 7f

        /** `box-shadow: 0 0 7px rgba(255,158,61,0.85)`. */
        const val GLOW_PEAK_ALPHA = 217
    }
}
