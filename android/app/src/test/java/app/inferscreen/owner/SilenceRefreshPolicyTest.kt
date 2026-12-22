package app.inferscreen.owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceRefreshPolicyTest {
    private val s = 1_000L

    private fun started(at: Long = 1_000_000L) = SilenceRefreshPolicy().also { it.onReport(at) }

    @Test fun startCountsAsHeard_noRefreshBefore30s() {
        val p = started(1_000_000L)
        assertFalse(p.shouldRefresh(1_000_000L))
        assertFalse(p.shouldRefresh(1_000_000L + 29_999))
    }

    @Test fun refreshesAt30s() {
        val p = started(1_000_000L)
        assertTrue(p.shouldRefresh(1_000_000L + 30 * s))
    }

    @Test fun afterRefreshWaits60sMore_then120_240_cap300() {
        val p = started(0L)
        var now = 30 * s
        assertTrue(p.shouldRefresh(now)); p.onRefreshed(now)
        assertFalse(p.shouldRefresh(now + 59_999)); assertTrue(p.shouldRefresh(now + 60 * s))
        now += 60 * s; p.onRefreshed(now)
        assertFalse(p.shouldRefresh(now + 119_999)); assertTrue(p.shouldRefresh(now + 120 * s))
        now += 120 * s; p.onRefreshed(now)
        assertFalse(p.shouldRefresh(now + 239_999)); assertTrue(p.shouldRefresh(now + 240 * s))
        now += 240 * s; p.onRefreshed(now)
        assertFalse(p.shouldRefresh(now + 299_999)); assertTrue(p.shouldRefresh(now + 300 * s))
        now += 300 * s; p.onRefreshed(now)
        assertFalse(p.shouldRefresh(now + 299_999)); assertTrue(p.shouldRefresh(now + 300 * s))
    }

    @Test fun reportResetsThresholdTo30s() {
        val p = started(0L)
        p.onRefreshed(30 * s); p.onRefreshed(90 * s)
        p.onReport(100 * s)
        assertFalse(p.shouldRefresh(100 * s + 29_999))
        assertTrue(p.shouldRefresh(130 * s))
        p.onRefreshed(130 * s)
        assertTrue(p.shouldRefresh(190 * s))
    }

    @Test fun regularReportsNeverRefresh() {
        val p = started(0L)
        for (t in 1..600) { p.onReport(t * 5 * s); assertFalse(p.shouldRefresh(t * 5 * s + 20 * s)) }
    }

    @Test fun unheardIsMeasuredFromLastReportNotLastRefresh() {
        val p = started(0L)
        p.onRefreshed(30 * s)
        assertEquals(45 * s, p.unheardMs(45 * s))
    }
}
