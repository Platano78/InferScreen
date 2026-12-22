package app.inferscreen.net.llamacpp

import app.inferscreen.model.SeatState
import app.inferscreen.net.FetchResult
import org.junit.Assert.assertEquals
import org.junit.Test

/** Probe then adapter against a fake LM Studio, using only entry points that exist for every kind. */
class LmStudioEndToEndTest {
    private val ep = LlamaEndpoint("http://10.0.0.5:1234", "10.0.0.5", 1234, null)

    @Test fun `a loaded LM Studio model becomes a SERVING seat`() {
        val v1 = """{"data":[{"id":"model-a","object":"model","owned_by":"organization_owner"},{"id":"model-b","object":"model","owned_by":"organization_owner"}],"object":"list"}"""
        val v0 = """{"data":[{"id":"model-a","object":"model","type":"llm","state":"not-loaded"},{"id":"model-b","object":"model","type":"llm","state":"loaded"}],"object":"list"}"""
        val get: (String) -> LlamaReply = { url ->
            when (val path = url.removePrefix("http://10.0.0.5:1234")) {
                "/v1/models" -> LlamaReply.Http(200, v1)
                "/api/v0/models" -> LlamaReply.Http(200, v0)
                else -> LlamaReply.Http(200, """{"error":"Unexpected endpoint or method. (GET $path)"}""")
            }
        }
        val prober = DirectProber(get, { 0L })
        repeat(2) {
            val sample = prober.probe(ep)
            val seats = ((LlamaCppAdapter().build(listOf(sample), 1_000_000L)) as FetchResult.Success).doc.hosts!![0].seats
            assertEquals(listOf("model-b"), seats.map { it.id })
            assertEquals(SeatState.SERVING, seats.single().state)
            assertEquals("model-b", seats.single().occupant!!.id)
        }
    }
}
