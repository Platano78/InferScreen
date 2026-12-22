package app.inferscreen.ui.cockpit

import org.junit.Assert.assertEquals
import org.junit.Test

/** Idea 27 slice G6: `gaugeToneFor` -- `GaugeArc.tsx:12`'s `ctxTone`, same 0.75/0.90 thresholds
 *  as `UsageRail.tsx`. */
class GaugeArcViewTest {

    @Test
    fun `null reads neutral`() {
        assertEquals(GaugeArcView.Tone.NEUTRAL, gaugeToneFor(null))
    }

    @Test
    fun `below 0-75 reads neutral`() {
        assertEquals(GaugeArcView.Tone.NEUTRAL, gaugeToneFor(0.0))
        assertEquals(GaugeArcView.Tone.NEUTRAL, gaugeToneFor(0.749))
    }

    @Test
    fun `0-75 to 0-9 reads amber`() {
        assertEquals(GaugeArcView.Tone.AMBER, gaugeToneFor(0.75))
        assertEquals(GaugeArcView.Tone.AMBER, gaugeToneFor(0.899))
    }

    @Test
    fun `0-9 and above reads red`() {
        assertEquals(GaugeArcView.Tone.RED, gaugeToneFor(0.9))
        assertEquals(GaugeArcView.Tone.RED, gaugeToneFor(1.0))
    }
}
