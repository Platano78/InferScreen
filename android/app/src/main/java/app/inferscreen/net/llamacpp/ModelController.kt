package app.inferscreen.net.llamacpp

import app.inferscreen.model.FleetDoc
import org.json.JSONObject

enum class ModelState { LOADED, LOADING, NOT_LOADED }

/** One model the server itself listed. [id] is exactly what the server wrote; it is the only thing ever sent back. */
data class ModelEntry(val id: String, val state: ModelState) {
    /** The one button this entry offers. */
    val action: ControlAction get() = if (state == ModelState.NOT_LOADED) ControlAction.LOAD else ControlAction.UNLOAD
}

/** Why a server offers nothing. */
enum class BlockReason { LM_STUDIO, SINGLE_MODEL, NEEDS_KEY, UNRECOGNISED, NO_ANSWER, NO_LIST }

/** What the sheet shows for one endpoint. [Blocked] has no entries, so there is nothing to press. */
sealed class Inspection {
    data class Ready(val kind: ControlKind, val models: List<ModelEntry>) : Inspection()
    data class Blocked(val reason: BlockReason) : Inspection()
}

sealed class ActionResult {
    /** Detection no longer says the kind the sheet showed. Nothing was sent. */
    object ServerChanged : ActionResult()
    /** The id is not in the list the server gives now. Nothing was sent. */
    object NotListed : ActionResult()
    data class Sent(val outcome: ControlOutcome) : ActionResult()
}

/** Everything between a tap and a changing request, with the transport passed in. Every call re-detects the kind with
 *  a fresh [DirectProber] (read-only requests only) and asks the server for its own list; the id that is sent is an
 *  entry of that list, compared for exact equality. Runs on a background thread; holds no state. */
class ModelController(
    private val get: (String) -> LlamaReply,
    private val send: (ControlRequest) -> LlamaReply,
    private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    fun inspect(ep: LlamaEndpoint): Inspection {
        val sample = DirectProber(get, nowMs).probe(ep)
        val v = classify(sample)
        val kind = v.kind ?: return Inspection.Blocked(v.block ?: BlockReason.UNRECOGNISED)
        val list = listModels(kind, ep, sample)?.filter { ModelControl.sendable(it.id) } ?: return Inspection.Blocked(BlockReason.NO_LIST)
        return Inspection.Ready(kind, list)
    }

    fun act(ep: LlamaEndpoint, expected: ControlKind, action: ControlAction, modelId: String): ActionResult {
        val sample = DirectProber(get, nowMs).probe(ep)
        val kind = classify(sample).kind
        if (kind == null || kind != expected) return ActionResult.ServerChanged
        val list = listModels(kind, ep, sample)?.filter { ModelControl.sendable(it.id) } ?: return ActionResult.NotListed
        if (list.none { it.id == modelId }) return ActionResult.NotListed
        val req = ModelControl.plan(kind, action, ep.baseUrl, modelId)
        return ActionResult.Sent(ModelControl.interpret(kind, action, send(req)))
    }

    private class Verdict(val kind: ControlKind?, val block: BlockReason?)
    private fun ok(k: ControlKind) = Verdict(k, null)
    private fun no(r: BlockReason) = Verdict(null, r)

    private fun classify(s: LlamaSample): Verdict {
        val m = s.models
        if (m is LlamaReply.Http && (m.code == 401 || m.code == 403)) return no(BlockReason.NEEDS_KEY)
        if (m is LlamaReply.Failed && (m.message.contains("HTTP 401") || m.message.contains("HTTP 403"))) return no(BlockReason.NEEDS_KEY)
        if (m !is LlamaReply.Http || m.code != 200) {
            return no(if (m is LlamaReply.Http) BlockReason.UNRECOGNISED else BlockReason.NO_ANSWER)
        }
        return when (s.kind) {
            DirectKind.LLAMA_SWAP -> ok(ControlKind.LLAMA_SWAP)
            DirectKind.OLLAMA -> ok(ControlKind.OLLAMA)
            DirectKind.LM_STUDIO -> no(BlockReason.LM_STUDIO)
            DirectKind.LLAMA_CPP -> when {
                !LlamaCppAdapter.isLlamaCpp(m.body) -> no(BlockReason.UNRECOGNISED)
                LlamaCppAdapter.routerEntries(m.body) != null -> ok(ControlKind.ROUTER)
                else -> no(BlockReason.SINGLE_MODEL)
            }
        }
    }

    /** The server's own list for [kind], or null when it cannot be read. The sample's main reply says what is loaded. */
    private fun listModels(kind: ControlKind, ep: LlamaEndpoint, s: LlamaSample): List<ModelEntry>? {
        val main = (s.models as? LlamaReply.Http)?.takeIf { it.code == 200 } ?: return null
        return when (kind) {
            ControlKind.ROUTER -> LlamaCppAdapter.routerEntries(main.body)?.map { e ->
                ModelEntry(e.id, when {
                    e.status == "loaded" -> ModelState.LOADED
                    e.status == "unloaded" -> ModelState.NOT_LOADED
                    e.status != null && e.status.contains("load", ignoreCase = true) -> ModelState.LOADING
                    else -> ModelState.LOADING // an unknown status is not offered as "not loaded": the only button is UNLOAD
                })
            }
            ControlKind.LLAMA_SWAP -> {
                val running = runningStates(main.body) ?: return null
                val r = get(ep.baseUrl + "/v1/models") as? LlamaReply.Http ?: return null
                if (r.code != 200) return null
                ids(r.body, "data", "id")?.map { ModelEntry(it, running[it] ?: ModelState.NOT_LOADED) }
            }
            ControlKind.OLLAMA -> {
                val loaded = ids(main.body, "models", "name")?.toSet() ?: return null
                val r = get(ep.baseUrl + "/api/tags") as? LlamaReply.Http ?: return null
                if (r.code != 200) return null
                ids(r.body, "models", "name")?.map { ModelEntry(it, if (it in loaded) ModelState.LOADED else ModelState.NOT_LOADED) }
            }
        }
    }

    /** llama-swap `/running`: model id to LOADED (state ready) or LOADING (anything else). null = unreadable. */
    private fun runningStates(body: String): Map<String, ModelState>? = try {
        val a = JSONObject(body).optJSONArray("running")
        if (a == null) null else {
            val out = HashMap<String, ModelState>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: return null
                val id = o.optString("model", "").ifBlank { null } ?: return null
                out[id] = if (o.optString("state", "") == "ready") ModelState.LOADED else ModelState.LOADING
            }
            out
        }
    } catch (e: Exception) { null }

    /** String field [field] of every object in array [array], in order, duplicates dropped. null = unreadable. */
    private fun ids(body: String, array: String, field: String): List<String>? = try {
        val a = JSONObject(body).optJSONArray(array)
        if (a == null) null else {
            val out = LinkedHashSet<String>()
            for (i in 0 until a.length()) {
                val id = (a.optJSONObject(i) ?: return null).opt(field) as? String ?: return null
                if (id.isNotBlank()) out += id
            }
            out.toList()
        }
    } catch (e: Exception) { null }
}

/** A tap on a Board row, resolved against the current document. [endpoints] has one entry when the row names its
 *  server, several when the user must choose first. */
data class TapTarget(val endpoints: List<LlamaEndpoint>) {
    val needsChooser: Boolean get() = endpoints.size > 1
}

object ModelControlEntry {
    private val CHOOSER_KEYS = setOf("~empty", "~more")

    /** The pref is on, the source is the direct-servers one, and it is not the demo. Nothing else opens the sheet. */
    fun allowed(pref: Boolean, source: app.inferscreen.config.SourceKind, demo: Boolean): Boolean =
        pref && !demo && source == app.inferscreen.config.SourceKind.LLAMA_CPP

    /** [rowKey] is a Board row key ("host/seat", "~empty" or "~more"); it is resolved against [doc], the document as it
     *  is NOW, and [configured] (the endpoints the user typed). Null = nothing to show (unknown key, host gone). */
    fun resolve(rowKey: String, doc: FleetDoc?, configured: List<LlamaEndpoint>): TapTarget? {
        val hosts = doc?.hosts ?: return null
        if (rowKey in CHOOSER_KEYS) {
            val live = hosts.map { it.id }.toSet()
            return configured.filter { it.host in live }.takeIf { it.isNotEmpty() }?.let { TapTarget(it) }
        }
        val slash = rowKey.indexOf('/')
        if (slash <= 0) return null
        val hostId = rowKey.substring(0, slash)
        val seatId = rowKey.substring(slash + 1)
        val host = hosts.firstOrNull { it.id == hostId } ?: return null
        val ports = host.seats.filter { it.id == seatId }.mapNotNull { it.port }.toSet()
        if (ports.isEmpty()) return null
        return configured.filter { it.host == host.id && it.port in ports }.takeIf { it.isNotEmpty() }?.let { TapTarget(it) }
    }
}
