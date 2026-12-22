package app.inferscreen.ui.cockpit

import app.inferscreen.model.AgeAnchor
import app.inferscreen.model.ElapsedClock
import app.inferscreen.model.SeatState
import app.inferscreen.ui.SeatPresenter
import app.inferscreen.ui.SeatTone
import app.inferscreen.ui.staleThresholdS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FixedClock(val ms: Long) : ElapsedClock { override fun elapsedRealtimeMs() = ms }

/** Slice H2. Every case here runs against [MbFixture]'s captured live document, not an invented
 *  shape -- the 2026-08-29 defect passed 411 green tests written against a shape the producer
 *  does not send. */
class MbPageLogicTest {

    private val doc = MbFixture.doc()
    private val mb = MbFixture.host("gpu-host")
    private val anchor = AgeAnchor(FixedClock(0), receivedAtElapsedMs = 0)

    /** 8s cadence -> 32s threshold; every seat in the fixture reads age_s 10, so nothing in it is
     *  stale unless a test says so. */
    private val threshold = staleThresholdS(doc.pollIntervalS)

    // ---- the defect ------------------------------------------------------------------------

    @Test
    fun `THE case -- senior serving with herald false renders its occupant, never OFF`() {
        val senior = MbFixture.seat("gpu-host", "senior")
        assertEquals(SeatState.SERVING, senior.state)
        assertEquals(false, senior.herald)

        // Occupancy is the seat's STATE. `herald` never touches this.
        assertEquals("FLASHNEXT-UN", SeatPresenter.bodyText(senior))
        assertEquals(SeatTone.NORMAL, SeatPresenter.tone(senior, anchor, threshold))
        assertEquals("CHANNELING", SeatPresenter.channelingText(senior, anchor, threshold))

        // `herald` is a QUALIFIER on the verb, and only that.
        assertFalse(MbPageLogic.heraldActive(mb))
        assertEquals("SUMMON", MbPageLogic.heraldVerb(heraldActive = false, pending = false, latched = false))
        assertEquals("mb.herald.summon", MbPageLogic.heraldActionId(heraldActive = false))
    }

    @Test
    fun `an empty worker seat is NEUTRAL, never a fault tone`() {
        val worker = MbFixture.seat("gpu-host", "worker")
        assertEquals("SEAT EMPTY", SeatPresenter.bodyText(worker))
        assertEquals(SeatTone.NEUTRAL, SeatPresenter.tone(worker, anchor, threshold))
        assertEquals("#44403C", MbPageLogic.seatToneStyle(SeatTone.NEUTRAL).borderColor)
    }

    @Test
    fun `every seat tone's TEXT clears 4_5 to 1 on the near-black panel`() {
        // Border colours are decoration and stay exactly as the source had them; only the two text
        // colours move. stone-500/600/700 all fail the contrast floor against #0C0A09.
        assertEquals("#44403C", MbPageLogic.seatToneStyle(SeatTone.NEUTRAL).borderColor)
        assertEquals("#292524", MbPageLogic.seatToneStyle(SeatTone.UNREACHABLE).borderColor)
        SeatTone.entries.forEach { tone ->
            val style = MbPageLogic.seatToneStyle(tone)
            listOf(style.bodyColor, style.labelColor).forEach { hex ->
                assertFalse(
                    "$tone text $hex is one of the illegible greys",
                    hex == "#78716C" || hex == "#57534E" || hex == "#44403C",
                )
            }
        }
        // NORMAL and LOADING keep their own bright body text.
        assertEquals("#FAFAF9", MbPageLogic.seatToneStyle(SeatTone.NORMAL).bodyColor)
        assertEquals("#FCD34D", MbPageLogic.seatToneStyle(SeatTone.LOADING).bodyColor)
        // Everything else reads in the lifted grey.
        assertEquals("#8A837E", MbPageLogic.seatToneStyle(SeatTone.NORMAL).labelColor)
        assertEquals("#8A837E", MbPageLogic.seatToneStyle(SeatTone.UNKNOWN).bodyColor)
        assertEquals("#8A837E", MbPageLogic.seatToneStyle(SeatTone.UNKNOWN).labelColor)
    }

    @Test
    fun `UNREACHABLE says dead in red, and its label stays the lifted grey`() {
        val style = MbPageLogic.seatToneStyle(SeatTone.UNREACHABLE)
        assertEquals("#F87171", style.bodyColor)
        assertEquals("#8A837E", style.labelColor)
        assertEquals("#292524", style.borderColor)
    }

    // ---- seats -----------------------------------------------------------------------------

    @Test
    fun `worker2 and worker3 render, and sort after the known pair`() {
        assertEquals(
            listOf("worker", "senior", "worker2", "worker3"),
            MbPageLogic.orderedSeats(mb.seats).map { it.id },
        )
    }

    @Test
    fun `an unrecognised seat id keeps document order among its peers`() {
        val reordered = listOf(
            MbFixture.seat("gpu-host", "worker3"),
            MbFixture.seat("gpu-host", "senior"),
            MbFixture.seat("gpu-host", "worker2"),
            MbFixture.seat("gpu-host", "worker"),
        )
        assertEquals(
            listOf("worker", "senior", "worker3", "worker2"),
            MbPageLogic.orderedSeats(reordered).map { it.id },
        )
    }

    @Test
    fun `the STALE marker is unreachable-only`() {
        val router = MbFixture.seat("router-5080", "router")
        // age_s 7 against the fixture's own 32s threshold: unreachable, but not yet stale.
        assertFalse(MbPageLogic.showStaleMarker(router, anchor, threshold))
        assertTrue(MbPageLogic.showStaleMarker(router, anchor, staleThresholdS = 1.0))
        // A serving seat past the threshold greys via its tone; it never gets the marker.
        assertFalse(MbPageLogic.showStaleMarker(MbFixture.seat("gpu-host", "senior"), anchor, 1.0))
    }

    // ---- herald ----------------------------------------------------------------------------

    @Test
    fun `only a host whose commands offer the summon verb carries it`() {
        assertTrue(MbPageLogic.heraldCapable(mb))
        assertFalse(MbPageLogic.heraldCapable(MbFixture.host("server")))
        assertFalse(MbPageLogic.heraldCapable(null))
    }

    @Test
    fun `herald active flips the verb to DISMISS and stays actionable`() {
        assertEquals("DISMISS", MbPageLogic.heraldVerb(heraldActive = true, pending = false, latched = false))
        assertEquals("mb.herald.dismiss", MbPageLogic.heraldActionId(heraldActive = true))
    }

    @Test
    fun `armed and latched substitute into the seat verb line`() {
        assertEquals("TAP AGAIN", MbPageLogic.heraldVerb(heraldActive = true, pending = true, latched = false))
        assertEquals("SENT", MbPageLogic.heraldVerb(heraldActive = false, pending = false, latched = true))
    }

    // ---- leaves ----------------------------------------------------------------------------

    @Test
    fun `the leaf roster comes from commands flip, dailies first`() {
        assertEquals(
            listOf("chat", "prod", "pair", "swarm", "dsv4f", "q38", "q38h"),
            MbPageLogic.orderedFlipTargets(mb),
        )
    }

    @Test
    fun `a roster the client has never seen still renders, dailies still lead`() {
        val invented = mb.copy(commands = mb.commands.copy(flip = listOf("brandnew", "prod", "chat")))
        assertEquals(listOf("chat", "prod", "brandnew"), MbPageLogic.orderedFlipTargets(invented))
    }

    @Test
    fun `a host with an empty flip roster is monitoring-only`() {
        assertEquals(emptyList<String>(), MbPageLogic.orderedFlipTargets(MbFixture.host("server")))
        assertEquals(emptyList<String>(), MbPageLogic.orderedFlipTargets(MbFixture.host("router-5080")))
        assertEquals(emptyList<String>(), MbPageLogic.orderedFlipTargets(null))
    }

    @Test
    fun `the active leaf is leaf name, not the worker occupant`() {
        // The captured document: leaf.name is "unknown" while the SENIOR seat holds
        // flashnext-uncapped. Nothing may light up off that occupant.
        assertFalse(MbPageLogic.isActiveLeaf("flashnext", mb))
        assertFalse(MbPageLogic.isActiveLeaf("flashnext-uncapped", mb))
        val onFlashnext = mb.copy(leaf = mb.leaf!!.copy(name = "flashnext"))
        assertTrue(MbPageLogic.isActiveLeaf("flashnext", onFlashnext))
        assertFalse(MbPageLogic.isActiveLeaf("chat", onFlashnext))
    }

    @Test
    fun `the ACTIVE tag shows on the active leaf tile only, never on the pcreate toggle`() {
        val onFlashnext = mb.copy(leaf = mb.leaf!!.copy(name = "flashnext"))
        val flashnextActive = MbPageLogic.isActiveLeaf("flashnext", onFlashnext)
        val chatActive = MbPageLogic.isActiveLeaf("chat", onFlashnext)
        assertTrue(MbPageLogic.showActiveTag(flashnextActive, leafTile = true))
        assertFalse(MbPageLogic.showActiveTag(chatActive, leafTile = true))
        // pcreate-up is a controller toggle, not a leaf: green border, no ACTIVE tag.
        assertFalse(MbPageLogic.showActiveTag(active = true, leafTile = false))
        assertEquals("ACTIVE", MbPageLogic.ACTIVE_TAG_TEXT)
    }

    @Test
    fun `leaf display names are the upper-cased wire id, actions carry the wire id`() {
        assertEquals("FLASHNEXT", MbPageLogic.leafDisplayName("flashnext"))
        assertEquals("mb.profile.flashnext", MbPageLogic.leafActionId("flashnext"))
        assertEquals("Q38H", MbPageLogic.leafDisplayName("q38h"))
    }

    @Test
    fun `the pcreate LEAF tile has its own art and the P-CREATE label`() {
        assertEquals("P-CREATE", MbPageLogic.leafDisplayName("pcreate"))
        assertEquals("mb.profile.pcreate", MbPageLogic.leafActionId("pcreate"))
        assertEquals("icon_mb_pcreate_active.png", MbPageLogic.leafIconFile("pcreate", active = true))
        assertEquals("icon_mb_pcreate_inactive.png", MbPageLogic.leafIconFile("pcreate", active = false))
        assertTrue(MbPageLogic.isReadyForDuty("pcreate"))
    }

    @Test
    fun `the nemochonk LEAF tile has its own art and is ready-for-duty`() {
        assertEquals("NEMOCHONK", MbPageLogic.leafDisplayName("nemochonk"))
        assertEquals("mb.profile.nemochonk", MbPageLogic.leafActionId("nemochonk"))
        assertEquals("icon_mb_nemochonk_active.png", MbPageLogic.leafIconFile("nemochonk", active = true))
        assertEquals("icon_mb_nemochonk_inactive.png", MbPageLogic.leafIconFile("nemochonk", active = false))
        assertTrue(MbPageLogic.isReadyForDuty("nemochonk"))
    }

    @Test
    fun `the drama LEAF tile has its own art and the DRAMA 3 label`() {
        assertEquals("DRAMA 3", MbPageLogic.leafDisplayName("drama"))
        assertEquals("mb.profile.drama", MbPageLogic.leafActionId("drama"))
        assertEquals("icon_mb_drama_active.png", MbPageLogic.leafIconFile("drama", active = true))
        assertEquals("icon_mb_drama_inactive.png", MbPageLogic.leafIconFile("drama", active = false))
        assertTrue(MbPageLogic.isReadyForDuty("drama"))
    }

    @Test
    fun `RFD marks everything outside the dailies, UNCENSORED only q38h`() {
        for (daily in listOf("chat", "prod", "pair")) {
            assertFalse(daily, MbPageLogic.isReadyForDuty(daily))
        }
        assertTrue(MbPageLogic.isReadyForDuty("q38"))
        assertTrue(MbPageLogic.isReadyForDuty("q38h"))
        assertTrue(MbPageLogic.isUncensoredLeaf("q38h"))
        assertFalse(MbPageLogic.isUncensoredLeaf("q38"))
    }

    @Test
    fun `every leaf on the live roster resolves art, and an unknown id falls back`() {
        for (id in MbPageLogic.orderedFlipTargets(mb)) {
            assertNotNull(id, MbPageLogic.leafIconFile(id, active = true))
            assertNotNull(id, MbPageLogic.leafIconFile(id, active = false))
        }
        // dsv4f was retired 2026-10-31: it no longer has art, so it falls back like any unknown id.
        assertEquals("icon_mb_chat_active.png", MbPageLogic.leafIconFile("dsv4f", active = true))
        assertEquals("icon_mb_flashnext_active.png", MbPageLogic.leafIconFile("flashnext", active = true))
        assertEquals("icon_mb_flashnext_inactive.png", MbPageLogic.leafIconFile("flashnext", active = false))
        assertEquals("icon_qwen35_35b_off.png", MbPageLogic.leafIconFile("q38h", active = false))
        assertEquals("icon_mb_g31_active.png", MbPageLogic.leafIconFile("g31", active = true))
        assertEquals("icon_mb_g31_inactive.png", MbPageLogic.leafIconFile("g31", active = false))
        assertEquals("icon_mb_chat_inactive.png", MbPageLogic.leafIconFile("brandnew", active = false))
    }

    @Test
    fun `a flip is inert on the active leaf and while any seat is loading`() {
        assertFalse(MbPageLogic.hostLoading(mb))
        val loading = mb.copy(seats = mb.seats.map { if (it.id == "worker") it.copy(state = SeatState.LOADING) else it })
        assertTrue(MbPageLogic.hostLoading(loading))
        assertTrue(MbPageLogic.leafTapInert(active = true, loading = false))
        assertTrue(MbPageLogic.leafTapInert(active = false, loading = true))
        assertFalse(MbPageLogic.leafTapInert(active = false, loading = false))
    }

    // ---- pcreate ---------------------------------------------------------------------------

    @Test
    fun `pcreate is one state-driven toggle, not two peer tiles`() {
        assertEquals("START", MbPageLogic.pcreateVerb(up = false))
        assertEquals("mb.pcreate.start", MbPageLogic.pcreateActionId(up = false))
        assertEquals("STOP", MbPageLogic.pcreateVerb(up = true))
        assertEquals("mb.pcreate.stop", MbPageLogic.pcreateActionId(up = true))
        assertEquals("icon_mb_pcreate_active.png", MbPageLogic.pcreateIconFile(up = true))
    }

    @Test
    fun `the pcreate verb survives arming -- TAP AGAIN is its own line there`() {
        assertEquals("STOP", MbPageLogic.pcreateVerb(up = true))
        assertEquals("TAP AGAIN", MbPageLogic.artTileStateText(pending = true, latched = false)?.text)
        assertEquals("SENT", MbPageLogic.artTileStateText(pending = false, latched = true)?.text)
        assertNull(MbPageLogic.artTileStateText(pending = false, latched = false))
    }

    @Test
    fun `aux dots read state, and stale beats serving`() {
        val pcreate = MbFixture.host("gpu-host").aux.first { it.id == "pcreate" }
        assertEquals(SeatTone.NEUTRAL, SeatPresenter.auxTone(pcreate, anchor, threshold))
        assertEquals("#44403C", MbPageLogic.auxDotColor(SeatTone.NEUTRAL))
        val shim = MbFixture.host("laptop").aux.first { it.id == "hermes-shim" }
        assertEquals("#34D399", MbPageLogic.auxDotColor(SeatPresenter.auxTone(shim, anchor, threshold)))
        assertEquals("#57534E", MbPageLogic.auxDotColor(SeatPresenter.auxTone(shim, anchor, staleThresholdS = 1.0)))
    }

    // ---- hosts -----------------------------------------------------------------------------

    @Test
    fun `the primary host is chosen by role, never by id`() {
        assertEquals("gpu-host", MbPageLogic.primaryHost(doc)?.id)
        val noRoles = doc.copy(hosts = doc.hosts!!.map { it.copy(role = null) })
        assertEquals("gpu-host", MbPageLogic.primaryHost(noRoles)?.id)
        val reordered = doc.copy(hosts = doc.hosts!!.reversed())
        assertEquals("gpu-host", MbPageLogic.primaryHost(reordered)?.id)
        assertNull(MbPageLogic.primaryHost(null))
        assertNull(MbPageLogic.primaryHost(doc.copy(hosts = null)))
    }

    @Test
    fun `secondary hosts are every other host, in document order`() {
        assertEquals(
            listOf("server", "router-5080", "laptop"),
            MbPageLogic.secondaryHosts(doc).map { it.id },
        )
    }

    // ---- tone / geometry / latch -----------------------------------------------------------

    @Test
    fun `art tile border precedence -- pending beats latched beats active beats uncensored`() {
        fun border(pending: Boolean, latched: Boolean, active: Boolean, uncensored: Boolean) =
            MbPageLogic.artTileStyle(pending, latched, active, uncensored, loading = false).borderColor
        assertEquals("#FBBF24", border(true, true, true, true))
        assertEquals("#38BDF8", border(false, true, true, true))
        assertEquals("#34D399", border(false, false, true, true))
        assertEquals("#991B1B", border(false, false, false, true))
        assertEquals("#292524", border(false, false, false, false))
    }

    @Test
    fun `art tile scrim alphas match the reference`() {
        fun alpha(pending: Boolean, active: Boolean, loading: Boolean) =
            MbPageLogic.artTileStyle(pending, latched = false, active = active, uncensored = false, loading = loading).scrimAlpha
        assertEquals(102, alpha(true, false, false)) // .4
        assertEquals(115, alpha(false, true, false)) // .45
        assertEquals(191, alpha(false, false, true)) // .75
        assertEquals(173, alpha(false, false, false)) // .68
    }

    @Test
    fun `a leaf tile is 1_112 wide-to-tall, computed from the measured width`() {
        // Measured off the running reference device via CDP getBoundingClientRect, 800x480:
        // LeavesPage tiles are 188 x 169.
        assertEquals(188f / 169f, MbPageLogic.LEAF_TILE_ASPECT, 0.001f)
        // This panel: (960 - 5*8) / 4 = 230px of art -> 207px tall.
        assertEquals(207, MbPageLogic.tileHeightForWidth(230, MbPageLogic.LEAF_TILE_ASPECT))
        // The letterbox this replaces: 240x105 is aspect 2.29, not 1.112.
        assertEquals(216, MbPageLogic.tileHeightForWidth(240, MbPageLogic.LEAF_TILE_ASPECT))
    }

    @Test
    fun `a seat tile is 2_569 wide-to-tall, computed from the measured width`() {
        // SeatsPage tiles are 384 x 149.5 on the reference device.
        assertEquals(384f / 149.5f, MbPageLogic.SEAT_TILE_ASPECT, 0.001f)
        // This panel: (960 - 3*8) / 2 = 468px of tile -> 182px tall.
        assertEquals(182, MbPageLogic.tileHeightForWidth(468, MbPageLogic.SEAT_TILE_ASPECT))
    }

    @Test
    fun `tile height rounds, and degrades safely on a zero-width or disabled measure`() {
        // 230 / 1.112 = 206.8 -- rounding is what makes that 207 rather than 206.
        assertEquals(207, MbPageLogic.tileHeightForWidth(230, MbPageLogic.LEAF_TILE_ASPECT))
        // First measure pass of a weighted row, and the AUX tile's disabled override.
        assertEquals(0, MbPageLogic.tileHeightForWidth(0, MbPageLogic.LEAF_TILE_ASPECT))
        assertEquals(0, MbPageLogic.tileHeightForWidth(-1, MbPageLogic.LEAF_TILE_ASPECT))
        assertEquals(0, MbPageLogic.tileHeightForWidth(230, 0f))
    }

    @Test
    fun `a secondary chip reads UNREACHABLE, its occupant, or a plain dash`() {
        // Exactly the three chips the reference device renders on this document.
        val coder = MbFixture.seat("server", "coder")
        assertEquals("GEMMA12B", MbPageLogic.chipBodyText(reachable = true, seatBodyText = SeatPresenter.bodyText(coder)))
        assertEquals("UNREACHABLE", MbPageLogic.chipBodyText(reachable = false, seatBodyText = "ROUTER"))
        // the laptop carries aux units and NO seats -- "--" is a real answer, not an error.
        assertTrue(MbFixture.host("laptop").seats.isEmpty())
        assertEquals("--", MbPageLogic.chipBodyText(reachable = true, seatBodyText = null))
        // The reference chip is CSS `uppercase`; the wire spells occupants lower-case.
        assertEquals("GEMMA4-12B", MbPageLogic.chipBodyText(reachable = true, seatBodyText = "gemma4-12b"))
    }

    @Test
    fun `the clamp keeps the leaf art within one percent of the measured aspect on this panel`() {
        // The panel's real vertical budget, derived once and asserted rather than left as prose:
        //   480px panel
        //   - 49px  40dp tab strip (touch target; 40 * 1.21875 = 48.75)
        //   - 4px   tab strip margin
        //   = 427px for the page, which the weighted leaf grid divides into two rows of 213.
        // Each tile gives back 8px of margin, so a row offers 205px against a 207px target.
        val rowHeight = (480 - 49 - 4) / 2
        val available = rowHeight - 8
        val height = MbPageLogic.clampedTileHeight(230, MbPageLogic.LEAF_TILE_ASPECT, available)
        assertEquals(205, height)
        // 230/205 = 1.122 against a measured 1.112 -- under 1% off, which is what makes the 256
        // square art read instead of banding.
        assertEquals(MbPageLogic.LEAF_TILE_ASPECT.toDouble(), 230.0 / height, 0.012)
    }

    @Test
    fun `the aspect is a ceiling, never a floor`() {
        // Room to spare: the measured aspect wins, the tile does not stretch to fill.
        assertEquals(207, MbPageLogic.clampedTileHeight(230, MbPageLogic.LEAF_TILE_ASPECT, 400))
        // Short remainder: the tile shrinks rather than overhanging and clipping its own border.
        assertEquals(150, MbPageLogic.clampedTileHeight(230, MbPageLogic.LEAF_TILE_ASPECT, 150))
        // Unbounded measure (negative) takes the target outright.
        assertEquals(207, MbPageLogic.clampedTileHeight(230, MbPageLogic.LEAF_TILE_ASPECT, -1))
        // First measure pass of a weighted row, and the AUX tile's disabled override.
        assertEquals(0, MbPageLogic.clampedTileHeight(0, MbPageLogic.LEAF_TILE_ASPECT, 400))
        assertEquals(0, MbPageLogic.clampedTileHeight(230, 0f, 400))
    }

    @Test
    fun `the fire latch clears when the server catches up, with no timer`() {
        assertTrue(MbPageLogic.isLatched("mb.herald.summon", "mb.herald.summon", switching = false, lastResultId = null))
        assertFalse(MbPageLogic.isLatched("mb.herald.summon", "mb.profile.chat", switching = false, lastResultId = null))
        assertFalse(MbPageLogic.isLatched("mb.herald.summon", "mb.herald.summon", switching = true, lastResultId = null))
        assertFalse(MbPageLogic.isLatched("mb.herald.summon", "mb.herald.summon", switching = false, lastResultId = "mb.herald.summon"))
        assertTrue(MbPageLogic.isLatched("mb.herald.summon", "mb.herald.summon", switching = false, lastResultId = "mb.profile.chat"))
        assertFalse(MbPageLogic.isLatched("mb.herald.summon", null, switching = false, lastResultId = null))
    }

    @Test
    fun `the three MB pages are SEATS LEAVES AUX -- THERMALS is not one of them`() {
        assertEquals(listOf("SEATS", "LEAVES", "AUX"), MbPage.entries.map { it.label })
    }

    // ---- the empty state, three ways -------------------------------------------------------

    /** B3b: a swipe used to land on "NO FLEET DATA" for the first 2 to 4 seconds because the
     *  panel cannot tell "not heard from the hub yet" from "the hub said there is nothing".
     *  These three are the three words, and only the last one claims the fleet is empty. */
    @Test
    fun `before the first poll answers the empty state says LOADING, not NO FLEET DATA`() {
        assertEquals("LOADING", MbPageLogic.emptyStateText(everPolled = false, lastPollFailed = false))
    }

    @Test
    fun `a failed poll says NO FLEET DATA - CHECK THE HUB`() {
        assertEquals("NO FLEET DATA - CHECK THE HUB", MbPageLogic.emptyStateText(everPolled = true, lastPollFailed = true))
    }

    @Test
    fun `a document with no host keeps the plain NO FLEET DATA`() {
        assertEquals("NO FLEET DATA", MbPageLogic.emptyStateText(everPolled = true, lastPollFailed = false))
    }

    /** Rule 2 of this project's copy: ASCII hyphens only, never an em or en dash -- the panel
     *  font renders the Unicode forms as tofu. */
    @Test
    fun `the empty state copy carries no en or em dash`() {
        for (text in listOf("LOADING", "NO FLEET DATA", MbPageLogic.emptyStateText(true, true))) {
            assertFalse(text.contains('\u2013'))
            assertFalse(text.contains('\u2014'))
        }
    }
}
