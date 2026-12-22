package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class SunTodTest {
    private val lat = 51.50
    private val lon = -0.12
    private val zone = TimeZone.getTimeZone("Europe/London")

    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long {
        val c = java.util.Calendar.getInstance(zone)
        c.clear(); c.set(y, mo - 1, d, h, mi, 0)
        return c.timeInMillis
    }

    private fun alt(t: Long) = SceneRules.sunAltitudeDeg(t, lat, lon)

    @Test
    fun `altitude matches astral oracle`() {
        val cases = listOf(
            1791093600000L to -1.39, 1791111600000L to 33.51, 1791136500000L to -4.17,
            1791139200000L to -11.16, 1791156600000L to -42.55, 1782159300000L to -0.08,
            1797868200000L to -0.43, 1805521500000L to -4.13,
        )
        for ((t, want) in cases) {
            val tol = if (kotlin.math.abs(want) < 15) 0.8 else 0.5
            val got = alt(t)
            assertTrue("t=$t want=$want got=$got", kotlin.math.abs(got - want) <= tol)
        }
    }

    @Test
    fun `tod from altitude thresholds`() {
        assertEquals(Tod.DAY, SceneRules.todFromAltitude(6.0))
        assertEquals(Tod.DUSK, SceneRules.todFromAltitude(5.99))
        assertEquals(Tod.DUSK, SceneRules.todFromAltitude(-12.0))
        assertEquals(Tod.NIGHT, SceneRules.todFromAltitude(-12.01))
    }

    @Test
    fun `tod across 2026-10-04 at boundaries`() {
        val loc = GeoPoint(lat, lon)
        fun tod(h: Int, m: Int) = SceneRules.wantedTod(ms(2026, 10, 4, h, m), zone, loc)
        assertEquals(Tod.NIGHT, tod(5, 30))
        assertEquals(Tod.DUSK, tod(6, 15))
        assertEquals(Tod.DUSK, tod(7, 30))
        assertEquals(Tod.DAY, tod(8, 10))
        assertEquals(Tod.DAY, tod(17, 30))
        assertEquals(Tod.DUSK, tod(18, 10))
        assertEquals(Tod.DUSK, tod(19, 25))
        assertEquals(Tod.NIGHT, tod(20, 5))
    }

    @Test
    fun `no location falls back to clock bands`() {
        // 20:05 is DUSK by the clock (night starts 21:00) but NIGHT by the sun in October.
        val t = ms(2026, 10, 4, 20, 5)
        assertEquals(Tod.DUSK, SceneRules.wantedTod(t, zone, null))
        assertEquals(SceneRules.todAt(t, zone), SceneRules.wantedTod(t, zone, null))
        assertNull(SceneRules.sunAltAt(t, null))
    }

    @Test
    fun `playLine reports the sun source and altitude`() {
        val clip = Clip("loop_dusk_calm.mp4", ClipKind.LOOP, Tod.DUSK, Weather.CALM, true)
        val line = SceneRules.playLine(clip, "begin", ms(2026, 10, 4, 19, 25), zone, -10.04)
        assertTrue(line, line.endsWith(" tz=Europe/London todsrc=sun alt=-10.0"))
    }

    @Test
    fun `location parsing`() {
        assertEquals(GeoPoint(51.50, -0.12), GeoPoint.parse("51.50,-0.12"))
        assertEquals(GeoPoint(51.50, -0.12), GeoPoint.parse("  51.50 ,\t-0.12 \n"))
        assertEquals(GeoPoint(-90.0, 180.0), GeoPoint.parse("-90,180"))
        assertNull(GeoPoint.parse("garbage"))
        assertNull(GeoPoint.parse("51.5"))
        assertNull(GeoPoint.parse("51.5,-0.12,5"))
        assertNull(GeoPoint.parse("a,b"))
        assertNull(GeoPoint.parse("NaN,10"))
        assertNull(GeoPoint.parse("90.1,0"))
        assertNull(GeoPoint.parse("0,-180.1"))
        assertNull(GeoPoint.parse(""))
        assertNull(GeoPoint.parse(null))
    }

    @Test
    fun `location load from file`() {
        val dir = java.nio.file.Files.createTempDirectory("loc").toFile()
        try {
            assertNull(GeoPoint.load(dir))
            java.io.File(dir, "location").writeText("51.50,-0.12\n")
            assertEquals(GeoPoint(51.50, -0.12), GeoPoint.load(dir))
        } finally { dir.deleteRecursively() }
    }
}
