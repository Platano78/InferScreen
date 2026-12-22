package app.inferscreen.net.llamacpp

import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import app.inferscreen.net.FetchResult
import app.inferscreen.ui.firstrun.FirstRunScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** LM Studio: every unknown GET path answers HTTP 200 with an error body, `/v1/models` lists every downloaded model,
 *  and `/api/v0/models` carries a load state per model. Synthetic fixtures shaped like the observed replies. */
class LmStudioTest {
    private val ep = LlamaEndpoint("http://10.0.0.5:1234", "10.0.0.5", 1234, null)
    private val base = "http://10.0.0.5:1234"
    private fun ok(b: String) = LlamaReply.Http(200, b)

    private fun err(path: String) = ok("""{"error":"Unexpected endpoint or method. (GET $path)"}""")
    private val v1 = """{"data":[{"id":"model-a","object":"model","owned_by":"organization_owner"},{"id":"model-b","object":"model","owned_by":"organization_owner"}],"object":"list"}"""

    private fun entry(id: String, state: String, type: String = "llm") =
        """{"id":"$id","object":"model","type":"$type","publisher":"pub","arch":"arch","compatibility_type":"gguf","quantization":"Q4_K_M","state":"$state","max_context_length":2048}"""
    private fun v0(vararg e: String) = """{"data":[${e.joinToString(",")}],"object":"list"}"""

    /** A fake LM Studio: unknown paths answer 200 with the error body. */
    private fun lmServer(v0Body: String, log: MutableList<String>): (String) -> LlamaReply = { url ->
        val path = url.removePrefix(base); log += path
        when (path) {
            "/v1/models" -> ok(v1)
            "/api/v0/models" -> ok(v0Body)
            else -> err(path)
        }
    }

    private fun seatsOf(kind: DirectKind, body: String): List<FleetSeat> {
        val s = LlamaSample(ep, ok(body), LlamaReply.Refused, LlamaReply.Refused, 1_000_000L, kind)
        return ((LlamaCppAdapter().build(listOf(s), 1_000_000L)) as FetchResult.Success).doc.hosts!![0].seats
    }
    private fun seats(body: String) = seatsOf(DirectKind.LM_STUDIO, body)

    // ---- detection

    @Test fun `an LM Studio server is detected and its list is the main reply`() {
        val log = ArrayList<String>()
        val s = DirectProber(lmServer(v0(entry("model-a", "loaded")), log), { 0L }).probe(ep)
        assertEquals(DirectKind.LM_STUDIO, s.kind)
        assertEquals("/api/v0/models", log.last())
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/api/v0/models"), log)
    }

    @Test fun `the 200 error bodies are not taken for llama-swap or Ollama`() {
        val log = ArrayList<String>()
        val s = DirectProber(lmServer(v0(entry("model-a", "not-loaded")), log), { 0L }).probe(ep)
        // both routes were asked and both 200 error bodies were passed over
        assertEquals(listOf("/running", "/api/version"), log.take(2))
        assertEquals(DirectKind.LM_STUDIO, s.kind)
        // the same bodies on a server whose model list is not LM Studio's: neither swap nor Ollama, so llama.cpp (unrecognised)
        val other: (String) -> LlamaReply = { url -> val path = url.removePrefix(base); if (path == "/v1/models") ok(v1) else err(path) }
        assertEquals(DirectKind.LLAMA_CPP, DirectProber(other, { 0L }).probe(ep).kind)
    }

    @Test fun `polls after detection are exactly one api v0 models request and never slots`() {
        val log = ArrayList<String>()
        val p = DirectProber(lmServer(v0(entry("model-a", "loaded")), log), { 0L })
        repeat(4) { p.probe(ep) }
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/api/v0/models") + List(3) { "/api/v0/models" }, log)
        assertFalse(log.any { it.contains("/slots") })
    }

    @Test fun `no other LM Studio route is ever requested`() {
        val log = ArrayList<String>()
        val p = DirectProber(lmServer(v0(entry("model-a", "loaded")), log), { 0L })
        repeat(3) { p.probe(ep) }
        assertTrue(log.all { it in setOf("/running", "/api/version", "/v1/models", "/api/v0/models") })
        assertFalse(log.any { it.startsWith("/api/v1") || it.contains("load") })
    }

    @Test fun `the kind is detected again after five minutes`() {
        val log = ArrayList<String>()
        var now = 0L
        val p = DirectProber(lmServer(v0(entry("model-a", "loaded")), log), { now })
        p.probe(ep); log.clear()
        now = DirectProber.RECHECK_MS
        p.probe(ep)
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/api/v0/models"), log)
    }

    @Test fun `a server answering 200 JSON to api v0 models without a state stays unrecognised`() {
        val log = ArrayList<String>()
        val other: (String) -> LlamaReply = { url ->
            val path = url.removePrefix(base); log += path
            when (path) {
                "/v1/models" -> ok(v1)
                "/api/v0/models" -> ok("""{"data":[{"id":"model-a"}],"object":"list"}""")
                else -> LlamaReply.Http(404, "")
            }
        }
        val s = DirectProber(other, { 0L }).probe(ep)
        assertEquals(DirectKind.LLAMA_CPP, s.kind)
        assertEquals(LlamaCppAdapter.UNRECOGNISED, seatsOf(s.kind, v1)[0].reason)
    }

    @Test fun `a state that is not a string does not count`() {
        assertNull(LlamaCppAdapter.lmStudioEntries("""{"data":[{"id":"model-a","state":3}]}"""))
        assertNull(LlamaCppAdapter.lmStudioEntries("""{"data":[{"id":"model-a","state":"loaded"},{"state":"loaded"}]}"""))
        assertNull(LlamaCppAdapter.lmStudioEntries("""{"error":"Unexpected endpoint or method. (GET /api/v0/models)"}"""))
    }

    @Test fun `an empty list needs object list and a v1 entry that is not llama cpp`() {
        val empty = """{"data":[],"object":"list"}"""
        assertTrue(LlamaCppAdapter.isLmStudio(empty, v1))
        assertFalse(LlamaCppAdapter.isLmStudio("""{"data":[]}""", v1))
        assertFalse(LlamaCppAdapter.isLmStudio(empty, """{"data":[],"object":"list"}"""))
        assertFalse(LlamaCppAdapter.isLmStudio(empty, """{"data":[{"id":"model-a","owned_by":"llamacpp"}]}"""))
    }

    @Test fun `llama cpp detection sends no api v0 models`() {
        val log = ArrayList<String>()
        val llama: (String) -> LlamaReply = { url ->
            val path = url.removePrefix("http://10.0.0.5:8080"); log += path
            when (path) {
                "/v1/models" -> ok("""{"data":[{"id":"model-a","owned_by":"llamacpp"}]}""")
                "/props" -> ok("""{"total_slots":4}""")
                "/metrics" -> ok("llamacpp:requests_processing 1\n")
                else -> LlamaReply.Http(404, "")
            }
        }
        val p = DirectProber(llama, { 0L })
        repeat(3) { p.probe(LlamaEndpoint("http://10.0.0.5:8080", "10.0.0.5", 8080, null)) }
        assertFalse(log.any { it.contains("v0") })
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/props", "/metrics"), log.take(5))
    }

    // ---- seats

    @Test fun `one loaded of three gives one SERVING seat`() {
        val s = seats(v0(entry("model-a", "not-loaded"), entry("model-b", "loaded"), entry("model-c", "not-loaded")))
        assertEquals(1, s.size)
        assertEquals(SeatState.SERVING, s[0].state)
        assertEquals("model-b", s[0].id)
        assertEquals("model-b", s[0].occupant!!.id)
        assertEquals("1234", s[0].label)
        assertNull(s[0].slots); assertNull(s[0].busySlots); assertNull(s[0].decodesPerS); assertNull(s[0].busy)
    }

    @Test fun `none loaded gives one EMPTY seat`() {
        val s = seats(v0(entry("model-a", "not-loaded"), entry("model-b", "unloaded")))
        assertEquals(1, s.size)
        assertEquals(SeatState.EMPTY, s[0].state)
        assertNull(s[0].occupant)
    }

    @Test fun `an empty list gives one EMPTY seat`() {
        assertEquals(SeatState.EMPTY, seats("""{"data":[],"object":"list"}""").single().state)
    }

    @Test fun `a loading model gives a LOADING seat`() {
        val s = seats(v0(entry("model-a", "not-loaded"), entry("model-b", "loading")))
        assertEquals(1, s.size)
        assertEquals(SeatState.LOADING, s[0].state)
        assertEquals("model-b", s[0].id)
    }

    @Test fun `an unknown state is never serving and carries the reason`() {
        val s = seats(v0(entry("model-a", "paused")))
        assertEquals(1, s.size)
        assertEquals(SeatState.UNKNOWN, s[0].state)
        assertEquals("LM Studio: state paused", s[0].reason)
        assertNull(s[0].occupant)
    }

    @Test fun `an unknown state is cut to 24 printable characters`() {
        assertEquals("LM Studio: state " + "x".repeat(24), seats(v0(entry("model-a", "x".repeat(40))))[0].reason)
        assertEquals("LM Studio: state abcd", seats(v0(entry("model-a", "ab\\u0007cd")))[0].reason)
    }

    @Test fun `two loaded models give two seats and a loaded embeddings model is shown`() {
        val s = seats(v0(entry("model-a", "loaded"), entry("model-b", "loaded", "embeddings"), entry("model-c", "not-loaded")))
        assertEquals(listOf("model-a", "model-b"), s.map { it.id })
        assertTrue(s.all { it.state == SeatState.SERVING })
    }

    @Test fun `an unreadable list and a non 200 are unknown`() {
        assertEquals("unreadable model list", seats("""{"error":"Unexpected endpoint or method. (GET /api/v0/models)"}""")[0].reason)
        val s = LlamaSample(ep, LlamaReply.Http(500, ""), LlamaReply.Refused, LlamaReply.Refused, 1L, DirectKind.LM_STUDIO)
        val seat = ((LlamaCppAdapter().build(listOf(s), 1_000_000L)) as FetchResult.Success).doc.hosts!![0].seats[0]
        assertEquals(SeatState.UNKNOWN, seat.state)
    }

    // ---- scan

    @Test fun `the scan covers port 1234 and describes LM Studio`() {
        assertEquals(listOf(8080, 8081, 1234, 11434), FirstRunScan.PORTS)
        val log = ArrayList<String>()
        val w = lmServer(v0(entry("model-a", "loaded")), log)
        val found = ArrayList<app.inferscreen.ui.firstrun.FoundServer>()
        FirstRunScan({ h, p -> h == "10.0.0.5" && p == 1234 }, w, { 0L })
            .scan(listOf("10.0.0.5"), { false }, { _, _ -> }, { found += it })
        val f = found.single()
        assertEquals(DirectKind.LM_STUDIO, f.kind)
        assertEquals("Shows: loaded models", f.capability)
        assertEquals("LM Studio", app.inferscreen.ui.firstrun.FirstRunText.chip(f.kind))
        assertFalse(log.any { it.contains("/slots") })
    }
}
