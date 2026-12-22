package app.inferscreen.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.annotation.ColorInt

/** The mockup's MATERIAL language, ported: the numbers, and the two shared drawables that give
 *  the panel depth instead of flat fill. Colour is NOT here -- every value below is a geometry
 *  or an alpha, and every colour comes from [PanelTheme] at the call site.
 *
 *  Why this file exists: the port of the unpublished panel mockup carried the palette
 *  across faithfully and dropped the material -- no gradient and no glow anywhere in the app.
 *  The reference specifies both on nearly every element, and without them the panel reads flat.
 *  The material is not decoration: the halo is what makes a plugged jack look like it is
 *  CARRYING something rather than merely being gold.
 *
 *  ## Why glow is drawn as concentric strokes, not a blur
 *  [android.graphics.BlurMaskFilter] and `Paint.setShadowLayer` both require a software layer
 *  and are silently ignored on some hardware-accelerated paths -- the same failure class this
 *  project already hit with `DashPathEffect` (see [JackView.drawDashedRing]), where the defect
 *  stays invisible until someone stands at the wall. N concentric stroked circles of decreasing
 *  alpha are plain `drawCircle` calls: nothing in that path can be dropped by a renderer, and
 *  the falloff is inspectable from a pure-JVM test ([rimRingAlpha]).
 *
 *  ## Why the ramp is what it is
 *  A CSS `box-shadow: 0 0 Npx C` is a Gaussian blur of the shape's silhouette: alpha at the
 *  shape's own edge is about HALF the shadow colour's alpha (half the kernel still falls inside
 *  the shape), decaying to zero at N. [rimRingAlpha] samples that decay at the MIDPOINT of each
 *  ring's annulus -- ring i covers `[i, i+1) * step`, so it is evaluated at `(i + 0.5) / count`
 *  -- with a `(1 - t)^1.5` falloff, which tracks a Gaussian tail closely enough at five samples
 *  and, unlike a linear ramp, keeps the halo's mass tight against the ring, where the eye reads
 *  it as attached to the jack rather than as a separate disc floating around it. */

/** Rings in a jack's halo. Five is the fewest that reads as a gradient rather than as banding at
 *  this device's 195dpi: with the ramp below the visible steps are alpha 109/74/45/21, ~30/255
 *  between neighbours, under the step where banding becomes visible on a dark ground. Each ring
 *  is one `drawCircle`, so this is also the per-jack draw-call budget for glow. */
const val GLOW_RING_COUNT = 5

/** Peak halo alpha: the mockup's `color-mix(in srgb, var(--signal) 50%, transparent)` is signal
 *  at 128/255. The innermost ring lands below this (109) because [rimRingAlpha] samples the
 *  decay half a ring out -- which is also physically right, a blur is already falling off at the
 *  shape's own edge. */
const val GLOW_PEAK_ALPHA = 128

/** Halo reach in dp, matching the mockup's `0 0 10px` on its ~20px hole. This device runs at
 *  195dpi (`wm density`, the unpublished device-truth notes), so 8dp is 9.75px here: the mockup's blur radius
 *  in the mockup's own pixels. It is a CAP, not the value -- [rimExtentPx] takes the smaller of
 *  this and the jack's own outer radius, so the 20dp overview jack gets a halo about the size of
 *  itself (as the reference does, where the blur radius equals the hole's radius) while the 60dp
 *  walk-up detail jack -- which the mockup draws at 19px, not 60 -- does not get a 30px halo
 *  smeared across the rows above and below it. */
const val GLOW_MAX_DP = 8f

/** Rings in the recessed inner lip. Two, not five: the mockup's `inset 0 0 4px` is a third of
 *  the halo's reach, so the same five-ring treatment would put four of them inside two pixels. */
const val INSET_RING_COUNT = 2

/** Peak alpha of the inner lip. Higher than [GLOW_PEAK_ALPHA] because the mockup's inset shadow
 *  is a FULLY opaque colour (`inset 0 0 4px var(--well-lip)`), not a 50% mix -- the ramp still
 *  halves it at the first sample (110/255). */
const val INSET_PEAK_ALPHA = 170

/** Inner-lip reach as a fraction of the hole's radius: the mockup's 4px inset on a ~20px hole is
 *  20% of the diameter, i.e. 40% of the radius. Capped by [INSET_MAX_DP]. */
const val INSET_FRACTION = 0.4f

/** Inner-lip cap in dp -- the mockup's 4px at this device's density, for the same reason
 *  [GLOW_MAX_DP] is a cap: the 60dp detail jack must not get a 12px black rim. */
const val INSET_MAX_DP = 3.5f

/** Falloff exponent -- see this file's doc. */
private const val RIM_FALLOFF = 1.5

/** Alpha of ring [index] of [count] in a rim (halo or inner lip) whose source alpha is
 *  [peakAlpha]. Pure, so the ramp is gated from a JVM test: this module has no Robolectric, a
 *  View cannot be instantiated here, and a ramp that silently went flat or inverted would
 *  otherwise only be observable at the wall. Floored at 1 -- a ring drawn at alpha 0 costs a
 *  full draw call and shows nothing. */
fun rimRingAlpha(index: Int, count: Int, peakAlpha: Int): Int {
    val t = (index + 0.5f) / count
    val decayed = peakAlpha * Math.pow((1f - t).toDouble(), RIM_FALLOFF)
    return decayed.toInt().coerceIn(1, 255)
}

/** How far a rim reaches: its natural size ([basisPx] -- the jack's own outer radius, for a
 *  halo) or the reference's absolute reach ([maxPx]), whichever is SMALLER.
 *
 *  This one line is the clipping budget. A halo extends beyond the circle and [JackView] is
 *  sized to the circle, so every pixel this returns above the view's own slack is a pixel that
 *  needs an unclipped ancestor. Capping here is what keeps that overflow small enough to fit the
 *  gaps the layout already has, instead of forcing the jack itself to shrink. */
fun rimExtentPx(basisPx: Float, maxPx: Float): Float = minOf(basisPx, maxPx)

/** `at 8% 0%` -- the sheen's origin, near the top-left corner, as if one lamp lit the rack. */
const val SHEEN_CENTER_X_FRACTION = 0.08f
const val SHEEN_CENTER_Y_FRACTION = 0.0f

/** `120% 90%` -- the sheen ellipse's radii as fractions of the panel's width and height. */
const val SHEEN_RADIUS_X_FRACTION = 1.2f
const val SHEEN_RADIUS_Y_FRACTION = 0.9f

/** `var(--sheen) 0%, var(--ground) 62%` -- where the sheen has fully faded to ground. */
const val SHEEN_STOP = 0.62f

/** Vertical squash for the panel sheen: the mockup's sheen is an ELLIPSE
 *  (`radial-gradient(120% 90% at 8% 0%, ...)`, 120% of the panel's width by 90% of its height)
 *  and [RadialGradient] only draws circles. Building the circle at the horizontal radius and
 *  squashing it by this ratio reproduces the ellipse exactly.
 *
 *  Pure and tested because the failure mode is a transposition: swapping width and height here
 *  still renders a plausible sheen, just the wrong shape -- exactly the kind of defect that
 *  survives a glance at the wall. On this 960x480 panel it is 432/1152 = 0.375. */
fun sheenScaleY(widthPx: Float, heightPx: Float): Float =
    (SHEEN_RADIUS_Y_FRACTION * heightPx) / (SHEEN_RADIUS_X_FRACTION * widthPx)

/** The panel's own surface: `radial-gradient(120% 90% at 8% 0%, sheen 0%, ground 62%), ground`
 *  from the mockup's `.panel` rule, replacing the flat `setBackgroundColor(theme.ground)` the
 *  port shipped with.
 *
 *  A hand-written Drawable rather than a [android.graphics.drawable.GradientDrawable] because
 *  GradientDrawable's radial gradient is circular and its radius can only be made
 *  bounds-relative from XML (`RADIUS_TYPE_FRACTION` has no public setter) -- neither survives
 *  this panel's 2:1 aspect. [setColors] recolours in place without touching the view hierarchy,
 *  which is [PanelTheme]'s "a theme switch on a wall panel must not blink" rule.
 *
 *  Costs exactly one draw call, the same one `setBackgroundColor` cost. On ORIGINAL -- whose
 *  `sheen` and `ground` are the same colour byte-for-byte, that theme being a reproduction of
 *  the shipped flat app -- this renders identically to the flat fill it replaces, deliberately. */
class PanelSheenDrawable : Drawable() {

    private val paint = Paint()
    private val localMatrix = Matrix()

    @ColorInt private var sheenColor = 0
    @ColorInt private var groundColor = 0

    fun setColors(@ColorInt sheen: Int, @ColorInt ground: Int) {
        sheenColor = sheen
        groundColor = ground
        rebuild()
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuild()
    }

    /** Allocates a shader -- called only on a bounds or theme change, never from [draw]. */
    private fun rebuild() {
        paint.color = groundColor
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) {
            paint.shader = null
            return
        }
        val cx = bounds.left + SHEEN_CENTER_X_FRACTION * w
        val cy = bounds.top + SHEEN_CENTER_Y_FRACTION * h
        val gradient = RadialGradient(
            cx, cy, SHEEN_RADIUS_X_FRACTION * w,
            intArrayOf(sheenColor, groundColor, groundColor),
            floatArrayOf(0f, SHEEN_STOP, 1f),
            Shader.TileMode.CLAMP,
        )
        localMatrix.reset()
        localMatrix.setScale(1f, sheenScaleY(w, h), cx, cy)
        gradient.setLocalMatrix(localMatrix)
        paint.shader = gradient
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Drawable.getOpacity is deprecated, but is still abstract on this minSdk")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** A lit dot with a halo -- the mockup's `.pip` (`box-shadow: 0 0 7px var(--signal)` on a brass
 *  dot). Same concentric-stroke technique and same ramp as [JackView]'s jack halo, for the same
 *  reason (see this file's doc): nothing here is a blur a renderer can decline to draw.
 *
 *  The halo is drawn OUTSIDE the drawable's bounds, so the host view's parent needs
 *  `clipChildren = false` -- the pip is 6dp square and a 6dp halo will not fit inside it. The
 *  alternative, growing the pip's view box, would shift every masthead item to its right. */
class GlowDotDrawable : Drawable() {

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaints = Array(GLOW_RING_COUNT) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    }
    private val glowRadii = FloatArray(GLOW_RING_COUNT)

    private var glowExtentPx = 0f

    @ColorInt private var glowColor = 0

    /** [glowExtent] is in PIXELS -- a Drawable has no density of its own, so the caller, which
     *  does, states the reach. */
    fun setGlowExtent(glowExtent: Float) {
        glowExtentPx = glowExtent
        rebuildGeometry()
        invalidateSelf()
    }

    fun setColors(@ColorInt dot: Int, @ColorInt glow: Int) {
        dotPaint.color = dot
        glowColor = glow
        applyGlowColor()
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuildGeometry()
    }

    private fun dotRadius(): Float = minOf(bounds.width(), bounds.height()) / 2f

    private fun rebuildGeometry() {
        val step = glowExtentPx / GLOW_RING_COUNT
        val r = dotRadius()
        for (i in 0 until GLOW_RING_COUNT) {
            glowRadii[i] = r + step * (i + 0.5f)
            glowPaints[i].strokeWidth = step
        }
    }

    /** Colour first, then alpha: `Paint.setColor` carries the colour's own alpha and would
     *  otherwise wipe the ramp. */
    private fun applyGlowColor() {
        for (i in 0 until GLOW_RING_COUNT) {
            glowPaints[i].color = glowColor
            glowPaints[i].alpha = rimRingAlpha(i, GLOW_RING_COUNT, GLOW_PEAK_ALPHA)
        }
    }

    override fun draw(canvas: Canvas) {
        val r = dotRadius()
        if (r <= 0f) return
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        if (glowExtentPx > 0f) {
            for (i in 0 until GLOW_RING_COUNT) canvas.drawCircle(cx, cy, glowRadii[i], glowPaints[i])
        }
        canvas.drawCircle(cx, cy, r, dotPaint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Drawable.getOpacity is deprecated, but is still abstract on this minSdk")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
