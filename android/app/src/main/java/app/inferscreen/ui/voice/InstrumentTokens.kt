package app.inferscreen.ui.voice

import androidx.annotation.ColorInt

/** The "Analog Studio Instrument" token layer, ported VERBATIM from the owner-approved design
 *  language (`voice-agent-cockpit/webclient/revamp-mockups/instrument/DESIGN-LANGUAGE.md`, the
 *  durable artifact; cross-checked against the live client's own `:root` block in
 *  `webclient/index.html`, which ships the identical values).
 *
 *  These are NOT [app.inferscreen.ui.PanelTheme] tokens and this surface is
 *  deliberately not themeable -- same rule the MB and CONTROL surfaces already follow (fixed
 *  styling, no theme tokens). The reason is stronger here than there: the design language's
 *  FIRST rule is that amber and amber-deep are the only accent family, so a recolour pass over
 *  this surface would be a recolour of the thing that makes it read as one instrument.
 *
 *  ## The one unit decision, stated once for every number in this package
 *  The reference's numbers are CSS px on a desktop client (CSS px = 1/96in). Android dp is
 *  1/160in. Every literal ported from the reference is treated as **dp**, which scales the whole
 *  instrument up by 160/96 = 1.67x in physical size while preserving every proportion exactly,
 *  because the same factor applies to all of them. That is the right direction for a wall panel
 *  read from across a room, and it is what keeps the 78 "px" TALK key a legal 78dp touch target
 *  (95px here) instead of a 78px one (40dp -- below the 48dp floor and unpressable at arm's
 *  length). The one exception is the VU meter's SVG viewBox, which is a scale-free coordinate
 *  system and is used as such -- see [VuMeterGeometry].
 *
 *  Colours below are the reference's hex, byte for byte. */
object InstrumentTokens {

    /** `--room: #0d0b09` -- "warm-dark background floor, never pure black" (a hard ban in the
     *  reference: "No pure black"). */
    @ColorInt const val ROOM = 0xFF0D0B09.toInt()

    /** `--metal-hi: #a89c88`. */
    @ColorInt const val METAL_HI = 0xFFA89C88.toInt()

    /** `--metal-mid: #7c7263`. */
    @ColorInt const val METAL_MID = 0xFF7C7263.toInt()

    /** `--metal-low: #4d473c`. */
    @ColorInt const val METAL_LOW = 0xFF4D473C.toInt()

    /** `--metal-shadow: #2c2820`. */
    @ColorInt const val METAL_SHADOW = 0xFF2C2820.toInt()

    /** `--ink: #241f1a` -- engraved nomenclature, on metal. */
    @ColorInt const val INK = 0xFF241F1A.toInt()

    /** `--ink-dim`. The design doc says `rgba(36,31,26,0.58)`; the LIVE client ships
     *  `rgba(36,31,26,0.8)`. Taken from the live client, deliberately: this token is only used
     *  here for a control that is UNAVAILABLE, and a state the user has to be able to READ is
     *  the wrong place to take the fainter of two shipped values. Noted rather than silently
     *  picked. */
    @ColorInt const val INK_DIM = 0xCC241F1A.toInt()

    /** `--cream: #ece4d2` -- ivory meter face / LCD text. */
    @ColorInt const val CREAM = 0xFFECE4D2.toInt()

    /** `--amber: #ff9e3d` -- THE single accent: lamps, needle, active state. */
    @ColorInt const val AMBER = 0xFFFF9E3D.toInt()

    /** `--amber-deep: #d94a1f` -- red-zone / fault variant of the accent. The ONLY other
     *  state colour that exists on this surface. */
    @ColorInt const val AMBER_DEEP = 0xFFD94A1F.toInt()

    /** `--lamp-off: #4a453b` -- unlit lamp. */
    @ColorInt const val LAMP_OFF = 0xFF4A453B.toInt()

    /** `--r: 4px` -- the machined radius, everywhere structural. */
    const val RADIUS_DP = 4f

    /** `--r-glass: 6px` -- the meter glass curve, the one softening exception. */
    const val RADIUS_GLASS_DP = 6f

    /** `.nom` letter-spacing, `0.14em`. [android.graphics.Paint.setLetterSpacing] takes ems, so
     *  this crosses over with no conversion. */
    const val NOM_TRACKING_EM = 0.14f

    /** The engraved-groove text-shadow pair: `0 -1px 0 rgba(0,0,0,0.55)` (dark above the glyph)
     *  and `0 1px 0 rgba(255,255,255,0.28)` (light below it), the illusion of light catching a
     *  groove cut into metal. Drawn as three plain [android.graphics.Canvas.drawText] passes --
     *  `Paint.setShadowLayer` needs a software layer and is silently dropped under hardware
     *  acceleration, the same failure class this project already hit with `DashPathEffect`. */
    @ColorInt const val ENGRAVE_DARK = 0x8C000000.toInt()

    /** The light half of the pair, see [ENGRAVE_DARK]. */
    @ColorInt const val ENGRAVE_LIGHT = 0x47FFFFFF

    /** Offset of each engraved-groove pass, in dp (the reference's 1px, as dp per this file's
     *  unit rule). */
    const val ENGRAVE_OFFSET_DP = 1f
}
