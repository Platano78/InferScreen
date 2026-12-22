package app.inferscreen.net.llamacpp

import app.inferscreen.model.FleetActivity
import app.inferscreen.model.FleetCommands
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetHost
import app.inferscreen.model.FleetOccupant
import app.inferscreen.model.FleetSeat
import app.inferscreen.model.SeatState
import app.inferscreen.net.FetchResult
import org.json.JSONArray
import org.json.JSONObject

/** What one GET came back with. The distinction between [Refused] and [Timeout] is the point: a
 *  refused connection means nothing is serving there (a deliberate empty), a timeout means we cannot tell. */
sealed class LlamaReply {
    data class Http(val code: Int, val body: String) : LlamaReply()
    object Refused : LlamaReply()
    object Timeout : LlamaReply()
    data class Failed(val message: String) : LlamaReply()
}

/** One endpoint's replies, taken at [atMs] (epoch ms, after the last reply). */
data class LlamaSample(
    val endpoint: LlamaEndpoint,
    val models: LlamaReply,
    /** llama.cpp `/props` (slot count, sleeping flag). Never `/slots`: that route wakes a sleeping server. */
    val props: LlamaReply,
    val metrics: LlamaReply,
    val atMs: Long,
    /** Which server answered. [models] is that kind's main reply: `/v1/models`, `/api/ps`, `/running` or `/api/v0/models`. */
    val kind: DirectKind = DirectKind.LLAMA_CPP,
)

/** Builds the app's [FleetDoc] from raw llama.cpp replies. Pure apart from the previous counter sample it
 *  keeps per endpoint (for the decode rate). Single-threaded use. A value the server did not give is null. */
/**
 * The name a look draws for a model id. A llama.cpp server started with `-m /some/dir/model.gguf` and no alias
 * reports the whole path as the id; showing its first 24 characters showed a directory, not the model. So: the
 * part after the last `/` or `\`, upper-cased, without `.GGUF`, at most 24 characters. An id that ends in a
 * separator keeps its last non-empty part; an id with no usable part is shown as it is.
 */
internal fun modelShortName(id: String): String {
    val base = id.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
    return (if (base.isBlank()) id else base).uppercase().removeSuffix(".GGUF").take(24)
}

class LlamaCppAdapter {
    companion object {
        const val UNRECOGNISED = "unrecognised server: lists models, cannot tell which are loaded"

        /** True when a `/v1/models` body is llama.cpp's own: its entries carry `"owned_by":"llamacpp"`. */
        fun isLlamaCpp(body: String): Boolean = try {
            JSONObject(body).optJSONArray("data")?.optJSONObject(0)?.optString("owned_by", "") == "llamacpp"
        } catch (e: Exception) { false }

        /** One entry of LM Studio's `/api/v0/models`: [id] and [state] are both strings, nothing else is read
         *  (the entry also carries a publisher, architecture and context length, which never reach a seat). */
        class LmEntry(val id: String, val state: String)

        /** The entries of an `/api/v0/models` body, or null unless it is `{"data":[...]}` and every entry has a string
         *  `id` and a string `state`. A server that answers 200 JSON to this path without a `state` is not LM Studio. */
        fun lmStudioEntries(body: String): List<LmEntry>? = try {
            val a = JSONObject(body).optJSONArray("data")
            if (a == null) null else {
                val out = ArrayList<LmEntry>()
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: return null
                    val id = o.opt("id") as? String ?: return null
                    val st = o.opt("state") as? String ?: return null
                    out += LmEntry(id, st)
                }
                out
            }
        } catch (e: Exception) { null }

        /** True when [v0] (`/api/v0/models`) is LM Studio's list and [v1] (`/v1/models` of the same server) is not
         *  llama.cpp's. A non-empty list needs every entry to carry a string `id` and `state`. An empty list is
         *  accepted only when it says `"object":"list"` and `/v1/models` has a first entry whose `owned_by` is a
         *  string other than `llamacpp`: a bare `{"data":[]}` from some other server stays unrecognised. */
        fun isLmStudio(v0: String, v1: String): Boolean = try {
            val entries = lmStudioEntries(v0)
            if (entries == null || isLlamaCpp(v1)) false
            else if (entries.isNotEmpty()) true
            else JSONObject(v0).opt("object") == "list" &&
                (JSONObject(v1).optJSONArray("data")?.optJSONObject(0)?.opt("owned_by") as? String).let { it != null && it != "llamacpp" }
        } catch (e: Exception) { false }

        /** One `/v1/models` entry of a llama.cpp server in router mode. [status] is the string `status.value`
         *  (null when the entry has no status object). Nothing else of the status object is read: it also carries
         *  `args` and `preset` with file paths, which never reach a seat, a log or the screen. */
        class RouterEntry(val id: String, val status: String?)

        /** The entries of a router-mode reply, or null when this is not router mode. Router mode = at least one
         *  entry carries a `status` object with a string `value`; a single-model server has no status. */
        fun routerEntries(body: String): List<RouterEntry>? = try {
            val a = JSONObject(body).optJSONArray("data")
            if (a == null) null else {
                val out = ArrayList<RouterEntry>()
                var router = false
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").ifBlank { null } ?: continue
                    val v = o.optJSONObject("status")?.opt("value") as? String
                    if (v != null) router = true
                    out += RouterEntry(id, v)
                }
                if (router) out else null
            }
        } catch (e: Exception) { null }

        /** `/props` of a llama.cpp server: [totalSlots] (null unless an int >= 1) and [sleeping] (`is_sleeping == true`).
         *  Nothing else is read: `model_path` and the rest never reach a seat, a log or the screen. null = unreadable. */
        class Props(val totalSlots: Int?, val sleeping: Boolean)

        fun parseProps(body: String): Props? = try {
            val o = JSONObject(body)
            val t = o.opt("total_slots")
            Props((t as? Int)?.takeIf { it >= 1 }, o.opt("is_sleeping") == true)
        } catch (e: Exception) { null }

        /** True when a 200 `/props` reply says the server has unloaded its model (idle sleep). */
        fun isSleeping(reply: LlamaReply): Boolean =
            reply is LlamaReply.Http && reply.code == 200 && parseProps(reply.body)?.sleeping == true

        /** Printable ASCII only, at most 24 characters: a status value comes from a server and is shown in a reason. */
        private fun cleanValue(v: String): String = v.filter { it in ' '..'~' }.take(24)

        private val IPV4 = Regex("^\\d{1,3}\\.\\d{1,3}\\.(\\d{1,3})\\.(\\d{1,3})$")

        /** Display label for a host. The Board's MACHINE column holds 11 characters and a cut-off address is
         *  a wrong address, so an IPv4 literal becomes `*.<third>.<fourth>`; a name drops a trailing `.local`;
         *  anything else (IPv6 literal) is left as is. The host id stays the full host. */
        fun hostLabel(host: String): String {
            IPV4.matchEntire(host)?.let { return "*." + it.groupValues[1] + "." + it.groupValues[2] }
            return host.removeSuffix(".local").ifEmpty { host }
        }
    }

    private class Counter(val decodes: Double, val atMs: Long)
    private val previous = HashMap<String, Counter>()

    fun build(samples: List<LlamaSample>, nowMs: Long): FetchResult {
        if (samples.isEmpty()) return FetchResult.Failure("no servers configured")
        if (samples.all { it.models == LlamaReply.Timeout }) return FetchResult.Failure("no server answered")
        val nowS = nowMs / 1000
        val byHost = LinkedHashMap<String, MutableList<LlamaSample>>()
        for (s in samples) byHost.getOrPut(s.endpoint.host) { ArrayList() } += s
        val hosts = byHost.map { (host, list) ->
            val seats = list.flatMap { seatsOf(it, nowS) }
            val anyAnswered = list.any { it.models != LlamaReply.Timeout }
            FleetHost(
                id = host, label = hostLabel(host), addr = host, role = null,
                reachable = anyAnswered,
                error = if (anyAnswered) null else "timed out",
                checkedAtEpoch = nowS, ageS = 0.0, leaf = null,
                activity = activity(seats),
                thermals = null, seats = seats, aux = emptyList(), commands = FleetCommands(),
                memory = null, memoryReason = "not available from this server",
            )
        }
        return FetchResult.Success(
            FleetDoc(
                schema = "inferscreen-direct/llamacpp", generatedAtEpoch = nowS, pollIntervalS = 5.0,
                intensity = null, tier = null, hosts = hosts, warnings = emptyList(), relay = null, stale = null,
            ),
        )
    }

    private fun activity(seats: List<FleetSeat>): FleetActivity {
        val busy = seats.mapNotNull { it.busySlots }
        val slots = seats.mapNotNull { it.slots }
        return FleetActivity(
            busySlots = if (busy.isEmpty()) null else busy.sum(),
            slots = if (slots.isEmpty()) null else slots.sum(),
            decodesPerS = seats.mapNotNull { it.decodesPerS }.maxOrNull(),
            queueDepth = null, intensity = null,
        )
    }


    private fun seatsOf(s: LlamaSample, nowS: Long): List<FleetSeat> {
        if (s.kind != DirectKind.LLAMA_CPP) previous.remove(s.endpoint.baseUrl)
        val m = s.models
        val http = m as? LlamaReply.Http
        if (s.kind == DirectKind.LLAMA_CPP && http != null && http.code == 200 && isLlamaCpp(http.body)) {
            val router = routerEntries(http.body)
            if (router != null) { previous.remove(s.endpoint.baseUrl); return routerSeats(s, router, nowS) }
        }
        if (s.kind == DirectKind.LLAMA_CPP || http == null) return listOf(seat(s, nowS))
        if (http.code != 200) return listOf(plain(s, nowS, SeatState.UNKNOWN, "HTTP ${http.code}", false))
        if (s.kind == DirectKind.LM_STUDIO) return lmStudioSeats(s, http.body, nowS)
        val entries = if (s.kind == DirectKind.OLLAMA) parseOllama(http.body) else parseSwap(http.body)
        if (entries == null) return listOf(plain(s, nowS, SeatState.UNKNOWN, "unreadable model list", true))
        if (entries.isEmpty()) {
            return listOf(plain(s, nowS, SeatState.EMPTY, if (s.kind == DirectKind.OLLAMA) "no model loaded" else "no model running", true))
        }
        return entries.map { e ->
            val d = e.display.uppercase().take(24)
            plain(s, nowS, e.state, e.reason, true, e.id, FleetOccupant(id = e.id, shortDisplay = d, short = d, capabilities = emptyList()))
        }
    }

    /** llama.cpp router mode: one seat per model that is loaded (SERVING) or loading (LOADING); unloaded models get none.
     *  Any other status value is never claimed as serving: it is an UNKNOWN seat with the value in its reason. When
     *  nothing at all is loaded or loading or unclear, one EMPTY seat stands for the endpoint. No slot or rate numbers:
     *  the router's own /props and /metrics do not describe a child model. */
    private fun routerSeats(s: LlamaSample, entries: List<RouterEntry>, nowS: Long): List<FleetSeat> {
        val out = ArrayList<FleetSeat>()
        for (e in entries) {
            val v = e.status
            val occ = { val d = modelShortName(e.id); FleetOccupant(id = e.id, shortDisplay = d, short = d, capabilities = emptyList()) }
            when {
                v == "unloaded" -> {}
                v == "loaded" -> out += plain(s, nowS, SeatState.SERVING, null, true, e.id, occ())
                v != null && v.contains("load", ignoreCase = true) -> out += plain(s, nowS, SeatState.LOADING, v.let(::cleanValue), true, e.id, occ())
                else -> out += plain(s, nowS, SeatState.UNKNOWN, "llama.cpp router: status " + (v?.let(::cleanValue) ?: "missing"), true, e.id, null)
            }
        }
        if (out.isEmpty()) return listOf(plain(s, nowS, SeatState.EMPTY, "no model loaded", true))
        return out
    }

    /** LM Studio: one seat per model whose state is `loaded` (SERVING) or `loading` (LOADING); `not-loaded` and
     *  `unloaded` get none. Any other state is never claimed as serving: an UNKNOWN seat with the value in its reason.
     *  When nothing is loaded, loading or unclear, one EMPTY seat stands for the endpoint. No slot, busy or speed
     *  numbers: LM Studio does not give them to the app. */
    private fun lmStudioSeats(s: LlamaSample, body: String, nowS: Long): List<FleetSeat> {
        val entries = lmStudioEntries(body) ?: return listOf(plain(s, nowS, SeatState.UNKNOWN, "unreadable model list", true))
        val out = ArrayList<FleetSeat>()
        for (e in entries) {
            val occ = { val d = modelShortName(e.id); FleetOccupant(id = e.id, shortDisplay = d, short = d, capabilities = emptyList()) }
            when (e.state) {
                "not-loaded", "unloaded" -> {}
                "loaded" -> out += plain(s, nowS, SeatState.SERVING, null, true, e.id, occ())
                "loading" -> out += plain(s, nowS, SeatState.LOADING, "loading", true, e.id, occ())
                else -> out += plain(s, nowS, SeatState.UNKNOWN, "LM Studio: state " + cleanValue(e.state), true, e.id, null)
            }
        }
        if (out.isEmpty()) return listOf(plain(s, nowS, SeatState.EMPTY, "no model loaded", true))
        return out
    }

    /** One seat that carries no slot, busy or rate numbers (all null: the server does not say). */
    private fun plain(s: LlamaSample, nowS: Long, state: SeatState, reason: String?, httpOk: Boolean, id: String? = null, occ: FleetOccupant? = null): FleetSeat {
        val sid = id ?: (s.endpoint.label ?: s.endpoint.port.toString())
        return FleetSeat(
            // id stays the model name (it must be unique per seat); the label column shows the endpoint, as for
            // the empty seat and for llama.cpp, so the model name is not printed twice.
            id = sid, label = s.endpoint.label ?: s.endpoint.port.toString(), port = s.endpoint.port, state = state, httpOk = httpOk,
            ready = null, readyGate = null, reason = reason, occupant = occ,
            busy = null, busySlots = null, slots = null, decodesPerS = null, windowS = null,
            requestsProcessing = null, requestsDeferred = null, tasksDelta = null,
            checkedAtEpoch = nowS, ageS = 0.0,
        )
    }

    private class Entry(val id: String, val display: String, val state: SeatState, val reason: String?)

    /** null = unreadable. Ollama `/api/ps`: `{"models":[{"name":..}]}`. */
    private fun parseOllama(body: String): List<Entry>? = try {
        val a = JSONObject(body).optJSONArray("models")
        if (a == null) null else {
            val out = ArrayList<Entry>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i)
                val name = (o?.optString("name", "")?.ifBlank { null } ?: o?.optString("model", "")?.ifBlank { null }) ?: return null
                out += Entry(name, name, SeatState.SERVING, null)
            }
            out
        }
    } catch (e: Exception) { null }

    /** null = unreadable. llama-swap `/running`: `{"running":[{"model":..,"state":..,"name":..}]}`. */
    private fun parseSwap(body: String): List<Entry>? = try {
        val a = JSONObject(body).optJSONArray("running")
        if (a == null) null else {
            val out = ArrayList<Entry>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: return null
                val model = o.optString("model", "").ifBlank { null } ?: return null
                val display = o.optString("name", "").ifBlank { model }
                val st = o.optString("state", "")
                out += when (st) {
                    "ready" -> Entry(model, display, SeatState.SERVING, null)
                    "starting" -> Entry(model, display, SeatState.LOADING, "starting")
                    else -> Entry(model, display, SeatState.UNKNOWN, st.ifEmpty { "no state" })
                }
            }
            out
        }
    } catch (e: Exception) { null }

    private fun seat(s: LlamaSample, nowS: Long): FleetSeat {
        val ep = s.endpoint
        val m = s.models
        var model: String? = null
        var reason: String? = null
        val state = when {
            m == LlamaReply.Refused -> { reason = "connection refused"; SeatState.EMPTY }
            m == LlamaReply.Timeout -> { reason = "timed out"; SeatState.UNREACHABLE }
            m is LlamaReply.Failed -> { reason = m.message; SeatState.UNKNOWN }
            m is LlamaReply.Http && m.code == 503 -> { reason = "loading model"; SeatState.LOADING }
            m is LlamaReply.Http && m.code == 200 -> {
                val parsed = parseModels(m.body)
                when {
                    parsed == null -> { reason = "unreadable model list"; SeatState.UNKNOWN }
                    parsed.isEmpty() -> { reason = "no model loaded"; SeatState.EMPTY }
                    // Other OpenAI-style servers list every model they could load. Calling the first one SERVING
                    // would be a guess, so only a list that says it is llama.cpp's is believed.
                    !isLlamaCpp(m.body) -> { reason = UNRECOGNISED; SeatState.UNKNOWN }
                    else -> { model = parsed; SeatState.SERVING }
                }
            }
            m is LlamaReply.Http -> { reason = "HTTP ${m.code}"; SeatState.UNKNOWN }
            else -> SeatState.UNKNOWN
        }
        val props = (s.props as? LlamaReply.Http)?.takeIf { it.code == 200 }?.let { parseProps(it.body) }
        val asleep = props?.sleeping == true
        val total = props?.totalSlots
        var rate: Double? = null
        var window: Double? = null
        var processing: Int? = null
        var deferred: Int? = null
        val mr = s.metrics as? LlamaReply.Http
        val key = ep.baseUrl
        val decodes = if (mr != null && mr.code == 200) metricValue(mr.body, "llamacpp:n_decode_total") else null
        if (mr != null && mr.code == 200) {
            processing = metricValue(mr.body, "llamacpp:requests_processing")?.toInt()
            deferred = metricValue(mr.body, "llamacpp:requests_deferred")?.toInt()
        }
        // Busy slots = requests being processed, clamped to the slot count when that is known; null without /metrics.
        val busyN = if (asleep) null else processing?.coerceAtLeast(0)?.let { if (total != null) minOf(it, total) else it }
        if (asleep || decodes == null) {
            previous.remove(key)
        } else {
            val prev = previous[key]
            if (prev != null && decodes >= prev.decodes && s.atMs > prev.atMs) {
                window = (s.atMs - prev.atMs) / 1000.0
                rate = (decodes - prev.decodes) / window
            }
            previous[key] = Counter(decodes, s.atMs)
        }
        val id = ep.label ?: ep.port.toString()
        return FleetSeat(
            id = id, label = id, port = ep.port, state = if (asleep) SeatState.EMPTY else state,
            httpOk = m is LlamaReply.Http && m.code == 200,
            ready = null, readyGate = null, reason = if (asleep) "asleep (idle)" else reason,
            occupant = if (asleep) null else model?.let {
                val d = modelShortName(it)
                FleetOccupant(id = it, shortDisplay = d, short = d, capabilities = emptyList())
            },
            busy = busyN?.let { it > 0 }, busySlots = busyN, slots = total,
            decodesPerS = if (asleep) null else rate, windowS = if (asleep) null else window,
            requestsProcessing = if (asleep) null else processing, requestsDeferred = if (asleep) null else deferred, tasksDelta = null,
            checkedAtEpoch = nowS, ageS = 0.0,
        )
    }

    /** null = unreadable; empty string = readable, no model. */
    private fun parseModels(body: String): String? = try {
        val o = JSONObject(body)
        val data = o.optJSONArray("data")?.optJSONObject(0)?.optString("id", "")?.ifEmpty { null }
        data ?: o.optJSONArray("models")?.optJSONObject(0)?.optString("name", "")?.ifEmpty { null } ?: ""
    } catch (e: Exception) { null }

    /** Value of an unlabelled Prometheus sample line `name value`; null if absent or not a number. */
    private fun metricValue(text: String, name: String): Double? {
        for (line in text.lineSequence()) {
            if (!line.startsWith(name)) continue
            val rest = line.substring(name.length)
            if (rest.isEmpty() || rest[0] != ' ') continue
            return rest.trim().substringBefore(' ').toDoubleOrNull()?.takeIf { it.isFinite() }
        }
        return null
    }
}
