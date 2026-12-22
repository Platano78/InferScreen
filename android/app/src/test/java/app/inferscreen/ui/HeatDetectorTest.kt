package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetThermals
import app.inferscreen.model.ThermalStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun th(s: ThermalStatus, available: Boolean = true) =
    FleetThermals(available, s, null, null, null, null, null, null, null)

private fun hhost(id: String, t: FleetThermals?, reachable: Boolean = true) = FleetHost(
    id = id, label = id, addr = null, role = null, reachable = reachable, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = t,
    seats = emptyList(), aux = emptyList(), memory = null,
)

private fun hdoc(vararg h: FleetHost) = FleetDoc(
    schema = null, generatedAtEpoch = 1L, pollIntervalS = 8.0, intensity = 0.5,
    tier = null, hosts = h.toList(), warnings = emptyList(), relay = null, stale = null,
)

class HeatDetectorTest {
    private fun hot(id: String = "a") = hdoc(hhost(id, th(ThermalStatus.HOT)))
    private fun cool(id: String = "a") = hdoc(hhost(id, th(ThermalStatus.OK)))

    @Test
    fun `first document is a baseline, even when already hot`() {
        val d = HeatDetector()
        val r = d.onDoc(hot())
        assertTrue(r.entered.isEmpty())
        assertEquals("heat host=a status=hot entered=false", HeatDetector.logLine(r.changes.single()))
    }

    @Test
    fun `entering hot fires once, staying hot does not, leaving and re-entering does`() {
        val d = HeatDetector()
        d.onDoc(cool())
        assertEquals(listOf("a"), d.onDoc(hot()).entered)
        assertTrue(d.onDoc(hot()).entered.isEmpty())
        assertTrue(d.onDoc(hot()).changes.isEmpty())
        val left = d.onDoc(cool())
        assertTrue(left.entered.isEmpty())
        assertEquals("heat host=a status=ok entered=false", HeatDetector.logLine(left.changes.single()))
        assertEquals(listOf("a"), d.onDoc(hot()).entered)
    }

    @Test
    fun `critical counts as hot, warm does not`() {
        val d = HeatDetector()
        d.onDoc(hdoc(hhost("a", th(ThermalStatus.WARM))))
        assertTrue(d.onDoc(hdoc(hhost("a", th(ThermalStatus.WARM)))).entered.isEmpty())
        assertEquals(listOf("a"), d.onDoc(hdoc(hhost("a", th(ThermalStatus.CRITICAL)))).entered)
    }

    @Test
    fun `unknown, unavailable, missing thermals and a down host are never hot`() {
        assertFalse(Heat.isHot(hhost("a", th(ThermalStatus.UNKNOWN))))
        assertFalse(Heat.isHot(hhost("a", th(ThermalStatus.HOT, available = false))))
        assertFalse(Heat.isHot(hhost("a", null)))
        assertFalse(Heat.isHot(hhost("a", th(ThermalStatus.HOT), reachable = false)))
        val d = HeatDetector()
        d.onDoc(cool())
        assertTrue(d.onDoc(hdoc(hhost("a", th(ThermalStatus.HOT, available = false)))).entered.isEmpty())
        assertTrue(d.onDoc(hdoc(hhost("a", null))).entered.isEmpty())
    }

    @Test
    fun `a host that was hot and goes unavailable has left, and re-entering fires`() {
        val d = HeatDetector()
        d.onDoc(cool())
        d.onDoc(hot())
        d.onDoc(hdoc(hhost("a", th(ThermalStatus.UNKNOWN))))
        assertEquals(listOf("a"), d.onDoc(hot()).entered)
    }

    @Test
    fun `a host first seen later is a baseline, a document without hosts changes nothing`() {
        val d = HeatDetector()
        d.onDoc(cool("a"))
        assertTrue(d.onDoc(hdoc(hhost("a", th(ThermalStatus.OK)), hhost("b", th(ThermalStatus.HOT)))).entered.isEmpty())
        d.onDoc(hot("a"))
        assertTrue(d.onDoc(hdoc().copy(hosts = null)).entered.isEmpty())
        assertTrue(d.onDoc(hot("a")).entered.isEmpty()) // still hot: the empty document did not forget it
    }

    @Test
    fun `strain gate admits a host once per 10 minutes, shared between sources`() {
        val g = StrainGate()
        assertTrue(g.admit(listOf("a"), 0))
        assertFalse(g.admit(listOf("a"), 599_999)) // the other source, same host
        assertTrue(g.admit(listOf("a", "b"), 600_000)) // a is out of its gate, b is new
        assertFalse(g.admit(emptyList(), 0))
    }

    @Test
    fun `pulse alpha is a pure function of time with the 1_5 s period`() {
        assertEquals(HeatGlow.MIN, HeatGlow.alpha(0), 1e-5f)
        assertEquals(HeatGlow.MAX, HeatGlow.alpha(750), 1e-5f)
        assertEquals(HeatGlow.alpha(200), HeatGlow.alpha(200 + 1500), 1e-5f)
        assertEquals(HeatGlow.alpha(200), HeatGlow.alpha(200 + 3000L * 1000), 1e-5f)
        for (t in 0L..3000L step 50) assertTrue(HeatGlow.alpha(t) in HeatGlow.MIN..HeatGlow.MAX)
        assertTrue(HeatGlow.STEADY in HeatGlow.MIN..HeatGlow.MAX)
    }

    @Test
    fun `overlay model marks hot only for a live hot host`() {
        val pl = Placement(299, Moon(221, 56, 61), listOf(0, 0, 1, 1),
            listOf(Tower(1, listOf(10, 100, 100, 200), 300), Tower(2, listOf(200, 100, 100, 200), 300), Tower(3, listOf(400, 100, 100, 200), 300)))
        val doc = hdoc(
            hhost("a", th(ThermalStatus.HOT)), hhost("b", th(ThermalStatus.WARM)),
            hhost("c", th(ThermalStatus.HOT, available = false)),
        )
        val m = SceneOverlayModel.build(doc, null, pl, emptySet(), emptyMap())
        assertEquals(mapOf("a" to true, "b" to false, "c" to false), m.towers.associate { it.hostId to it.hot })
        assertTrue(m.moves)
        assertFalse(m.alarmMoves) // away mode holds the glow steady
        val cold = SceneOverlayModel.build(hdoc(hhost("a", th(ThermalStatus.HOT), reachable = false)), null, pl, emptySet(), emptyMap())
        assertFalse(cold.towers.single().hot)
    }

    @Test
    fun `debug spec parses, and the override replaces thermals, even missing ones`() {
        assertEquals(HeatDebug.Spec("mb", ThermalStatus.HOT), HeatDebug.parse("mb:hot"))
        assertEquals(HeatDebug.Spec("mb", null), HeatDebug.parse("mb:clear"))
        assertEquals(HeatDebug.Spec("a:b", ThermalStatus.CRITICAL), HeatDebug.parse("a:b:Critical"))
        assertNull(HeatDebug.parse("mb"))
        assertNull(HeatDebug.parse("mb:scorching"))
        assertNull(HeatDebug.parse(":hot"))
        val doc = hdoc(hhost("mb", null), hhost("x", th(ThermalStatus.OK)))
        val out = HeatDebug.apply(doc, mapOf("mb" to ThermalStatus.HOT))
        assertTrue(Heat.isHot(out.hosts!![0]))
        assertFalse(Heat.isHot(out.hosts!![1]))
        assertEquals(doc, HeatDebug.apply(doc, emptyMap()))
        val unavail = hdoc(hhost("mb", th(ThermalStatus.OK, available = false)))
        assertTrue(Heat.isHot(HeatDebug.apply(unavail, mapOf("mb" to ThermalStatus.HOT)).hosts!![0]))
    }
}
