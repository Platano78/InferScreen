package app.inferscreen.net.llamacpp

import app.inferscreen.config.SourceKind
import app.inferscreen.net.FetchResult
import app.inferscreen.ui.board.ModelSheetRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelControllerTest {
    private val ep = LlamaEndpoint("http://10.0.0.5:8080", "10.0.0.5", 8080, null)
    private fun ok(b: String) = LlamaReply.Http(200, b)

    private val routerBody = """{"data":[{"id":"tiny-a","owned_by":"llamacpp","status":{"value":"loaded"}},{"id":"tiny-b","owned_by":"llamacpp","status":{"value":"unloaded"}}]}"""
    private val swapRunning = """{"running":[{"model":"tiny-a","state":"ready"}]}"""
    private val swapModels = """{"data":[{"id":"tiny-a","owned_by":"llama-swap","status":{"value":"ready"}},{"id":"org/tiny b","owned_by":"llama-swap","status":{"value":"unloaded"}}]}"""
    private val ollamaPs = """{"models":[{"name":"smollm:135m"}]}"""
    private val ollamaTags = """{"models":[{"name":"smollm:135m"},{"name":"other:1b"}]}"""

    /** A recording fake transport: every request, in order, with its method. */
    private class Net(val routes: MutableMap<String, LlamaReply>, val sendReply: LlamaReply = LlamaReply.Http(200, """{"success":true}""")) {
        val log = ArrayList<String>()
        val sent = ArrayList<ControlRequest>()
        val get: (String) -> LlamaReply = { url ->
            val p = url.removePrefix("http://10.0.0.5:8080"); log += "GET $p"
            routes[p] ?: LlamaReply.Http(404, "")
        }
        val send: (ControlRequest) -> LlamaReply = { r -> log += "${r.method} ${r.url.removePrefix("http://10.0.0.5:8080")}"; sent += r; sendReply }
        fun controller() = ModelController(get, send) { 0L }
    }

    private fun router() = mutableMapOf<String, LlamaReply>("/v1/models" to ok(routerBody))
    private fun swap() = mutableMapOf<String, LlamaReply>("/running" to ok(swapRunning), "/v1/models" to ok(swapModels))
    private fun ollama() = mutableMapOf<String, LlamaReply>("/api/version" to ok("""{"version":"0.5.1"}"""), "/api/ps" to ok(ollamaPs), "/api/tags" to ok(ollamaTags))

    // ---- inspect

    @Test fun `router inspection lists the server's own entries with their states`() {
        val r = Net(router()).controller().inspect(ep) as Inspection.Ready
        assertEquals(ControlKind.ROUTER, r.kind)
        assertEquals(listOf(ModelEntry("tiny-a", ModelState.LOADED), ModelEntry("tiny-b", ModelState.NOT_LOADED)), r.models)
        assertEquals(ControlAction.UNLOAD, r.models[0].action)
        assertEquals(ControlAction.LOAD, r.models[1].action)
    }

    @Test fun `llama-swap inspection reads v1 models and marks what running says`() {
        val r = Net(swap()).controller().inspect(ep) as Inspection.Ready
        assertEquals(ControlKind.LLAMA_SWAP, r.kind)
        assertEquals(listOf(ModelEntry("tiny-a", ModelState.LOADED), ModelEntry("org/tiny b", ModelState.NOT_LOADED)), r.models)
    }

    @Test fun `ollama inspection reads api tags and marks what api ps says`() {
        val r = Net(ollama()).controller().inspect(ep) as Inspection.Ready
        assertEquals(ControlKind.OLLAMA, r.kind)
        assertEquals(listOf(ModelEntry("smollm:135m", ModelState.LOADED), ModelEntry("other:1b", ModelState.NOT_LOADED)), r.models)
    }

    private val lmV0 = """{"object":"list","data":[{"id":"m","state":"loaded"}]}"""
    private val lmV1 = """{"data":[{"id":"m","owned_by":"organization_owner"}]}"""

    @Test fun `uncontrollable servers offer nothing, and nothing but GETs is asked`() {
        val cases = listOf(
            "lm studio" to (mutableMapOf<String, LlamaReply>("/v1/models" to ok(lmV1), "/api/v0/models" to ok(lmV0)) to BlockReason.LM_STUDIO),
            "single model" to (mutableMapOf<String, LlamaReply>("/v1/models" to ok("""{"data":[{"id":"gemma","owned_by":"llamacpp"}]}""")) to BlockReason.SINGLE_MODEL),
            "key on running" to (mutableMapOf<String, LlamaReply>("/running" to LlamaReply.Http(401, "")) to BlockReason.NEEDS_KEY),
            "key on models" to (mutableMapOf<String, LlamaReply>("/v1/models" to LlamaReply.Http(403, "")) to BlockReason.NEEDS_KEY),
            "unrecognised" to (mutableMapOf<String, LlamaReply>("/v1/models" to ok("""{"data":[{"id":"x","owned_by":"someone"}]}"""), "/api/v0/models" to LlamaReply.Http(404, "")) to BlockReason.UNRECOGNISED),
            "dead" to (mutableMapOf<String, LlamaReply>("/running" to LlamaReply.Refused) to BlockReason.NO_ANSWER),
        )
        for ((name, c) in cases) {
            val net = Net(c.first)
            val i = net.controller().inspect(ep)
            assertEquals(name, Inspection.Blocked(c.second), i)
            assertTrue(name, ModelSheetRows.shown(i).isEmpty())
            assertEquals(name, 0, ModelSheetRows.hidden(i))
            assertTrue(name, net.sent.isEmpty() && net.log.all { it.startsWith("GET ") })
        }
    }

    @Test fun `the sheet shows at most 40 entries and says how many are not shown`() {
        val many = (1..45).joinToString(",") { """{"id":"m$it","owned_by":"llamacpp","status":{"value":"unloaded"}}""" }
        val i = Net(mutableMapOf<String, LlamaReply>("/v1/models" to ok("""{"data":[$many]}"""))).controller().inspect(ep)
        assertEquals(40, ModelSheetRows.shown(i).size)
        assertEquals(5, ModelSheetRows.hidden(i))
    }

    // ---- act

    @Test fun `a confirmed load sends exactly the planned request`() {
        val net = Net(router())
        val r = net.controller().act(ep, ControlKind.ROUTER, ControlAction.LOAD, "tiny-b")
        assertEquals(ActionResult.Sent(ControlOutcome.Asked), r)
        assertEquals(listOf(ModelControl.plan(ControlKind.ROUTER, ControlAction.LOAD, ep.baseUrl, "tiny-b")), net.sent)
    }

    @Test fun `an id with a slash and a space reaches llama-swap encoded`() {
        val net = Net(swap(), LlamaReply.Http(200, "ok"))
        val r = net.controller().act(ep, ControlKind.LLAMA_SWAP, ControlAction.LOAD, "org/tiny b")
        assertEquals(ActionResult.Sent(ControlOutcome.Asked), r)
        assertEquals("GET /upstream/org/tiny%20b/health", net.log.last())
    }

    @Test fun `kind changed between open and confirm sends nothing`() {
        val net = Net(router())
        // the sheet showed a router; the port now answers as llama-swap
        net.routes.clear(); net.routes.putAll(swap())
        val r = net.controller().act(ep, ControlKind.ROUTER, ControlAction.LOAD, "tiny-b")
        assertEquals(ActionResult.ServerChanged, r)
        assertTrue(net.sent.isEmpty()); assertTrue(net.log.all { it.startsWith("GET ") })
    }

    @Test fun `the server turned uncontrollable after the sheet opened sends nothing`() {
        val net = Net(mutableMapOf<String, LlamaReply>("/v1/models" to ok("""{"data":[{"id":"tiny-b","owned_by":"llamacpp"}]}""")))
        assertEquals(ActionResult.ServerChanged, net.controller().act(ep, ControlKind.ROUTER, ControlAction.LOAD, "tiny-b"))
        assertTrue(net.sent.isEmpty())
    }

    @Test fun `an id the server does not list now sends nothing`() {
        for ((kind, routes) in listOf(ControlKind.ROUTER to router(), ControlKind.LLAMA_SWAP to swap(), ControlKind.OLLAMA to ollama())) {
            val net = Net(routes)
            // exact equality: case and whitespace differences are different ids
            for (id in listOf("nope", "TINY-B", "tiny-b ", "")) {
                assertEquals("$kind $id", ActionResult.NotListed, net.controller().act(ep, kind, ControlAction.LOAD, id))
            }
            assertTrue(net.sent.isEmpty())
        }
    }

    @Test fun `ollama load and unload bodies reach the server`() {
        val net = Net(ollama(), LlamaReply.Http(200, """{"done":true,"done_reason":"load"}"""))
        assertEquals(ActionResult.Sent(ControlOutcome.Done), net.controller().act(ep, ControlKind.OLLAMA, ControlAction.LOAD, "other:1b"))
        assertEquals("""{"model":"other:1b"}""", net.sent.single().body)
    }

    // ---- pref off

    private fun pollLog(): List<String> {
        val out = ArrayList<String>()
        for (routes in listOf(router(), swap(), ollama())) {
            val net = Net(routes)
            val p = DirectProber(net.get, { 0L })
            repeat(2) { p.probe(ep) }
            out += net.log
        }
        return out
    }

    /** The activity's tap path, with the pref as the only variable: gate, resolve, then (only when open) the controller. */
    private fun pollWithTap(pref: Boolean): List<String> {
        val out = ArrayList<String>()
        for (routes in listOf(router(), swap(), ollama())) {
            val net = Net(routes)
            val p = DirectProber(net.get, { 0L })
            val samples = List(2) { p.probe(ep) }
            val doc = (LlamaCppAdapter().build(samples, 1_000_000L) as FetchResult.Success).doc
            for (key in listOf("10.0.0.5/tiny-a", "~empty", "~more", "10.0.0.5/smollm:135m")) {
                if (!ModelControlEntry.allowed(pref, SourceKind.LLAMA_CPP, false)) continue
                val t = ModelControlEntry.resolve(key, doc, listOf(ep)) ?: continue
                net.controller().inspect(t.endpoints[0])
            }
            assertTrue(net.sent.isEmpty())
            out += net.log
        }
        return out
    }

    @Test fun `pref off sends byte for byte what a poll sends, and a row tap adds nothing`() {
        val poll = pollLog()
        val off = pollWithTap(false)
        assertEquals(poll, off)
        assertTrue(off.none { it.startsWith("POST") || it.contains("/upstream/") || it.contains("/api/tags") })
        // and with the pref on the same taps do ask more, so the gate is what holds the line
        assertTrue(pollWithTap(true).size > poll.size)
    }

    @Test fun `the gate needs the pref, the direct source and no demo`() {
        assertTrue(ModelControlEntry.allowed(true, SourceKind.LLAMA_CPP, false))
        assertFalse(ModelControlEntry.allowed(false, SourceKind.LLAMA_CPP, false))
        assertFalse(ModelControlEntry.allowed(true, SourceKind.LLAMA_CPP, true))
        assertFalse(ModelControlEntry.allowed(true, SourceKind.DEMO, false))
        assertFalse(ModelControlEntry.allowed(true, SourceKind.FLEET_STATE, false))
    }

    // ---- tap resolution

    private fun docOf(vararg eps: LlamaEndpoint, routes: (LlamaEndpoint) -> Map<String, LlamaReply>): app.inferscreen.model.FleetDoc {
        val samples = eps.map { e ->
            val r = routes(e)
            DirectProber({ url -> r[url.removePrefix(e.baseUrl)] ?: LlamaReply.Http(404, "") }, { 0L }).probe(e)
        }
        return (LlamaCppAdapter().build(samples, 1_000_000L) as FetchResult.Success).doc
    }

    @Test fun `a seat row resolves to its endpoint against the current document`() {
        val a = LlamaEndpoint("http://10.0.0.5:8080", "10.0.0.5", 8080, "a")
        val b = LlamaEndpoint("http://10.0.0.5:11434", "10.0.0.5", 11434, "b")
        val doc = docOf(a, b) { e -> if (e.port == 8080) router() else ollama() }
        assertEquals(listOf(a), ModelControlEntry.resolve("10.0.0.5/tiny-a", doc, listOf(a, b))!!.endpoints)
        assertEquals(listOf(b), ModelControlEntry.resolve("10.0.0.5/smollm:135m", doc, listOf(a, b))!!.endpoints)
        val all = ModelControlEntry.resolve("~empty", doc, listOf(a, b))!!
        assertEquals(listOf(a, b), all.endpoints); assertTrue(all.needsChooser)
        assertEquals(listOf(a, b), ModelControlEntry.resolve("~more", doc, listOf(a, b))!!.endpoints)
        assertFalse(ModelControlEntry.resolve("10.0.0.5/tiny-a", doc, listOf(a, b))!!.needsChooser)
    }

    @Test fun `an unknown key, a gone host or no document resolves to nothing`() {
        val doc = docOf(ep) { router() }
        assertNull(ModelControlEntry.resolve("10.0.0.5/not-there", doc, listOf(ep)))
        assertNull(ModelControlEntry.resolve("10.9.9.9/tiny-a", doc, listOf(ep)))
        assertNull(ModelControlEntry.resolve("garbage", doc, listOf(ep)))
        assertNull(ModelControlEntry.resolve("", doc, listOf(ep)))
        assertNull(ModelControlEntry.resolve("10.0.0.5/tiny-a", null, listOf(ep)))
        assertNull(ModelControlEntry.resolve("~empty", null, listOf(ep)))
        // a host in the document that is no longer configured is not offered
        assertNull(ModelControlEntry.resolve("10.0.0.5/tiny-a", doc, emptyList()))
    }
}
