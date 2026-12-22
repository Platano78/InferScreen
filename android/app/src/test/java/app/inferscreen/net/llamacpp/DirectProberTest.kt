package app.inferscreen.net.llamacpp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections

class DirectProberTest {
    private val ep = LlamaEndpoint("http://10.0.0.5:8080", "10.0.0.5", 8080, null)
    private fun ok(body: String) = LlamaReply.Http(200, body)
    private val nf = LlamaReply.Http(404, "")
    private var clock = 0L

    /** A scripted server: path -> reply (default 404). Records every path asked, in order. */
    private class Fake(val routes: MutableMap<String, LlamaReply>) {
        val asked = ArrayList<String>()
        val get: (String) -> LlamaReply = { url ->
            val path = url.removePrefix("http://10.0.0.5:8080")
            asked += path
            routes[path] ?: LlamaReply.Http(404, "")
        }
        fun take(): List<String> = asked.toList().also { asked.clear() }
    }

    private val swapBody = """{"running":[{"model":"qwen","state":"ready"}]}"""
    private val ollamaPs = """{"models":[{"name":"mistral:latest"}]}"""
    private val llamaModels = """{"data":[{"id":"gemma","owned_by":"llamacpp"}]}"""

    @Test fun `llama-swap endpoint only ever sees running`() {
        val f = Fake(mutableMapOf("/running" to ok(swapBody)))
        val p = DirectProber(f.get, { clock })
        repeat(3) { p.probe(ep) }
        assertEquals(listOf("/running", "/running", "/running"), f.take())
    }

    @Test fun `ollama detected in cycle one then only api ps`() {
        val f = Fake(mutableMapOf("/api/version" to ok("""{"version":"0.5.1"}"""), "/api/ps" to ok(ollamaPs)))
        val p = DirectProber(f.get, { clock })
        val s = p.probe(ep)
        assertEquals(DirectKind.OLLAMA, s.kind)
        assertEquals(listOf("/running", "/api/version", "/api/ps"), f.take())
        p.probe(ep); p.probe(ep)
        assertEquals(listOf("/api/ps", "/api/ps"), f.take())
    }

    @Test fun `llama cpp detected in cycle one then only its three`() {
        val f = Fake(mutableMapOf("/v1/models" to ok(llamaModels)))
        val p = DirectProber(f.get, { clock })
        assertEquals(DirectKind.LLAMA_CPP, p.probe(ep).kind)
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/props", "/metrics"), f.take())
        p.probe(ep)
        assertEquals(listOf("/v1/models", "/props", "/metrics"), f.take())
    }

    @Test fun `a broken or 5xx answer on running stops detection for the cycle`() {
        for (bad in listOf(LlamaReply.Failed("reset"), LlamaReply.Http(500, ""), LlamaReply.Http(401, ""), LlamaReply.Http(403, ""), LlamaReply.Http(400, ""), LlamaReply.Http(405, ""), LlamaReply.Http(302, ""))) {
            val f = Fake(mutableMapOf("/running" to bad, "/v1/models" to ok(llamaModels)))
            val p = DirectProber(f.get, { clock })
            val s = p.probe(ep)
            assertEquals(listOf("/running"), f.take())
            assertTrue(s.models is LlamaReply.Failed)
            p.probe(ep)
            assertEquals("detects again next cycle", listOf("/running"), f.take())
        }
    }

    @Test fun `a cached kind is detected again after the recheck time`() {
        val f = Fake(mutableMapOf("/v1/models" to ok(llamaModels)))
        val p = DirectProber(f.get, { clock })
        p.probe(ep); f.take()
        clock = DirectProber.RECHECK_MS - 1
        p.probe(ep)
        assertEquals(listOf("/v1/models", "/props", "/metrics"), f.take())
        // the server on that port is now llama-swap: it must be noticed, and asked nothing but /running from then on
        f.routes["/running"] = ok(swapBody)
        clock = DirectProber.RECHECK_MS
        assertEquals(DirectKind.LLAMA_SWAP, p.probe(ep).kind)
        assertEquals(listOf("/running"), f.take())
        clock += 1000
        p.probe(ep)
        assertEquals(listOf("/running"), f.take())
    }

    @Test fun `running 200 without a running array is not llama-swap`() {
        val f = Fake(mutableMapOf("/running" to ok("""{"hello":1}"""), "/v1/models" to ok(llamaModels)))
        assertEquals(DirectKind.LLAMA_CPP, DirectProber(f.get, { clock }).probe(ep).kind)
    }

    @Test fun `api version 200 without a string version is not ollama`() {
        val f = Fake(mutableMapOf("/api/version" to ok("""{"version":5}"""), "/v1/models" to ok(llamaModels)))
        assertEquals(DirectKind.LLAMA_CPP, DirectProber(f.get, { clock }).probe(ep).kind)
    }

    @Test fun `refused or timed out on the first request is exactly one request`() {
        for (r in listOf(LlamaReply.Refused, LlamaReply.Timeout)) {
            val f = Fake(mutableMapOf("/running" to r))
            val s = DirectProber(f.get, { clock }).probe(ep)
            assertEquals(listOf("/running"), f.take())
            assertEquals(r, s.models)
        }
    }

    @Test fun `a known kind that goes dead is one request that cycle`() {
        val f = Fake(mutableMapOf("/api/version" to ok("""{"version":"1"}"""), "/api/ps" to ok(ollamaPs)))
        val p = DirectProber(f.get, { clock })
        p.probe(ep); f.take()
        f.routes["/api/ps"] = LlamaReply.Timeout
        p.probe(ep)
        assertEquals(listOf("/api/ps"), f.take())
    }

    @Test fun `an ollama endpoint whose api ps turns 404 is detected again`() {
        val f = Fake(mutableMapOf("/api/version" to ok("""{"version":"1"}"""), "/api/ps" to ok(ollamaPs)))
        val p = DirectProber(f.get, { clock })
        p.probe(ep); f.take()
        f.routes["/api/ps"] = nf
        p.probe(ep)
        assertEquals(listOf("/api/ps"), f.take())
        p.probe(ep)
        assertEquals(listOf("/running", "/api/version", "/api/ps"), f.take())
    }

    @Test fun `a 503 keeps the kind`() {
        val f = Fake(mutableMapOf("/v1/models" to ok(llamaModels)))
        val p = DirectProber(f.get, { clock })
        p.probe(ep); f.take()
        f.routes["/v1/models"] = LlamaReply.Http(503, "")
        p.probe(ep); f.take()
        p.probe(ep)
        // 503 is not llama.cpp's list, so /props and /metrics are not asked (only a confirmed llama.cpp gets them)
        assertEquals(listOf("/v1/models"), f.take())
    }

    // com.sun.net.httpserver is not on this module's Kotlin compile classpath, so the canned server is a plain
    // ServerSocket speaking HTTP/1.0; the client side is the real DirectHttp.get.
    @Test fun `real http get sends only GET to an ollama-like server`() {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val seen = Collections.synchronizedList(ArrayList<String>())
        val t = Thread {
            try {
                while (true) {
                    server.accept().use { c ->
                        val line = c.getInputStream().bufferedReader().readLine() ?: return@use
                        val parts = line.split(' ')
                        seen += parts[0] + " " + parts[1]
                        val (code, body) = when (parts[1]) {
                            "/api/version" -> 200 to """{"version":"0.5.1"}"""
                            "/api/ps" -> 200 to ollamaPs
                            else -> 404 to ""
                        }
                        val b = body.toByteArray()
                        c.getOutputStream().write(("HTTP/1.0 $code X\r\nContent-Length: ${b.size}\r\n\r\n").toByteArray() + b)
                    }
                }
            } catch (e: Exception) { /* closed */ }
        }
        t.isDaemon = true; t.start()
        try {
            val port = server.localPort
            val e = LlamaEndpoint("http://127.0.0.1:$port", "127.0.0.1", port, null)
            val p = DirectProber({ DirectHttp.get(it) }, { 0L })
            val s1 = p.probe(e)
            val s2 = p.probe(e)
            assertEquals(DirectKind.OLLAMA, s1.kind); assertEquals(DirectKind.OLLAMA, s2.kind)
            assertEquals(listOf("/running", "/api/version", "/api/ps", "/api/ps"), seen.map { it.substringAfter(' ') })
            assertTrue(seen.all { it.startsWith("GET ") })
        } finally { server.close() }
    }
}
