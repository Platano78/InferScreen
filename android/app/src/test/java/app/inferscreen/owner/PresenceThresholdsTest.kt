package app.inferscreen.owner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PresenceThresholdsTest {
    @Test fun valid() {
        assertEquals(PresenceThresholds(-95), PresenceThresholds.parse("-95"))
        assertEquals(PresenceThresholds(-40), PresenceThresholds.parse("-40"))
        assertEquals(PresenceThresholds(-110), PresenceThresholds.parse("-110"))
    }

    @Test fun whitespaceTolerated() {
        assertEquals(PresenceThresholds(-90), PresenceThresholds.parse("  -90 \n"))
    }

    @Test fun outOfRange() {
        assertNull(PresenceThresholds.parse("-39"))
        assertNull(PresenceThresholds.parse("-111"))
        assertNull(PresenceThresholds.parse("0"))
    }

    @Test fun oldPairFormIsInvalid() {
        assertNull(PresenceThresholds.parse("-68,-78"))
        assertNull(PresenceThresholds.parse("-86,-92"))
    }

    @Test fun garbage() {
        assertNull(PresenceThresholds.parse(null))
        assertNull(PresenceThresholds.parse(""))
        assertNull(PresenceThresholds.parse("a"))
        assertNull(PresenceThresholds.parse("-86.5"))
    }

    @Test fun defaultIsTheTrackerFloor() {
        assertEquals(-95, PresenceThresholds.DEFAULT.floorDbm)
        assertEquals(OwnerPresenceTracker.FLOOR_DBM, PresenceThresholds.DEFAULT.floorDbm)
    }

    @Test fun readRawAndLoad() {
        val d = java.nio.file.Files.createTempDirectory("rssi").toFile()
        assertNull(PresenceThresholds.readRaw(d)); assertNull(PresenceThresholds.load(d))
        java.io.File(d, PresenceThresholds.FILE).writeText("-68,-78\n")
        assertEquals("-68,-78\n", PresenceThresholds.readRaw(d)); assertNull(PresenceThresholds.load(d))
        java.io.File(d, PresenceThresholds.FILE).writeText("-90\n")
        assertEquals(PresenceThresholds(-90), PresenceThresholds.load(d))
        d.deleteRecursively()
    }
}
