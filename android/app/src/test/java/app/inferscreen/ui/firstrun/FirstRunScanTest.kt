package app.inferscreen.ui.firstrun

import app.inferscreen.net.llamacpp.DirectKind
import app.inferscreen.net.llamacpp.LlamaReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstRunScanTest {
    private fun ok(b: String) = LlamaReply.Http(200, b)
    private val nf = LlamaReply.Http(404, "")

    /** host:port -> (path -> reply). A host:port absent from [servers] refuses the TCP connect. */
    private class World(val servers: Map<String, Map<String, LlamaReply>>) {
        val connects = ArrayList<String>()
        val gets = ArrayList<String>()
        val connect: (String, Int) -> Boolean = { h, p -> connects += "$h:$p"; "$h:$p" in servers }
        val get: (String) -> LlamaReply = { url ->
            gets += url
            val rest = url.removePrefix("http://")
            val slash = rest.indexOf('/')
            servers[rest.substring(0, slash)]?.get(rest.substring(slash)) ?: LlamaReply.Http(404, "")
        }
    }

    private class Out {
        val found = ArrayList<FoundServer>()
        val progress = ArrayList<Pair<Int, Int>>()
    }

    private fun run(w: World, hosts: List<String>, cancelled: () -> Boolean = { false }): Out {
        val o = Out()
        FirstRunScan(w.connect, w.get, { 0L }).scan(hosts, cancelled, { d, t -> o.progress += d to t }, { o.found += it })
        return o
    }

    private val models = """{"data":[{"id":"gemma","owned_by":"llamacpp"}]}"""

    @Test fun `closed ports are never sent a get`() {
        val w = World(emptyMap())
        val o = run(w, listOf("10.0.0.1", "10.0.0.2"))
        assertEquals(8, w.connects.size)
        assertEquals(setOf("10.0.0.1:8080", "10.0.0.1:8081", "10.0.0.1:1234", "10.0.0.1:11434", "10.0.0.2:8080", "10.0.0.2:8081", "10.0.0.2:1234", "10.0.0.2:11434"), w.connects.toSet())
        assertTrue(w.gets.isEmpty())
        assertTrue(o.found.isEmpty())
        assertEquals(2 to 2, o.progress.last())
    }

    @Test fun `an open port answering 404 to everything is not listed`() {
        val w = World(mapOf("10.0.0.9:8080" to emptyMap()))
        val o = run(w, listOf("10.0.0.9"))
        assertTrue(o.found.isEmpty())
    }

    @Test fun `llama cpp with metrics`() {
        val w = World(mapOf("10.0.0.3:8080" to mapOf("/v1/models" to ok(models), "/props" to ok("""{"total_slots":4}"""), "/metrics" to ok("x 1"))))
        val f = run(w, listOf("10.0.0.3")).found.single()
        assertEquals(DirectKind.LLAMA_CPP, f.kind)
        assertEquals("10.0.0.3", f.host); assertEquals(8080, f.port)
        assertEquals("http://10.0.0.3:8080", f.baseUrl)
        assertEquals("Shows: model, slots, busy slots, speed", f.capability)
    }

    @Test fun `llama cpp with props but no metrics`() {
        val w = World(mapOf("10.0.0.3:8081" to mapOf("/v1/models" to ok(models), "/props" to ok("""{"total_slots":4}"""), "/metrics" to LlamaReply.Http(501, ""))))
        assertEquals("Shows: model, slots. Start it with --metrics to see busy slots and speed", run(w, listOf("10.0.0.3")).found.single().capability)
    }

    @Test fun `llama cpp with metrics but no props does not promise slots`() {
        val w = World(mapOf("10.0.0.3:8081" to mapOf("/v1/models" to ok(models), "/props" to LlamaReply.Http(501, ""), "/metrics" to ok("llamacpp:n_decode_total 5\n"))))
        assertEquals("Shows: model, busy slots, speed", run(w, listOf("10.0.0.3")).found.single().capability)
    }

    @Test fun `llama cpp loading with neither is listed`() {
        val w = World(mapOf("10.0.0.3:8080" to mapOf("/v1/models" to LlamaReply.Http(503, """{"error":{"code":503,"message":"Loading model","type":"unavailable_error"}}"""))))
        val f = run(w, listOf("10.0.0.3")).found.single()
        assertEquals("Shows: model only", f.capability)
    }

    @Test fun `ollama`() {
        val w = World(mapOf("10.0.0.4:11434" to mapOf("/api/version" to ok("""{"version":"0.5.1"}"""), "/api/ps" to ok("""{"models":[]}"""))))
        val f = run(w, listOf("10.0.0.4")).found.single()
        assertEquals(DirectKind.OLLAMA, f.kind)
        assertEquals("Shows: loaded models. Ollama does not expose speed or slots", f.capability)
    }

    @Test fun `llama swap is only ever asked running`() {
        val w = World(mapOf("10.0.0.5:8080" to mapOf("/running" to ok("""{"running":[]}"""))))
        val f = run(w, listOf("10.0.0.5")).found.single()
        assertEquals(DirectKind.LLAMA_SWAP, f.kind)
        assertEquals("Shows: running models. llama-swap does not expose speed or slots", f.capability)
        assertEquals(listOf("http://10.0.0.5:8080/running"), w.gets)
    }

    @Test fun `only get requests on probe paths and only after a connect`() {
        val w = World(mapOf("10.0.0.3:8080" to mapOf("/v1/models" to ok(models))))
        run(w, listOf("10.0.0.3", "10.0.0.4"))
        assertTrue(w.gets.all { it.startsWith("http://10.0.0.3:8080/") })
    }

    @Test fun `after cancel nothing is reported`() {
        val w = World(mapOf("10.0.0.3:8080" to mapOf("/v1/models" to ok(models))))
        var cancelled = false
        val o = Out()
        FirstRunScan({ h, p -> cancelled = true; w.connect(h, p) }, w.get, { 0L })
            .scan(listOf("10.0.0.3", "10.0.0.4"), { cancelled }, { d, t -> o.progress += d to t }, { o.found += it })
        assertTrue(o.found.isEmpty())
        assertTrue(o.progress.isEmpty())
    }

    @Test fun `cancelled before start touches nothing`() {
        val w = World(emptyMap())
        run(w, listOf("10.0.0.3"), { true })
        assertTrue(w.connects.isEmpty())
    }

    @Test fun `past the deadline nothing more is attempted or reported`() {
        var clock = 0L
        val w = World(mapOf("10.0.0.1:8080" to mapOf("/v1/models" to ok(models))))
        val o = Out()
        FirstRunScan({ h, p -> clock += 20_000; w.connect(h, p) }, w.get, { clock })
            .scan(listOf("10.0.0.1", "10.0.0.2", "10.0.0.3"), { false }, { d, t -> o.progress += d to t }, { o.found += it }, deadlineMs = 30_000)
        assertEquals(2, w.connects.size) // second connect pushed the clock past 30 s; nothing after it
        assertTrue(o.found.isEmpty())
        assertTrue(o.progress.isEmpty())
    }

    @Test fun `before the deadline the scan completes normally`() {
        var clock = 0L
        val w = World(emptyMap())
        val o = Out()
        FirstRunScan({ h, p -> clock += 10; w.connect(h, p) }, w.get, { clock })
            .scan(listOf("10.0.0.1"), { false }, { d, t -> o.progress += d to t }, { o.found += it }, deadlineMs = 30_000)
        assertEquals(4, w.connects.size)
        assertEquals(1 to 1, o.progress.last())
    }

    @Test fun `router mode capability says loaded models`() {
        val body = """{"data":[{"id":"model-a","owned_by":"llamacpp","status":{"value":"unloaded"}},{"id":"model-b","owned_by":"llamacpp","status":{"value":"loaded"}}]}"""
        val w = World(mapOf("10.0.0.3:8080" to mapOf("/v1/models" to ok(body), "/props" to ok("""{"total_slots":4}"""), "/metrics" to ok("x 1"))))
        val r = run(w, listOf("10.0.0.3"))
        assertEquals("Shows: loaded models", r.found.single().capability)
        assertTrue(w.gets.none { it.endsWith("/props") || it.endsWith("/metrics") || it.endsWith("/slots") })
    }

    @Test fun `no further GET starts once the scan is cancelled`() {
        var stopped = false
        val gets = ArrayList<String>()
        val scan = FirstRunScan(
            connect = { _, _ -> true },
            get = { url -> gets += url; stopped = true; LlamaReply.Http(404, "") }, // cancel while the first GET is in flight
            nowMs = { 0L },
        )
        scan.scan(listOf("10.0.0.3"), { stopped }, { _, _ -> }, { })
        assertEquals(1, gets.size) // /running was sent; /api/version and the rest never started
    }
}
