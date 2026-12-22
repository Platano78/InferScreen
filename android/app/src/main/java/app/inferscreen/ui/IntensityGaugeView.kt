package app.inferscreen.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** The ONE custom-drawn View in this app (D1) -- a fill bar for `intensity` (0..1, "cannot
 *  tell" renders as an empty outline, never a fabricated 0%) plus a row of `tier` pips. Kept
 *  deliberately dumb: no animation loop, no background thread, redraws only when `update()` is
 *  called from a poll tick. */
class IntensityGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var intensity: Double? = null
    private var tier: Int? = null
    private val maxTier = 4

    private val trackPaint = Paint().apply { color = Color.parseColor("#33FFFFFF") }
    private val fillPaint = Paint().apply { color = Color.parseColor("#4FC3F7") }
    private val pipOnPaint = Paint().apply { color = Color.parseColor("#FFB74D") }
    private val pipOffPaint = Paint().apply { color = Color.parseColor("#33FFFFFF") }

    /** `intensity == null` or `tier == null` renders as an unfilled/empty gauge -- "cannot
     *  tell", never a fabricated zero (rule 2, extended to this gauge). */
    fun update(intensity: Double?, tier: Int?) {
        this.intensity = intensity
        this.tier = tier
        invalidate()
    }

    /** Recolours the gauge from [theme] -- no child views at all here, just repainted Paints, so
     *  this one genuinely has nothing to rebuild. fillPaint reads [PanelTheme.cool] (the old
     *  gauge fill was a plain info-blue, closer to `cool` than to `brass`); pipOnPaint reads
     *  [PanelTheme.signal] -- on ThemeKind.ORIGINAL that's a close but not exact match for the
     *  old hardcoded pip colour (#FFB74D vs. tone_loading_body's #FCD34D): the old app used two
     *  different ambers for "loading seat" and "gauge pip lit" that don't both fit one token. */
    fun applyTheme(theme: PanelTheme) {
        trackPaint.color = theme.edge
        fillPaint.color = theme.cool
        pipOnPaint.color = theme.signal
        pipOffPaint.color = theme.edge
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val barHeight = height * 0.5f
        canvas.drawRect(0f, 0f, width.toFloat(), barHeight, trackPaint)
        val frac = intensity?.coerceIn(0.0, 1.0)?.toFloat()
        if (frac != null) {
            canvas.drawRect(0f, 0f, width * frac, barHeight, fillPaint)
        }

        val pipCount = maxTier
        val pipW = width.toFloat() / pipCount
        val pipTop = barHeight + height * 0.12f
        val pipBottom = height.toFloat()
        for (i in 0 until pipCount) {
            val on = tier != null && i < tier!!
            val paint = if (on) pipOnPaint else pipOffPaint
            val left = i * pipW + pipW * 0.08f
            val right = (i + 1) * pipW - pipW * 0.08f
            canvas.drawRect(left, pipTop, right, pipBottom, paint)
        }
    }
}
