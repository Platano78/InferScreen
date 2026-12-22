package app.inferscreen.ui.firstrun

import app.inferscreen.net.llamacpp.DirectKind
import app.inferscreen.net.llamacpp.DirectProber
import app.inferscreen.net.llamacpp.LlamaEndpoint
import app.inferscreen.net.llamacpp.LlamaReply
import app.inferscreen.net.llamacpp.LlamaSample

data class FoundServer(val host: String, val port: Int, val kind: DirectKind, val capability: String) {
    val baseUrl: String get() = "http://$host:$port"
}

/** Looks for servers on given hosts. Step 1 a TCP connect per address:port, step 2 (only if it accepted) one
 *  [DirectProber] detection, which sends GETs only. Pure apart from the two functions it is given, so tests use fakes.
 *  Nothing is reported once [cancelled] is true. */
class FirstRunScan(
    private val connect: (host: String, port: Int) -> Boolean,
    get: (String) -> LlamaReply,
    private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val rawGet = get
    private val lock = Any()

    /** [deadlineMs] after the start (by the injected clock) the scan is cancelled as if [cancelled] had turned true:
     *  no further connect or GET, nothing reported. [parallel] runs the given tasks (one per host) and returns when all are done; the default is one after another. */
    fun scan(
        hosts: List<String>,
        cancelled: () -> Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
        onFound: (FoundServer) -> Unit,
        parallel: (List<() -> Unit>) -> Unit = { tasks -> tasks.forEach { it() } },
        deadlineMs: Long = DEADLINE_MS,
    ) {
        val start = nowMs()
        val stop = { cancelled() || nowMs() - start >= deadlineMs }
        // One probe is several GETs in a row. Once the scan is cancelled or past its deadline no further GET starts:
        // the probe gets a failed reply instead of a request. A GET already sent can still finish; nothing is reported.
        val prober = DirectProber({ url -> if (stop()) LlamaReply.Failed("scan stopped") else rawGet(url) }, nowMs)
        var done = 0
        val total = hosts.size
        parallel(hosts.map { host ->
            {
                if (!stop()) {
                    val found = PORTS.mapNotNull { port -> checkOne(host, port, stop, prober) }
                    synchronized(lock) {
                        if (!stop()) {
                            found.forEach(onFound)
                            done++
                            onProgress(done, total)
                        }
                    }
                }
            }
        })
    }

    private fun checkOne(host: String, port: Int, cancelled: () -> Boolean, prober: DirectProber): FoundServer? {
        if (cancelled()) return null
        if (!connect(host, port)) return null
        if (cancelled()) return null
        val s = prober.probe(LlamaEndpoint("http://$host:$port", host, port, null))
        return if (listed(s)) FoundServer(host, port, s.kind, capability(s)) else null
    }

    companion object {
        val PORTS = listOf(8080, 8081, 1234, 11434)
        const val DEADLINE_MS = 30_000L

        /** A usable answer: llama-swap, Ollama or LM Studio detected (the prober only says so after its own check passed), or
         *  llama.cpp's /v1/models said 200 or 503. A dead or unrelated port comes back as a failed llama.cpp sample. */
        private fun listed(s: LlamaSample): Boolean {
            val m = s.models as? LlamaReply.Http ?: return false
            return when (s.kind) {
                DirectKind.LLAMA_SWAP, DirectKind.OLLAMA, DirectKind.LM_STUDIO -> true
                // only a list that says it is llama.cpp's: another OpenAI-style server on 8080 is not offered as one
                DirectKind.LLAMA_CPP -> m.code == 200 && app.inferscreen.net.llamacpp.LlamaCppAdapter.isLlamaCpp(m.body) ||
                    (m.code == 503 && isLoadingError(m.body)) // llama.cpp's own error while a model loads
            }
        }

        /** llama.cpp's loading reply: JSON with `error.message` containing "Loading model". */
        fun isLoadingError(body: String): Boolean = try {
            org.json.JSONObject(body).optJSONObject("error")?.optString("message", "")?.contains("Loading model") == true
        } catch (e: Exception) { false }

        fun capability(s: LlamaSample): String = when (s.kind) {
            DirectKind.LLAMA_SWAP -> "Shows: running models. llama-swap does not expose speed or slots"
            DirectKind.OLLAMA -> "Shows: loaded models. Ollama does not expose speed or slots"
            DirectKind.LM_STUDIO -> "Shows: loaded models"
            // /props and /metrics are separate routes: each is judged on its own answer. The scan never asks /slots.
            DirectKind.LLAMA_CPP -> when {
                isRouter(s) -> "Shows: loaded models" // router mode: its own /props and /metrics say nothing about a model
                ok(s.props) && ok(s.metrics) -> "Shows: model, slots, busy slots, speed"
                ok(s.props) -> "Shows: model, slots. Start it with --metrics to see busy slots and speed"
                ok(s.metrics) -> "Shows: model, busy slots, speed"
                else -> "Shows: model only"
            }
        }

        private fun isRouter(s: LlamaSample): Boolean {
            val m = s.models as? LlamaReply.Http ?: return false
            return m.code == 200 && app.inferscreen.net.llamacpp.LlamaCppAdapter.routerEntries(m.body) != null
        }

        private fun ok(r: LlamaReply) = r is LlamaReply.Http && r.code == 200
    }
}
