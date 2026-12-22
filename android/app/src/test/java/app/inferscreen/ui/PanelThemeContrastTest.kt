package app.inferscreen.ui

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

/** Turns two review-time catches into gates. `mutedBody`/`inertBody` are text colours (the
 *  STALE/UNREACHABLE/UNKNOWN seat body, autosized 9-13sp) and carry TWO independent constraints
 *  -- see PanelTheme's class doc -- and enforcing only one silently breaks the other:
 *   1. Contrast floor 3.0:1 against the theme's own `ground` -- ORIGINAL's own shipped
 *      `inertBody` (`#5A5F68` on `#0B0E12`) measures 3.01:1, and ORIGINAL is the source of truth
 *      Classic-in-ORIGINAL must byte-match (see OriginalThemeTest), so no theme can be held to a
 *      floor stricter than the app it's recolouring already fails to clear. NOT a WCAG AA-small
 *      gate (that floor is 4.5:1, and ORIGINAL doesn't clear it either) -- see PanelTheme.ORIGINAL.
 *   2. Distinctness floor dE 6.0 (CIE76) between `mutedBody` and `inertBody` on the SAME theme --
 *      a first pass gated (1) alone and the solver happily pushed both tokens toward the same
 *      contrast optimum: three of four themes converged to dE as low as 2.1 (indistinguishable to
 *      a human), meaning a STALE seat and an UNREACHABLE seat read as the same colour. ORIGINAL
 *      clears dE 6.0 on its own (8.2) without having been designed for it -- its own mutedBody
 *      sits comfortably above the contrast floor while inertBody sits AT it, and that GAP is what
 *      buys the separation; the fixed values below copy that strategy. */
class PanelThemeContrastTest {

    private val contrastFloor = 3.0
    private val distinctnessFloor = 6.0

    private val themes = mapOf(
        "ORIGINAL" to PanelTheme.ORIGINAL,
        "BANTAM" to PanelTheme.BANTAM,
        "BLUEPRINT" to PanelTheme.BLUEPRINT,
        "DAYLIGHT" to PanelTheme.DAYLIGHT,
    )

    @Test
    fun `mutedBody clears the contrast floor against its own theme's ground`() {
        themes.forEach { (name, theme) ->
            val ratio = contrastRatio(theme.mutedBody, theme.ground)
            assertTrue("$name mutedBody contrast $ratio below floor $contrastFloor", ratio >= contrastFloor)
        }
    }

    @Test
    fun `inertBody clears the contrast floor against its own theme's ground`() {
        themes.forEach { (name, theme) ->
            val ratio = contrastRatio(theme.inertBody, theme.ground)
            assertTrue("$name inertBody contrast $ratio below floor $contrastFloor", ratio >= contrastFloor)
        }
    }

    /** The gate that catches "both tokens converged to the same colour" -- a contrast-only pass
     *  cannot see this, since two identical, perfectly-legible colours pass (1) trivially. */
    @Test
    fun `mutedBody and inertBody are perceptually distinct from each other on every theme`() {
        themes.forEach { (name, theme) ->
            val distance = deltaE76(theme.mutedBody, theme.inertBody)
            assertTrue("$name mutedBody vs inertBody dE $distance below floor $distinctnessFloor", distance >= distinctnessFloor)
        }
    }

    /** The same gate one level out, for the pair the dE floor was NOT originally written for.
     *  UNLIT (a bench host, expected to be off) and EMPTY (a deliberately empty seat) are two
     *  different facts, and SeatSemantics.isDeliberateEmpty's honesty rule says they must never
     *  render identically. UNLIT first shipped separated by ring COLOUR alone -- `inert` against
     *  EMPTY's `edge` -- and that measures dE 9.6 ORIGINAL / 3.9 BANTAM / 7.5 BLUEPRINT / 4.1
     *  DAYLIGHT: below this file's own 6.0 floor on two of four themes, so on Bantam and Daylight
     *  the two were perceptually the same. Exactly the failure this file's class doc already
     *  records from an earlier pass, one pair over.
     *
     *  The invariant asserted is the honest one -- the distinction must survive on EVERY theme by
     *  SOME means -- so it stays green if a future theme fixes the colours instead, and goes red
     *  the moment someone makes UNLIT's ring solid again. Shape is what satisfies it today, and
     *  shape is the only half a theme cannot move.
     *
     *  [ringFormFor] exists to make this observable at all: this module is pure JVM (no
     *  Robolectric, `isReturnDefaultValues = true`), so a test can never instantiate [JackView]
     *  and read back its Paint. Asserting the decision function the view itself calls is the
     *  closest observable level -- it does NOT prove the arcs reach the screen, which is
     *  unverified here like every other pixel claim in this app. */
    @Test
    fun `UNLIT and EMPTY stay distinguishable on every theme, by shape where colour cannot`() {
        val formsDiffer = ringFormFor(JackVisual.UNLIT) != ringFormFor(JackVisual.EMPTY)
        themes.forEach { (name, theme) ->
            val distance = deltaE76(theme.inert, theme.edge)
            assertTrue(
                "$name: UNLIT and EMPTY share a ring form AND their colours are only dE $distance " +
                    "apart (floor $distinctnessFloor) -- the two states are indistinguishable",
                formsDiffer || distance >= distinctnessFloor,
            )
        }
    }

    /** Guards the half of the invariant above that the OR would otherwise let rot: on the two
     *  themes where colour genuinely cannot carry it, shape must. Stated separately so a
     *  regression names the real cause instead of passing on ORIGINAL and failing later. */
    @Test
    fun `Bantam and Daylight prove colour alone cannot carry UNLIT vs EMPTY`() {
        for (name in listOf("BANTAM", "DAYLIGHT")) {
            val theme = themes.getValue(name)
            assertTrue(
                "$name edge vs inert is now dE ${deltaE76(theme.inert, theme.edge)} -- if that is " +
                    "deliberate, this test's premise changed and should be revisited",
                deltaE76(theme.inert, theme.edge) < distinctnessFloor,
            )
        }
        assertNotEquals(ringFormFor(JackVisual.EMPTY), ringFormFor(JackVisual.UNLIT))
    }

    // WCAG 2.x contrast ratio: (L1 + 0.05) / (L2 + 0.05), L1 the lighter of the two relative
    // luminances. Pure arithmetic, no Android/Color class needed -- keeps this test framework-free
    // like the rest of this module (no Robolectric, isReturnDefaultValues = true).
    private fun contrastRatio(@androidx.annotation.ColorInt a: Int, @androidx.annotation.ColorInt b: Int): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(@androidx.annotation.ColorInt color: Int): Double {
        val r = channel((color shr 16) and 0xFF)
        val g = channel((color shr 8) and 0xFF)
        val b = channel(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun channel(value: Int): Double {
        val srgb = value / 255.0
        return if (srgb <= 0.03928) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
    }

    // CIE76 delta-E: Euclidean distance in CIELAB, sRGB -> linear RGB -> XYZ (D65) -> Lab.
    // Below ~2.3 is generally imperceptible to a human eye; this module gates at 6.0 for real
    // separation margin, not the bare "technically distinguishable" threshold.
    private fun deltaE76(@androidx.annotation.ColorInt a: Int, @androidx.annotation.ColorInt b: Int): Double {
        val (l1, a1, b1) = labOf(a)
        val (l2, a2, b2) = labOf(b)
        return sqrt((l1 - l2).pow(2) + (a1 - a2).pow(2) + (b1 - b2).pow(2))
    }

    private fun labOf(@androidx.annotation.ColorInt color: Int): Triple<Double, Double, Double> {
        val r = channel((color shr 16) and 0xFF)
        val g = channel((color shr 8) and 0xFF)
        val b = channel(color and 0xFF)

        // sRGB (linear) -> XYZ, D65 reference white.
        val x = r * 0.4124564 + g * 0.3575761 + b * 0.1804375
        val y = r * 0.2126729 + g * 0.7151522 + b * 0.0721750
        val z = r * 0.0193339 + g * 0.1191920 + b * 0.9503041

        // D65 reference white, normalised.
        val fx = labF(x / 0.95047)
        val fy = labF(y / 1.00000)
        val fz = labF(z / 1.08883)

        val l = 116.0 * fy - 16.0
        val aStar = 500.0 * (fx - fy)
        val bStar = 200.0 * (fy - fz)
        return Triple(l, aStar, bStar)
    }

    private fun labF(t: Double): Double =
        if (t > 0.008856) cbrt(t) else (7.787 * t + 16.0 / 116.0)
}
