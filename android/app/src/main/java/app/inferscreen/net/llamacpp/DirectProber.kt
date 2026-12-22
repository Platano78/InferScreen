package app.inferscreen.net.llamacpp

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** Which server answers at an endpoint. Detected, never typed by the user. */
enum class DirectKind { LLAMA_CPP, OLLAMA, LLAMA_SWAP, LM_STUDIO }

/** Decides which URL to ask next and what the answer means. All requests are GETs through [get]; nothing else is
 *  ever asked. Per endpoint it remembers the detected kind and forgets it when the kind's main request stops
 *  fitting. One endpoint is probed by one thread at a time; different endpoints may run in parallel.
 *
 *  Order matters: `/running` is llama-swap's own route and cannot start a model, so until a server is known not
 *  to be llama-swap it is sent nothing else (an OpenAI-style request to llama-swap can load a model). */
class DirectProber(
    private val get: (String) -> LlamaReply,
    private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val kinds = ConcurrentHashMap<String, DirectKind>()
    /** When each endpoint's kind was detected. A kind is trusted for [RECHECK_MS], then detected again: a llama.cpp
     *  server replaced by llama-swap on the same port keeps answering `/v1/models` with 200 and would never be noticed. */
    private val detectedAt = ConcurrentHashMap<String, Long>()

    fun probe(ep: LlamaEndpoint): LlamaSample {
        val key = ep.baseUrl
        var kind = kinds[key]
        var detecting = false
        var loadingStart = false
        val at = detectedAt[key]
        if (kind != null && (at == null || nowMs() - at >= RECHECK_MS)) { kinds.remove(key); kind = null }
        if (kind == null) {
            detecting = true
            detectedAt[key] = nowMs()
            val running = get(ep.baseUrl + "/running")
            if (isDead(running)) return dead(ep, running)
            if (running is LlamaReply.Http && running.code == 200 && isSwap(running.body)) {
                kind = DirectKind.LLAMA_SWAP
                return finish(ep, kind, running)
            }
            // Only a clear "this is not llama-swap" lets us go on: 404, or a 200 that is not llama-swap's list. A key
            // demand (401/403), another refusal, a server error or a broken reply proves nothing, and the requests
            // that follow are the ones that could wake a model there or list configured models as if they were loaded.
            val notSwap = running is LlamaReply.Http && (running.code == 404 || running.code == 200)
            // llama.cpp answers 503 "Loading model" to every route while it loads, /running included. A 503 there is not
            // a refusal to be judged: the next request is /v1/models, whose 503 is the LOADING seat (see below).
            loadingStart = running is LlamaReply.Http && running.code == 503
            if (!notSwap && !loadingStart) {
                val why = if (running is LlamaReply.Http) "HTTP ${running.code} on /running" else (running as? LlamaReply.Failed)?.message ?: "no usable answer"
                return dead(ep, LlamaReply.Failed(why))
            }
            if (loadingStart) {
                kind = DirectKind.LLAMA_CPP
            } else {
                val version = get(ep.baseUrl + "/api/version")
                if (isDead(version)) return dead(ep, version)
                kind = if (version is LlamaReply.Http && version.code == 200 && isOllama(version.body)) DirectKind.OLLAMA else DirectKind.LLAMA_CPP
            }
        }
        return when (kind) {
            DirectKind.LLAMA_SWAP -> finish(ep, kind, get(ep.baseUrl + "/running"))
            DirectKind.OLLAMA -> finish(ep, kind, get(ep.baseUrl + "/api/ps"))
            DirectKind.LM_STUDIO -> finish(ep, kind, get(ep.baseUrl + LM_STUDIO_PATH))
            DirectKind.LLAMA_CPP -> {
                val models = get(ep.baseUrl + "/v1/models")
                val gone = isDead(models)
                val loading = models is LlamaReply.Http && models.code == 503
                // After a 503 on /running only llama.cpp's own answers go on: its 503 (still loading, not remembered, so
                // the next poll detects again) or its 200 list. Anything else is the same unknown as before.
                if (loadingStart && !loading && !(models is LlamaReply.Http && models.code == 200 && LlamaCppAdapter.isLlamaCpp(models.body))) {
                    return dead(ep, if (gone) models else LlamaReply.Failed("HTTP 503 on /running"))
                }
                if (loadingStart && loading) {
                    kinds.remove(key)
                    return LlamaSample(ep, models, LlamaReply.Refused, LlamaReply.Refused, System.currentTimeMillis(), kind)
                }
                // Only while detecting, and only when /v1/models is not llama.cpp's own: LM Studio answers 200 to every
                // path, so the one request that tells it apart is its own model list. llama.cpp servers never get it.
                if (detecting && models is LlamaReply.Http && models.code == 200 && !LlamaCppAdapter.isLlamaCpp(models.body)) {
                    val v0 = get(ep.baseUrl + LM_STUDIO_PATH)
                    if (v0 is LlamaReply.Http && v0.code == 200 && LlamaCppAdapter.isLmStudio(v0.body, models.body)) {
                        return finish(ep, DirectKind.LM_STUDIO, v0)
                    }
                }
                // Router mode (a status object on the entries): the router's own /props and /metrics do not describe a
                // loaded model, so they are not asked. Never /slots: that route wakes a sleeping server and reloads its model.
                // /props and /metrics go only to a server this same cycle's /v1/models showed to be llama.cpp's
                // (`owned_by` llamacpp). Any other server that merely answers /v1/models gets nothing more.
                val confirmed = models is LlamaReply.Http && models.code == 200 && LlamaCppAdapter.isLlamaCpp(models.body)
                val router = confirmed && LlamaCppAdapter.routerEntries((models as LlamaReply.Http).body) != null
                val props = if (gone) models else if (!confirmed || router) LlamaReply.Refused else get(ep.baseUrl + "/props")
                // A sleeping server (/props says is_sleeping) has no busy count or rate to give: /metrics is skipped.
                val metrics = if (gone) models else if (!confirmed || router || LlamaCppAdapter.isSleeping(props)) LlamaReply.Refused else get(ep.baseUrl + "/metrics")
                remember(ep, kind, models)
                LlamaSample(ep, models, props, metrics, System.currentTimeMillis(), kind)
            }
        }
    }

    // Detection answered with the main reply already (llama-swap), so only the bookkeeping is left.
    private fun finish(ep: LlamaEndpoint, kind: DirectKind, main: LlamaReply): LlamaSample {
        remember(ep, kind, main)
        return LlamaSample(ep, main, LlamaReply.Refused, LlamaReply.Refused, System.currentTimeMillis(), kind)
    }

    /** Keep the kind only while its main request is HTTP 200 or 503. */
    private fun remember(ep: LlamaEndpoint, kind: DirectKind, main: LlamaReply) {
        if (main is LlamaReply.Http && (main.code == 200 || main.code == 503)) kinds[ep.baseUrl] = kind else kinds.remove(ep.baseUrl)
    }

    private fun dead(ep: LlamaEndpoint, reply: LlamaReply): LlamaSample {
        kinds.remove(ep.baseUrl)
        return LlamaSample(ep, reply, reply, reply, System.currentTimeMillis(), DirectKind.LLAMA_CPP)
    }

    companion object {
        const val RECHECK_MS = 5 * 60_000L
        /** LM Studio's model list with a load state per model. The only LM Studio route the app ever asks. */
        const val LM_STUDIO_PATH = "/api/v0/models"
    }

    private fun isDead(r: LlamaReply) = r == LlamaReply.Refused || r == LlamaReply.Timeout

    private fun isSwap(body: String) = try { JSONObject(body).optJSONArray("running") != null } catch (e: Exception) { false }

    private fun isOllama(body: String) = try { JSONObject(body).opt("version") is String } catch (e: Exception) { false }
}

/** The real HTTP calls of the direct source. [get] is the poll: GET only. [send] is the one changing call, see its doc. Redirects are not followed; bodies are capped. */
object DirectHttp {
    private const val TIMEOUT_MS = 2500
    private const val MAX_BODY = 256 * 1024

    fun get(url: String): LlamaReply {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = false
            }
            val code = conn.responseCode
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            LlamaReply.Http(code, stream?.use { readCapped(it) } ?: "")
        } catch (e: SocketTimeoutException) {
            LlamaReply.Timeout
        } catch (e: NoRouteToHostException) {
            LlamaReply.Timeout
        } catch (e: ConnectException) {
            // "Connection refused" is an answer from the host; "Network is unreachable" is not.
            if (e.message?.contains("refused", ignoreCase = true) == true) LlamaReply.Refused else LlamaReply.Timeout
        } catch (e: Exception) {
            LlamaReply.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    /** The one changing request, used only by [ModelController] with a request [ModelControl.plan] built. GET or POST
     *  only, no redirects, same body cap. A reply that does not arrive within [readTimeoutMs] after the request went out
     *  is `Failed(ModelControl.READ_TIMEOUT)`; a connect that times out is [LlamaReply.Timeout] (nothing was sent). */
    fun send(method: String, url: String, jsonBody: String?, readTimeoutMs: Int): LlamaReply {
        require(method == "GET" || method == "POST") { "only GET or POST" }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = TIMEOUT_MS
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
            }
            // Everything about the request is set BEFORE connect(): doOutput and headers cannot change on a connected
            // HttpURLConnection (IllegalStateException). A POST always carries a body, empty when there is none to send.
            val bytes = if (method == "POST") (jsonBody ?: "").toByteArray(Charsets.UTF_8) else null
            if (bytes != null) {
                conn.doOutput = true
                if (jsonBody != null) conn.setRequestProperty("Content-Type", "application/json")
                conn.setFixedLengthStreamingMode(bytes.size)
            }
            try {
                conn.connect()
            } catch (e: SocketTimeoutException) {
                return LlamaReply.Timeout
            }
            try {
                if (bytes != null) conn.outputStream.use { it.write(bytes) }
                val code = conn.responseCode
                val stream = if (code >= 400) conn.errorStream else conn.inputStream
                LlamaReply.Http(code, stream?.use { readCapped(it) } ?: "")
            } catch (e: SocketTimeoutException) {
                LlamaReply.Failed(ModelControl.READ_TIMEOUT)
            }
        } catch (e: NoRouteToHostException) {
            LlamaReply.Timeout
        } catch (e: ConnectException) {
            if (e.message?.contains("refused", ignoreCase = true) == true) LlamaReply.Refused else LlamaReply.Timeout
        } catch (e: Exception) {
            LlamaReply.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    private fun readCapped(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < MAX_BODY) {
            val n = input.read(buf, 0, minOf(buf.size, MAX_BODY - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }
}
