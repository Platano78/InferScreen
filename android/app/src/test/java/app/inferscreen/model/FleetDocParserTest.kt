package app.inferscreen.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetDocParserTest {

    @Test
    fun `null hosts parses as null, not an empty list -- rule 3`() {
        val doc = FleetDocParser.parse("""{"schema":"fleet-state/1","hosts":null,"poll_interval_s":8}""")
        assertNull(doc.hosts)
    }

    @Test
    fun `poll_interval_s is read from the document, never a hardcoded fallback when present`() {
        val doc = FleetDocParser.parse("""{"poll_interval_s":3.5,"hosts":[]}""")
        assertEquals(3.5, doc.pollIntervalS, 0.001)
    }

    @Test
    fun `missing poll_interval_s falls back to 8_0`() {
        val doc = FleetDocParser.parse("""{"hosts":[]}""")
        assertEquals(8.0, doc.pollIntervalS, 0.001)
    }

    @Test
    fun `unrecognised seat state parses as UNKNOWN, never throws`() {
        val json = """{"hosts":[{"id":"h","seats":[{"id":"worker","state":"some_future_state"}]}]}"""
        val doc = FleetDocParser.parse(json)
        assertEquals(SeatState.UNKNOWN, doc.hosts!![0].seats[0].state)
    }

    @Test
    fun `busy null is preserved as null, not coerced to false`() {
        val json = """{"hosts":[{"id":"h","seats":[{"id":"worker","state":"serving","busy":null}]}]}"""
        val doc = FleetDocParser.parse(json)
        assertNull(doc.hosts!![0].seats[0].busy)
    }

    @Test
    fun `relay fetch_ok false is distinct from a top-level stale object`() {
        val json = """{"hosts":[],"relay":{"fetch_ok":false},"stale":{"refresh_failed":true,"age_s":30}}"""
        val doc = FleetDocParser.parse(json)
        assertEquals(false, doc.relay?.fetchOk)
        assertTrue(doc.stale!!.refreshFailed)
        assertEquals(30.0, doc.stale!!.ageS!!, 0.001)
    }

    @Test
    fun `warnings are never dropped`() {
        val json = """{"hosts":[],"warnings":[{"host":"h","level":"hot","code":"thermal","text":"CPU 90C"}]}"""
        val doc = FleetDocParser.parse(json)
        assertEquals(1, doc.warnings.size)
        assertEquals("CPU 90C", doc.warnings[0].text)
    }

    @Test
    fun `occupant short_display and short survive, capabilities defaults to empty`() {
        val json = """{"hosts":[{"id":"h","seats":[{"id":"worker","state":"serving",
            "occupant":{"id":"m","short_display":"M","short":"model-name"}}]}]}"""
        val occ = FleetDocParser.parse(json).hosts!![0].seats[0].occupant!!
        assertEquals("M", occ.shortDisplay)
        assertTrue(occ.capabilities.isEmpty())
    }

    // --- F8 memory ---

    private fun memHost(extra: String) = FleetDocParser.parse("""{"hosts":[{"id":"h"$extra}]}""").hosts!![0]

    @Test
    fun `memory absent parses as null, not an empty list or zero`() {
        val h = memHost("")
        assertNull(h.memory)
        assertNull(h.memoryReason)
    }

    @Test
    fun `memory null carries its reason`() {
        val h = memHost(""","memory":null,"memory_reason":"unreachable" """)
        assertNull(h.memory)
        assertEquals("unreachable", h.memoryReason)
    }

    @Test
    fun `memory pools parse with the producer thresholds`() {
        val h = memHost(""","memory":[
            {"id":"ram","label":"RAM","kind":"ram","used_bytes":91,"total_bytes":100,"warn_pct":85,"crit_pct":93.5},
            {"id":"gtt","label":"GTT","kind":"gpu","used_bytes":5,"total_bytes":10}]""")
        val m = h.memory!!
        assertEquals(2, m.size)
        assertEquals("ram", m[0].id); assertEquals(91L, m[0].usedBytes); assertEquals(100L, m[0].totalBytes)
        assertEquals(85.0, m[0].warnPct!!, 0.0); assertEquals(93.5, m[0].critPct!!, 0.0)
        assertNull(m[1].warnPct); assertNull(m[1].critPct) // no threshold stays null, never a default
    }

    @Test
    fun `malformed pools are dropped, never zeroed`() {
        val h = memHost(""","memory":[
            {"label":"no id","used_bytes":1,"total_bytes":2},
            {"id":"a","total_bytes":2},
            {"id":"b","used_bytes":"abc","total_bytes":2},
            {"id":"c","used_bytes":1,"total_bytes":0},
            {"id":"d","used_bytes":-1,"total_bytes":2},
            "junk",
            {"id":"ok","used_bytes":1,"total_bytes":2,"warn_pct":"85"}]""")
        val m = h.memory!!
        assertEquals(listOf("ok"), m.map { it.id })
        assertNull(m[0].warnPct) // a string threshold is not a number
        assertEquals("ok", m[0].label) // label falls back to the id
    }

    @Test
    fun `memory that is not a list is unknown`() {
        assertNull(memHost(""","memory":"nope" """).memory)
        assertNull(memHost(""","memory":{"pools":[]} """).memory)
    }
}
