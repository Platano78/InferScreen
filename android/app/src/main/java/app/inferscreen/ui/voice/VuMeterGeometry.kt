package app.inferscreen.ui.voice

/** The VU meter's printed face, in the reference's own SVG coordinate system.
 *
 *  The design language singles this primitive out: "this is the primitive most worth
 *  precision-porting: reuse the exact viewBox/pivot/radius numbers, don't re-derive them." A
 *  viewBox is a scale-free coordinate space, so those numbers cross to Android unchanged (unlike
 *  every other reference literal, which is a CSS px read as dp -- see [InstrumentTokens]): the
 *  view maps this 280x120 box onto whatever pixels the meter face gets, and the geometry is
 *  identical at any size.
 *
 *  ## Angle convention
 *  [tickAngleDeg]/[needleAngleDeg] and every angle here are in the reference's own TICK frame:
 *  the SVG rotates a base tick lying at the arc's LEFT end (`46,104`) about the pivot, so
 *  `0` = pointing left, `90` = straight up, `180` = pointing right. The needle's CSS transform
 *  (`rotate(-45deg + level*90deg)`, clockwise from straight up) converts to this frame as
 *  `90 + cssDeg`, which is all [needleAngleDeg] does.
 *
 *  ## 🔴 One deliberate deviation from the shipped reference, and why
 *  In the live client the three things that make up the scale do not agree with each other:
 *   - the needle sweeps CSS `-45deg`..`+45deg`, i.e. tick frame **45..135** (the middle 90);
 *   - the nine printed ticks are drawn at `rotate(0)`..`rotate(90)`, i.e. tick frame **0..90**;
 *   - the red zone runs `212,43.6`..`234,104`, i.e. tick frame **140..180**.
 *  So the needle at rest sits a quarter-turn off the printed zero, and the red zone is in a part
 *  of the dial the needle cannot physically reach at any input level. Ported verbatim, this
 *  panel would show a meter whose scale does not describe its own reading -- a fabricated
 *  reading by a different route than a fake animation, and the same rule forbids it.
 *
 *  What is ported verbatim: the viewBox, the pivot, the radius, the arc's own endpoints, the
 *  9-tick / 11.25-degree ladder, the major/minor tick lengths, and the red zone's PROPORTION of
 *  the scale (the reference's 40 degrees of 180 = the last 22.2%; here 20 degrees of 90 = the
 *  same 22.2%). What moved: the tick ladder and the red zone are placed on the needle's actual
 *  sweep, and the three printed labels sit at that sweep's start/middle/end. Numbers copied, not
 *  re-derived; only the origin they are measured from changed. */
object VuMeterGeometry {

    /** `viewBox 0 0 280 120` -- verbatim. */
    const val VIEWBOX_W = 280f

    /** `viewBox 0 0 280 120` -- verbatim. */
    const val VIEWBOX_H = 120f

    /** Pivot `140,104` -- verbatim. */
    const val PIVOT_X = 140f

    /** Pivot `140,104` -- verbatim. */
    const val PIVOT_Y = 104f

    /** `r: 94` -- verbatim (`M 46 104 A 94 94 0 0 1 234 104`: 140 +/- 94 = 46 and 234). */
    const val ARC_R = 94f

    /** `.gaugeArc { stroke-width: 1.6 }`. */
    const val ARC_STROKE = 1.6f

    /** `.gaugeTick { stroke-width: 1.4 }`. */
    const val TICK_STROKE = 1.4f

    /** `.gaugeTick.major { stroke-width: 1.8 }`. */
    const val TICK_STROKE_MAJOR = 1.8f

    /** `.gaugeRedZone { stroke-width: 2.4 }` at `opacity: 0.85`. */
    const val RED_ZONE_STROKE = 2.4f

    /** `.gaugeRedZone { opacity: 0.85 }`, as an alpha byte. */
    const val RED_ZONE_ALPHA = 217

    /** Minor tick: `x1=46 x2=58` on an arc at x=46 -- 12 units long, drawn inward from the rim. */
    const val TICK_LEN = 12f

    /** Major tick: `x1=46 x2=60` -- 14 units. */
    const val TICK_LEN_MAJOR = 14f

    /** Nine ticks, `rotate(0)` through `rotate(90)` in 11.25 steps -- verbatim count and step. */
    const val TICK_COUNT = 9

    /** 11.25 degrees, verbatim. */
    const val TICK_STEP_DEG = 90f / (TICK_COUNT - 1)

    /** Where the needle's sweep begins in the tick frame: CSS `-45deg` is `90 + (-45)`. */
    const val SWEEP_START_DEG = 45f

    /** The needle's sweep, CSS `level * 90deg`. */
    const val SWEEP_DEG = 90f

    /** The red zone's share of the scale, taken from the reference's own proportion: it spans 40
     *  of the arc's 180 printed degrees, so it starts at 77.8% of the way up the scale. */
    const val RED_ZONE_START_FRACTION = 1f - 40f / 180f

    /** `#needle { height: 112px }` against `r: 94` in the same coordinate space: the shipped
     *  needle is LONGER than the arc it reads against, which puts its tip outside the dial and,
     *  at mid-scale, above the face's own top edge where `overflow: hidden` cuts it off. Shortened
     *  to sit just inside the rim. This is a correction to a clipped needle, not a re-derivation:
     *  everything about where the needle POINTS is the reference's, only its length changed. */
    const val NEEDLE_LEN = 0.94f * ARC_R

    /** `#needle { width: 3px }`. */
    const val NEEDLE_WIDTH = 3f

    /** `#needlePivot { width: 14px }` centred on the pivot -- so radius 7. */
    const val PIVOT_CAP_R = 7f

    /** How far inside the rim the printed labels sit. The reference puts `0` at `y=15` against
     *  an arc whose top is `y=10`, i.e. just inside; 16 units reproduces that gap for a label
     *  the view CENTRES on the returned point (the reference's own y is a text baseline). */
    const val LABEL_INSET = 16f

    /** The reference's three printed labels, in sweep order. */
    val LABELS = listOf("-20", "0", "+3")

    /** CSS `rotate(-45deg + level * 90deg)` expressed in this file's tick frame. [level] outside
     *  0..1 is clamped -- a meter needle stops at the end stop, it does not wrap past it, and an
     *  unclamped level would be a reading the dial cannot mean. */
    fun needleAngleDeg(level: Float): Float =
        SWEEP_START_DEG + level.coerceIn(0f, 1f) * SWEEP_DEG

    /** Tick [index] of [TICK_COUNT], on the needle's sweep -- see the class doc's deviation note. */
    fun tickAngleDeg(index: Int): Float = SWEEP_START_DEG + index * TICK_STEP_DEG

    /** Every other tick is major, starting with the first -- `rotate(0/22.5/45/67.5/90)` in the
     *  reference are the `.major` ones. */
    fun isMajorTick(index: Int): Boolean = index % 2 == 0

    /** Where the red zone starts, in the tick frame. */
    fun redZoneStartDeg(): Float = SWEEP_START_DEG + RED_ZONE_START_FRACTION * SWEEP_DEG

    /** X of the point at [angleDeg] and [radius] in viewBox coordinates. The tick frame's
     *  `0 = left` means the standard-maths angle is `180 - angleDeg`. */
    fun arcX(angleDeg: Float, radius: Float): Float =
        PIVOT_X + radius * Math.cos(Math.toRadians((180f - angleDeg).toDouble())).toFloat()

    /** Y of the point at [angleDeg] and [radius]. SVG y grows downward, hence the subtraction. */
    fun arcY(angleDeg: Float, radius: Float): Float =
        PIVOT_Y - radius * Math.sin(Math.toRadians((180f - angleDeg).toDouble())).toFloat()

    /** The label anchor for label [index] of [LABELS]: sweep start, middle, end. */
    fun labelAngleDeg(index: Int): Float =
        SWEEP_START_DEG + index * (SWEEP_DEG / (LABELS.size - 1))
}
