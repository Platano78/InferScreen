package app.inferscreen.ui.voice

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** The `.lcd-window` primitive: a dark recessed panel cut into the faceplate, holding text that
 *  is lit from behind rather than engraved into metal.
 *
 *  Near-black diagonal gradient, a deep inset shadow along the top edge where the metal
 *  overhangs it, and a 1px lit lip along the bottom where light spills back out. `--r` radius,
 *  like everything else structural. No blur: the inset shadow is a short linear gradient, which
 *  is what an inset shadow on a straight edge actually is. */
class RecessDrawable(private val density: Float) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val insetPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14FFFFFF }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = 0x99000000.toInt()
    }
    private val rect = RectF()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
        if (rect.isEmpty) return
        fillPaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(WINDOW_TOP, WINDOW_BOTTOM), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
        )
        insetPaint.shader = LinearGradient(
            0f, rect.top, 0f, rect.top + INSET_DP * density,
            0xB3000000.toInt(), 0x00000000, Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        val r = InstrumentTokens.RADIUS_DP * density
        canvas.drawRoundRect(rect, r, r, fillPaint)
        canvas.drawRoundRect(rect, r, r, insetPaint)
        canvas.drawRect(rect.left, rect.bottom - density, rect.right, rect.bottom, lipPaint)
        canvas.drawRoundRect(rect, r, r, borderPaint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Drawable.getOpacity is deprecated, but is still abstract on this minSdk")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    private companion object {
        /** Near-black, warm: `--room` darkened rather than a neutral grey, so the window reads
         *  as part of the same instrument and not as a hole punched into a different device. */
        const val WINDOW_TOP = 0xFF14110D.toInt()
        const val WINDOW_BOTTOM = 0xFF090705.toInt()
        const val INSET_DP = 6f
    }
}
