package app.inferscreen.ui.firstrun

import app.inferscreen.ui.firstrun.ScanControls.ScanButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review 4, finding C: CONTINUE waits for the scan; the scan button becomes STOP SCAN while it runs. */
class ScanControlsTest {
    private val ready = FirstRunContinue.Result.Ready("http://10.0.0.5:8080")

    @Test fun `continue is disabled while a scan runs even with a ready selection`() {
        assertFalse(ScanControls.continueEnabled(true, ready))
    }

    @Test fun `continue is enabled when the scan has ended and the selection is ready`() {
        assertTrue(ScanControls.continueEnabled(false, ready))
    }

    @Test fun `continue stays disabled for an unusable selection`() {
        assertFalse(ScanControls.continueEnabled(false, FirstRunContinue.Result.Nothing))
        assertFalse(ScanControls.continueEnabled(false, FirstRunContinue.Result.TooMany))
        assertFalse(ScanControls.continueEnabled(false, FirstRunContinue.Result.Rejected("x")))
    }

    @Test fun `the scan button reads STOP while scanning, otherwise first or again`() {
        assertEquals(ScanButton.STOP, ScanControls.scanButton(scanning = true, scanPressed = true))
        assertEquals(ScanButton.SCAN_FIRST, ScanControls.scanButton(scanning = false, scanPressed = false))
        assertEquals(ScanButton.RESCAN, ScanControls.scanButton(scanning = false, scanPressed = true))
    }

    @Test fun `add by address with no scan running is unaffected`() {
        val s = ResultsSession { }
        s.open(ResultsEntry.ADDRESS_ONLY)
        assertEquals(ScanButton.SCAN_FIRST, ScanControls.scanButton(false, s.scanPressed))
        assertTrue(ScanControls.continueEnabled(false, ready))
    }
}
