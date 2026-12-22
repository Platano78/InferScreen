package app.inferscreen.owner

import java.io.File
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerArrivalPolicyTest {
    // 2026-10-05 is a Monday.
    private fun at(day: Int, h: Int, m: Int) = LocalDateTime.of(2026, 10, day, h, m)

    @Test fun quietWindowEdges() {
        assertFalse(OwnerArrivalPolicy.isQuietWindow(at(5, 7, 59)))   // Mon 07:59
        assertTrue(OwnerArrivalPolicy.isQuietWindow(at(5, 8, 0)))     // Mon 08:00
        assertTrue(OwnerArrivalPolicy.isQuietWindow(at(9, 17, 29)))   // Fri 17:29
        assertFalse(OwnerArrivalPolicy.isQuietWindow(at(9, 17, 30)))  // Fri 17:30
        assertFalse(OwnerArrivalPolicy.isQuietWindow(at(10, 12, 0)))  // Sat 12:00
        assertFalse(OwnerArrivalPolicy.isQuietWindow(at(11, 12, 0)))  // Sun 12:00
        assertTrue(OwnerArrivalPolicy.isQuietWindow(at(7, 12, 0)))    // Wed noon
    }

    @Test fun muteCombination() {
        assertFalse(OwnerArrivalPolicy.muted(quietWindow = false, shutterClosed = false))
        assertTrue(OwnerArrivalPolicy.muted(quietWindow = true, shutterClosed = false))
        assertTrue(OwnerArrivalPolicy.muted(quietWindow = false, shutterClosed = true))
        assertTrue(OwnerArrivalPolicy.muted(quietWindow = true, shutterClosed = true))
    }

    @Test fun shutterFromLuma() {
        assertTrue(OwnerArrivalPolicy.shutterClosed(null))            // unavailable = closed = muted
        assertTrue(OwnerArrivalPolicy.shutterClosed(OwnerArrivalPolicy.SHUTTER_CLOSED_MAX_LUMA - 0.1))
        assertFalse(OwnerArrivalPolicy.shutterClosed(OwnerArrivalPolicy.SHUTTER_CLOSED_MAX_LUMA))
        assertFalse(OwnerArrivalPolicy.shutterClosed(90.0))
        // unavailable shutter outside the quiet window is still muted
        assertTrue(OwnerArrivalPolicy.muted(false, OwnerArrivalPolicy.shutterClosed(null)))
    }

    @Test fun ownerAddressParsing() {
        assertEquals("AA:BB:CC:11:22:33", OwnerArrivalPolicy.parseOwnerAddress("aa:bb:cc:11:22:33\n"))
        assertEquals("AA:BB:CC:11:22:33", OwnerArrivalPolicy.parseOwnerAddress("  AA:BB:CC:11:22:33 \r\n"))
        assertNull(OwnerArrivalPolicy.parseOwnerAddress(null))
        assertNull(OwnerArrivalPolicy.parseOwnerAddress(""))
        assertNull(OwnerArrivalPolicy.parseOwnerAddress("AA:BB:CC:11:22"))
        assertNull(OwnerArrivalPolicy.parseOwnerAddress("BC-A0-80-FA-20-EF"))
        assertNull(OwnerArrivalPolicy.parseOwnerAddress("ZZ:A0:80:FA:20:EF"))
        assertNull(OwnerArrivalPolicy.parseOwnerAddress("AA:BB:CC:11:22:33\nextra"))
    }

    @Test fun loadFromFilesDir() {
        val dir = File(System.getProperty("java.io.tmpdir"), "owner_ble_test_${System.nanoTime()}").also { it.mkdirs() }
        try {
            assertNull(OwnerArrivalPolicy.loadOwnerAddress(dir))
            File(dir, "owner_ble").writeText(" aa:bb:cc:11:22:33 \n")
            assertEquals("AA:BB:CC:11:22:33", OwnerArrivalPolicy.loadOwnerAddress(dir))
            File(dir, "owner_ble").writeText("garbage")
            assertNull(OwnerArrivalPolicy.loadOwnerAddress(dir))
        } finally { dir.deleteRecursively() }
    }
}
