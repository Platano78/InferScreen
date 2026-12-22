package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** ThemeKind.ORIGINAL exists to make "Classic + ORIGINAL is indistinguishable from the shipped
 *  app" a falsifiable claim, not an assertion -- this locks every PanelTheme.ORIGINAL field that
 *  has a direct source in `res/values/colors.xml` to that resource's exact hex value, and locks
 *  down all six seat-tone pairs HostColumnBinder.toneColors resolves to the exact tone_*_border/
 *  tone_*_body pair colors.xml shipped for them. Values transcribed by hand from colors.xml (not
 *  read via a live Context -- this test module has no Robolectric dependency), so a future edit
 *  to colors.xml that isn't mirrored here should be caught by a human reading the diff, not by
 *  this test re-deriving the source of truth. */
class OriginalThemeTest {

    // <color name="X">value</color> transcriptions, in the same order as colors.xml.
    private val bg = 0xFF0B0E12.toInt()
    private val fgPrimary = 0xFFF5F5F5.toInt()
    private val fgDim = 0xFF8A8F98.toInt()
    private val toneNormalBorder = 0xFF34D399.toInt()
    private val toneStaleBorder = 0xFF3A3F47.toInt()
    private val toneStaleBody = 0xFF6B7280.toInt()
    private val toneLoadingBorder = 0xFFFBBF24.toInt()
    private val toneLoadingBody = 0xFFFCD34D.toInt()
    private val toneNeutralBorder = 0xFF3A3F47.toInt()
    private val toneNeutralBody = 0xFF8A8F98.toInt()
    private val toneUnreachableBorder = 0xFF262A30.toInt()
    private val toneUnreachableBody = 0xFF5A5F68.toInt()
    private val warnHot = 0xFFF87171.toInt()
    private val warnInfo = 0xFF60A5FA.toInt()

    @Test
    fun `background tokens reproduce bg exactly -- ORIGINAL has no distinct panel_rail surface`() {
        assertEquals(bg, PanelTheme.ORIGINAL.ground)
        assertEquals(bg, PanelTheme.ORIGINAL.panel)
        assertEquals(bg, PanelTheme.ORIGINAL.rail)
        assertEquals(bg, PanelTheme.ORIGINAL.sheen)
    }

    @Test
    fun `text tokens reproduce fg_primary and fg_dim exactly`() {
        assertEquals(fgPrimary, PanelTheme.ORIGINAL.silk)
        assertEquals(fgDim, PanelTheme.ORIGINAL.silkDim)
    }

    @Test
    fun `edge reproduces tone_stale_border, cool reproduces warn_info, hot and oxideLit reproduce warn_hot`() {
        assertEquals(toneStaleBorder, PanelTheme.ORIGINAL.edge)
        assertEquals(warnInfo, PanelTheme.ORIGINAL.cool)
        assertEquals(warnHot, PanelTheme.ORIGINAL.hot)
        assertEquals(warnHot, PanelTheme.ORIGINAL.oxideLit)
    }

    @Test
    fun `mutedBody reproduces tone_stale_body, inert and inertBody reproduce tone_unreachable`() {
        assertEquals(toneStaleBody, PanelTheme.ORIGINAL.mutedBody)
        assertEquals(toneUnreachableBorder, PanelTheme.ORIGINAL.inert)
        assertEquals(toneUnreachableBody, PanelTheme.ORIGINAL.inertBody)
    }

    /** The falsifiable claim, made concrete: every one of the six seat-tone pairs Classic
     *  actually renders on ORIGINAL matches its shipped tone_*_border/tone_*_body pair exactly. */
    @Test
    fun `all six seat-tone pairs byte-match their shipped colors_xml pair on ORIGINAL`() {
        assertEquals(toneNormalBorder to fgPrimary, HostColumnBinder.toneColors(PanelTheme.ORIGINAL, SeatTone.NORMAL))
        assertEquals(toneLoadingBorder to toneLoadingBody, HostColumnBinder.toneColors(PanelTheme.ORIGINAL, SeatTone.LOADING))
        assertEquals(toneStaleBorder to toneStaleBody, HostColumnBinder.toneColors(PanelTheme.ORIGINAL, SeatTone.STALE))
        assertEquals(toneNeutralBorder to toneNeutralBody, HostColumnBinder.toneColors(PanelTheme.ORIGINAL, SeatTone.NEUTRAL))
        assertEquals(toneUnreachableBorder to toneUnreachableBody, HostColumnBinder.toneColors(PanelTheme.ORIGINAL, SeatTone.UNREACHABLE))
        assertEquals(toneUnreachableBorder to toneUnreachableBody, HostColumnBinder.toneColors(PanelTheme.ORIGINAL, SeatTone.UNKNOWN))
    }
}
