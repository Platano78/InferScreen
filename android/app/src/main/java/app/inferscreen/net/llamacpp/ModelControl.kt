package app.inferscreen.net.llamacpp

import org.json.JSONObject

/** The three server kinds that publish their own load and unload API. There is no value for any other kind (LM Studio,
 *  a single-model llama.cpp server, an unrecognised one), so no changing request can be built for them. */
enum class ControlKind(val word: String) {
    ROUTER("llama.cpp router"), LLAMA_SWAP("llama-swap"), OLLAMA("Ollama")
}

enum class ControlAction { LOAD, UNLOAD }

/** [method] is GET or POST. [body] is JSON text or null. [readTimeoutMs] is how long the reply may take. */
data class ControlRequest(val method: String, val url: String, val body: String?, val readTimeoutMs: Int)

sealed class ControlOutcome {
    /** The server took the request; the result shows on the board (router load, llama-swap load). */
    object Asked : ControlOutcome()
    /** The server says it is done. */
    object Done : ControlOutcome()
    object NotFound : ControlOutcome()
    object NotRunning : ControlOutcome()
    /** 401 or 403. The app has no key to send and never asks for one. */
    object NeedsKey : ControlOutcome()
    data class Refused(val code: Int) : ControlOutcome()
    object NoAnswer : ControlOutcome()
    /** A blocking load did not answer within the read timeout: it may well still be loading. */
    object StillWorking : ControlOutcome()
}

/** The ONE place that decides what a changing request looks like and what its reply means. Pure: nothing is sent here.
 *  Request shapes were measured on real servers (llama.cpp router, llama-swap, Ollama); see the spec and the README. */
object ModelControl {
    const val QUICK_READ_MS = 10_000
    const val BLOCKING_READ_MS = 120_000

    /** [DirectHttp.send] reports a reply that did not arrive in time, after the request went out, as this Failed message. */
    const val READ_TIMEOUT = "read timeout"

    fun plan(kind: ControlKind, action: ControlAction, baseUrl: String, modelId: String): ControlRequest {
        val read = readTimeoutMs(kind, action)
        return when (kind) {
            ControlKind.ROUTER -> ControlRequest(
                "POST", baseUrl + if (action == ControlAction.LOAD) "/models/load" else "/models/unload",
                JSONObject().put("model", modelId).toString(), read,
            )
            ControlKind.LLAMA_SWAP -> when (action) {
                ControlAction.LOAD -> ControlRequest("GET", baseUrl + "/upstream/" + encodePath(modelId) + "/health", null, read)
                ControlAction.UNLOAD -> ControlRequest("POST", baseUrl + "/api/models/unload/" + encodePath(modelId), null, read)
            }
            ControlKind.OLLAMA -> ControlRequest(
                "POST", baseUrl + "/api/generate",
                JSONObject().put("model", modelId).also { if (action == ControlAction.UNLOAD) it.put("keep_alive", 0) }.toString(), read,
            )
        }
    }

    /** Loads on llama-swap and Ollama answer when the model is ready, which can take minutes. Everything else answers at once. */
    fun readTimeoutMs(kind: ControlKind, action: ControlAction): Int =
        if (action == ControlAction.LOAD && (kind == ControlKind.LLAMA_SWAP || kind == ControlKind.OLLAMA)) BLOCKING_READ_MS else QUICK_READ_MS

    fun interpret(kind: ControlKind, action: ControlAction, reply: LlamaReply): ControlOutcome {
        when (reply) {
            LlamaReply.Refused, LlamaReply.Timeout -> return ControlOutcome.NoAnswer
            is LlamaReply.Failed ->
                return if (reply.message == READ_TIMEOUT && readTimeoutMs(kind, action) == BLOCKING_READ_MS) ControlOutcome.StillWorking else ControlOutcome.NoAnswer
            is LlamaReply.Http -> {}
        }
        val code = reply.code
        if (code == 401 || code == 403) return ControlOutcome.NeedsKey
        return when (kind) {
            ControlKind.ROUTER -> when {
                code in 200..299 -> if (action == ControlAction.LOAD) ControlOutcome.Asked else ControlOutcome.Done
                code == 404 -> ControlOutcome.NotFound
                code == 400 && action == ControlAction.UNLOAD -> ControlOutcome.NotRunning
                else -> ControlOutcome.Refused(code)
            }
            ControlKind.LLAMA_SWAP -> when (action) {
                // The swap is judged by the next /running, not by what the upstream answers to /health. Only llama-swap's
                // own "model not found" is a no.
                ControlAction.LOAD -> when {
                    code == 404 && isSwapOwn(reply.body) -> ControlOutcome.NotFound
                    code in 200..399 || code == 404 -> ControlOutcome.Asked
                    else -> ControlOutcome.Refused(code)
                }
                ControlAction.UNLOAD -> when {
                    code in 200..299 -> ControlOutcome.Done
                    code == 404 -> ControlOutcome.NotFound
                    else -> ControlOutcome.Refused(code)
                }
            }
            ControlKind.OLLAMA -> when {
                code in 200..299 -> {
                    val why = try { JSONObject(reply.body).opt("done_reason") as? String } catch (e: Exception) { null }
                    if (why == if (action == ControlAction.LOAD) "load" else "unload") ControlOutcome.Done else ControlOutcome.Asked
                }
                code == 404 -> ControlOutcome.NotFound
                else -> ControlOutcome.Refused(code)
            }
        }
    }

    /** False for an id with a `/`-separated part made only of dots (`.`, `..`): such an id is never listed and never
     *  sent. Encoding the dots is not enough: a server may decode before it resolves the path. */
    fun sendable(id: String): Boolean = id.split('/').none { it.isNotEmpty() && it.all { c -> c == '.' } }

    private fun isSwapOwn(body: String): Boolean = try { JSONObject(body).opt("src") == "llama-swap" } catch (e: Exception) { false }

    /** Percent-encodes each `/`-separated segment (UTF-8; only A-Z a-z 0-9 - . _ ~ stay), keeps the `/` between segments.
     *  A segment of only dots is encoded too, so an id can never walk up the path. */
    internal fun encodePath(id: String): String = id.split('/').joinToString("/") { seg ->
        if (seg.isNotEmpty() && seg.all { it == '.' }) seg.replace(".", "%2E") else encodeSegment(seg)
    }

    private fun encodeSegment(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (c < 0x80 && (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~')) sb.append(ch)
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }
}
