package app.inferscreen.ui.firstrun

import app.inferscreen.net.llamacpp.LlamaEndpoints
import app.inferscreen.net.llamacpp.LlamaReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADD BY ADDRESS: the results screen opens with no scan started, so no connect and no GET goes out until the user presses SCAN. */
class ResultsSessionTest {
    private var connects = 0
    private var gets = 0

    /** The screen's scan, with fakes that count every network call the real [FirstRunScan] would make. */
    private fun session() = ResultsSession {
        FirstRunScan(
            connect = { _, _ -> connects++; true },
            get = { gets++; LlamaReply.Http(200, "{}") },
            nowMs = { 0L },
        ).scan(listOf("10.0.0.7"), { false }, { _, _ -> }, { })
    }

    @Test fun `add by address opens without any probe or connect`() {
        val s = session()
        s.open(ResultsEntry.ADDRESS_ONLY)
        assertEquals(0, connects)
        assertEquals(0, gets)
        assertFalse(s.scanPressed)
    }

    @Test fun `find my servers scans on entry`() {
        val s = session()
        s.open(ResultsEntry.SCAN_NOW)
        assertTrue(connects > 0)
        assertTrue(s.scanPressed)
    }

    @Test fun `after add by address the scan starts only when the user presses it`() {
        val s = session()
        s.open(ResultsEntry.ADDRESS_ONLY)
        assertEquals(0, connects)
        s.pressScan()
        assertEquals(FirstRunScan.PORTS.size, connects)
        assertTrue(s.scanPressed)
    }

    @Test fun `reopening add by address after a scan starts clean`() {
        val s = session()
        s.open(ResultsEntry.SCAN_NOW)
        val before = connects
        s.open(ResultsEntry.ADDRESS_ONLY)
        assertEquals(before, connects)
        assertFalse(s.scanPressed)
    }

    @Test fun `continue works with only a typed address`() {
        val r = FirstRunContinue.resolve(emptyList(), "http://10.0.0.7:8080")
        assertEquals(FirstRunContinue.Result.Ready("http://10.0.0.7:8080"), r)
    }

    @Test fun `the cap and the refusal messages are unchanged on this path`() {
        val typed = (1..LlamaEndpoints.MAX + 1).joinToString(",") { "http://10.0.0.$it:8080" }
        val over = FirstRunContinue.resolve(emptyList(), typed) as FirstRunContinue.Result.Rejected
        assertEquals("http://10.0.0.13:8080: more than 12 endpoints", over.message)
        val sel = (1..LlamaEndpoints.MAX).map { "http://10.0.0.$it:8080" }
        assertEquals(FirstRunContinue.Result.TooMany, FirstRunContinue.resolve(sel, "http://10.0.0.99:8080"))
        val bad = FirstRunContinue.resolve(emptyList(), "ftp://10.0.0.7") as FirstRunContinue.Result.Rejected
        assertEquals("ftp://10.0.0.7: only http or https", bad.message)
        assertEquals(FirstRunContinue.Result.Nothing, FirstRunContinue.resolve(emptyList(), ""))
    }
}
