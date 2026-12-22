package app.inferscreen.owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BtRecoveryPolicyTest {
    private val min = 60_000L

    @Test fun `third consecutive code 2 failure triggers`() {
        val p = BtRecoveryPolicy()
        assertFalse(p.onScanFailed(2, 0))
        assertFalse(p.onScanFailed(2, min))
        assertTrue(p.onScanFailed(2, 2 * min))
    }

    @Test fun `other codes do not count and break the streak`() {
        val p = BtRecoveryPolicy()
        for (i in 1..10) assertFalse(p.onScanFailed(1, i * min))
        assertFalse(p.onScanFailed(2, 0)); assertFalse(p.onScanFailed(2, min))
        assertFalse(p.onScanFailed(1, 2 * min))
        assertFalse(p.onScanFailed(2, 3 * min)) // streak restarted: this is failure 1
        assertFalse(p.onScanFailed(2, 4 * min))
        assertTrue(p.onScanFailed(2, 5 * min))
    }

    @Test fun `a scan result resets the count`() {
        val p = BtRecoveryPolicy()
        p.onScanFailed(2, 0); p.onScanFailed(2, min)
        p.onScanResult()
        assertEquals(0, p.failures)
        assertFalse(p.onScanFailed(2, 2 * min))
        assertFalse(p.onScanFailed(2, 3 * min))
        assertTrue(p.onScanFailed(2, 4 * min))
    }

    @Test fun `at most one recovery per 30 minutes`() {
        val p = BtRecoveryPolicy()
        p.onScanFailed(2, 0); p.onScanFailed(2, min)
        assertTrue(p.onScanFailed(2, 2 * min)) // recovery at t=2min
        for (i in 3..31) assertFalse(p.onScanFailed(2, i * min)) // still failing, window closed
        assertFalse(p.onScanFailed(2, 32 * min - 1)) // 30 min - 1 ms after start
        assertTrue(p.onScanFailed(2, 32 * min))      // window open again, streak already >= 3
    }
}
