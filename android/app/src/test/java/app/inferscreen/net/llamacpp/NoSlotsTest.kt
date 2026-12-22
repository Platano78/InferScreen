package app.inferscreen.net.llamacpp

import app.inferscreen.ui.firstrun.FirstRunScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** GET /slots wakes a sleeping llama.cpp server and reloads its model, so the app never sends it: not in a poll,
 *  not in the first-run scan. /props and /metrics do not wake it. Uses only the probe and scan entry points. */
class NoSlotsTest {
    private val ep = LlamaEndpoint("http://10.0.0.5:8080", "10.0.0.5", 8080, null)
    private fun ok(b: String) = LlamaReply.Http(200, b)
    private val models = """{"data":[{"id":"model-a","owned_by":"llamacpp"}]}"""
    private val awake = """{"total_slots":4,"is_sleeping":false}"""
    private val asleep = """{"total_slots":4,"is_sleeping":true}"""

    private fun asked(props: String?, cycles: Int = 2): List<String> {
        val log = ArrayList<String>()
        val p = DirectProber({ url ->
            val path = url.removePrefix("http://10.0.0.5:8080"); log += path
            when (path) {
                "/v1/models" -> ok(models)
                "/props" -> if (props == null) LlamaReply.Http(404, "") else ok(props)
                "/metrics" -> ok("llamacpp:requests_processing 1\n")
                else -> LlamaReply.Http(404, "")
            }
        }, { 0L })
        repeat(cycles) { p.probe(ep) }
        return log
    }

    @Test fun `a poll cycle never asks slots`() {
        val log = asked(awake)
        assertFalse(log.any { it.contains("/slots") })
        assertEquals(listOf("/running", "/api/version", "/v1/models", "/props", "/metrics", "/v1/models", "/props", "/metrics"), log)
    }

    @Test fun `props failing does not fall back to slots`() {
        assertFalse(asked(null).any { it.contains("/slots") })
    }

    @Test fun `a sleeping server is not asked for metrics or slots`() {
        val log = asked(asleep)
        assertFalse(log.any { it == "/metrics" || it.contains("/slots") })
        assertTrue(log.contains("/props"))
    }

    @Test fun `the scan probe never asks slots`() {
        val log = ArrayList<String>()
        FirstRunScan(
            connect = { _, _ -> true },
            get = { url -> log += url; if (url.endsWith("/v1/models")) ok(models) else if (url.endsWith("/props")) ok(awake) else LlamaReply.Http(404, "") },
            nowMs = { 0L },
        ).scan(listOf("10.0.0.5"), { false }, { _, _ -> }, { })
        assertTrue(log.any { it.endsWith("/props") })
        assertFalse(log.any { it.contains("/slots") })
    }
}
