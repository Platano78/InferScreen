package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The decidable half of the material pass. A View cannot be instantiated in this module
 *  (`isReturnDefaultValues = true`, no Robolectric), so what is gated here is everything the
 *  drawing code DECIDES before it touches a Canvas: which jacks glow, how the alpha ramp falls
 *  off, how far a halo reaches, and the sheen's aspect. The pixels themselves are still verified
 *  by standing at the wall -- but a ramp that went flat, an inverted falloff or a transposed
 *  sheen would otherwise be verifiable ONLY there. */
class PanelMaterialTest {

    /** This device: `wm density` reports 195 (the unpublished device-truth notes), so `dp * 1.21875 = px`. */
    private val density = 195f / 160f

    private fun dp(v: Float): Float = v * density

    /** The same geometry [JackView] derives: the hole's radius is half the view minus the ring's
     *  4px stroke, and the halo starts at the ring's outer edge. */
    private fun ringOuterPxFor(sizeDp: Float): Float {
        val core = dp(sizeDp) / 2f - 4f
        return core + 2f
    }

    // ---- which jacks glow ----------------------------------------------------------------

    @Test
    fun `only PLUG glows`() {
        val glowing = JackVisual.values().filter { glowsFor(it) }
        assertEquals(listOf(JackVisual.PLUG), glowing)
    }

    @Test
    fun `a STALE seat is plugged but does not glow`() {
        // A halo reads as "actively carrying signal". PLUG_MUTED means the reading is old, so
        // lighting one would assert something the panel does not know -- the fidelity pass must
        // not delete the STALE/live distinction it exists to sharpen.
        assertTrue(glowsFor(jackVisualFor(SemanticClass.NORMAL)))
        assertFalse(glowsFor(jackVisualFor(SemanticClass.STALE)))
    }

    @Test
    fun `nothing dead, unlit or empty glows`() {
        assertFalse(glowsFor(jackVisualFor(SemanticClass.QUIET_FAULT)))
        assertFalse(glowsFor(jackVisualFor(SemanticClass.ALARM)))
        assertFalse(glowsFor(jackVisualFor(SemanticClass.EXPECTED_ABSENT)))
        assertFalse(glowsFor(jackVisualFor(SemanticClass.DELIBERATE_EMPTY)))
    }

    // ---- the alpha ramp ------------------------------------------------------------------

    @Test
    fun `the halo ramp falls off strictly, ring by ring`() {
        val alphas = (0 until GLOW_RING_COUNT).map { rimRingAlpha(it, GLOW_RING_COUNT, GLOW_PEAK_ALPHA) }
        for (i in 1 until alphas.size) {
            assertTrue("ring $i (${alphas[i]}) must be dimmer than ring ${i - 1} (${alphas[i - 1]})",
                alphas[i] < alphas[i - 1])
        }
    }

    @Test
    fun `every ring is visible and none is opaque`() {
        for (count in intArrayOf(INSET_RING_COUNT, GLOW_RING_COUNT, 9)) {
            for (i in 0 until count) {
                val a = rimRingAlpha(i, count, GLOW_PEAK_ALPHA)
                assertTrue("ring $i of $count is alpha $a", a in 1..255)
            }
        }
    }

    @Test
    fun `the innermost ring is dimmer than the source, as a blur already is at the edge`() {
        // A Gaussian blur has already lost about half its alpha at the shape's own edge; a ramp
        // that started AT the peak would read as a hard collar rather than a glow.
        assertTrue(rimRingAlpha(0, GLOW_RING_COUNT, GLOW_PEAK_ALPHA) < GLOW_PEAK_ALPHA)
    }

    @Test
    fun `the ramp scales with the source alpha, not around it`() {
        assertTrue(
            rimRingAlpha(0, INSET_RING_COUNT, INSET_PEAK_ALPHA) >
                rimRingAlpha(0, INSET_RING_COUNT, GLOW_PEAK_ALPHA)
        )
    }

    // ---- the clipping budget -------------------------------------------------------------

    @Test
    fun `a small jack gets a halo its own size, uncapped`() {
        // The footer OUT jack (17dp): the reference's blur radius and the hole's radius are
        // about equal there, which is exactly what the uncapped branch reproduces.
        val outer = ringOuterPxFor(17f)
        assertEquals(outer, rimExtentPx(outer, dp(GLOW_MAX_DP)), 0.01f)
    }

    @Test
    fun `the 60dp walk-up jack is capped, or its halo would swamp the row`() {
        // Uncapped it would reach 34.5px past a jack in a 60dp row -- over neighbouring rows and
        // the seat label. The mockup draws this jack at 19px, not 60, so its 10px blur is an
        // absolute reach, not a proportion; the cap is what carries that across.
        val outer = ringOuterPxFor(60f)
        val extent = rimExtentPx(outer, dp(GLOW_MAX_DP))
        assertEquals(dp(GLOW_MAX_DP), extent, 0.01f)
        assertTrue(extent < outer / 3f)
    }

    @Test
    fun `an overview jack halo stays clear of the next jack's ring`() {
        // 20dp jack, 3dp cell padding each side: pitch is 26dp. The halo must stop before the
        // neighbour's ring or two adjacent live seats read as one smear at 2m.
        val outer = ringOuterPxFor(20f)
        val reach = outer + rimExtentPx(outer, dp(GLOW_MAX_DP))
        val neighbourRingStartsAt = dp(26f) - outer
        assertTrue("halo reaches $reach px, neighbour ring starts at $neighbourRingStartsAt px",
            reach < neighbourRingStartsAt)
    }

    @Test
    fun `the inner lip is a rim, not a fill`() {
        val core = dp(20f) / 2f - 4f
        assertTrue(rimExtentPx(core * INSET_FRACTION, dp(INSET_MAX_DP)) < core / 2f)
    }

    // ---- the panel sheen -----------------------------------------------------------------

    @Test
    fun `the sheen is squashed to the panel's aspect, not left circular`() {
        // 960x480: horizontal radius 1.2 * 960 = 1152, vertical 0.9 * 480 = 432.
        assertEquals(432f / 1152f, sheenScaleY(960f, 480f), 0.0001f)
    }

    @Test
    fun `width and height are not interchangeable`() {
        // The transposition failure: a swapped pair still renders a plausible sheen of the wrong
        // shape, which a glance at the wall will not catch.
        assertTrue(sheenScaleY(960f, 480f) < 1f)
        assertTrue(sheenScaleY(480f, 960f) > 1f)
    }
}
