package app.inferscreen.ui.identity

import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityMapTest {

    @Test
    fun `null or blank raw string parses to an empty map`() {
        assertTrue(IdentityMap.parse(null).isEmpty())
        assertTrue(IdentityMap.parse("").isEmpty())
        assertTrue(IdentityMap.parse("   ").isEmpty())
    }

    @Test
    fun `a single valid entry parses and looks up`() {
        val map = IdentityMap.parse("alice=PATCHBAY:BANTAM")
        val view = IdentityMap.lookup(map, "alice")
        assertEquals(IdentityView(PresenterKind.PATCHBAY, ThemeKind.BANTAM), view)
    }

    @Test
    fun `multiple entries parse`() {
        val map = IdentityMap.parse("alice=PATCHBAY:BANTAM,bob=SCENE:BLUEPRINT")
        assertEquals(IdentityView(PresenterKind.PATCHBAY, ThemeKind.BANTAM), IdentityMap.lookup(map, "alice"))
        assertEquals(IdentityView(PresenterKind.SCENE, ThemeKind.BLUEPRINT), IdentityMap.lookup(map, "bob"))
    }

    @Test
    fun `lookup is case-insensitive against the CompreFace subject name`() {
        val map = IdentityMap.parse("Alice=PATCHBAY:BANTAM")
        assertEquals(IdentityView(PresenterKind.PATCHBAY, ThemeKind.BANTAM), IdentityMap.lookup(map, "ALICE"))
        assertEquals(IdentityView(PresenterKind.PATCHBAY, ThemeKind.BANTAM), IdentityMap.lookup(map, "alice"))
    }

    @Test
    fun `a recognized but unmapped subject looks up to null`() {
        val map = IdentityMap.parse("alice=PATCHBAY:BANTAM")
        assertNull(IdentityMap.lookup(map, "charlie"))
    }

    @Test
    fun `an entry missing the equals sign is skipped, not the whole map`() {
        val map = IdentityMap.parse("alice-PATCHBAY:BANTAM,bob=SCENE:BLUEPRINT")
        assertNull(IdentityMap.lookup(map, "alice"))
        assertEquals(IdentityView(PresenterKind.SCENE, ThemeKind.BLUEPRINT), IdentityMap.lookup(map, "bob"))
    }

    @Test
    fun `an entry missing the colon is skipped`() {
        val map = IdentityMap.parse("alice=PATCHBAYBANTAM")
        assertTrue(map.isEmpty())
    }

    @Test
    fun `an unknown presenter or theme name is skipped, never guessed`() {
        assertTrue(IdentityMap.parse("alice=NOTAPRESENTER:BANTAM").isEmpty())
        assertTrue(IdentityMap.parse("alice=PATCHBAY:NOTATHEME").isEmpty())
    }

    @Test
    fun `an empty name before the equals sign is skipped`() {
        assertTrue(IdentityMap.parse("=PATCHBAY:BANTAM").isEmpty())
    }

    @Test
    fun `whitespace around entries and fields is tolerated`() {
        val map = IdentityMap.parse(" alice = PATCHBAY : BANTAM , bob=SCENE:BLUEPRINT ")
        assertEquals(IdentityView(PresenterKind.PATCHBAY, ThemeKind.BANTAM), IdentityMap.lookup(map, "alice"))
        assertEquals(IdentityView(PresenterKind.SCENE, ThemeKind.BLUEPRINT), IdentityMap.lookup(map, "bob"))
    }

    @Test
    fun `a mapping to a retired presenter is skipped, the rest of the map survives`() {
        val map = IdentityMap.parse("ann=STRATA:BANTAM,bob=KERF:BANTAM,cy=ORGANISM:BLUEPRINT,dee=PATCHBAY:BANTAM")
        assertNull(IdentityMap.lookup(map, "ann"))
        assertNull(IdentityMap.lookup(map, "bob"))
        assertNull(IdentityMap.lookup(map, "cy"))
        assertEquals(IdentityView(PresenterKind.PATCHBAY, ThemeKind.BANTAM), IdentityMap.lookup(map, "dee"))
    }
}
