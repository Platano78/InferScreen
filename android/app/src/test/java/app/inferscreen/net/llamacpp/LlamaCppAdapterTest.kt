package app.inferscreen.net.llamacpp

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.SeatState
import app.inferscreen.net.FetchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures are hand-trimmed from a live llama-server capture (the model name is neutral). */
class LlamaCppAdapterTest {
    private val modelsBody = """{"models":[{"name":"gemma4-12b","model":"gemma4-12b"}],"object":"list","data":[{"id":"gemma4-12b","object":"model","owned_by":"llamacpp"}]}"""
    private val propsIdle = """{"total_slots":4,"is_sleeping":false,"model_alias":"model-a"}"""
    private fun metrics(decode: Long, processing: Int = 1) = "# TYPE llamacpp:n_decode_total counter\nllamacpp:n_decode_total $decode\n" +
        "llamacpp:predicted_tokens_seconds 99\nllamacpp:requests_processing $processing\nllamacpp:requests_deferred 2\n"

    private val ep = LlamaEndpoint("http://10.0.0.5:8080", "10.0.0.5", 8080, null)
    private fun ok(body: String) = LlamaReply.Http(200, body)
    private fun sample(
        e: LlamaEndpoint = ep, models: LlamaReply = ok(modelsBody), props: LlamaReply = ok(propsIdle),
        metrics: LlamaReply = LlamaReply.Http(404, ""), atMs: Long = 1_000_000L,
    ) = LlamaSample(e, models, props, metrics, atMs)

    private fun doc(r: FetchResult): FleetDoc = (r as FetchResult.Success).doc
    private fun seat(r: FetchResult, i: Int = 0) = doc(r).hosts!![0].seats[i]
    private fun build(vararg s: LlamaSample, a: LlamaCppAdapter = LlamaCppAdapter(), now: Long = 1_000_000L) = a.build(s.toList(), now)

    // seat state rules
    @Test fun `a model list that is not llama cpp's own is not called serving`() {
        // e.g. another OpenAI-style server on the same port: it lists what it could load, not what is loaded
        val st = seat(build(sample(models = ok("""{"object":"list","data":[{"id":"some-model","owned_by":"organization"}]}"""))))
        assertEquals(SeatState.UNKNOWN, st.state)
        assertEquals(LlamaCppAdapter.UNRECOGNISED, st.reason)
        assertEquals(null, st.occupant)
        assertEquals(SeatState.UNKNOWN, seat(build(sample(models = ok("""{"data":[{"id":"x"}]}""")))).state)
    }

    @Test fun `200 with a model is SERVING with the occupant`() {
        val s = seat(build(sample()))
        assertEquals(SeatState.SERVING, s.state); assertTrue(s.httpOk)
        assertEquals("gemma4-12b", s.occupant!!.id)
        assertEquals("GEMMA4-12B", s.occupant!!.shortDisplay); assertEquals("GEMMA4-12B", s.occupant!!.short)
        assertEquals(emptyList<String>(), s.occupant!!.capabilities)
        assertEquals(8080, s.port); assertEquals("8080", s.id); assertEquals("8080", s.label)
    }

    @Test fun `model name falls back to the models list name and is upper-cased, gguf removed, cut to 24`() {
        val body = """{"models":[{"name":"A-Very-Long-Model-Name-For-Testing-Q4.gguf"}],"data":[{"owned_by":"llamacpp"}]}"""
        val s = seat(build(sample(models = ok(body))))
        assertEquals(SeatState.SERVING, s.state)
        assertEquals("A-VERY-LONG-MODEL-NAME-F", s.occupant!!.shortDisplay)
        val s2 = seat(build(sample(models = ok("""{"data":[{"id":"tiny.gguf","owned_by":"llamacpp"}]}"""))))
        assertEquals("TINY", s2.occupant!!.shortDisplay)
    }

    @Test fun `connection refused is EMPTY, deliberately`() {
        val r = build(sample(models = LlamaReply.Refused, props = LlamaReply.Refused, metrics = LlamaReply.Refused))
        val s = seat(r)
        assertEquals(SeatState.EMPTY, s.state); assertFalse(s.httpOk); assertNull(s.occupant)
        assertTrue(doc(r).hosts!![0].reachable)
    }

    @Test fun `timeout is UNREACHABLE and the label names the seat`() {
        val e = ep.copy(label = "desk")
        val ok2 = LlamaEndpoint("http://10.0.0.6:8080", "10.0.0.6", 8080, null)
        val r = build(sample(e = e, models = LlamaReply.Timeout, props = LlamaReply.Timeout, metrics = LlamaReply.Timeout), sample(e = ok2))
        val hosts = doc(r).hosts!!
        assertEquals(SeatState.UNREACHABLE, hosts[0].seats[0].state)
        assertEquals("desk", hosts[0].seats[0].id)
        assertFalse(hosts[0].reachable)
        assertTrue(hosts[1].reachable)
    }

    @Test fun `503 is LOADING`() {
        val s = seat(build(sample(models = LlamaReply.Http(503, """{"error":{"message":"Loading model"}}"""))))
        assertEquals(SeatState.LOADING, s.state); assertNull(s.occupant)
    }

    @Test fun `200 with an empty model list is EMPTY`() {
        assertEquals(SeatState.EMPTY, seat(build(sample(models = ok("""{"object":"list","data":[]}""")))).state)
    }

    @Test fun `500 and other codes are UNKNOWN`() {
        assertEquals(SeatState.UNKNOWN, seat(build(sample(models = LlamaReply.Http(500, "boom")))).state)
        assertEquals(SeatState.UNKNOWN, seat(build(sample(models = LlamaReply.Http(302, "")))).state)
    }

    @Test fun `a garbage body on 200 is UNKNOWN`() {
        assertEquals(SeatState.UNKNOWN, seat(build(sample(models = ok("<html>nope</html>")))).state)
    }

    @Test fun `any other transport failure is UNKNOWN`() {
        assertEquals(SeatState.UNKNOWN, seat(build(sample(models = LlamaReply.Failed("ssl")))).state)
    }

    // slots (from /props) and busy (from /metrics requests_processing)
    @Test fun `props gives the slot count and metrics gives busy`() {
        val idle = seat(build(sample(metrics = ok(metrics(0, processing = 0)))))
        assertEquals(4, idle.slots); assertEquals(0, idle.busySlots); assertEquals(false, idle.busy)
        val busy = seat(build(sample(metrics = ok(metrics(0, processing = 2)))))
        assertEquals(4, busy.slots); assertEquals(2, busy.busySlots); assertEquals(true, busy.busy)
    }

    @Test fun `busy is clamped to the slot count`() {
        val s = seat(build(sample(metrics = ok(metrics(0, processing = 9)))))
        assertEquals(4, s.slots); assertEquals(4, s.busySlots)
    }

    @Test fun `without metrics busy is unknown and slots still come from props`() {
        val s = seat(build(sample(metrics = LlamaReply.Http(404, ""))))
        assertEquals(4, s.slots); assertNull(s.busySlots); assertNull(s.busy)
    }

    @Test fun `props 404 or 501 leaves the slot count unknown and changes nothing else`() {
        for (code in listOf(501, 404)) {
            val s = seat(build(sample(props = LlamaReply.Http(code, ""), metrics = ok(metrics(0, processing = 1)))))
            assertNull(s.slots); assertEquals(SeatState.SERVING, s.state); assertEquals(1, s.busySlots)
        }
    }

    @Test fun `a total_slots that is not a positive int is unknown`() {
        for (b in listOf("""{"total_slots":0}""", """{"total_slots":"4"}""", """{"total_slots":2.5}""", """{}""", "not json")) {
            assertNull(seat(build(sample(props = ok(b)))).slots)
        }
    }

    @Test fun `a sleeping server is EMPTY with no model name, busy or rate`() {
        val s = seat(build(sample(props = ok("""{"total_slots":4,"is_sleeping":true}"""), metrics = ok(metrics(5)))))
        assertEquals(SeatState.EMPTY, s.state)
        assertEquals("asleep (idle)", s.reason)
        assertNull(s.occupant); assertNull(s.busySlots); assertNull(s.busy); assertNull(s.decodesPerS)
    }

    // metrics and rate
    @Test fun `metrics absent leaves every metrics field null`() {
        val s = seat(build(sample()))
        assertNull(s.decodesPerS); assertNull(s.windowS); assertNull(s.requestsProcessing); assertNull(s.requestsDeferred)
    }

    @Test fun `first sample has no rate but carries the gauges`() {
        val s = seat(build(sample(metrics = ok(metrics(6000)))))
        assertNull(s.decodesPerS); assertNull(s.windowS)
        assertEquals(1, s.requestsProcessing); assertEquals(2, s.requestsDeferred)
    }

    @Test fun `second sample rate is delta over seconds, never predicted_tokens_seconds`() {
        val a = LlamaCppAdapter()
        build(sample(metrics = ok(metrics(6000)), atMs = 1_000_000L), a = a)
        val s = seat(build(sample(metrics = ok(metrics(6500)), atMs = 1_010_000L), a = a, now = 1_010_000L))
        assertEquals(50.0, s.decodesPerS!!, 1e-9); assertEquals(10.0, s.windowS!!, 1e-9)
    }

    @Test fun `counter reset gives null then recovers`() {
        val a = LlamaCppAdapter()
        build(sample(metrics = ok(metrics(6000)), atMs = 1_000_000L), a = a)
        val reset = seat(build(sample(metrics = ok(metrics(10)), atMs = 1_005_000L), a = a))
        assertNull(reset.decodesPerS); assertNull(reset.windowS)
        val next = seat(build(sample(metrics = ok(metrics(60)), atMs = 1_010_000L), a = a))
        assertEquals(10.0, next.decodesPerS!!, 1e-9)
    }

    @Test fun `a gap in metrics forgets the previous sample`() {
        val a = LlamaCppAdapter()
        build(sample(metrics = ok(metrics(100)), atMs = 1_000_000L), a = a)
        build(sample(metrics = LlamaReply.Http(404, ""), atMs = 1_005_000L), a = a)
        val s = seat(build(sample(metrics = ok(metrics(900)), atMs = 1_010_000L), a = a))
        assertNull(s.decodesPerS)
    }

    @Test fun `rates are kept per endpoint`() {
        val a = LlamaCppAdapter()
        val e2 = LlamaEndpoint("http://10.0.0.5:8081", "10.0.0.5", 8081, null)
        build(sample(metrics = ok(metrics(100)), atMs = 0L), sample(e = e2, metrics = ok(metrics(5000)), atMs = 0L), a = a)
        val r = build(sample(metrics = ok(metrics(200)), atMs = 10_000L), sample(e = e2, metrics = ok(metrics(5010)), atMs = 10_000L), a = a)
        assertEquals(10.0, seat(r, 0).decodesPerS!!, 1e-9)
        assertEquals(1.0, seat(r, 1).decodesPerS!!, 1e-9)
    }

    // document shape
    @Test fun `two endpoints on one host make one host with two seats and honest host activity`() {
        val e2 = LlamaEndpoint("http://10.0.0.5:8081", "10.0.0.5", 8081, "second")
        val a = LlamaCppAdapter()
        build(sample(metrics = ok(metrics(0)), atMs = 0L), sample(e = e2, props = LlamaReply.Http(501, ""), metrics = ok(metrics(0)), atMs = 0L), a = a)
        val r = build(
            sample(metrics = ok(metrics(100)), atMs = 10_000L),
            sample(e = e2, props = LlamaReply.Http(501, ""), metrics = ok(metrics(300)), atMs = 10_000L), a = a,
        )
        val d = doc(r)
        assertEquals(1, d.hosts!!.size)
        val h = d.hosts!![0]
        assertEquals("10.0.0.5", h.id); assertEquals("*.0.5", h.label); assertNull(h.role)
        assertEquals(listOf("8080", "second"), h.seats.map { it.id })
        // slot count known on one seat only (props 501 on the other): summed over the known seat, not padded with zero;
        // busy comes from each seat's metrics
        assertEquals(2, h.activity!!.busySlots); assertEquals(4, h.activity!!.slots)
        assertEquals(30.0, h.activity!!.decodesPerS!!, 1e-9)
        assertNull(h.activity!!.intensity)
    }

    @Test fun `host activity is null where nothing is known`() {
        val h = doc(build(sample(props = LlamaReply.Http(501, "")))).hosts!![0]
        assertNull(h.activity!!.busySlots); assertNull(h.activity!!.slots); assertNull(h.activity!!.decodesPerS)
    }

    @Test fun `document fields the source cannot know are absent`() {
        val d = doc(build(sample(), now = 1_700_000_123_000L))
        assertEquals("inferscreen-direct/llamacpp", d.schema); assertEquals(5.0, d.pollIntervalS, 0.0)
        assertNull(d.intensity); assertNull(d.tier); assertEquals(1_700_000_123L, d.generatedAtEpoch)
        assertTrue(d.warnings.isEmpty()); assertNull(d.relay); assertNull(d.stale)
        val h = d.hosts!![0]
        assertNull(h.thermals); assertNull(h.leaf); assertNull(h.memory)
        assertEquals("not available from this server", h.memoryReason)
        assertTrue(h.aux.isEmpty()); assertTrue(h.commands.flip.isEmpty())
        assertEquals(0.0, h.ageS!!, 0.0); assertNotNull(h.checkedAtEpoch)
    }

    @Test fun `every endpoint timing out is a Failure, not a board of question marks`() {
        val t = LlamaReply.Timeout
        val r = build(sample(models = t, props = t, metrics = t))
        assertEquals(FetchResult.Failure("no server answered"), r)
    }

    @Test fun `no endpoints is a Failure`() {
        assertTrue(LlamaCppAdapter().build(emptyList(), 0L) is FetchResult.Failure)
    }

    @Test fun `a refused endpoint alone is a document, since refused is an answer`() {
        val r = build(sample(models = LlamaReply.Refused, props = LlamaReply.Refused, metrics = LlamaReply.Refused))
        assertTrue(r is FetchResult.Success)
    }

    // host label: the Board column holds 11 characters, a cut-off address is a wrong address
    @Test fun `ipv4 literal is shortened to its last two octets, id stays whole`() {
        assertEquals("*.1.50", LlamaCppAdapter.hostLabel("10.0.1.50"))
        assertEquals("*.1.51", LlamaCppAdapter.hostLabel("10.0.1.51"))
        val e = LlamaEndpoint("http://10.0.1.50:8080", "10.0.1.50", 8080, null)
        val h = doc(build(sample(e = e))).hosts!![0]
        assertEquals("10.0.1.50", h.id); assertEquals("*.1.50", h.label)
    }

    @Test fun `a name keeps its label and loses a trailing dot local`() {
        assertEquals("desk", LlamaCppAdapter.hostLabel("desk"))
        assertEquals("desk", LlamaCppAdapter.hostLabel("desk.local"))
        assertEquals("gpu.lan", LlamaCppAdapter.hostLabel("gpu.lan"))
        assertEquals("1.2.3.4.example", LlamaCppAdapter.hostLabel("1.2.3.4.example"))
    }

    @Test fun `an ipv6 literal is left as is`() {
        assertEquals("[fe80::1]", LlamaCppAdapter.hostLabel("[fe80::1]"))
        assertEquals("::1", LlamaCppAdapter.hostLabel("::1"))
    }

    // Ollama and llama-swap
    private fun other(kind: DirectKind, reply: LlamaReply, e: LlamaEndpoint = ep) =
        LlamaSample(e, reply, LlamaReply.Refused, LlamaReply.Refused, 1_000_000L, kind)
    private val ps2 = """{"models":[{"name":"mistral:latest","size":1,"context_length":4096},{"name":"A-Very-Long-Ollama-Model-Name-Beyond-Cut:7b"}]}"""

    @Test fun `ollama two loaded models are two seats with every number null`() {
        val h = doc(build(other(DirectKind.OLLAMA, ok(ps2)))).hosts!![0]
        assertEquals(2, h.seats.size)
        val a = h.seats[0]
        assertEquals(SeatState.SERVING, a.state); assertTrue(a.httpOk); assertEquals(8080, a.port)
        assertEquals("mistral:latest", a.id); assertEquals("8080", a.label)
        assertEquals("mistral:latest", a.occupant!!.id); assertEquals("MISTRAL:LATEST", a.occupant!!.shortDisplay)
        assertEquals("A-VERY-LONG-OLLAMA-MODE", h.seats[1].occupant!!.shortDisplay!!.take(23))
        assertEquals(24, h.seats[1].occupant!!.shortDisplay!!.length)
        for (s in h.seats) {
            assertNull(s.slots); assertNull(s.busySlots); assertNull(s.busy); assertNull(s.decodesPerS)
            assertNull(s.requestsProcessing); assertNull(s.requestsDeferred)
        }
        assertNull(h.activity!!.busySlots); assertNull(h.activity!!.decodesPerS)
    }

    @Test fun `ollama and llama-swap seats are labelled by the endpoint label, the id stays the model`() {
        val e = ep.copy(label = "desk")
        for (k in listOf(DirectKind.OLLAMA, DirectKind.LLAMA_SWAP)) {
            val body = if (k == DirectKind.OLLAMA) ps2 else """{"running":[{"model":"qwen","state":"ready"}]}"""
            for (s in doc(build(other(k, ok(body), e))).hosts!![0].seats) {
                assertEquals("desk", s.label); assertNotEquals(s.id, s.label)
            }
        }
    }

    @Test fun `ollama empty list unreadable and other codes`() {
        val e = seat(build(other(DirectKind.OLLAMA, ok("""{"models":[]}"""))))
        assertEquals(SeatState.EMPTY, e.state); assertEquals("no model loaded", e.reason); assertEquals("8080", e.id)
        val u = seat(build(other(DirectKind.OLLAMA, ok("<html>"))))
        assertEquals(SeatState.UNKNOWN, u.state); assertEquals("unreadable model list", u.reason)
        val c = seat(build(other(DirectKind.OLLAMA, LlamaReply.Http(500, ""))))
        assertEquals(SeatState.UNKNOWN, c.state); assertEquals("HTTP 500", c.reason); assertFalse(c.httpOk)
    }

    @Test fun `ollama refused is EMPTY and timeout is UNREACHABLE`() {
        assertEquals(SeatState.EMPTY, seat(build(other(DirectKind.OLLAMA, LlamaReply.Refused))).state)
        val s = seat(build(other(DirectKind.LLAMA_SWAP, LlamaReply.Timeout), other(DirectKind.OLLAMA, ok(ps2), ep.copy(baseUrl = "http://10.0.0.6:1", host = "10.0.0.6", port = 1))))
        assertEquals(SeatState.UNREACHABLE, s.state); assertEquals("timed out", s.reason)
    }

    @Test fun `llama-swap states ready starting and other`() {
        val body = """{"running":[{"model":"qwen","state":"ready","name":"Qwen Big"},{"model":"llama","state":"starting"},{"model":"x","state":"stopping","name":" "}]}"""
        val h = doc(build(other(DirectKind.LLAMA_SWAP, ok(body)))).hosts!![0]
        assertEquals(3, h.seats.size)
        val (a, b, c) = h.seats
        assertEquals(SeatState.SERVING, a.state); assertEquals("qwen", a.id); assertEquals("qwen", a.occupant!!.id)
        assertEquals("QWEN BIG", a.occupant!!.shortDisplay); assertTrue(a.httpOk)
        assertEquals(SeatState.LOADING, b.state); assertEquals("starting", b.reason); assertEquals("LLAMA", b.occupant!!.shortDisplay)
        assertEquals(SeatState.UNKNOWN, c.state); assertEquals("stopping", c.reason); assertEquals("X", c.occupant!!.shortDisplay)
        for (s in h.seats) {
            assertNull(s.slots); assertNull(s.busySlots); assertNull(s.busy); assertNull(s.decodesPerS)
            assertNull(s.requestsProcessing); assertNull(s.requestsDeferred)
        }
    }

    @Test fun `llama-swap empty unreadable and other codes`() {
        val e = seat(build(other(DirectKind.LLAMA_SWAP, ok("""{"running":[]}"""))))
        assertEquals(SeatState.EMPTY, e.state); assertEquals("no model running", e.reason)
        val u = seat(build(other(DirectKind.LLAMA_SWAP, ok("nope"))))
        assertEquals(SeatState.UNKNOWN, u.state); assertEquals("unreadable model list", u.reason)
        val c = seat(build(other(DirectKind.LLAMA_SWAP, LlamaReply.Http(502, ""))))
        assertEquals("HTTP 502", c.reason)
    }
}
