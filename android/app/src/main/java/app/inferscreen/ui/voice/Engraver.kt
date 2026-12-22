package app.inferscreen.ui.voice

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.annotation.ColorInt

/** The `.nom` primitive: nomenclature engraved into metal.
 *
 *  Mono, uppercase, `0.14em` tracking, ink coloured, with the design language's dark-below /
 *  light-above text-shadow PAIR that simulates light catching a groove cut into the faceplate.
 *  Android's [Paint] has no text-shadow list and `Paint.setShadowLayer` carries only one shadow
 *  -- and is banned here anyway: it needs a software layer and is silently dropped under
 *  hardware acceleration, the same failure class this project already hit with `DashPathEffect`.
 *  So the pair is drawn as what it literally is, three [Canvas.drawText] passes at three
 *  offsets. Nothing in that path can be dropped by a renderer.
 *
 *  Zero-allocation: [drawEngraved] mutates the caller's Paint colour and allocates nothing, so
 *  it is legal inside `onDraw`. Paints come from [nomPaint], which callers build once. */
object Engraver {

    /** A `.nom` paint: `var(--mono)`, uppercase is the CALLER's (Kotlin `uppercase()` on the
     *  string, not a transform on the paint), `letter-spacing: 0.14em` -- which
     *  [Paint.setLetterSpacing] takes in ems, so the reference number crosses over unconverted. */
    fun nomPaint(density: Float, sizeDp: Float, bold: Boolean = false): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
            textSize = sizeDp * density
            letterSpacing = InstrumentTokens.NOM_TRACKING_EM
            color = InstrumentTokens.INK
        }

    /** The engraved-groove pair plus the glyph itself. [offsetPx] is the reference's 1px, in
     *  device pixels; the dark pass goes ABOVE the glyph and the light pass BELOW, which is what
     *  makes the letters read as cut INTO the metal rather than raised off it (swapping them
     *  inverts the lighting and the text embosses instead -- the difference is obvious on the
     *  wall and invisible in a diff, hence this note). */
    fun drawEngraved(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        paint: Paint,
        offsetPx: Float,
        @ColorInt ink: Int = InstrumentTokens.INK,
    ) {
        paint.color = InstrumentTokens.ENGRAVE_DARK
        canvas.drawText(text, x, y - offsetPx, paint)
        paint.color = InstrumentTokens.ENGRAVE_LIGHT
        canvas.drawText(text, x, y + offsetPx, paint)
        paint.color = ink
        canvas.drawText(text, x, y, paint)
    }

    /** The vertical centre line of [paint]'s text, as a baseline offset from a box's centre --
     *  every label in this package is centred in a box, and doing this by hand at each call site
     *  is how one of them ends up half a pixel off from the rest.
     *
     *  🔴 Call this ONCE, into a field, never from `onDraw`: [Paint.getFontMetrics] allocates a
     *  new FontMetrics on every call. Nothing in this package changes a paint's text size after
     *  construction, so the answer is a constant per paint. */
    fun baselineOffset(paint: Paint): Float {
        val fm = paint.fontMetrics
        return (fm.descent - fm.ascent) / 2f - fm.descent
    }
}
