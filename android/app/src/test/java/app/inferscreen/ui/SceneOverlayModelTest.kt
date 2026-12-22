package app.inferscreen.ui

import app.inferscreen.model.FleetActivity
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.FleetThermals
import app.inferscreen.model.SeatState
import app.inferscreen.model.ThermalStatus
import app.inferscreen.net.cockpit.CockpitUsage
import app.inferscreen.net.cockpit.CockpitUsageLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

private fun oseat(id: String = "s", req: Int? = null) = FleetSeat(
    id = id, label = id, port = null, state = SeatState.SERVING, httpOk = true, ready = null,
    readyGate = null, reason = null, occupant = null, busy = null, busySlots = null, slots = null,
    decodesPerS = null, windowS = null, requestsProcessing = req, requestsDeferred = null,
    tasksDelta = null, checkedAtEpoch = null, ageS = null,
)

private fun ohost(
    id: String, label: String = id, reachable: Boolean = true,
    busy: Int? = null, slots: Int? = null, thermals: ThermalStatus? = null,
    seats: List<FleetSeat> = emptyList(),
) = FleetHost(
    id = id, label = label, addr = null, role = null, reachable = reachable, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null,
    activity = FleetActivity(busy, slots, null, null, null),
    thermals = thermals?.let { FleetThermals(true, it, null, null, null, null, null, null, null) },
    seats = seats, aux = emptyList(),
)

private fun odoc(vararg hosts: FleetHost) = FleetDoc(
    schema = null, generatedAtEpoch = 1L, pollIntervalS = 8.0, intensity = 0.5,
    tier = null, hosts = hosts.toList(), warnings = emptyList(), relay = null, stale = null,
)

private fun limit(label: String?, used: Double?) = CockpitUsageLimit(null, label, used, null)
private fun usage(vararg l: CockpitUsageLimit, stale: Boolean = false, error: String? = null) =
    CockpitUsage(l.toList(), stale, error)

private fun tower(slot: Int, x: Int) = Tower(slot, listOf(x, 100, 100, 200), 300)
private val PL = Placement(299, Moon(221, 56, 61), listOf(0, 0, 1, 1), listOf(tower(1, 10), tower(2, 200), tower(3, 400)))

private fun build(
    doc: FleetDoc? = odoc(), u: CockpitUsage? = null, pl: Placement? = PL,
    stale: Set<String> = emptySet(), prior: Map<String, Int> = emptyMap(),
) = SceneOverlayModel.build(doc, u, pl, stale, prior)

class SceneOverlayModelTest {

    // --- stable slot assignment ---

    @Test
    fun `slots are by id left to right whatever the document order`() {
        val m = build(odoc(ohost("c"), ohost("a"), ohost("b")))
        assertEquals(mapOf("a" to 0, "b" to 1, "c" to 2), m.assignment)
        assertEquals(listOf("a", "b", "c"), m.towers.map { it.hostId })
    }

    @Test
    fun `a host added keeps every other host on its tower`() {
        val first = build(odoc(ohost("b"), ohost("c")))
        assertEquals(mapOf("b" to 0, "c" to 1), first.assignment)
        // "a" sorts before both but must not push them right.
        val second = build(odoc(ohost("a"), ohost("b"), ohost("c")), prior = first.assignment)
        assertEquals(1, second.assignment["c"])
        assertEquals(0, second.assignment["b"])
        assertEquals(2, second.assignment["a"])
    }

    @Test
    fun `a host removed frees its tower and the others stay put`() {
        val first = build(odoc(ohost("a"), ohost("b"), ohost("c")))
        val second = build(odoc(ohost("a"), ohost("c")), prior = first.assignment)
        assertEquals(mapOf("a" to 0, "c" to 2), second.assignment)
        val third = build(odoc(ohost("a"), ohost("c"), ohost("d")), prior = second.assignment)
        assertEquals(1, third.assignment["d"]) // lowest free tower
        assertEquals(2, third.assignment["c"])
    }

    @Test
    fun `towers are ordered by x not by list order`() {
        val shuffled = Placement(299, Moon(1, 1, 1), listOf(0, 0, 1, 1), listOf(tower(3, 400), tower(1, 10), tower(2, 200)))
        val m = build(odoc(ohost("a")), pl = shuffled)
        assertEquals(10, m.placement!!.towers[m.towers[0].towerIndex].box[0])
    }

    // --- busy unknown vs 0 ---

    @Test
    fun `busy unknown shows a question mark and no lights, busy 0 is zero lit`() {
        val unknown = build(odoc(ohost("a", busy = null, slots = 4))).towers.single()
        assertNull(unknown.lit)
        assertEquals("A ?", unknown.plateText)
        val zero = build(odoc(ohost("a", busy = 0, slots = 4))).towers.single()
        assertEquals(0, zero.lit)
        assertEquals("A", zero.plateText)
    }

    @Test
    fun `lit count equals busy slots, scaled above twelve, never zero while busy`() {
        assertEquals(3, SceneOverlayModel.litCount(3, 4))
        assertEquals(9, SceneOverlayModel.litCount(30, 40))
        assertEquals(12, SceneOverlayModel.litCount(40, 40))
        assertEquals(6, SceneOverlayModel.litCount(8, 16))
        assertEquals(1, SceneOverlayModel.litCount(1, 100))
        assertEquals(12, SceneOverlayModel.litCount(20, null))
    }

    @Test
    fun `plate name is the id capped at twelve characters, label only when id blank`() {
        assertEquals("ABCDEFGHIJKL", build(odoc(ohost("abcdefghijklmnop", label = "Some Long Label", busy = 0))).towers.single().plateText)
        assertEquals("SOME LABEL", build(odoc(ohost(" ", label = "some label", busy = 0))).towers.single().plateText)
        assertEquals("GPU-HOST", build(odoc(ohost("gpu-host", label = "GPU host box", busy = 0))).towers.single().plateText)
        assertEquals("ROUTER-5080", build(odoc(ohost("router-5080", label = "5080 router", busy = 0))).towers.single().plateText)
    }

    // --- down and stale ---

    @Test
    fun `an unreachable host with nothing serving is down with a red plate, no lights, no steam`() {
        val t = build(odoc(ohost("a", reachable = false, busy = 2, slots = 4, thermals = ThermalStatus.HOT))).towers.single()
        assertTrue(t.down)
        assertEquals("A DOWN", t.plateText)
        assertNull(t.lit)
        assertEquals(SteamLevel.NONE, t.steam)
    }

    @Test
    fun `a stale host dims with a STALE suffix and is not down`() {
        val t = build(odoc(ohost("a", busy = 1, slots = 4)), stale = setOf("a")).towers.single()
        assertTrue(t.stale)
        assertTrue(!t.down)
        assertEquals("A STALE", t.plateText)
        assertEquals(1, t.lit)
    }

    // --- steam ---

    @Test
    fun `steam follows the producer thermal status`() {
        fun steam(s: ThermalStatus?) = build(odoc(ohost("a", busy = 0, thermals = s))).towers.single().steam
        assertEquals(SteamLevel.NONE, steam(ThermalStatus.OK))
        assertEquals(SteamLevel.LIGHT, steam(ThermalStatus.WARM))
        assertEquals(SteamLevel.HEAVY, steam(ThermalStatus.HOT))
        assertEquals(SteamLevel.CRITICAL, steam(ThermalStatus.CRITICAL))
        assertEquals(SteamLevel.NONE, steam(ThermalStatus.UNKNOWN))
        assertEquals(SteamLevel.NONE, steam(null))
    }

    // --- usage label pick, used null/stale/error ---

    @Test
    fun `WEEK ALL MODELS beats WEEK FABLE whatever the order`() {
        val u = usage(limit("WEEK · FABLE", 0.9), limit("SESSION", 0.1), limit("WEEK · ALL MODELS", 0.4))
        assertEquals(0.4, SceneOverlayModel.weeklyAllModels(u)!!, 1e-9)
    }

    @Test
    fun `only a WEEK limit is used, no WEEK limit is unknown`() {
        assertEquals(0.9, SceneOverlayModel.weeklyAllModels(usage(limit("SESSION", 0.1), limit("week · fable", 0.9)))!!, 1e-9)
        assertNull(SceneOverlayModel.weeklyAllModels(usage(limit("SESSION", 0.1), limit(null, 0.2))))
        assertNull(SceneOverlayModel.weeklyAllModels(null))
        assertEquals(Eclipse.Unknown, build(u = usage(limit("SESSION", 0.1))).eclipse)
    }

    @Test
    fun `used null, stale, error or no usage is an unknown eclipse, never zero`() {
        assertEquals(Eclipse.Unknown, build(u = usage(limit("WEEK · ALL MODELS", null))).eclipse)
        assertEquals(Eclipse.Unknown, build(u = usage(limit("WEEK · ALL MODELS", 0.5), stale = true)).eclipse)
        assertEquals(Eclipse.Unknown, build(u = usage(limit("WEEK · ALL MODELS", 0.5), error = "x")).eclipse)
        assertEquals(Eclipse.Unknown, build(u = null).eclipse)
    }

    // --- eclipse fractions ---

    @Test
    fun `eclipse at 0, 0_5, 1_0 and 1_2`() {
        fun e(used: Double) = build(u = usage(limit("WEEK · ALL MODELS", used))).eclipse as Eclipse.Known
        assertEquals(Eclipse.Known(0.0, false), e(0.0))
        assertEquals(Eclipse.Known(0.5, false), e(0.5))
        assertEquals(Eclipse.Known(1.0, true), e(1.0))
        assertEquals(Eclipse.Known(1.0, true), e(1.2))
    }

    @Test
    fun `shadow offset covers the asked share of the moon's area`() {
        assertEquals(2.0, SceneOverlayModel.shadowOffsetInRadii(0.0), 1e-9)
        assertEquals(0.0, SceneOverlayModel.shadowOffsetInRadii(1.0), 1e-9)
        val d = SceneOverlayModel.shadowOffsetInRadii(0.5)
        val area = (2 * Math.acos(d / 2) - d / 2 * Math.sqrt(4 - d * d)) / Math.PI
        assertEquals(0.5, area, 1e-6)
    }

    // --- birds ---

    @Test
    fun `birds are the sum over all seats with nulls skipped`() {
        val doc = odoc(ohost("a", seats = listOf(oseat(req = 2), oseat(req = null))), ohost("b", seats = listOf(oseat(req = 3))))
        assertEquals(Birds.Count(5), build(doc).birds)
    }

    @Test
    fun `birds are capped at twelve and zero in flight is zero birds not unknown`() {
        assertEquals(Birds.Count(12), build(odoc(ohost("a", seats = listOf(oseat(req = 40))))).birds)
        assertEquals(Birds.Count(0), build(odoc(ohost("a", seats = listOf(oseat(req = 0))))).birds)
    }

    @Test
    fun `all seats null is unknown birds`() {
        assertEquals(Birds.Unknown, build(odoc(ohost("a", seats = listOf(oseat(req = null))))).birds)
        assertEquals(Birds.Unknown, build(odoc(ohost("a"))).birds)
        assertEquals(Birds.Unknown, build(doc = null).birds)
    }

    // --- overflow ---

    @Test
    fun `hosts beyond the tower count overflow and the first by id keep towers`() {
        val m = build(odoc(ohost("a"), ohost("b"), ohost("c"), ohost("d"), ohost("e")))
        assertEquals(3, m.towers.size)
        assertEquals(2, m.overflow)
        assertEquals(listOf("a", "b", "c"), m.towers.map { it.hostId })
        assertEquals(0, build(odoc(ohost("a"))).overflow)
    }

    // --- no placement ---

    @Test
    fun `no placement draws nothing and notes it`() {
        val m = build(odoc(ohost("a", busy = 3)), u = usage(limit("WEEK · ALL MODELS", 0.5)), pl = null)
        assertEquals("NO PLACEMENT", m.note)
        assertNull(m.placement)
        assertTrue(m.towers.isEmpty())
        assertTrue(!m.moves)
    }

    // --- motion ---

    @Test
    fun `nothing moves for a calm fleet, steam down or birds make it move`() {
        assertTrue(!build(odoc(ohost("a", busy = 1, thermals = ThermalStatus.OK, seats = listOf(oseat(req = 0))))).moves)
        assertTrue(build(odoc(ohost("a", thermals = ThermalStatus.WARM))).moves)
        assertTrue(build(odoc(ohost("a", reachable = false))).moves)
        assertTrue(build(odoc(ohost("a", seats = listOf(oseat(req = 1))))).moves)
    }

    // --- the sign says "?" for a host whose busy count is unknown ---

    @Test
    fun `a host with unknown busy gets a question mark on its sign, end to end`() {
        val o = build(odoc(ohost("laptop", busy = null, slots = 4), ohost("router-5080", busy = null))).towers
        for (t in o) {
            val key = SignKey.of(t, Tod.NIGHT, 1f, 200f)
            assertEquals(SignStatus.UNKNOWN, key.status)
            assertEquals(t.name + " ?", SignStyles.label(key.name, key.status))
        }
        // and a host that reports busy (even 0) does not
        val known = build(odoc(ohost("a", busy = 0, slots = 4))).towers.single()
        assertEquals("A", SignStyles.label(known.name, SignKey.of(known, Tod.DAY, 1f, 200f).status))
    }
}
