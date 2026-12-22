package app.inferscreen.owner

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetOccupant
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.FleetStaleInfo
import app.inferscreen.model.FleetThermals
import app.inferscreen.model.SeatState
import app.inferscreen.model.ThermalStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L

private fun seat(id: String = "s", occ: String? = null) = FleetSeat(
    id = id, label = id, port = null, state = SeatState.SERVING, httpOk = true, ready = null,
    readyGate = null, reason = null,
    occupant = occ?.let { FleetOccupant(null, null, it, emptyList()) },
    busy = null, busySlots = null, slots = null, decodesPerS = null, windowS = null,
    requestsProcessing = null, requestsDeferred = null, tasksDelta = null, checkedAtEpoch = null, ageS = null,
)

private fun host(
    id: String, up: Boolean = true, thermal: ThermalStatus? = null, seats: List<FleetSeat> = emptyList(),
    role: String? = null,
) = FleetHost(
    id = id, label = id.uppercase(), addr = null, role = role, reachable = up, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null,
    thermals = thermal?.let { FleetThermals(true, it, null, null, null, null, null, null, null) },
    seats = seats, aux = emptyList(),
)

/** Documents polled every 60 s so one document per minute is "fresh". */
private fun doc(
    epoch: Long?, vararg hosts: FleetHost, intensity: Double? = 0.1, stale: Boolean = false,
) = FleetDoc(
    schema = null, generatedAtEpoch = epoch, pollIntervalS = 60.0, intensity = intensity, tier = null,
    hosts = hosts.toList(), warnings = emptyList(), relay = null,
    stale = if (stale) FleetStaleInfo(true, null, null) else null,
)

class AwayLedgerTest {
    private fun ledger(): AwayLedger = AwayLedger().also { it.start(0L) }

    @Test
    fun `a host that went down and came back shows WAS DOWN with its minutes`() {
        val l = ledger()
        l.onDoc(doc(1, host("a")), 0)
        l.onDoc(doc(2, host("a", up = false)), 1 * MIN)
        for (i in 2..5) l.onDoc(doc(i + 1L, host("a", up = false)), i * MIN)
        l.onDoc(doc(7, host("a")), 7 * MIN) // down 1..7 = 6 min
        l.onDoc(doc(8, host("a")), 8 * MIN)
        val d = l.close(9 * MIN)!!
        assertEquals(1, d.hosts.size)
        val h = d.hosts[0]
        assertEquals(6, h.minutesDown)
        assertFalse(h.downNow)
        assertEquals("WAS DOWN 6M", AwayDigestFormat.tags(h)[0].text)
        assertEquals(TagKind.WAS_DOWN, AwayDigestFormat.tags(h)[0].kind)
    }

    @Test
    fun `a host still down at close shows DOWN with its minutes`() {
        val l = ledger()
        l.onDoc(doc(1, host("a")), 0)
        var e = 2L
        for (t in 1..14) l.onDoc(doc(e++, host("a", up = false)), t * MIN)
        val d = l.close(15 * MIN)!!
        val h = d.hosts.single()
        assertTrue(h.downNow)
        assertEquals(14, h.minutesDown)
        assertEquals("DOWN 14M", AwayDigestFormat.tags(h)[0].text)
    }

    @Test
    fun `a seat occupant change is a swap first to last, and a blank in between is not one`() {
        val l = ledger()
        l.onDoc(doc(1, host("a", seats = listOf(seat("s1", "GEMMA"), seat("s2", "QWEN")))), 0)
        l.onDoc(doc(2, host("a", seats = listOf(seat("s1", null), seat("s2", "GLM")))), MIN)
        l.onDoc(doc(3, host("a", seats = listOf(seat("s1", "GEMMA"), seat("s2", "LLAMA")))), 2 * MIN)
        val h = l.close(3 * MIN)!!.hosts.single()
        assertEquals(listOf(SeatSwap("s2", "QWEN", "LLAMA")), h.swaps)
        assertEquals("SWAP LLAMA", AwayDigestFormat.tags(h)[0].text)
    }

    @Test
    fun `thermal peak keeps only HOT or CRITICAL and the worst`() {
        val l = ledger()
        l.onDoc(doc(1, host("a", thermal = ThermalStatus.WARM), host("b", thermal = ThermalStatus.WARM)), 0)
        l.onDoc(doc(2, host("a", thermal = ThermalStatus.CRITICAL)), MIN)
        l.onDoc(doc(3, host("a", thermal = ThermalStatus.HOT)), 2 * MIN)
        val d = l.close(3 * MIN)!!
        assertEquals(listOf("a"), d.hosts.map { it.id })
        assertEquals(ThermalStatus.CRITICAL, d.hosts[0].thermalPeak)
    }

    @Test
    fun `storm minutes use the weather hysteresis`() {
        val l = ledger()
        l.onDoc(doc(1, host("a"), intensity = 0.2), 0)
        l.onDoc(doc(2, host("a"), intensity = 0.75), 1 * MIN) // enter storm
        l.onDoc(doc(3, host("a"), intensity = 0.65), 2 * MIN) // above LEAVE 0.60: still storm
        l.onDoc(doc(4, host("a"), intensity = 0.65), 3 * MIN)
        l.onDoc(doc(5, host("a"), intensity = 0.5), 4 * MIN)  // leaves
        val d = l.close(5 * MIN)!!
        assertEquals(3L * MIN, d.stormMs)
        assertEquals("AWAY 5M · STORM 3M", AwayDigestFormat.caption(d))
    }

    @Test
    fun `a gap beyond three poll intervals is no data and invents no down time`() {
        val l = ledger()
        l.onDoc(doc(1, host("a")), 0)
        l.onDoc(doc(2, host("a", up = false)), 10 * MIN) // 10 min gap: no data, not down
        l.onDoc(doc(3, host("a")), 11 * MIN)
        val d = l.close(12 * MIN)!!
        assertEquals(10L * MIN, d.noDataMs)
        assertEquals(1, d.hosts.single().minutesDown)
        assertTrue(AwayDigestFormat.caption(d).contains("NO DATA 10M"))
    }

    @Test
    fun `a stale document counts as no data`() {
        val l = ledger()
        l.onDoc(doc(1, host("a")), 0)
        l.onDoc(doc(2, host("a", up = false), stale = true), MIN)
        l.onDoc(doc(3, host("a"), stale = true), 2 * MIN)
        val d = l.close(3 * MIN)!!
        assertEquals(2L * MIN, d.noDataMs)
        assertTrue(d.hosts.isEmpty())
    }

    @Test
    fun `a duplicate epoch is ignored`() {
        val l = ledger()
        l.onDoc(doc(1, host("a")), 0)
        l.onDoc(doc(2, host("a", up = false)), MIN)
        l.onDoc(doc(2, host("a")), 2 * MIN) // same epoch, different content: ignored
        val h = l.close(3 * MIN)!!.hosts.single()
        assertEquals(2, h.minutesDown)
        assertTrue(h.downNow)
    }

    @Test
    fun `documents are ignored while closed and the ledger is bounded by host`() {
        val l = AwayLedger()
        l.onDoc(doc(1, host("a", up = false)), 0)
        assertFalse(l.isOpen)
        assertNull(l.close(MIN))
        l.start(10 * MIN)
        assertFalse(l.start(11 * MIN)) // already open: keeps the first start
        for (i in 1..500) l.onDoc(doc(i.toLong(), host("a")), 10 * MIN + i * 1000L)
        assertNotNull(l.close(20 * MIN))
        assertFalse(l.isOpen)
    }

    @Test
    fun `discard drops the ledger`() {
        val l = ledger()
        assertTrue(l.discard())
        assertFalse(l.discard())
        assertNull(l.close(MIN))
    }

    @Test
    fun `no usable document gives the no-data caption`() {
        val l = ledger()
        val d = l.close(130 * MIN)!!
        assertEquals("NO DATA WHILE AWAY", AwayDigestFormat.caption(d))
    }

    @Test
    fun `caption strings`() {
        val quiet = AwayDigest(134 * MIN, 0, 0, 5, emptyList())
        assertEquals("AWAY 2H 14M · ALL QUIET", AwayDigestFormat.caption(quiet))
        val storm = AwayDigest(134 * MIN, 23 * MIN, 0, 5, emptyList())
        assertEquals("AWAY 2H 14M · STORM 23M", AwayDigestFormat.caption(storm))
        val three = List(3) { HostDigest("h$it", "H$it", 1, false, emptyList(), null) }
        assertEquals("AWAY 2H 14M \u00B7 3 CHANGED", AwayDigestFormat.caption(quiet.copy(hosts = three)))
        assertEquals("AWAY 2H 14M \u00B7 3 CHANGED \u00B7 STORM 23M \u00B7 NO DATA 5M",
            AwayDigestFormat.caption(storm.copy(hosts = three, noDataMs = 5 * MIN)))
        assertEquals("NO DATA WHILE AWAY", AwayDigestFormat.caption(AwayDigest(5 * MIN, 0, 5 * MIN, 0, emptyList())))
        assertEquals("AWAY ?", AwayDigestFormat.caption(AwayDigest.UNKNOWN))
        assertTrue(AwayDigestFormat.caption(storm.copy(sim = true)).contains("SIM"))
    }

    @Test
    fun `ALL QUIET only with no changed host and no storm`() {
        val h = listOf(HostDigest("a", "A", 1, false, emptyList(), null))
        assertFalse(AwayDigestFormat.caption(AwayDigest(10 * MIN, 0, 0, 3, h)).contains("ALL QUIET"))
        assertFalse(AwayDigestFormat.caption(AwayDigest(10 * MIN, 4 * MIN, 0, 3, emptyList())).contains("ALL QUIET"))
        assertTrue(AwayDigestFormat.caption(AwayDigest(10 * MIN, 0, 0, 3, emptyList())).contains("ALL QUIET"))
    }

    @Test
    fun `tags are most severe first and at most two lines`() {
        val all = HostDigest("a", "A", 5, true, listOf(SeatSwap("s", "X", "Y")), ThermalStatus.CRITICAL)
        assertEquals(listOf("DOWN 5M", "CRIT"), AwayDigestFormat.tags(all).map { it.text })
        val was = HostDigest("a", "A", 5, false, listOf(SeatSwap("s", "X", "Y")), ThermalStatus.HOT)
        assertEquals(listOf("WAS DOWN 5M", "HOT"), AwayDigestFormat.tags(was).map { it.text })
        val swapHot = HostDigest("a", "A", 0, false, listOf(SeatSwap("s", "X", "y")), ThermalStatus.HOT)
        assertEquals(listOf("HOT", "SWAP Y"), AwayDigestFormat.tags(swapHot).map { it.text })
    }

    @Test
    fun `fade timeline holds ten seconds then fades over one`() {
        assertEquals(1f, AwayDigestFormat.alpha(9_999), 0f)
        assertEquals(0.5f, AwayDigestFormat.alpha(10_500), 0.001f)
        assertEquals(0f, AwayDigestFormat.alpha(11_000), 0f)
    }

    @Test
    fun `demo digest is labelled SIM and built on the current hosts`() {
        val hosts = listOf(host("a"), host("b"), host("c", seats = listOf(seat("s", "NOW"))))
        val d = AwayDigestFormat.demo(hosts)
        assertTrue(d.sim)
        assertTrue(AwayDigestFormat.caption(d).contains("SIM"))
        assertEquals(listOf("DOWN 14M"), AwayDigestFormat.tags(d.hosts[0]).map { it.text })
        assertEquals(listOf("WAS DOWN 6M"), AwayDigestFormat.tags(d.hosts[1]).map { it.text })
        assertEquals(listOf("SWAP NOW"), AwayDigestFormat.tags(d.hosts[2]).map { it.text })
        assertEquals(1, AwayDigestFormat.demo(hosts.take(1)).hosts.size)
    }

    private fun change(state: OwnerPresenceTracker.State, arrival: Boolean = false, awayMs: Long = 0L) =
        OwnerPresenceTracker.Change(state, -60, 3, arrival, awayMs)

    @Test
    fun `tracker AWAY opens, qualifying arrival gives the digest`() {
        val l = AwayLedger()
        assertEquals(AwayLedger.Outcome.OPENED to null, l.onOwnerChange(change(OwnerPresenceTracker.State.AWAY), 0))
        l.onDoc(doc(100, host("a")), 0)
        for (t in 1..12) l.onDoc(doc(t.toLong(), host("a", up = false)), t * MIN)
        val (o, d) = l.onOwnerChange(change(OwnerPresenceTracker.State.NEAR, true, 12 * MIN), 12 * MIN)
        assertEquals(AwayLedger.Outcome.DIGEST, o)
        assertTrue(d!!.hosts.single().downNow)
        assertFalse(l.isOpen)
    }

    @Test
    fun `a non-qualifying NEAR discards the ledger and shows nothing`() {
        val l = AwayLedger()
        l.onOwnerChange(change(OwnerPresenceTracker.State.AWAY), 0)
        val (o, d) = l.onOwnerChange(change(OwnerPresenceTracker.State.NEAR, false, 5 * MIN), 5 * MIN)
        assertEquals(AwayLedger.Outcome.DISCARDED, o)
        assertNull(d)
        assertFalse(l.isOpen)
    }

    @Test
    fun `app start NEAR from UNKNOWN never opens or shows a ledger`() {
        val l = AwayLedger()
        val (o, d) = l.onOwnerChange(change(OwnerPresenceTracker.State.NEAR), 0)
        assertEquals(AwayLedger.Outcome.NONE, o)
        assertNull(d)
        assertFalse(l.isOpen)
    }

    // ---- baseline rules: only changes since departure are news ----

    private fun tagsOf(d: AwayDigest, id: String = "a") = d.hosts.firstOrNull { it.id == id }
        ?.let { h -> AwayDigestFormat.tags(h).map { it.text } }

    private fun run(vararg ups: Boolean, role: String? = null): AwayDigest {
        val l = ledger()
        ups.forEachIndexed { i, up -> l.onDoc(doc(i + 1L, host("a", up = up, role = role)), i * MIN) }
        return l.close(ups.size * MIN)!!
    }

    @Test
    fun `up at baseline, down, still down gives DOWN with the latest episode minutes`() {
        assertEquals(listOf("DOWN 3M"), tagsOf(run(true, false, false, false)))
    }

    @Test
    fun `up at baseline, down, up now gives WAS DOWN with the total`() {
        assertEquals(listOf("WAS DOWN 2M"), tagsOf(run(true, false, false, true, true)))
    }

    @Test
    fun `down at baseline, up now gives BACK UP`() {
        assertEquals(listOf("BACK UP"), tagsOf(run(false, false, true, true)))
    }

    @Test
    fun `down at baseline and still down never up gives no tag`() {
        val d = run(false, false, false, false)
        assertNull(tagsOf(d))
        assertTrue(d.hosts.isEmpty())
    }

    @Test
    fun `down at baseline, up, down again gives DOWN from the latest down`() {
        // down 0..2 (baseline, not counted), up 2..3, down again 3..5
        assertEquals(listOf("DOWN 2M"), tagsOf(run(false, false, true, false, false)))
    }

    @Test
    fun `down at baseline, up, down, up gives WAS DOWN for the counted episode only`() {
        assertEquals(listOf("WAS DOWN 1M"), tagsOf(run(false, true, false, true, true)))
    }

    @Test
    fun `a host first seen after the baseline uses its own first document as baseline`() {
        val l = ledger()
        l.onDoc(doc(1, host("a")), 0)
        l.onDoc(doc(2, host("a"), host("b", up = false)), MIN) // b appears already down: its baseline
        l.onDoc(doc(3, host("a"), host("b", up = false)), 2 * MIN)
        val d = l.close(3 * MIN)!!
        assertNull(tagsOf(d, "b"))
        val l2 = ledger()
        l2.onDoc(doc(1, host("a")), 0)
        l2.onDoc(doc(2, host("a"), host("b")), MIN)
        l2.onDoc(doc(3, host("a"), host("b", up = false)), 2 * MIN)
        assertEquals(listOf("DOWN 1M"), tagsOf(l2.close(3 * MIN)!!, "b"))
    }

    @Test
    fun `an expected-absent host that is unreachable never tags`() {
        assertNull(tagsOf(run(true, false, false, true, false, role = "bench")))
        assertTrue(run(true, false, false, role = "bench").hosts.isEmpty())
    }

    @Test
    fun `BACK UP ranks just below WAS DOWN and above HOT`() {
        val h = HostDigest("a", "A", 0, false, emptyList(), ThermalStatus.HOT, backUp = true)
        assertEquals(listOf("BACK UP", "HOT"), AwayDigestFormat.tags(h).map { it.text })
        val w = HostDigest("a", "A", 3, false, emptyList(), null, backUp = true)
        assertEquals(listOf("WAS DOWN 3M", "BACK UP"), AwayDigestFormat.tags(w).map { it.text })
    }
}
