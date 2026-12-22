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

/** The machined TALK key (`#ptt` / `.ptt-key`).
 *
 *  The design language is specific about what makes this read as a physical keycap rather than a
 *  button: a HARD drop-shadow "step" (`0 5px 0 rgba(20,17,12,.65)`) instead of a soft blur, and a
 *  press that is a real `translateY(3px) scale(0.97)` with that step collapsing to an inset --
 *  "the button visually sinks into the chassis, it doesn't just dim". Both are ported literally:
 *  the step is a second rounded rect drawn 5dp lower (a hard shadow IS a solid shape, so nothing
 *  here needs a blur that hardware acceleration could decline to draw), and the press moves and
 *  scales the face for real.
 *
 *  The view's own box is the key plus its step, so the sink has somewhere to go -- see
 *  [VoiceInstrumentLayout.TALK_STEP_DP]. 78dp square, which is well past the 48dp touch-target
 *  floor.
 *
 *  Press and release are reported RAW, not as a click: this is push-to-talk, and the difference
 *  between "the key is down" and "the key was tapped" is the difference between an open mic and
 *  a closed one. */
class TalkKeyView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onPress: (() -> Unit)? = null
    var onRelease: (() -> Unit)? = null

    /** False renders the key visibly unavailable (`#ptt:disabled { opacity: 0.6 }`) AND refuses
     *  the touch. Never one without the other. */
    var isAvailable: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value && pressed) releaseKey()
            invalidate()
        }

    /** Lit while the mic is actually open, so the key agrees with the LISTEN lamp rather than
     *  with the finger. A key that looked live because it was held, over a mic that failed to
     *  open, is the same lie in a different place. */
    var isLive: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private var pressed = false

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = STEP_COLOR }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = BORDER_COLOR
    }
    private val topLipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x80FFFFFF.toInt() }
    private val bottomShadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sunkShadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Engraver.nomPaint(density, LABEL_SIZE_DP, bold = true).apply {
        textAlign = Paint.Align.CENTER
    }

    /** Cached once: see [Engraver.baselineOffset]'s note on why this must not be per-draw. */
    private val labelBaselineDy = Engraver.baselineOffset(labelPaint)

    private val faceRect = RectF()
    private val stepRect = RectF()
    private var keySize = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        keySize = minOf(w.toFloat(), h - VoiceInstrumentLayout.TALK_STEP_DP * density)
        faceRect.set(0f, 0f, keySize, keySize)
        // `linear-gradient(180deg, metal-hi, metal-mid 55%, metal-low)`.
        facePaint.shader = LinearGradient(
            0f, 0f, 0f, keySize,
            intArrayOf(InstrumentTokens.METAL_HI, InstrumentTokens.METAL_MID, InstrumentTokens.METAL_LOW),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        // `inset 0 -3px 6px rgba(0,0,0,0.32)` -- the key's lower lip catching its own shadow.
        bottomShadePaint.shader = LinearGradient(
            0f, keySize - 6f * density, 0f, keySize,
            0x00000000, 0x52000000, Shader.TileMode.CLAMP,
        )
        // `inset 0 2px 6px rgba(0,0,0,0.5)` -- the pressed key, lit from above into its own well.
        sunkShadePaint.shader = LinearGradient(
            0f, 0f, 0f, 6f * density,
            0x80000000.toInt(), 0x00000000, Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (keySize <= 0f) return
        val r = InstrumentTokens.RADIUS_DP * density
        val stepDepth = if (pressed) PRESSED_STEP_DP * density else VoiceInstrumentLayout.TALK_STEP_DP * density
        val sink = if (pressed) PRESS_TRAVEL_DP * density else 0f

        stepRect.set(0f, sink + r, keySize, sink + keySize + stepDepth)
        canvas.drawRoundRect(stepRect, r, r, stepPaint)

        val save = canvas.save()
        canvas.translate(0f, sink)
        if (pressed) canvas.scale(PRESS_SCALE, PRESS_SCALE, keySize / 2f, keySize / 2f)
        val alpha = if (isAvailable) 255 else UNAVAILABLE_ALPHA
        facePaint.alpha = alpha
        canvas.drawRoundRect(faceRect, r, r, facePaint)
        if (pressed) {
            canvas.drawRoundRect(faceRect, r, r, sunkShadePaint)
        } else {
            canvas.drawRect(0f, 0f, keySize, density, topLipPaint)
            canvas.drawRoundRect(faceRect, r, r, bottomShadePaint)
        }
        canvas.drawRoundRect(faceRect, r, r, borderPaint)

        val ink = when {
            !isAvailable -> InstrumentTokens.INK_DIM
            isLive -> InstrumentTokens.AMBER
            else -> InstrumentTokens.INK
        }
        Engraver.drawEngraved(
            canvas, LABEL, keySize / 2f, keySize / 2f + labelBaselineDy,
            labelPaint, InstrumentTokens.ENGRAVE_OFFSET_DP * density, ink,
        )
        canvas.restoreToCount(save)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isAvailable) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = true
                invalidate()
                onPress?.invoke()
                return true
            }
            // ACTION_CANCEL is handled identically to ACTION_UP: a finger sliding off the key
            // must still close the turn, or the mic stays hot with nobody watching. Same rule
            // the strip this surface replaces already followed.
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                releaseKey()
                return true
            }
        }
        return false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun releaseKey() {
        if (!pressed) return
        pressed = false
        invalidate()
        onRelease?.invoke()
    }

    private companion object {
        const val LABEL = "TALK"

        /** `.ptt-talk-label { font-size: 12px; font-weight: 700 }`. */
        const val LABEL_SIZE_DP = 12f

        /** `0 5px 0 rgba(20,17,12,.65)` -- the hard step. */
        const val STEP_COLOR = 0xA614110C.toInt()

        /** `border: 1px solid rgba(0,0,0,0.55)`. */
        const val BORDER_COLOR = 0x8C000000.toInt()

        /** `#ptt:active { transform: translateY(3px) scale(0.97) }` -- verbatim. */
        const val PRESS_TRAVEL_DP = 3f
        const val PRESS_SCALE = 0.97f

        /** `--ptt-shadow-rec`'s `0 2px 0` -- the step collapsing under the press. */
        const val PRESSED_STEP_DP = 2f

        /** `#ptt:disabled { opacity: 0.6 }`. */
        const val UNAVAILABLE_ALPHA = 153
    }
}
