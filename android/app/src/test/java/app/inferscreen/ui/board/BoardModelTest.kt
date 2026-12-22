package app.inferscreen.ui.board

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.FleetActivity
import app.inferscreen.model.ElapsedClock
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetOccupant
import app.inferscreen.model.FleetRelay
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.FleetStaleInfo
import app.inferscreen.model.SeatState
import app.inferscreen.net.cockpit.CockpitSessionSummary
import app.inferscreen.net.cockpit.CockpitSnapshot
import app.inferscreen.net.cockpit.CockpitUsage
import app.inferscreen.net.cockpit.CockpitUsageLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

private fun occ(id: String?, short: String? = null, display: String? = null) =
    FleetOccupant(id = id, shortDisplay = display, short = short, capabilities = emptyList())

private fun seat(
    id: String, state: SeatState = SeatState.SERVING, occupant: FleetOccupant? = occ(id),
    busy: Boolean? = false, rate: Double? = null, ageS: Double? = null, label: String = id,
) = FleetSeat(
    id = id, label = label, port = null, state = state, httpOk = true, ready = null, readyGate = null,
    reason = null, occupant = occupant, busy = busy, busySlots = null, slots = null, decodesPerS = rate,
    windowS = null, requestsProcessing = null, requestsDeferred = null, tasksDelta = null,
    checkedAtEpoch = null, ageS = ageS,
)

private fun host(
    id: String, vararg seats: FleetSeat, reachable: Boolean = true, role: String? = null, label: String = id,
) = FleetHost(
    id = id, label = label, addr = null, role = role, reachable = reachable, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = seats.toList(), aux = emptyList(),
)

private fun doc(
    vararg hosts: FleetHost, intensity: Double? = 0.1, stale: FleetStaleInfo? = null,
    relay: FleetRelay? = null, nullHosts: Boolean = false,
) = FleetDoc(
    schema = null, generatedAtEpoch = 1L, pollIntervalS = 8.0, intensity = intensity, tier = null,
    hosts = if (nullHosts) null else hosts.toList(), warnings = emptyList(), relay = relay, stale = stale,
)

private val anchor = AgeAnchor(ElapsedClock { 0L }, 0L)

private fun rows(d: FleetDoc?, known: Boolean = true, scale: RateScale = RateScale(), max: Int = 20) =
    BoardModel.buildRows(d, known, anchor, scale, max)

private fun sess(id: String, state: String, ts: Long? = 1_000L, name: String? = id) = CockpitSessionSummary(
    id = id, name = name, state = state, lastActivityTs = ts, tokensIn = null, tokensOut = null,
    context = null, pendingPermission = false, permissionMode = null, ended = false,
)

private fun snap(vararg s: CockpitSessionSummary) = CockpitSnapshot(s.toList(), null, null, null, null)

class BoardModelTest {

    // ---- feed known (the scene's NO SIGNAL rule, reused) ----

    @Test fun `no document is not a known feed`() = assertFalse(BoardModel.feedKnown(null, null))
    @Test fun `producer stale is not a known feed`() =
        assertFalse(BoardModel.feedKnown(doc(host("a"), stale = FleetStaleInfo(true, null, 99.0)), null))
    @Test fun `relay fetch failing is not a known feed`() =
        assertFalse(BoardModel.feedKnown(doc(host("a"), relay = FleetRelay(false, "x", null, null, 3, false, null, null, null)), null))
    @Test fun `null hosts is not a known feed`() = assertFalse(BoardModel.feedKnown(doc(nullHosts = true), null))
    @Test fun `a missing intensity does not make the feed unknown`() =
        assertTrue(BoardModel.feedKnown(doc(host("a"), intensity = null), null))
    @Test fun `a healthy document is a known feed`() = assertTrue(BoardModel.feedKnown(doc(host("a")), null))

    // ---- status word: every rung ----

    private fun st(
        d: FleetDoc? = doc(host("a", seat("s"))), known: Boolean = true, forced: Double? = null,
        attention: Int = 0, seatBusy: Boolean = false, sessBusy: Boolean = false,
    ) = BoardModel.status(known, d, forced, attention, seatBusy, sessBusy)

    @Test fun `before the first document the word is NO SIGNAL never ALL QUIET`() =
        assertEquals(BoardStatus.NO_SIGNAL, st(d = null, known = false))
    @Test fun `quiet fleet reads ALL QUIET`() = assertEquals(BoardStatus.ALL_QUIET, st())
    @Test fun `a busy seat reads WORKING`() = assertEquals(BoardStatus.WORKING, st(seatBusy = true))
    @Test fun `a busy session reads WORKING`() = assertEquals(BoardStatus.WORKING, st(sessBusy = true))
    @Test fun `intensity at 0_75 reads HEAVY LOAD`() = assertEquals(BoardStatus.HEAVY_LOAD, st(d = doc(host("a"), intensity = 0.75)))
    @Test fun `intensity below 0_75 is not heavy`() = assertEquals(BoardStatus.ALL_QUIET, st(d = doc(host("a"), intensity = 0.74)))
    @Test fun `forced intensity replaces the document intensity`() {
        assertEquals(BoardStatus.HEAVY_LOAD, st(d = doc(host("a"), intensity = 0.0), forced = 0.9))
        assertEquals(BoardStatus.ALL_QUIET, st(d = doc(host("a"), intensity = 0.9), forced = 0.1))
    }
    @Test fun `an unreachable host reads HOST DOWN`() =
        assertEquals(BoardStatus.HOST_DOWN, st(d = doc(host("rig", seat("r", SeatState.UNREACHABLE), reachable = false))))
    @Test fun `a stale feed reads NO SIGNAL`() = assertEquals(BoardStatus.NO_SIGNAL, st(known = false))
    @Test fun `attention reads NEEDS YOU`() = assertEquals(BoardStatus.NEEDS_YOU, st(attention = 1))

    // ---- precedence pairs ----

    @Test fun `NEEDS YOU beats NO SIGNAL`() = assertEquals(BoardStatus.NEEDS_YOU, st(d = null, known = false, attention = 2))
    @Test fun `NEEDS YOU beats HOST DOWN`() =
        assertEquals(BoardStatus.NEEDS_YOU, st(d = doc(host("x", seat("s", SeatState.UNREACHABLE), reachable = false)), attention = 1))
    @Test fun `NO SIGNAL beats HOST DOWN`() =
        assertEquals(BoardStatus.NO_SIGNAL, st(d = doc(host("x", seat("s", SeatState.UNREACHABLE), reachable = false)), known = false))
    @Test fun `HOST DOWN beats HEAVY LOAD`() =
        assertEquals(BoardStatus.HOST_DOWN, st(d = doc(host("x", seat("s", SeatState.UNREACHABLE), reachable = false), intensity = 0.95)))
    @Test fun `HEAVY LOAD beats WORKING`() =
        assertEquals(BoardStatus.HEAVY_LOAD, st(d = doc(host("a"), intensity = 0.9), seatBusy = true, sessBusy = true))

    // ---- off by design is not HOST DOWN ----

    @Test fun `a down bench host is not HOST DOWN`() {
        val d = doc(host("rig", seat("r", SeatState.UNREACHABLE), reachable = false, role = "bench"))
        assertEquals(BoardStatus.ALL_QUIET, st(d = d))
        assertFalse(BoardModel.hostDown(d))
        assertNull(BoardModel.downTag(d))
    }
    @Test fun `a down lifeline host is HOST DOWN`() =
        assertTrue(BoardModel.hostDown(doc(host("ut", seat("c", SeatState.UNREACHABLE), reachable = false, role = "lifeline"))))
    @Test fun `a partly serving unreachable host is degraded not down`() {
        val d = doc(host("x", seat("a"), reachable = false))
        // one lane SERVING: PARTIAL in hostLiveness, so not the ALARM tone
        assertFalse(BoardModel.hostDown(d))
    }

    @Test fun `down tag names one host or counts several`() {
        assertEquals("RIG DOWN", BoardModel.downTag(doc(host("rig", seat("r", SeatState.UNREACHABLE), reachable = false))))
        assertEquals("2 HOSTS DOWN", BoardModel.downTag(doc(
            host("a", seat("r", SeatState.UNREACHABLE), reachable = false),
            host("b", seat("r", SeatState.UNREACHABLE), reachable = false),
        )))
    }

    // ---- rows ----

    private val mixed = doc(
        host("mb", seat("worker", occupant = occ("q", display = "qwen4"), busy = true, rate = 56.4),
            seat("senior", SeatState.EMPTY, occupant = null, busy = null),
            seat("worker2", SeatState.LOADING, occupant = occ("i", short = "inkling2"), busy = null)),
        host("rig", seat("router", SeatState.UNREACHABLE, occupant = null, busy = null),
            reachable = false, role = "bench"),
        host("ut", seat("coder", occupant = occ("g", short = "/m/gemma12b.gguf"), busy = false, rate = 0.0)),
        host("dead", seat("x", SeatState.UNREACHABLE, occupant = occ("zz"), busy = null), reachable = false),
    )

    @Test fun `occupied and loading first in document order then down hosts then one empty bays row`() {
        val r = rows(mixed)
        assertEquals(listOf("mb/worker", "mb/worker2", "ut/coder", "rig/router", "dead/x"), r.take(5).map { it.key })
        val last = r.last()
        assertEquals(BoardRowKind.EMPTY_BAYS, last.kind)
        assertEquals("1 EMPTY BAY", last.model)
        assertEquals("senior", last.seatLabel)
        assertEquals(6, r.size)
    }

    @Test fun `empty bays are plural for many`() {
        val d = doc(host("a", seat("1", SeatState.EMPTY, null), seat("2", SeatState.EMPTY, null)))
        assertEquals("2 EMPTY BAYS", rows(d).single().model)
    }

    @Test fun `given words replace the counted empty bays wording and the row keeps its key and labels`() {
        val d = doc(host("a", seat("1", SeatState.EMPTY, null), seat("2", SeatState.EMPTY, null)))
        val r = BoardModel.buildRows(d, true, anchor, RateScale(), 9, BoardModel.emptyText(true)).single()
        assertEquals("LOAD MODEL", r.model)
        assertEquals("~empty", r.key)
        assertEquals("1 2", r.seatLabel)
        assertEquals("NO MODEL", BoardModel.emptyText(false))
    }

    @Test fun `model text is the display name upper cased basename cut to the cells`() {
        val r = rows(mixed).associateBy { it.key }
        assertEquals("QWEN4", r.getValue("mb/worker").model)
        assertEquals("INKLING2", r.getValue("mb/worker2").model)
        assertEquals("GEMMA12B", r.getValue("ut/coder").model)
        val long = doc(host("a", seat("s", occupant = occ("id", display = "ABCDEFGHIJKLMNOP"))))
        assertEquals(BoardModel.MODEL_CELLS, rows(long).single().model.length)
    }

    @Test fun `status squares and state words follow the seat`() {
        val r = rows(mixed).associateBy { it.key }
        assertEquals(BoardDot.CYAN, r.getValue("mb/worker").dot)
        assertEquals("SERVING", r.getValue("mb/worker").state)
        assertEquals(BoardDot.LOADING, r.getValue("mb/worker2").dot)
        assertEquals("LOADING", r.getValue("mb/worker2").state)
        assertEquals(BoardDot.GREY, r.getValue("ut/coder").dot)
        assertEquals(BoardDot.OFF, r.getValue("rig/router").dot)
        assertEquals("OFF", r.getValue("rig/router").state)
        assertEquals(BoardDot.RED, r.getValue("dead/x").dot)
        assertEquals("DOWN", r.getValue("dead/x").state)
        assertTrue(r.getValue("dead/x").down)
        assertFalse(r.getValue("rig/router").down)
    }

    @Test fun `a down host does not claim what it serves`() = assertEquals("", rows(mixed).first { it.key == "dead/x" }.model)

    @Test fun `unknown seat state reads question mark`() {
        val d = doc(host("a", seat("s", SeatState.UNKNOWN, occupant = null, busy = null)))
        val r = rows(d).single()
        assertEquals("?", r.state)
        assertEquals(BoardDot.UNKNOWN, r.dot)
        assertEquals("--", r.rate)
    }

    @Test fun `busy unknown is not drawn as idle`() {
        val d = doc(host("a", seat("s", busy = null, rate = 3.0)))
        assertEquals(BoardDot.UNKNOWN, rows(d).single().dot)
    }

    @Test fun `rate is the rounded decodes per second with a scaled bar`() {
        val r = rows(mixed).associateBy { it.key }
        assertEquals("56", r.getValue("mb/worker").rate)
        assertEquals(10, r.getValue("mb/worker").rateFill)   // first reading is the max so far
        assertEquals("0", r.getValue("ut/coder").rate)
        assertEquals(0, r.getValue("ut/coder").rateFill)
    }

    @Test fun `null rate is dashes and an empty hatched bar never zero`() {
        val d = doc(host("a", seat("s", rate = null)))
        val r = rows(d).single()
        assertEquals("--", r.rate)
        assertNull(r.rateFill)
    }

    @Test fun `a small rate on a fresh seat is scaled against 1_0 not itself`() {
        val sc = RateScale()
        assertEquals(5, sc.fill("k", 0.5))
        assertEquals(10, sc.fill("k", 1.0))
        assertEquals(5, sc.fill("k", 0.5))     // max stays 1.0
        assertEquals(10, sc.fill("k", 20.0))   // new high
        assertEquals(1, sc.fill("k", 0.5))     // 0.5/20 rounds to 0 but is above zero: one segment
        assertNull(sc.fill("k", null))
    }

    @Test fun `a stale seat is dim with a hatched square and no rate`() {
        val d = doc(host("a", seat("s", rate = 50.0, busy = true, ageS = 100.0)))
        val r = rows(d).single()
        assertTrue(r.dim)
        assertEquals(BoardDot.UNKNOWN, r.dot)
        assertEquals("--", r.rate)
        assertNull(r.rateFill)
    }

    @Test fun `an unknown feed makes every seat unknown but keeps the structure`() {
        val r = rows(mixed, known = false)
        assertEquals(mixed.hosts!!.sumOf { it.seats.size }, r.size)
        assertTrue(r.all { it.dim && it.dot == BoardDot.UNKNOWN && it.rate == "--" && it.rateFill == null })
        assertTrue(r.all { it.state == "NO DATA" })
    }

    @Test fun `no document gives no rows`() = assertEquals(emptyList<BoardRow>(), rows(null, known = false))

    @Test fun `more rows than fit end with a plus N more row`() {
        val seats = (1..8).map { seat("s$it") }.toTypedArray()
        val r = rows(doc(host("a", *seats)), max = 5)
        assertEquals(5, r.size)
        assertEquals(BoardRowKind.MORE, r.last().kind)
        assertEquals("+4 MORE", r.last().model)
        assertEquals(listOf("a/s1", "a/s2", "a/s3", "a/s4"), r.take(4).map { it.key })
    }

    @Test fun `the more row counts hidden bays not hidden rows`() {
        val d = doc(host("a", seat("s1"), seat("s2"), seat("s3"),
            seat("e1", SeatState.EMPTY, null), seat("e2", SeatState.EMPTY, null)))
        val r = rows(d, max = 3)
        assertEquals(listOf("a/s1", "a/s2"), r.take(2).map { it.key })
        assertEquals("+3 MORE", r.last().model)   // s3 plus the two empty bays
    }

    @Test fun `rows that exactly fit get no more row`() {
        val r = rows(doc(host("a", seat("s1"), seat("s2"))), max = 2)
        assertEquals(2, r.size)
        assertTrue(r.none { it.kind == BoardRowKind.MORE })
    }

    // ---- strip ----

    @Test fun `strip is null before any snapshot`() = assertNull(BoardModel.stripCounts(null, 5_000L))

    @Test fun `strip counts come from the cockpit lane split`() {
        val s = snap(sess("a", "attention"), sess("b", "busy"), sess("c", "busy"), sess("d", "celebrate"), sess("e", "idle"))
        assertEquals(StripCounts(1, 2, 1), BoardModel.stripCounts(s, 5_000L))
    }

    @Test fun `an empty snapshot counts zero not unknown`() = assertEquals(StripCounts(0, 0, 0), BoardModel.stripCounts(snap(), 5_000L))

    @Test fun `session lines are needs first then working capped at three with ages`() {
        val s = snap(sess("w1", "busy", ts = 99_000), sess("n1", "attention", ts = 30_000),
            sess("w2", "busy", ts = 98_000), sess("w3", "busy", ts = 97_000), sess("n2", "attention", ts = 20_000))
        val l = BoardModel.sessionLines(s, 100_000L)
        assertEquals(3, l.size)
        assertEquals(listOf("n1", "n2"), l.take(2).map { it.name })
        assertTrue(l[0].needs && l[1].needs)
        assertEquals("1m", l[0].age) // 70 s rounds to 1m
        assertEquals(emptyList<SessionLine>(), BoardModel.sessionLines(null, 1L))
    }

    // ---- usage ----

    private fun lim(label: String?, used: Double?, resets: Long? = null, window: Long? = null) =
        CockpitUsageLimit("k", label, used, "resets soon", resets, window)

    @Test fun `no usage is null so the view can hatch`() = assertNull(BoardModel.usageRows(null, 0L))

    @Test fun `usage rows carry percent level and detail`() {
        val u = BoardModel.usageRows(CockpitUsage(listOf(lim("week all", 0.71), lim("fable", 0.8), lim("x", 0.95)), false, null), 0L)!!
        assertEquals("71%", u[0].pct)
        assertEquals(UsageLevel.NORMAL, u[0].level)
        assertEquals(UsageLevel.WARN, u[1].level)
        assertEquals(UsageLevel.CRIT, u[2].level)
        assertEquals("WEEK ALL", u[0].label)
        assertEquals("resets soon", u[0].detail)
        assertEquals(0.71, u[0].fraction!!, 1e-9)
    }

    @Test fun `stale usage and unreadable limits are dashes never zero`() {
        val stale = BoardModel.usageRows(CockpitUsage(listOf(lim("a", 0.5)), true, null), 0L)!!
        assertEquals("--", stale[0].pct); assertNull(stale[0].fraction); assertNull(stale[0].pace)
        val bad = BoardModel.usageRows(CockpitUsage(listOf(lim("a", null)), false, null), 0L)!!
        assertEquals("--", bad[0].pct); assertNull(bad[0].fraction)
        val err = BoardModel.usageRows(CockpitUsage(listOf(lim("a", 0.5)), false, "boom"), 0L)!!
        assertEquals("--", err[0].pct)
    }

    @Test fun `pace only when the cockpit pace helper has an answer`() {
        val withPace = BoardModel.usageRows(CockpitUsage(listOf(lim("a", 0.5, resets = 150, window = 200)), false, null), 100L)!!
        assertEquals(0.75, withPace[0].pace!!, 1e-9)
        val without = BoardModel.usageRows(CockpitUsage(listOf(lim("a", 0.5)), false, null), 100L)!!
        assertNull(without[0].pace)
    }

    // ---- clock and layout ----

    @Test fun `clock text is HH MM in the zone`() {
        val utc = TimeZone.getTimeZone("UTC")
        assertEquals("00:00", BoardModel.clockText(0L, utc))
        assertEquals("23:38", BoardModel.clockText((23 * 60 + 38) * 60_000L + 5_000, utc))
        assertEquals("05:30", BoardModel.clockText(0L, TimeZone.getTimeZone("GMT+05:30")))
    }

    @Test fun `rows that fit at 960 by 480`() {
        assertEquals(6, BoardLayout.maxRows(480f, ambient = false))
        assertEquals(6, BoardLayout.maxRows(480f, ambient = true))
        assertEquals(1, BoardLayout.maxRows(50f, ambient = false))
    }

    // ---- round 2: stale rate, load tag ----

    @Test fun `a stale seat with a zero rate reads dashes not zero`() {
        val d = doc(host("a", seat("s", rate = 0.0, busy = false, ageS = 100.0)))
        val r = rows(d).single()
        assertTrue(r.dim)
        assertEquals("--", r.rate)
        assertNull(r.rateFill)
    }

    private fun act(h: FleetHost, i: Double?) = h.copy(activity = FleetActivity(null, null, null, null, i))

    @Test fun `load tag names the busiest host and its percent`() {
        val d = doc(act(host("a", label = "Utility"), 0.4), act(host("mb", label = "Gpu-host"), 1.0))
        assertEquals("GPU-HOST 100%", BoardModel.loadTag(d, BoardStatus.HEAVY_LOAD))
        assertEquals("GPU-HOST 100%", BoardModel.loadTag(d, BoardStatus.WORKING))
    }

    @Test fun `load tag rounds the percent`() =
        assertEquals("A 57%", BoardModel.loadTag(doc(act(host("a"), 0.566)), BoardStatus.WORKING))

    @Test fun `no load tag without a host intensity above zero`() {
        assertNull(BoardModel.loadTag(doc(host("a")), BoardStatus.WORKING))
        assertNull(BoardModel.loadTag(doc(act(host("a"), null)), BoardStatus.HEAVY_LOAD))
        assertNull(BoardModel.loadTag(doc(act(host("a"), 0.0)), BoardStatus.WORKING))
        assertNull(BoardModel.loadTag(null, BoardStatus.WORKING))
    }

    @Test fun `load tag only for HEAVY LOAD and WORKING`() {
        val d = doc(act(host("a"), 0.9))
        for (s in listOf(BoardStatus.NEEDS_YOU, BoardStatus.NO_SIGNAL, BoardStatus.HOST_DOWN, BoardStatus.ALL_QUIET))
            assertNull(s.name, BoardModel.loadTag(d, s))
    }
}
