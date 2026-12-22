package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [PanelTheme] token resolution -- values are copied verbatim from the mockup's `.panel` CSS
 *  (the unpublished panel mockup) so the two artifacts stay legible against each other;
 *  this locks that agreement, plus the rule the redesign doc calls out by name: oxide/oxideLit
 *  must stay in the warm-red family in every theme, never themed into the accent colour. */
class PanelThemeTest {

    @Test
    fun `forKind resolves each ThemeKind to its matching constant`() {
        assertEquals(PanelTheme.ORIGINAL, PanelTheme.forKind(ThemeKind.ORIGINAL))
        assertEquals(PanelTheme.BANTAM, PanelTheme.forKind(ThemeKind.BANTAM))
        assertEquals(PanelTheme.BLUEPRINT, PanelTheme.forKind(ThemeKind.BLUEPRINT))
        assertEquals(PanelTheme.DAYLIGHT, PanelTheme.forKind(ThemeKind.DAYLIGHT))
    }

    @Test
    fun `Bantam oxide values match the mockup CSS exactly`() {
        assertEquals(0xFF8C3A2E.toInt(), PanelTheme.BANTAM.oxide)
        assertEquals(0xFFD9603F.toInt(), PanelTheme.BANTAM.oxideLit)
    }

    @Test
    fun `Blueprint oxide is warm-red, NOT themed into the cyan accent family`() {
        // Blueprint's accent (brass/signal) is cyan -- oxide/oxideLit must not follow it.
        assertEquals(0xFFA33B2C.toInt(), PanelTheme.BLUEPRINT.oxide)
        assertEquals(0xFFFF7A5C.toInt(), PanelTheme.BLUEPRINT.oxideLit)
        assertTrue("Blueprint oxideLit must be warm-red, not cyan", isWarmRed(PanelTheme.BLUEPRINT.oxideLit))
        assertTrue("Blueprint oxide must be warm-red, not cyan", isWarmRed(PanelTheme.BLUEPRINT.oxide))
    }

    @Test
    fun `Daylight oxide also stays warm-red under inversion`() {
        assertTrue(isWarmRed(PanelTheme.DAYLIGHT.oxide))
        assertTrue(isWarmRed(PanelTheme.DAYLIGHT.oxideLit))
    }

    /** Warm-red family: red channel strictly dominates blue -- true for every oxide/oxideLit
     *  value above, false for any of the three themes' cyan/brass accent colours. */
    private fun isWarmRed(@androidx.annotation.ColorInt color: Int): Boolean {
        val r = (color shr 16) and 0xFF
        val b = color and 0xFF
        return r > b
    }
}
