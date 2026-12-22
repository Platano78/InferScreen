package app.inferscreen.net.llamacpp

import app.inferscreen.model.SeatState
import app.inferscreen.net.FetchResult
import app.inferscreen.ui.firstrun.FirstRunScan
import app.inferscreen.ui.firstrun.FoundServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review 4, findings A and B: /props and /metrics only go to a confirmed llama.cpp; a llama.cpp that is loading
 *  (503 on every route, /running included) is not lost. */
class Review4Test {
    private val base = "http://10.0.0.5:8080"
    private val ep = LlamaEndpoint(base, "10.0.0.5", 8080, null)
    private fun ok(b: String) = LlamaReply.Http(200, b)
    private val loading503 = LlamaReply.Http(503, """{"error":{"code":503,"message":"Loading model","type":"unavailable_error"}}""")
    private val llamaModels = """{"data":[{"id":"model-a","owned_by":"llamacpp"}]}"""

    private fun server(routes: Map<String, LlamaReply>, log: MutableList<String>): (String) -> LlamaReply = { url ->
        val path = url.removePrefix(base); log += path
        routes[path] ?: LlamaReply.Http(404, "")
    }

    // ---- A

    @Test fun `an unrecognised server gets the detection requests then only v1 models`() {
        val log = ArrayList<String>()
        val other = mapOf(
            "/v1/models" to ok("""{"data":[{"id":"model-a","object":"model","owned_by":"somebody"}],"object":"list"}"""),
            "/props" to ok("""{"total_slots":4}"""), "/metrics" to ok("llamacpp:requests_processing 1\n"),
        )
        val p = DirectProber(server(other, log), { 0L })
        repeat(3) { p.probe(ep) }
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/api/v0/models", "/v1/models", "/v1/models"), log)
    }

    @Test fun `a v1 models list without an owner is not confirmed either`() {
        val log = ArrayList<String>()
        val p = DirectProber(server(mapOf("/v1/models" to ok("""{"data":[{"id":"model-a"}]}""")), log), { 0L })
        p.probe(ep)
        assertFalse(log.contains("/props") || log.contains("/metrics"))
    }

    @Test fun `a confirmed llama cpp still gets props and metrics`() {
        val log = ArrayList<String>()
        val p = DirectProber(server(mapOf("/v1/models" to ok(llamaModels), "/props" to ok("""{"total_slots":4}"""), "/metrics" to ok("x 1")), log), { 0L })
        p.probe(ep)
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/props", "/metrics"), log)
    }

    // ---- B

    @Test fun `a loading llama cpp is a LOADING seat and the kind is not remembered`() {
        val log = ArrayList<String>()
        val p = DirectProber(server(mapOf("/running" to loading503, "/v1/models" to loading503), log), { 0L })
        val s = p.probe(ep)
        assertEquals(listOf("/running", "/v1/models"), log)
        assertEquals(DirectKind.LLAMA_CPP, s.kind)
        val seat = ((LlamaCppAdapter().build(listOf(s), 1_000_000L)) as FetchResult.Success).doc.hosts!![0].seats.single()
        assertEquals(SeatState.LOADING, seat.state)
        // not cached: the next poll starts again at /running
        log.clear(); p.probe(ep)
        assertEquals(listOf("/running", "/v1/models"), log)
    }

    @Test fun `once loaded the next poll detects it as llama cpp`() {
        val log = ArrayList<String>()
        val routes = mutableMapOf("/running" to loading503, "/v1/models" to loading503, "/props" to ok("""{"total_slots":2}"""), "/metrics" to ok("x 1"))
        val p = DirectProber(server(routes, log), { 0L })
        p.probe(ep); log.clear()
        routes["/running"] = LlamaReply.Http(404, ""); routes["/v1/models"] = ok(llamaModels)
        val s = p.probe(ep)
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/props", "/metrics"), log)
        val seat = ((LlamaCppAdapter().build(listOf(s), 1_000_000L)) as FetchResult.Success).doc.hosts!![0].seats.single()
        assertEquals(SeatState.SERVING, seat.state)
    }

    @Test fun `a 503 on running followed by anything else but llama cpp stays unknown`() {
        for (m in listOf(ok("""{"data":[{"id":"x","owned_by":"somebody"}]}"""), LlamaReply.Http(404, ""), LlamaReply.Http(500, ""), LlamaReply.Http(401, ""))) {
            val log = ArrayList<String>()
            val s = DirectProber(server(mapOf("/running" to loading503, "/v1/models" to m), log), { 0L }).probe(ep)
            assertEquals(listOf("/running", "/v1/models"), log)
            assertTrue(s.models is LlamaReply.Failed)
        }
    }

    @Test fun `a 503 on running then llama cpp's own list proceeds as llama cpp`() {
        val log = ArrayList<String>()
        val s = DirectProber(server(mapOf("/running" to loading503, "/v1/models" to ok(llamaModels), "/props" to ok("""{"total_slots":2}""")), log), { 0L }).probe(ep)
        assertEquals(listOf("/running", "/v1/models", "/props", "/metrics"), log)
        assertTrue(s.models is LlamaReply.Http)
    }

    private fun scan(routes: Map<String, LlamaReply>): List<FoundServer> {
        val log = ArrayList<String>()
        val found = ArrayList<FoundServer>()
        FirstRunScan({ h, p -> h == "10.0.0.5" && p == 8080 }, server(routes, log), { 0L })
            .scan(listOf("10.0.0.5"), { false }, { _, _ -> }, { found += it })
        assertFalse(log.any { it.contains("/slots") })
        return found
    }

    @Test fun `the scan lists a loading llama cpp with the llama cpp chip`() {
        val f = scan(mapOf("/running" to loading503, "/v1/models" to loading503)).single()
        assertEquals(DirectKind.LLAMA_CPP, f.kind)
        assertEquals("Shows: model only", f.capability)
    }

    @Test fun `the scan does not list a 503 that is not llama cpp's loading error`() {
        for (body in listOf("", "<html>Service Unavailable</html>", """{"error":{"message":"Loading something else"}}""", """{"message":"Loading model"}""")) {
            val r = LlamaReply.Http(503, body)
            assertTrue(body, scan(mapOf("/running" to r, "/v1/models" to r)).isEmpty())
        }
    }

    @Test fun `the scan does not list an unrecognised server and sends it no props or metrics`() {
        val log = ArrayList<String>()
        val found = ArrayList<FoundServer>()
        val r = mapOf("/v1/models" to ok("""{"data":[{"id":"model-a","owned_by":"somebody"}]}"""), "/props" to ok("{}"), "/metrics" to ok("x 1"))
        FirstRunScan({ _, _ -> true }, server(r, log), { 0L }).scan(listOf("10.0.0.5"), { false }, { _, _ -> }, { found += it })
        assertTrue(found.isEmpty())
        assertFalse(log.contains("/props") || log.contains("/metrics"))
    }
}
