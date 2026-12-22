package app.inferscreen.ui

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetMemoryPool
import app.inferscreen.owner.DetailLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun pool(used: Long, total: Long = 100, warn: Double? = 85.0, crit: Double? = 93.0, id: String = "ram", label: String = "RAM") =
    FleetMemoryPool(id, label, "ram", used, total, warn, crit)

private fun mhost(id: String, pools: List<FleetMemoryPool>?, reachable: Boolean = true) = FleetHost(
    id = id, label = id, addr = null, role = null, reachable = reachable, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = emptyList(), aux = emptyList(), memory = pools,
)

private fun mdoc(vararg h: FleetHost) = FleetDoc(
    schema = null, generatedAtEpoch = 1L, pollIntervalS = 8.0, intensity = 0.5,
    tier = null, hosts = h.toList(), warnings = emptyList(), relay = null, stale = null,
)

class MemoryPressureTest {

    @Test
    fun `state follows the producer thresholds`() {
        assertEquals(PoolState.NORMAL, MemoryPressure.state(pool(84)))
        assertEquals(PoolState.WARN, MemoryPressure.state(pool(85)))
        assertEquals(PoolState.WARN, MemoryPressure.state(pool(92)))
        assertEquals(PoolState.CRIT, MemoryPressure.state(pool(93)))
        assertEquals(PoolState.CRIT, MemoryPressure.state(pool(120))) // over 100% is still crit, fill clamps
        // the same 96% is normal for a pool whose producer says warn 98 (GTT), crit for RAM
        assertEquals(PoolState.NORMAL, MemoryPressure.state(pool(96, warn = 98.0, crit = 99.5)))
        assertEquals(PoolState.CRIT, MemoryPressure.state(pool(96)))
    }

    @Test
    fun `no usable thresholds is UNKNOWN, never an alarm`() {
        assertEquals(PoolState.UNKNOWN, MemoryPressure.state(pool(99, warn = null, crit = null)))
        assertEquals(PoolState.UNKNOWN, MemoryPressure.state(pool(99, warn = 85.0, crit = null)))
        assertEquals(PoolState.UNKNOWN, MemoryPressure.state(pool(99, warn = null, crit = 93.0)))
        assertEquals(PoolState.UNKNOWN, MemoryPressure.state(pool(99, warn = 95.0, crit = 90.0))) // inverted
        assertEquals(PoolState.UNKNOWN, MemoryPressure.state(pool(99, warn = 0.0, crit = 0.0)))
        assertEquals(PoolState.UNKNOWN, MemoryPressure.state(pool(99, warn = Double.NaN, crit = 93.0)))
        assertEquals(PoolState.UNKNOWN, MemoryPressure.state(pool(1, total = 0)))
    }

    @Test
    fun `pip text rounds down and fill clamps`() {
        val p = MemoryPressure.pip(pool(9299, total = 10000)) // 92.99%: below crit 93, must not read 93%
        assertEquals("RAM 92%", p.tag)
        assertEquals(PoolState.WARN, p.state)
        assertEquals(1f, MemoryPressure.pip(pool(150)).fill, 0f)
        assertEquals("GTT 97%", MemoryPressure.pip(pool(97, label = "gtt")).tag)
    }

    @Test
    fun `AMBIENT keeps only crit tags, FULL shows warn and crit`() {
        for (lvl in DetailLevel.values()) {
            assertTrue(MemoryPressure.tagShown(PoolState.CRIT, lvl))
            assertFalse(MemoryPressure.tagShown(PoolState.NORMAL, lvl))
            assertFalse(MemoryPressure.tagShown(PoolState.UNKNOWN, lvl))
        }
        assertTrue(MemoryPressure.tagShown(PoolState.WARN, DetailLevel.FULL))
        assertFalse(MemoryPressure.tagShown(PoolState.WARN, DetailLevel.AMBIENT))
    }

    // --- tracker ---

    @Test
    fun `strain fires on the edge into crit, not while it stays crit`() {
        val t = MemoryStrainTracker()
        assertFalse(t.onDoc(mdoc(mhost("a", listOf(pool(50)))), 0).strain)
        val up = t.onDoc(mdoc(mhost("a", listOf(pool(95)))), 1_000)
        assertTrue(up.strain)
        assertEquals(listOf(MemoryStrainTracker.Change("a", "ram", 95.0, PoolState.CRIT)), up.changes)
        val level = t.onDoc(mdoc(mhost("a", listOf(pool(96)))), 2_000)
        assertFalse(level.strain)
        assertTrue(level.changes.isEmpty())
    }

    @Test
    fun `warn does not strain and normal-to-warn is a logged change`() {
        val t = MemoryStrainTracker()
        t.onDoc(mdoc(mhost("a", listOf(pool(10)))), 0)
        val r = t.onDoc(mdoc(mhost("a", listOf(pool(88)))), 1)
        assertFalse(r.strain)
        assertEquals(PoolState.WARN, r.changes.single().state)
        assertEquals("pool=a/ram 88% state=warn", MemoryStrainTracker.logLine(r.changes.single()))
    }

    @Test
    fun `a pool re-entering crit inside 10 minutes is gated, after 10 minutes it fires again`() {
        val t = MemoryStrainTracker()
        val crit = mdoc(mhost("a", listOf(pool(95))))
        val ok = mdoc(mhost("a", listOf(pool(10))))
        assertTrue(t.onDoc(crit, 0).strain)
        t.onDoc(ok, 1_000)
        assertFalse(t.onDoc(crit, 2_000).strain) // edge, but inside the gate
        t.onDoc(ok, 3_000)
        assertFalse(t.onDoc(crit, 599_999).strain)
        t.onDoc(ok, 600_000)
        assertTrue(t.onDoc(crit, 600_001).strain) // gate counts from the last request at t=0
    }

    @Test
    fun `the gate is per pool`() {
        val t = MemoryStrainTracker()
        assertTrue(t.onDoc(mdoc(mhost("a", listOf(pool(95)))), 0).strain)
        assertTrue(t.onDoc(mdoc(mhost("a", listOf(pool(95), pool(95, id = "gtt")))), 1_000).strain)
        assertTrue(t.onDoc(mdoc(mhost("a", listOf(pool(95), pool(95, id = "gtt")), reachable = true), mhost("b", listOf(pool(95)))), 2_000).strain)
    }

    @Test
    fun `unknown thresholds never strain, and an unreachable host forgets its pools`() {
        val t = MemoryStrainTracker()
        assertFalse(t.onDoc(mdoc(mhost("a", listOf(pool(99, warn = null, crit = null)))), 0).strain)
        assertFalse(t.onDoc(mdoc(mhost("a", null)), 1).strain)
        // down then back up already in crit: an edge again (the gate is what limits it)
        val crit = mdoc(mhost("a", listOf(pool(95))))
        t.onDoc(crit, 10 * 60_000L + 5)
        t.onDoc(mdoc(mhost("a", listOf(pool(95)), reachable = false)), 10 * 60_000L + 6)
        assertTrue(t.onDoc(crit, 21 * 60_000L).strain)
    }

    // --- overlay model ---

    @Test
    fun `overlay carries pips for a live host and none for a down host or no memory`() {
        val pl = Placement(299, Moon(221, 56, 61), listOf(0, 0, 1, 1),
            listOf(Tower(1, listOf(10, 100, 100, 200), 300), Tower(2, listOf(200, 100, 100, 200), 300), Tower(3, listOf(400, 100, 100, 200), 300)))
        val doc = mdoc(
            mhost("live", listOf(pool(95), pool(10, id = "gtt", label = "gtt"))),
            mhost("none", null),
            mhost("dead", listOf(pool(95)), reachable = false),
        )
        val m = SceneOverlayModel.build(doc, null, pl, emptySet(), emptyMap())
        val by = m.towers.associateBy { it.hostId }
        assertEquals(listOf(PoolState.CRIT, PoolState.NORMAL), by.getValue("live").memory.map { it.state })
        assertTrue(by.getValue("none").memory.isEmpty())
        assertTrue(by.getValue("dead").memory.isEmpty())
        assertTrue(m.moves) // a crit pip pulses
    }
}
