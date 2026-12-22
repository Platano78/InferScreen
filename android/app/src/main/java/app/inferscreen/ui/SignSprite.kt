package app.inferscreen.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.ceil
import kotlin.math.max

/** One rendered rooftop sign. The base point (where the struts meet the roof) is
 *  ([anchorX], [anchorY]) inside [bitmap]; the view translates that to the roof and rotates about it. */
class SignSprite(val bitmap: Bitmap, val anchorX: Float, val anchorY: Float, val board: RectF = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()))

/** Renders a sign ONCE into a software-canvas bitmap: a hardware-accelerated canvas silently drops
 *  setShadowLayer and ignores BlurMaskFilter on text, so the neon glow has to be baked here. Only
 *  ever called when a [SignKey] changes, never from onDraw. */
class SignRenderer(context: Context) {
    private val typeface = PanelFonts.display(context)
    private val boardFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boardLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val strut = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = this@SignRenderer.typeface; textAlign = Paint.Align.LEFT }
    private val glowInk = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = this@SignRenderer.typeface; textAlign = Paint.Align.LEFT }
    private val fm = Paint.FontMetrics()
    private val rect = RectF()

    fun render(key: SignKey, style: SignStyle): SignSprite {
        val ps = key.scaleMilli / 1000f
        val pad = PAD_X * ps
        val padY = PAD_Y * ps
        val dead = style.dead
        val name = key.name
        val tail = if (dead) " DOWN" else ""
        val label = if (dead) name else SignStyles.label(name, key.status)

        var size = SIGN_TEXT_PX * ps
        ink.textSize = size
        var w = ink.measureText(label) + (if (dead) ink.measureText(tail) else 0f)
        val avail = key.maxW - 2 * pad
        if (w > avail && avail > 0f) {
            size = size * avail / w
            ink.textSize = size
            w = ink.measureText(label) + (if (dead) ink.measureText(tail) else 0f)
        }
        ink.getFontMetrics(fm)
        val textH = fm.descent - fm.ascent
        val boardW = w + 2 * pad
        val boardH = textH + 2 * padY
        val strutH = STRUT_H * ps
        val margin = ceil(GLOW_MARGIN * ps) + 1f // room for the glow and the outline's AA
        val bw = ceil(boardW + 2 * margin).toInt()
        val bh = ceil(margin + boardH + strutH + SINK * ps).toInt()
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp) // a bitmap-backed canvas is software: BlurMaskFilter is honoured here

        val left = margin
        val top = margin
        val cx = bw / 2f
        val strutTop = top + boardH - 1f
        val baseY = top + boardH + strutH
        strut.color = SignStyles.STRUT
        strut.strokeWidth = max(2f, STRUT_W * ps)
        c.drawLine(left + boardW * 0.22f, strutTop, left + boardW * 0.22f, baseY + SINK * ps, strut)
        c.drawLine(left + boardW * 0.78f, strutTop, left + boardW * 0.78f, baseY + SINK * ps, strut)

        rect.set(left, top, left + boardW, top + boardH)
        val r = RADIUS * ps
        // The name is on the board at every detail level. AMBIENT is the quieter board: dimmer plate and ink, no glow.
        val quiet = SignStyles.quiet(key.detail, key.status)
        val ink0 = if (quiet) SignStyles.ambientTint(key.status, key.night) else style.text
        boardFill.color = if (quiet) SignStyles.ambientBoard(key.status, key.night) else style.board
        c.drawRoundRect(rect, r, r, boardFill)
        boardLine.color = style.outline
        boardLine.strokeWidth = max(1f, ps)
        rect.inset(boardLine.strokeWidth / 2, boardLine.strokeWidth / 2)
        c.drawRoundRect(rect, r, r, boardLine)

        val tx = left + pad
        val ty = top + padY - fm.ascent
        if (style.glow && !quiet) {
            glowInk.textSize = size
            glowInk.color = style.text
            glowInk.maskFilter = BlurMaskFilter(GLOW_BLUR * ps, BlurMaskFilter.Blur.NORMAL)
            c.drawText(label, tx, ty, glowInk)
            c.drawText(label, tx, ty, glowInk) // twice: one pass of a blurred glyph is too faint to read as a glow
            glowInk.maskFilter = null
        }
        ink.color = ink0
        c.drawText(label, tx, ty, ink)
        if (dead) {
            ink.color = SignStyles.DOWN_WORD
            c.drawText(tail, tx + ink.measureText(label), ty, ink)
        }
        return SignSprite(bmp, cx, baseY, RectF(left, top, left + boardW, top + boardH))
    }

    private companion object {
        const val SIGN_TEXT_PX = 18f // was 15 on the floating plates: the owner asked for slightly bigger
        const val PAD_X = 6f
        const val PAD_Y = 3f
        const val RADIUS = 2f
        const val STRUT_H = 9f
        const val STRUT_W = 1.6f
        const val SINK = 2f      // the struts end this far below the roof point, so the sign stands IN the roof
        const val GLOW_BLUR = 3f // blur radius, px
        const val GLOW_MARGIN = 6f
    }
}
