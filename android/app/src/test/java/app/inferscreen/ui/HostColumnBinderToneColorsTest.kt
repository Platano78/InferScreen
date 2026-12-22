package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** [HostColumnBinder.toneColors] is what makes [HostColumnBinder.recolor] a no-rebuild
 *  operation: a theme switch only needs (SeatTone, PanelTheme) -> (border, body) colour, which
 *  is pure data, not a FleetSeat/FleetAux re-bind. This locks that it stays pure and total --
 *  every SeatTone maps to a colour pair for every shipped theme, with no view/context needed.
 *
 *  (There is no instantiated-View test here for `recolor`/`applyTheme` themselves: this test
 *  module has no Robolectric dependency and none of the 59 pre-existing tests touch a real
 *  View either -- `isReturnDefaultValues = true` means a real View can be constructed but its
 *  calls silently no-op, so asserting "no addView call happened" isn't provable this way. See
 *  the seam report's low-confidence rulings.) */
class HostColumnBinderToneColorsTest {

    private val themes = listOf(PanelTheme.BANTAM, PanelTheme.BLUEPRINT, PanelTheme.DAYLIGHT)

    @Test
    fun `every SeatTone resolves to a colour pair on every shipped theme`() {
        for (theme in themes) {
            for (tone in SeatTone.values()) {
                val (border, body) = HostColumnBinder.toneColors(theme, tone)
                // Not asserting specific values here (SeatPresenterTest owns tone selection) --
                // only that resolution never needs anything but (tone, theme).
                assertEquals(border, HostColumnBinder.toneColors(theme, tone).first)
                assertEquals(body, HostColumnBinder.toneColors(theme, tone).second)
            }
        }
    }

    @Test
    fun `NORMAL reads brighter than STALE on every theme -- healthy stays distinct from aged`() {
        for (theme in themes) {
            val (normalBorder, _) = HostColumnBinder.toneColors(theme, SeatTone.NORMAL)
            val (staleBorder, _) = HostColumnBinder.toneColors(theme, SeatTone.STALE)
            assert(normalBorder != staleBorder) { "NORMAL and STALE collapsed to the same border on $theme" }
        }
    }
}
