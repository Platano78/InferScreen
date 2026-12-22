package app.inferscreen.ui.cockpit

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.ElapsedClock
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetDocParser
import app.inferscreen.net.cockpit.DeviceInfoProtocol.MbSwitching
import app.inferscreen.net.cockpit.DeviceInfoProtocol.RouterState
import app.inferscreen.ui.board.RateScale
import app.inferscreen.ui.cockpit.DeckLogic.CellTone
import app.inferscreen.ui.cockpit.DeckLogic.Feed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The DECK page's ON AIR band: every cell is derived here from the fleet document and the router
 *  block, so every state has a test and no cell can show a number the app does not have. */
class DeckLogicTest {

    private val anchor = AgeAnchor(ElapsedClock { 0L }, 0L)
    private val limit = 32.0

    private fun doc(json: String): FleetDoc = FleetDocParser.parse(json)

    private fun hostJson(id: String, role: String, seats: String, reachable: Boolean = true, leaf: String = "null") =
        """{"id":"$id","label":"$id","role":"$role","reachable":$reachable,"age_s":1,"leaf":$leaf,
            "commands":{"flip":[],"summon":[],"dismiss":false},"seats":[$seats],"aux":[]}"""

    private fun docOf(vararg hosts: String, extra: String = ""): FleetDoc =
        doc("""{"schema":"fleet-state/1","poll_interval_s":8,"hosts":[${hosts.joinToString(",")}]$extra}""")

    private fun seat(
        id: String,
        state: String,
        occ: String? = null,
        busy: String = "null",
        slots: String = "null",
        busySlots: String = "null",
        rate: String = "null",
        age: String = "1",
    ): String {
        val occupant = if (occ == null) "null" else """{"id":"$occ","short":"$occ","short_display":"${occ.uppercase()}"}"""
        return """{"id":"$id","label":"$id","port":8081,"state":"$state","occupant":$occupant,"busy":$busy,
            "busy_slots":$busySlots,"slots":$slots,"decodes_per_s":$rate,"age_s":$age}"""
    }

    private fun mb(vararg seats: String) = hostJson("gpu-host", "primary", seats.joinToString(","))
    private fun util(vararg seats: String) = hostJson("server", "lifeline", seats.joinToString(","))

    private fun cells(
        fleet: FleetDoc?,
        router: RouterState? = null,
        switching: MbSwitching? = null,
        feed: Feed = Feed.OK,
        scale: RateScale = RateScale(),
    ) = DeckLogic.bandCells(fleet, router, switching, feed, anchor, limit, scale)

    private val rigLoaded = RouterState(available = true, loaded = "qwen4", loading = null, count = 5, error = null, ids = listOf("qwen4"))

    // ---- seats, every state ---------------------------------------------------------------

    @Test
    fun `a serving seat shows its occupant and the SERVING word on the ON_AIR tone`() {
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4")))).first()
        assertEquals("GPU-HOST worker", c.label)
        assertEquals("QWEN4", c.title)
        assertEquals("SERVING", c.stateWord)
        assertEquals(CellTone.ON_AIR, c.tone)
        assertFalse(c.hatched)
    }

    @Test
    fun `an empty seat reads EMPTY on the EMPTY tone and is not hatched`() {
        val c = cells(docOf(mb(seat("worker", "empty")))).first()
        assertEquals("EMPTY", c.title)
        assertEquals(CellTone.EMPTY, c.tone)
        assertFalse(c.hatched)
    }

    @Test
    fun `a loading seat reads LOADING on the LOADING tone`() {
        val c = cells(docOf(mb(seat("worker", "loading")))).first()
        assertEquals("LOADING", c.stateWord)
        assertEquals(CellTone.LOADING, c.tone)
    }

    @Test
    fun `an unreachable seat is unknown, hatched, and says UNREACHABLE`() {
        val c = cells(docOf(mb(seat("worker", "unreachable", "qwen4")))).first()
        assertEquals("?", c.title)
        assertEquals("UNREACHABLE", c.stateWord)
        assertEquals(CellTone.UNKNOWN, c.tone)
        assertTrue(c.hatched)
        assertNull(c.rateText)
    }

    @Test
    fun `a serving seat whose reading is older than the stale limit is unknown and says STALE`() {
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4", age = "999")))).first()
        assertEquals("?", c.title)
        assertEquals("STALE", c.stateWord)
        assertTrue(c.hatched)
    }

    @Test
    fun `an unrecognised seat state is unknown, never EMPTY or zero`() {
        val c = cells(docOf(mb(seat("worker", "wibble")))).first()
        assertEquals("?", c.title)
        assertTrue(c.hatched)
    }

    @Test
    fun `a serving seat with no occupant name still reads as a question, not an empty seat`() {
        val c = cells(docOf(mb(seat("worker", "serving")))).first()
        assertTrue(c.title == "--" || c.title == "?")
        assertEquals(CellTone.ON_AIR, c.tone)
    }

    // ---- rate and busy --------------------------------------------------------------------

    @Test
    fun `a decode rate shows rounded as dec per s with a bar`() {
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4", rate = "55.6")))).first()
        assertEquals("56 dec/s", c.rateText)
        assertNotNull(c.rateSegments)
    }

    @Test
    fun `a null decode rate shows no rate text and no bar, never zero`() {
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4", rate = "null")))).first()
        assertNull(c.rateText)
        assertNull(c.rateSegments)
    }

    @Test
    fun `slots known show N of M busy`() {
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4", busy = "true", busySlots = "2", slots = "4")))).first()
        assertEquals("2/4 busy", c.busyText)
    }

    @Test
    fun `an idle seat with slots known says 0 of M busy`() {
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4", busy = "false", busySlots = "0", slots = "1")))).first()
        assertEquals("0/1 busy", c.busyText)
    }

    @Test
    fun `busy null on a serving seat says busy question mark, never idle`() {
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4", busy = "null")))).first()
        assertEquals("busy ?", c.busyText)
    }

    @Test
    fun `the rate bar scale is the seat's own session maximum`() {
        val scale = RateScale()
        cells(docOf(mb(seat("worker", "serving", "qwen4", rate = "100"))), scale = scale)
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4", rate = "50"))), scale = scale).first()
        assertEquals(5, c.rateSegments)
    }

    // ---- order and hosts ------------------------------------------------------------------

    @Test
    fun `the GPU host seats follow MbPageLogic order, then the rig, then other hosts' seats`() {
        val fleet = docOf(
            mb(seat("worker2", "empty"), seat("senior", "serving", "flash"), seat("worker", "serving", "qwen4")),
            util(seat("coder", "serving", "gemma12b")),
        )
        val c = cells(fleet, router = rigLoaded)
        assertEquals(
            listOf("worker", "senior", "worker2", "rig", "server:coder"),
            c.map { it.key.removePrefix("gpu-host:") },
        )
    }

    @Test
    fun `the router host's own seat is folded into the RIG cell, not a second cell`() {
        val fleet = docOf(
            mb(seat("worker", "serving", "qwen4")),
            hostJson("router-5080", "bench", seat("router", "serving", "qwen4", busy = "true", busySlots = "1", slots = "2", rate = "66")),
        )
        val c = cells(fleet, router = rigLoaded)
        assertEquals(2, c.size)
        val rig = c.last()
        assertEquals("RIG", rig.label)
        assertEquals("66 dec/s", rig.rateText)
        assertEquals("1/2 busy", rig.busyText)
    }

    @Test
    fun `a host with no seats adds no cell`() {
        val fleet = docOf(mb(seat("worker", "empty")), hostJson("laptop", "agent-host", ""))
        assertEquals(2, cells(fleet, router = rigLoaded).size)
    }

    // ---- rig ------------------------------------------------------------------------------

    @Test
    fun `rig loaded shows the model name on the ON_AIR tone`() {
        val rig = cells(docOf(mb()), router = rigLoaded).last()
        assertEquals("QWEN4", rig.title)
        assertEquals(CellTone.ON_AIR, rig.tone)
    }

    @Test
    fun `rig loading shows LOADING and the model name`() {
        val r = rigLoaded.copy(loaded = null, loading = "qwen4")
        val rig = cells(docOf(mb()), router = r).last()
        assertEquals("LOADING QWEN4", rig.title)
        assertEquals(CellTone.LOADING, rig.tone)
    }

    @Test
    fun `rig up with nothing loaded shows NO MODEL`() {
        val r = rigLoaded.copy(loaded = null)
        val rig = cells(docOf(mb()), router = r).last()
        assertEquals("NO MODEL", rig.title)
        assertEquals(CellTone.EMPTY, rig.tone)
    }

    @Test
    fun `rig unavailable shows UNREACHABLE and never OFF BY DESIGN`() {
        val r = rigLoaded.copy(available = false, loaded = null, error = "refused")
        val rig = cells(docOf(mb()), router = r).last()
        assertEquals("UNREACHABLE", rig.title)
        assertEquals(CellTone.DOWN, rig.tone)
        assertFalse(rig.title.contains("DESIGN"))
        assertFalse(rig.stateWord.contains("DESIGN"))
    }

    @Test
    fun `a missing router block is unknown and hatched`() {
        val rig = cells(docOf(mb()), router = null).last()
        assertEquals("?", rig.title)
        assertTrue(rig.hatched)
    }

    // ---- feed failures --------------------------------------------------------------------

    @Test
    fun `a failed poll turns every cell unknown and hatched, rig included`() {
        val fleet = docOf(mb(seat("worker", "serving", "qwen4", rate = "50")), util(seat("coder", "serving", "g")))
        val c = cells(fleet, router = rigLoaded, feed = Feed.FAILED)
        assertEquals(3, c.size)
        for (cell in c) {
            assertEquals("?", cell.title)
            assertTrue(cell.hatched)
            assertNull(cell.rateText)
            assertNull(cell.busyText)
        }
        assertEquals("NO FEED", c.first().stateWord)
    }

    @Test
    fun `a stale document turns every cell unknown and hatched`() {
        val fleet = docOf(
            mb(seat("worker", "serving", "qwen4")),
            extra = ""","stale":{"refresh_failed":true,"last_good_epoch":1,"age_s":120}""",
        )
        assertNotNull(fleet.stale)
        val c = cells(fleet, router = rigLoaded)
        for (cell in c) assertTrue(cell.hatched)
        assertEquals("FEED STALE", c.first().stateWord)
    }

    @Test
    fun `no document yet is one waiting cell, not an empty band`() {
        val c = cells(null, feed = Feed.NEVER)
        assertEquals(1, c.size)
        assertEquals("?", c.first().title)
        assertTrue(c.first().hatched)
        assertEquals("WAITING", c.first().stateWord)
    }

    @Test
    fun `a poll that answered with no fleet document is one hatched cell that says so`() {
        val c = cells(null, feed = Feed.OK)
        assertEquals(1, c.size)
        assertEquals("NO FLEET DATA", c.first().stateWord)
        assertTrue(c.first().hatched)
    }

    // ---- flipping -------------------------------------------------------------------------

    @Test
    fun `elapsed text is m ss`() {
        assertEquals("0:00", DeckLogic.elapsedText(0L))
        assertEquals("0:09", DeckLogic.elapsedText(9_999L))
        assertEquals("0:42", DeckLogic.elapsedText(42_000L))
        assertEquals("1:05", DeckLogic.elapsedText(65_000L))
        assertEquals("12:00", DeckLogic.elapsedText(720_000L))
    }

    @Test
    fun `unknown elapsed is a hatched placeholder, never zero`() {
        assertEquals("?:??", DeckLogic.elapsedText(null))
    }

    @Test
    fun `flip text names the target and the elapsed time, no percent`() {
        val sw = MbSwitching(id = "mb.profile.prod", target = "prod", phase = "loading", elapsedMs = 42_000L, budgetMs = 90_000L)
        val text = DeckLogic.flipText(sw)
        assertEquals("FLIPPING PROD 0:42", text)
        assertFalse(text.contains("%"))
    }

    @Test
    fun `flip text with no target falls back to the action id tail`() {
        val sw = MbSwitching(id = "mb.profile.pair", target = null, phase = null, elapsedMs = 5_000L, budgetMs = null)
        assertEquals("FLIPPING PAIR 0:05", DeckLogic.flipText(sw))
    }

    @Test
    fun `flip text with neither target nor id says a question mark`() {
        val sw = MbSwitching(id = null, target = null, phase = null, elapsedMs = null, budgetMs = null)
        assertEquals("FLIPPING ? ?:??", DeckLogic.flipText(sw))
    }

    @Test
    fun `a flip puts its text on every loading the GPU host seat`() {
        val fleet = docOf(
            mb(seat("worker", "loading"), seat("senior", "serving", "flash"), seat("worker2", "loading")),
        )
        val sw = MbSwitching("mb.profile.prod", "prod", "loading", 42_000L, 90_000L)
        val c = cells(fleet, router = rigLoaded, switching = sw)
        assertEquals("FLIPPING PROD 0:42", c[0].flipText)
        assertNull(c[1].flipText)
        assertEquals("FLIPPING PROD 0:42", c[2].flipText)
    }

    @Test
    fun `a flip with no loading seat goes on the band's left end`() {
        val fleet = docOf(mb(seat("worker", "serving", "qwen4"), seat("senior", "serving", "flash")))
        val sw = MbSwitching("mb.profile.prod", "prod", "starting", 3_000L, 90_000L)
        val c = cells(fleet, router = rigLoaded, switching = sw)
        assertEquals("FLIPPING PROD 0:03", c[0].flipText)
        assertNull(c[1].flipText)
        assertNull(c.last().flipText)
    }

    @Test
    fun `no flip means no flip text anywhere`() {
        val c = cells(docOf(mb(seat("worker", "serving", "qwen4"))), router = rigLoaded)
        assertTrue(c.all { it.flipText == null })
    }

    @Test
    fun `a flip is not shown over a failed poll, the band is unknown`() {
        val fleet = docOf(mb(seat("worker", "loading")))
        val sw = MbSwitching("mb.profile.prod", "prod", "loading", 42_000L, 90_000L)
        val c = cells(fleet, router = rigLoaded, switching = sw, feed = Feed.FAILED)
        assertTrue(c.all { it.flipText == null })
    }

    // ---- compact controls and arm wording -------------------------------------------------

    @Test
    fun `compact label shows the verb at rest`() {
        assertEquals("SUMMON", DeckLogic.compactLabel("SUMMON", pending = false, latched = false, blocked = false))
    }

    @Test
    fun `compact label is TAP AGAIN while armed`() {
        assertEquals("TAP AGAIN", DeckLogic.compactLabel("SUMMON", pending = true, latched = false, blocked = false))
    }

    @Test
    fun `compact label is SENT once latched`() {
        assertEquals("SENT", DeckLogic.compactLabel("STOP", pending = false, latched = true, blocked = false))
    }

    @Test
    fun `compact label is the refusal word while voice is live, over every other state`() {
        assertEquals(MbFlipGuard.REFUSAL_REASON, DeckLogic.compactLabel("STOP", pending = true, latched = true, blocked = true))
    }

    @Test
    fun `the one arm wording is TAP AGAIN, replacing the old CONFIRM question`() {
        assertEquals("TAP AGAIN", DeckLogic.armWording("CONFIRM?"))
        assertEquals("RUNNING", DeckLogic.armWording("RUNNING"))
    }

    @Test
    fun `the tabs are GPU-HOST RIG COMPOSE in that order`() {
        assertEquals(listOf("GPU-HOST", "RIG", "COMPOSE"), DeckLogic.DeckTab.values().map { it.label })
    }

    @Test
    fun `the ACTIVE tag reads ON AIR on the deck`() {
        assertEquals("ON AIR", DeckLogic.ON_AIR_TAG)
    }

    // ---- icon decode size -----------------------------------------------------------------

    @Test
    fun `a source smaller than twice its tile is decoded whole`() {
        assertEquals(1, DeckLogic.iconSampleSize(srcPx = 256, targetPx = 230))
        assertEquals(1, DeckLogic.iconSampleSize(srcPx = 256, targetPx = 129))
    }

    @Test
    fun `a bigger source is subsampled by the largest power of two that keeps it at least tile size`() {
        assertEquals(2, DeckLogic.iconSampleSize(srcPx = 256, targetPx = 128))
        assertEquals(4, DeckLogic.iconSampleSize(srcPx = 256, targetPx = 64))
        assertEquals(8, DeckLogic.iconSampleSize(srcPx = 256, targetPx = 17))
    }

    @Test
    fun `a subsampled bitmap is never smaller than its tile and under twice it`() {
        for (target in 1..300) {
            val sample = DeckLogic.iconSampleSize(256, target)
            assertTrue("target $target sample $sample", sample >= 1 && (sample and (sample - 1)) == 0)
            if (sample > 1) {
                val decoded = 256 / sample
                assertTrue("target $target decoded $decoded", decoded >= target && decoded < target * 2)
            }
        }
    }

    @Test
    fun `degenerate sizes decode whole instead of dividing by zero`() {
        assertEquals(1, DeckLogic.iconSampleSize(srcPx = 0, targetPx = 100))
        assertEquals(1, DeckLogic.iconSampleSize(srcPx = 256, targetPx = 0))
        assertEquals(1, DeckLogic.iconSampleSize(srcPx = -1, targetPx = -1))
    }
}
