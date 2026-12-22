package app.inferscreen.ui

import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetWarning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Generic fixture labels on purpose -- real host names are on this repo's banned-string list
// (see HostsPresenterTest's own note) and would fail the public-cut check.
private fun host(id: String, role: String?) = FleetHost(
    id = id, label = id, addr = null, role = role, reachable = false, error = null,
    checkedAtEpoch = null, ageS = null, leaf = null, activity = null, thermals = null,
    seats = emptyList(), aux = emptyList(),
)

private fun warning(host: String?, text: String?) =
    FleetWarning(host = host, level = null, code = null, text = text)

/** The footer warnings line is the one alarm surface keyed off NEITHER `host.reachable` NOR a
 *  [SemanticClass] -- it prints `doc.warnings` straight from the document -- which is why it
 *  outlived two passes of the 2026-08-30 expected-absent ruling and was found only by looking at
 *  the device. These gate the decision, not the pixels: the span colours themselves need a
 *  SpannableStringBuilder and cannot run in this module (no Robolectric), so [FooterWarnings]
 *  hands back the decision and this asserts THAT -- same move as [ringFormFor]. */
class FooterWarningsTest {

    private val hosts = listOf(
        host("host-bench", "bench"),
        host("host-lifeline", "lifeline"),
        host("host-primary", "primary"),
        host("host-noRole", null),
    )

    @Test
    fun `a bench host's warning is quiet`() {
        val segs = FooterWarnings.segments(listOf(warning("host-bench", "5080 not answering")), hosts)
        assertEquals(1, segs.size)
        assertTrue(segs[0].expectedAbsent)
    }

    @Test
    fun `every other role stays an alarm -- lifeline most of all`() {
        for (id in listOf("host-lifeline", "host-primary", "host-noRole")) {
            val segs = FooterWarnings.segments(listOf(warning(id, "not answering")), hosts)
            assertFalse("$id was quietened", segs[0].expectedAbsent)
        }
    }

    @Test
    fun `MIXED -- a bench warning and a real one keep DIFFERENT colours in one line`() {
        // The case a single flat TextView colour cannot tell the truth about, and the reason
        // this renders as per-warning spans at all.
        val segs = FooterWarnings.segments(
            listOf(warning("host-bench", "5080 not answering"), warning("host-lifeline", "down")),
            hosts,
        )
        assertEquals(2, segs.size)
        assertTrue(segs[0].expectedAbsent)
        assertFalse(segs[1].expectedAbsent)
    }

    @Test
    fun `an unresolvable host id fails SAFE -- it stays an alarm`() {
        for (id in listOf("no-such-host", null, "")) {
            val segs = FooterWarnings.segments(listOf(warning(id, "something broke")), hosts)
            assertFalse("host id '$id' was quietened", segs[0].expectedAbsent)
        }
    }

    @Test
    fun `a document with no host list at all quietens nothing`() {
        val segs = FooterWarnings.segments(listOf(warning("host-bench", "not answering")), null)
        assertFalse(segs[0].expectedAbsent)
    }

    @Test
    fun `the server's own warning text is kept verbatim, never reworded or dropped`() {
        // The information stays; only its urgency changes. Filtering bench warnings out would be
        // the dishonest fix -- so a quiet warning is still PRESENT and still says what it said.
        val segs = FooterWarnings.segments(listOf(warning("host-bench", "5080 router not answering")), hosts)
        assertEquals("host-bench: 5080 router not answering", segs[0].text)
        assertTrue(segs[0].expectedAbsent)
    }

    @Test
    fun `the id-less and text-less fallbacks are the ones the four presenters already shared`() {
        val segs = FooterWarnings.segments(listOf(FleetWarning(null, null, "CODE_X", null)), hosts)
        assertEquals("?: CODE_X", segs[0].text)
        val bare = FooterWarnings.segments(listOf(FleetWarning(null, null, null, null)), hosts)
        assertEquals("?: ?", bare[0].text)
    }

    @Test
    fun `role matching is delegated, not re-derived -- case and whitespace behave as SeatSemantics says`() {
        val odd = listOf(host("h", " BENCH "))
        assertTrue(FooterWarnings.segments(listOf(warning("h", "x")), odd)[0].expectedAbsent)
        assertTrue(SeatSemantics.isExpectedAbsentRole(" BENCH "))
    }
}
