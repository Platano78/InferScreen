package app.inferscreen.ui

import app.inferscreen.owner.DetailLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun ov(name: String = "ROUTER-5080", down: Boolean = false, stale: Boolean = false, lit: Int? = 1) =
    TowerOverlay(0, name.lowercase(), name, down, stale, lit, SteamLevel.NONE, name)

class SignStyleTest {

    // --- status from the overlay ---

    @Test
    fun `status is down over stale over unknown over normal`() {
        assertEquals(SignStatus.NORMAL, SignStyles.statusOf(ov()))
        assertEquals(SignStatus.UNKNOWN, SignStyles.statusOf(ov(lit = null)))
        assertEquals(SignStatus.STALE, SignStyles.statusOf(ov(stale = true)))
        assertEquals(SignStatus.STALE, SignStyles.statusOf(ov(stale = true, lit = null)))
        assertEquals(SignStatus.DOWN, SignStyles.statusOf(ov(down = true, lit = null)))
        assertEquals(SignStatus.DOWN, SignStyles.statusOf(ov(down = true, stale = true)))
    }

    // --- status x time of day -> style ---

    @Test
    fun `day normal is weathered metal with bone text and no glow`() {
        val s = SignStyles.of(SignStatus.NORMAL, night = false)
        assertEquals(0xF05C4A3A.toInt(), s.board)
        assertEquals(0xFF322820.toInt(), s.outline)
        assertEquals(0xFFE8DCC4.toInt(), s.text)
        assertFalse(s.glow); assertFalse(s.dead)
    }

    @Test
    fun `night normal is a dark board with glowing warm neon`() {
        val s = SignStyles.of(SignStatus.NORMAL, night = true)
        assertEquals(0xE6141210.toInt(), s.board)
        assertEquals(0xFF3C3228.toInt(), s.outline)
        assertEquals(0xFFFFAA3C.toInt(), s.text)
        assertTrue(s.glow); assertFalse(s.dead)
    }

    @Test
    fun `unknown looks like normal in both lights, the question mark is in the label`() {
        for (night in listOf(false, true)) assertEquals(SignStyles.of(SignStatus.NORMAL, night), SignStyles.of(SignStatus.UNKNOWN, night))
    }

    @Test
    fun `stale text is about 55 percent and never glows, day or night`() {
        for (night in listOf(false, true)) {
            val base = SignStyles.of(SignStatus.NORMAL, night)
            val s = SignStyles.of(SignStatus.STALE, night)
            assertEquals(SignStyles.STALE_TEXT_ALPHA, s.text ushr 24)
            assertEquals(base.text and 0xFFFFFF, s.text and 0xFFFFFF)
            assertEquals(base.board, s.board)
            assertFalse(s.glow)
        }
        assertTrue(SignStyles.STALE_TEXT_ALPHA in 135..145) // 55% of 255 = 140
    }

    @Test
    fun `down is a dead dark board with no glow whatever the light`() {
        val day = SignStyles.of(SignStatus.DOWN, night = false)
        val night = SignStyles.of(SignStatus.DOWN, night = true)
        assertEquals(day, night)
        assertTrue(day.dead); assertFalse(day.glow)
        assertEquals(0xE6141210.toInt(), day.board)
        assertNotEquals(SignStyles.of(SignStatus.NORMAL, true).text, day.text)
        assertEquals(0xFFC8281E.toInt(), SignStyles.DOWN_WORD)
    }

    @Test
    fun `only the night clips light the neon, dusk is day`() {
        assertFalse(SignStyles.isNight(Tod.DAY))
        assertFalse(SignStyles.isNight(Tod.DUSK))
        assertTrue(SignStyles.isNight(Tod.NIGHT))
    }

    // --- words on the board ---

    @Test
    fun `labels keep the slice 2 suffixes and a down sign shows the bare name`() {
        assertEquals("ROUTER-5080", SignStyles.label("ROUTER-5080", SignStatus.NORMAL))
        assertEquals("ROUTER-5080 ?", SignStyles.label("ROUTER-5080", SignStatus.UNKNOWN))
        assertEquals("ROUTER-5080 STALE", SignStyles.label("ROUTER-5080", SignStatus.STALE))
        assertEquals("ROUTER-5080", SignStyles.label("ROUTER-5080", SignStatus.DOWN)) // DOWN is drawn separately, in red
    }

    // --- the cache key ---

    @Test
    fun `the key changes exactly when a sign has to be re-rendered`() {
        val base = SignKey.of(ov(), Tod.DAY, 1f, 100f)
        assertEquals(base, SignKey.of(ov(), Tod.DAY, 1f, 100f))
        // dusk draws like day: no re-render when only dusk replaces day
        assertEquals(base, SignKey.of(ov(), Tod.DUSK, 1f, 100f))
        // lit count, steam, tower index do not touch the sign
        assertEquals(base, SignKey.of(ov(lit = 7), Tod.DAY, 1f, 100f))
        assertNotEquals(base, SignKey.of(ov(), Tod.NIGHT, 1f, 100f))
        assertNotEquals(base, SignKey.of(ov(name = "GPU-HOST"), Tod.DAY, 1f, 100f))
        assertNotEquals(base, SignKey.of(ov(stale = true), Tod.DAY, 1f, 100f))
        assertNotEquals(base, SignKey.of(ov(lit = null), Tod.DAY, 1f, 100f))
        assertNotEquals(base, SignKey.of(ov(down = true), Tod.DAY, 1f, 100f))
        assertNotEquals(base, SignKey.of(ov(), Tod.DAY, 1.5f, 100f))
        assertNotEquals(base, SignKey.of(ov(), Tod.DAY, 1f, 140f))
    }

    // --- detail by distance ---

    @Test
    fun `ambient only quiets the look, a down sign keeps its full look`() {
        for (st in listOf(SignStatus.NORMAL, SignStatus.UNKNOWN, SignStatus.STALE)) {
            assertTrue(SignStyles.quiet(DetailLevel.AMBIENT, st))
            assertFalse(SignStyles.quiet(DetailLevel.FULL, st))
        }
        assertFalse(SignStyles.quiet(DetailLevel.AMBIENT, SignStatus.DOWN))
        assertFalse(SignStyles.quiet(DetailLevel.FULL, SignStatus.DOWN))
    }

    @Test
    fun `the name is on the board at ambient for every status`() {
        // The renderer draws SignStyles.label at every level (no level parameter reaches it), so the label
        // carrying the name is the whole contract; the key keeps the level only to pick the look.
        for (st in SignStatus.values()) {
            assertTrue(SignStyles.label("GPU-HOST", st).startsWith("GPU-HOST"))
            val amb = SignKey.of(ov(name = "GPU-HOST"), Tod.DAY, 1f, 100f, DetailLevel.AMBIENT)
            assertEquals("GPU-HOST", amb.name)
        }
        assertEquals("HOST ?", SignStyles.label("HOST", SignStatus.UNKNOWN))
        assertEquals("HOST STALE", SignStyles.label("HOST", SignStatus.STALE))
    }

    @Test
    fun `sprite cache key distinguishes detail levels`() {
        val o = ov()
        val full = SignKey.of(o, Tod.DAY, 1f, 100f, DetailLevel.FULL)
        val amb = SignKey.of(o, Tod.DAY, 1f, 100f, DetailLevel.AMBIENT)
        assertNotEquals(full, amb)
        assertEquals(full, SignKey.of(o, Tod.DAY, 1f, 100f))
        assertEquals(amb, SignKey.of(o, Tod.DAY, 1f, 100f, DetailLevel.AMBIENT))
    }

    @Test
    fun `ambient plate colour comes from the status`() {
        for (night in listOf(true, false)) {
            val normal = SignStyles.ambientTint(SignStatus.NORMAL, night)
            val stale = SignStyles.ambientTint(SignStatus.STALE, night)
            assertNotEquals(normal, stale)
            // the bar is the status text colour (rgb) at ambient intensity
            assertEquals(SignStyles.of(SignStatus.NORMAL, night).text and 0xFFFFFF, normal and 0xFFFFFF)
            assertTrue((normal ushr 24) < (SignStyles.of(SignStatus.NORMAL, night).text ushr 24))
        }
        assertNotEquals(SignStyles.ambientBoard(SignStatus.NORMAL, false), SignStyles.ambientBoard(SignStatus.STALE, false))
        assertNotEquals(SignStyles.ambientBoard(SignStatus.NORMAL, false), SignStyles.of(SignStatus.NORMAL, false).board)
        assertEquals(SignStyles.of(SignStatus.NORMAL, true).board, SignStyles.ambientBoard(SignStatus.NORMAL, true))
    }
}
