package app.inferscreen.net.llamacpp

import app.inferscreen.model.SeatState
import app.inferscreen.net.FetchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** llama.cpp router mode: /v1/models lists every configured model, each with a status. Synthetic fixtures only:
 *  made-up ids, no paths, no real payload. */
class RouterModeTest {
    private val ep = LlamaEndpoint("http://10.0.0.5:8080", "10.0.0.5", 8080, null)
    private fun ok(body: String) = LlamaReply.Http(200, body)

    private fun entry(id: String, status: String?, extra: String = ""): String {
        val st = if (status == null) "" else ",\"status\":{\"value\":\"" + status + "\"" + extra + "}"
        return "{\"id\":\"" + id + "\",\"object\":\"model\",\"owned_by\":\"llamacpp\"" + st + "}"
    }
    private fun list(vararg e: String) = """{"object":"list","data":[${e.joinToString(",")}]}"""

    private fun seats(body: String): List<app.inferscreen.model.FleetSeat> {
        val s = LlamaSample(ep, ok(body), LlamaReply.Refused, LlamaReply.Refused, 1_000_000L)
        return ((LlamaCppAdapter().build(listOf(s), 1_000_000L)) as FetchResult.Success).doc.hosts!![0].seats
    }

    @Test fun `first entry unloaded and second loaded gives exactly one SERVING seat naming the second`() {
        val s = seats(list(entry("model-a", "unloaded"), entry("model-b", "loaded")))
        assertEquals(1, s.size)
        assertEquals(SeatState.SERVING, s[0].state)
        assertEquals("model-b", s[0].occupant!!.id)
        assertEquals("model-b", s[0].id)
        assertEquals("8080", s[0].label)
    }

    @Test fun `all unloaded gives one EMPTY seat`() {
        val s = seats(list(entry("model-a", "unloaded"), entry("model-b", "unloaded")))
        assertEquals(1, s.size)
        assertEquals(SeatState.EMPTY, s[0].state)
        assertNull(s[0].occupant)
    }

    @Test fun `a loading entry gives a LOADING seat`() {
        val s = seats(list(entry("model-a", "unloaded"), entry("model-b", "loading")))
        assertEquals(1, s.size)
        assertEquals(SeatState.LOADING, s[0].state)
        assertEquals("model-b", s[0].id)
    }

    @Test fun `an unknown status is never serving and carries the reason`() {
        val s = seats(list(entry("model-a", "paused")))
        assertEquals(1, s.size)
        assertEquals(SeatState.UNKNOWN, s[0].state)
        assertEquals("llama.cpp router: status paused", s[0].reason)
        assertNull(s[0].occupant)
    }

    @Test fun `an unknown status value is cut to 24 printable characters`() {
        val s = seats(list(entry("model-a", "x".repeat(40) + "\\u0007\\u00e9")))
        assertEquals("llama.cpp router: status " + "x".repeat(24), s[0].reason)
        val t = seats(list(entry("model-a", "ab\\u0007cd")))
        assertEquals("llama.cpp router: status abcd", t[0].reason)
    }

    @Test fun `two loaded models give two seats`() {
        val s = seats(list(entry("model-a", "loaded"), entry("model-b", "loaded"), entry("model-c", "unloaded")))
        assertEquals(listOf("model-a", "model-b"), s.map { it.id })
        assertTrue(s.all { it.state == SeatState.SERVING })
    }

    @Test fun `router seats carry no slot or rate numbers`() {
        val s = seats(list(entry("model-a", "loaded")))[0]
        assertNull(s.slots); assertNull(s.busySlots); assertNull(s.decodesPerS); assertNull(s.busy)
    }

    @Test fun `a single model reply without status is unchanged`() {
        val s = seats("""{"object":"list","data":[{"id":"model-a","object":"model","owned_by":"llamacpp"}]}""")
        assertEquals(1, s.size)
        assertEquals(SeatState.SERVING, s[0].state)
        assertEquals("8080", s[0].id) // the single-model seat is still named by its endpoint
    }

    @Test fun `a huge status args never reaches a seat field`() {
        val secret = "SECRET-ARGS-MARKER"
        val args = ",\"args\":[\"--flag\",\"" + secret.repeat(2000) + "\"],\"preset\":\"" + secret.repeat(100) + "\""
        val s = seats(list(entry("model-a", "loaded", args)))
        assertEquals(1, s.size)
        assertEquals(SeatState.SERVING, s[0].state)
        assertFalse(s.toString().contains(secret))
    }

    @Test fun `router detection needs a status object with a string value`() {
        assertNull(LlamaCppAdapter.routerEntries(list(entry("model-a", null))))
        assertNull(LlamaCppAdapter.routerEntries("""{"data":[{"id":"model-a","status":{"value":3}}]}"""))
        assertEquals(1, LlamaCppAdapter.routerEntries(list(entry("model-a", "loaded")))!!.size)
        assertNull(LlamaCppAdapter.routerEntries("not json"))
    }

    @Test fun `the prober skips slots and metrics in router mode but not otherwise`() {
        val asked = ArrayList<String>()
        var body = list(entry("model-a", "loaded"))
        val p = DirectProber({ url ->
            val path = url.removePrefix("http://10.0.0.5:8080"); asked += path
            if (path == "/v1/models") ok(body) else LlamaReply.Http(404, "")
        }, { 0L })
        p.probe(ep)
        assertEquals(listOf("/running", "/api/version", "/v1/models"), asked)
        asked.clear()
        body = """{"data":[{"id":"model-a","owned_by":"llamacpp"}]}"""
        DirectProber({ url -> val path = url.removePrefix("http://10.0.0.5:8080"); asked += path; if (path == "/v1/models") ok(body) else LlamaReply.Http(404, "") }, { 0L }).probe(ep)
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/props", "/metrics"), asked)
    }
}
