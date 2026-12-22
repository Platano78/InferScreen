package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Covers [staleThresholdS] itself -- the derivation that replaced the hardcoded STALE_S = 15.0
 *  constant (measured 2026-08-28: that constant flagged 52.5% of normal readings on the live
 *  relay's actual 8s poll cadence; 4x the poll interval is the first threshold at which zero
 *  normal readings flag). */
class StaleThresholdTest {

    @Test
    fun `the measured production case -- 8s poll derives a 32s threshold`() {
        assertEquals(32.0, staleThresholdS(8.0), 0.0)
    }

    @Test
    fun `the derivation tracks the document -- a different poll interval yields a proportionally different threshold`() {
        assertEquals(16.0, staleThresholdS(4.0), 0.0)
        assertEquals(60.0, staleThresholdS(15.0), 0.0)
    }

    @Test
    fun `zero poll interval falls back to the previous shipped constant`() {
        assertEquals(STALE_FALLBACK_S, staleThresholdS(0.0), 0.0)
    }

    @Test
    fun `a negative poll interval falls back to the previous shipped constant`() {
        assertEquals(STALE_FALLBACK_S, staleThresholdS(-8.0), 0.0)
    }

    @Test
    fun `NaN falls back to the previous shipped constant`() {
        assertEquals(STALE_FALLBACK_S, staleThresholdS(Double.NaN), 0.0)
    }

    @Test
    fun `infinite falls back to the previous shipped constant`() {
        assertEquals(STALE_FALLBACK_S, staleThresholdS(Double.POSITIVE_INFINITY), 0.0)
    }
}
