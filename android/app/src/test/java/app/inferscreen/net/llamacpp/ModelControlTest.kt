package app.inferscreen.net.llamacpp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one place that builds a changing request and reads its reply. Shapes are the ones measured on real servers. */
class ModelControlTest {
    private val base = "http://10.0.0.5:8080"
    private fun plan(k: ControlKind, a: ControlAction, id: String) = ModelControl.plan(k, a, base, id)
    private fun http(code: Int, body: String = "") = LlamaReply.Http(code, body)

    @Test fun `router load and unload`() {
        val l = plan(ControlKind.ROUTER, ControlAction.LOAD, "tiny-a")
        assertEquals("POST", l.method); assertEquals("$base/models/load", l.url); assertEquals("""{"model":"tiny-a"}""", l.body)
        assertEquals(ModelControl.QUICK_READ_MS, l.readTimeoutMs)
        val u = plan(ControlKind.ROUTER, ControlAction.UNLOAD, "tiny-a")
        assertEquals("POST", u.method); assertEquals("$base/models/unload", u.url); assertEquals("""{"model":"tiny-a"}""", u.body)
    }

    @Test fun `llama-swap load is a GET of the upstream health and unload a POST without body`() {
        val l = plan(ControlKind.LLAMA_SWAP, ControlAction.LOAD, "tiny-a")
        assertEquals("GET", l.method); assertEquals("$base/upstream/tiny-a/health", l.url); assertNull(l.body)
        assertEquals(ModelControl.BLOCKING_READ_MS, l.readTimeoutMs)
        val u = plan(ControlKind.LLAMA_SWAP, ControlAction.UNLOAD, "tiny-a")
        assertEquals("POST", u.method); assertEquals("$base/api/models/unload/tiny-a", u.url); assertNull(u.body)
        assertEquals(ModelControl.QUICK_READ_MS, u.readTimeoutMs)
    }

    @Test fun `ollama load has no keep_alive and unload has keep_alive 0`() {
        val l = plan(ControlKind.OLLAMA, ControlAction.LOAD, "smollm:135m")
        assertEquals("POST", l.method); assertEquals("$base/api/generate", l.url)
        assertEquals("""{"model":"smollm:135m"}""", l.body)
        assertEquals(ModelControl.BLOCKING_READ_MS, l.readTimeoutMs)
        val u = plan(ControlKind.OLLAMA, ControlAction.UNLOAD, "smollm:135m")
        assertEquals("POST", u.method); assertEquals("$base/api/generate", u.url)
        val j = JSONObject(u.body!!)
        assertEquals("smollm:135m", j.getString("model")); assertEquals(0, j.getInt("keep_alive")); assertEquals(2, j.length())
        assertEquals(ModelControl.QUICK_READ_MS, u.readTimeoutMs)
    }

    @Test fun `ids with slash space colon are percent-encoded per segment in a path`() {
        assertEquals("$base/upstream/org/my%20model%3A7b/health", plan(ControlKind.LLAMA_SWAP, ControlAction.LOAD, "org/my model:7b").url)
        assertEquals("$base/api/models/unload/org/my%20model%3A7b", plan(ControlKind.LLAMA_SWAP, ControlAction.UNLOAD, "org/my model:7b").url)
        assertEquals("$base/upstream/caf%C3%A9/health", plan(ControlKind.LLAMA_SWAP, ControlAction.LOAD, "café").url)
    }

    @Test fun `an id can not inject a path or a query`() {
        val u = plan(ControlKind.LLAMA_SWAP, ControlAction.LOAD, "a?x=1#f/../b\n").url
        assertTrue(u, u.startsWith("$base/upstream/a%3Fx%3D1%23f/%2E%2E/b%0A/health"))
        assertTrue(u, !u.contains('?') && !u.contains('#') && !u.contains("/../") && !u.contains('\n'))
    }

    @Test fun `ids go into bodies through json, quotes and braces stay data`() {
        val id = "a\"},\"keep_alive\":-1,\"x\":{\"y"
        val b = JSONObject(plan(ControlKind.OLLAMA, ControlAction.LOAD, id).body!!)
        assertEquals(id, b.getString("model")); assertEquals(1, b.length())
        assertEquals(id, JSONObject(plan(ControlKind.ROUTER, ControlAction.LOAD, id).body!!).getString("model"))
    }

    // ---- interpret: each measured reply

    @Test fun `router replies`() {
        val r = ControlKind.ROUTER
        assertEquals(ControlOutcome.Asked, ModelControl.interpret(r, ControlAction.LOAD, http(200, """{"success":true}""")))
        assertEquals(ControlOutcome.Done, ModelControl.interpret(r, ControlAction.UNLOAD, http(200, """{"success":true}""")))
        assertEquals(ControlOutcome.NotFound, ModelControl.interpret(r, ControlAction.LOAD, http(404, """{"error":{"message":"File Not Found"}}""")))
        assertEquals(ControlOutcome.NotRunning, ModelControl.interpret(r, ControlAction.UNLOAD, http(400, """{"error":{"message":"model is not running"}}""")))
        assertEquals(ControlOutcome.Refused(400), ModelControl.interpret(r, ControlAction.LOAD, http(400)))
        assertEquals(ControlOutcome.Refused(500), ModelControl.interpret(r, ControlAction.LOAD, http(500)))
        assertEquals(ControlOutcome.Refused(302), ModelControl.interpret(r, ControlAction.LOAD, http(302)))
    }

    @Test fun `llama-swap replies`() {
        val s = ControlKind.LLAMA_SWAP
        assertEquals(ControlOutcome.Asked, ModelControl.interpret(s, ControlAction.LOAD, http(200, "ok")))
        assertEquals(ControlOutcome.NotFound, ModelControl.interpret(s, ControlAction.LOAD, http(404, """{"src":"llama-swap","error":{"message":"model not found"}}""")))
        // the upstream has no /health route: the swap still happened
        assertEquals(ControlOutcome.Asked, ModelControl.interpret(s, ControlAction.LOAD, http(404, "404 page not found")))
        assertEquals(ControlOutcome.Asked, ModelControl.interpret(s, ControlAction.LOAD, http(404, """{"error":"x"}""")))
        assertEquals(ControlOutcome.Asked, ModelControl.interpret(s, ControlAction.LOAD, http(404, "")))
        assertEquals(ControlOutcome.Done, ModelControl.interpret(s, ControlAction.UNLOAD, http(200, "OK")))
        assertEquals(ControlOutcome.NotFound, ModelControl.interpret(s, ControlAction.UNLOAD, http(404, "model not found")))
        assertEquals(ControlOutcome.Refused(502), ModelControl.interpret(s, ControlAction.LOAD, http(502)))
    }

    @Test fun `ollama replies`() {
        val o = ControlKind.OLLAMA
        assertEquals(ControlOutcome.Done, ModelControl.interpret(o, ControlAction.LOAD, http(200, """{"model":"m","response":"","done":true,"done_reason":"load"}""")))
        assertEquals(ControlOutcome.Done, ModelControl.interpret(o, ControlAction.UNLOAD, http(200, """{"model":"m","response":"","done":true,"done_reason":"unload"}""")))
        assertEquals(ControlOutcome.Asked, ModelControl.interpret(o, ControlAction.LOAD, http(200, "{}")))
        assertEquals(ControlOutcome.NotFound, ModelControl.interpret(o, ControlAction.LOAD, http(404, """{"error":"model 'x' not found"}""")))
        assertEquals(ControlOutcome.Refused(500), ModelControl.interpret(o, ControlAction.UNLOAD, http(500)))
    }

    @Test fun `a key demand is its own outcome for every kind`() {
        for (k in ControlKind.values()) for (a in ControlAction.values()) for (c in listOf(401, 403)) {
            assertEquals(ControlOutcome.NeedsKey, ModelControl.interpret(k, a, http(c)))
        }
    }

    @Test fun `no answer, and a read timeout that only a blocking load calls still working`() {
        val rt = LlamaReply.Failed(ModelControl.READ_TIMEOUT)
        assertEquals(ControlOutcome.StillWorking, ModelControl.interpret(ControlKind.LLAMA_SWAP, ControlAction.LOAD, rt))
        assertEquals(ControlOutcome.StillWorking, ModelControl.interpret(ControlKind.OLLAMA, ControlAction.LOAD, rt))
        assertEquals(ControlOutcome.NoAnswer, ModelControl.interpret(ControlKind.ROUTER, ControlAction.LOAD, rt))
        assertEquals(ControlOutcome.NoAnswer, ModelControl.interpret(ControlKind.LLAMA_SWAP, ControlAction.UNLOAD, rt))
        for (k in ControlKind.values()) for (a in ControlAction.values()) {
            assertEquals(ControlOutcome.NoAnswer, ModelControl.interpret(k, a, LlamaReply.Timeout))
            assertEquals(ControlOutcome.NoAnswer, ModelControl.interpret(k, a, LlamaReply.Refused))
            assertEquals(ControlOutcome.NoAnswer, ModelControl.interpret(k, a, LlamaReply.Failed("reset")))
        }
    }
}
