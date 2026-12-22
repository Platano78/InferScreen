package app.inferscreen.net.cockpit

import app.inferscreen.model.optBooleanOrNull
import app.inferscreen.model.optDoubleOrNull
import app.inferscreen.model.optIntOrNull
import app.inferscreen.model.optLongOrNull
import app.inferscreen.model.optStringOrNull
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/** Idea 27, slice B: the `claude.*` protocol the `claude-thing` daemon speaks, per
 *  `../car-thing/docs/claude-protocol.md` (captured-traffic-verified) and
 *  `../car-thing/device/src/{protocol,daemon}.ts` (the working reference client). Pure Kotlin --
 *  no OkHttp here, mirrors [app.inferscreen.model.FleetDocParser]'s discipline: every
 *  parser degrades a malformed/missing field to null/empty rather than throwing. */

/** Every wire envelope, per the doc's four confirmed shapes. `Unknown` covers anything that
 *  isn't valid JSON or doesn't carry one of the four `type` values -- never an exception. */
sealed class CockpitEnvelope {
    data class Response(val id: String, val result: JSONObject?) : CockpitEnvelope()
    data class ErrorEnvelope(val id: String, val error: String) : CockpitEnvelope()
    data class Event(val topic: String, val data: JSONObject?, val serverTimestampMs: Long?) : CockpitEnvelope()
    object Unknown : CockpitEnvelope()
}

/** Daemon's `permissionElsewhere`: an attended permission hold timed out and the real dialog is
 *  now at the terminal. Cleared daemon-side as soon as the session moves. */
data class CockpitPermissionElsewhere(val tool: String?, val summary: String?, val sinceTs: Long?)

data class CockpitSessionSummary(
    val id: String,
    val name: String?,
    val state: String?,
    val lastActivityTs: Long?,
    val tokensIn: Long?,
    val tokensOut: Long?,
    val context: Double?,
    val pendingPermission: Boolean,
    val permissionMode: String?,
    val ended: Boolean,
    // Which agent drives the session and which provider fronts it. Both absent
    // on a Claude session from an older daemon, so they default to null and
    // every existing construction still compiles.
    val agent: String? = null,
    val via: String? = null,
    // Epoch ms the session started; absent from older daemons. Orders busy rows stably.
    val startedTs: Long? = null,
    val permissionElsewhere: CockpitPermissionElsewhere? = null,
    // The model id and reasoning effort the daemon already sends; null when absent. Never guessed.
    val model: String? = null,
    val effort: String? = null,
)

data class CockpitSnapshot(
    val sessions: List<CockpitSessionSummary>,
    val activeCount: Int?,
    val attentionCount: Int?,
    val serverNowMs: Long?,
    val tzOffsetMin: Int?,
)

/** The `claude.permission.request` event's own field list (doc's Events table) -- NOT the
 *  `queue.list` `Ask` shape, which names the same concept `id` instead of `requestId` and also
 *  carries question-only fields this slice never touches (log-only, permission surface only). */
data class CockpitPermissionAsk(
    val requestId: String,
    val sessionId: String?,
    val tool: String?,
    val summary: String?,
    val createdTs: Long?,
    val timeoutMs: Long?,
    /** Working folder the call would run in; null from older daemons or when blank. */
    val cwd: String? = null,
)

/** One tape on `UsageRail.tsx`'s footer -- `UsageLimit` in protocol.ts: `key, label, used(0..1),
 *  detail`. `used` stays nullable rather than defaulting to 0.0 -- an unreadable limit must read
 *  as "no data", never as "0% used". */
data class CockpitUsageLimit(
    val key: String?,
    val label: String?,
    val used: Double?,
    val detail: String?,
    // Pace inputs (epoch ms the window resets, and the window length). Absent from today's
    // daemon, so both default to null and no pace mark is drawn.
    val resetsAtMs: Long? = null,
    val windowMs: Long? = null,
)

/** `claude.usage.get`'s result and the `claude.usage.update` event's `data` share this shape
 *  (`Usage` in protocol.ts) -- one parser for both, same discipline as [parseSnapshot]. `stale`
 *  defaults false (protocol.ts's `Usage.stale` is optional; `UsageRail.tsx` only special-cases
 *  it via the doc's own note that `/usage` parse failures produce `{stale:true,...}` -- absence
 *  of the field is simply "not marked stale", not an unknown state worth its own sentinel). */
data class CockpitUsage(
    val limits: List<CockpitUsageLimit>,
    val stale: Boolean,
    val error: String?,
)

object CockpitProtocol {

    /** Undocumented upstream (the reference client uses `'car-thing'`) -- a new client kind
     *  needs its own role so `bridge.clients`/`/status` don't misreport it as a Car Thing. */
    const val ROLE = "inferscreen"

    private const val TYPE_REQUEST = "request"
    private const val TYPE_RESPONSE = "response"
    private const val TYPE_ERROR = "error"
    private const val TYPE_EVENT = "event"

    /** ⚠ `type:"request"` is mandatory -- `hub.js:42` silently drops any frame missing it. Every
     *  request this app sends MUST go through this builder, never hand-assembled JSON. Per the
     *  doc's own captured example (`"id":"<uuid>"`), the id is a UUID string -- not the
     *  incrementing integer the TS reference happens to use locally, since the daemon only ever
     *  echoes it back verbatim. */
    fun buildRequestFrame(method: String, params: JSONObject = JSONObject(), id: String = UUID.randomUUID().toString()): String =
        JSONObject()
            .put("type", TYPE_REQUEST)
            .put("id", id)
            .put("method", method)
            .put("params", params)
            .toString()

    /** ⚠ Must be the first frame sent after connect, or the socket is logged as role `unknown`. */
    fun buildHelloFrame(role: String = ROLE): String =
        buildRequestFrame("bridge.hello", JSONObject().put("role", role))

    /** `claude.permission.answer` (protocol.ts's `Daemon.answer`, permission branch) -- NOT
     *  `claude.question.answer`, which takes different params and this slice never sends. */
    fun buildPermissionAnswerFrame(requestId: String, decision: String): String =
        buildRequestFrame(
            "claude.permission.answer",
            JSONObject().put("requestId", requestId).put("decision", decision),
        )

    fun parseEnvelope(raw: String): CockpitEnvelope {
        val obj = try {
            JSONObject(raw)
        } catch (e: JSONException) {
            return CockpitEnvelope.Unknown
        }
        return when (obj.optString("type", "")) {
            TYPE_RESPONSE -> {
                val id = obj.optStringOrNull("id") ?: return CockpitEnvelope.Unknown
                CockpitEnvelope.Response(id, obj.optJSONObject("result"))
            }
            TYPE_ERROR -> {
                val id = obj.optStringOrNull("id") ?: return CockpitEnvelope.Unknown
                CockpitEnvelope.ErrorEnvelope(id, obj.optStringOrNull("error") ?: "")
            }
            TYPE_EVENT -> {
                val topic = obj.optStringOrNull("topic") ?: return CockpitEnvelope.Unknown
                CockpitEnvelope.Event(topic, obj.optJSONObject("data"), obj.optLongOrNull("server_timestamp_ms"))
            }
            else -> CockpitEnvelope.Unknown
        }
    }

    /** `claude.sessions.list`'s result and the `claude.sessions.update` event's `data` share this
     *  shape (Snapshot, per protocol.ts) -- one parser for both. */
    fun parseSnapshot(root: JSONObject): CockpitSnapshot {
        val sessions = root.optJSONArray("sessions")?.let { arr ->
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseSessionSummary) }
        } ?: emptyList()
        val stats = root.optJSONObject("stats")
        return CockpitSnapshot(
            sessions = sessions,
            activeCount = stats?.optIntOrNull("active"),
            attentionCount = stats?.optIntOrNull("attention"),
            serverNowMs = root.optLongOrNull("serverNowMs"),
            tzOffsetMin = root.optIntOrNull("tzOffsetMin"),
        )
    }

    fun parseSessionSummary(obj: JSONObject): CockpitSessionSummary? {
        val id = obj.optStringOrNull("id") ?: return null
        val tokens = obj.optJSONObject("tokens")
        return CockpitSessionSummary(
            id = id,
            name = obj.optStringOrNull("name"),
            state = obj.optStringOrNull("state"),
            lastActivityTs = obj.optLongOrNull("lastActivityTs"),
            tokensIn = tokens?.optLongOrNull("in"),
            tokensOut = tokens?.optLongOrNull("out"),
            context = obj.optDoubleOrNull("context"),
            pendingPermission = obj.optBooleanOrNull("pendingPermission") ?: false,
            permissionMode = obj.optStringOrNull("permissionMode"),
            ended = obj.optBooleanOrNull("ended") ?: false,
            agent = obj.optStringOrNull("agent"),
            via = obj.optStringOrNull("via"),
            startedTs = obj.optLongOrNull("startedTs"),
            model = obj.optStringOrNull("model"),
            effort = obj.optStringOrNull("effort"),
            // optJSONObject yields null for a non-object value, so a malformed field is absent.
            permissionElsewhere = obj.optJSONObject("permissionElsewhere")?.let {
                CockpitPermissionElsewhere(
                    tool = it.optStringOrNull("tool"),
                    summary = it.optStringOrNull("summary"),
                    sinceTs = it.optLongOrNull("sinceTs"),
                )
            },
        )
    }

    /** `claude.permission.request` event data -- `requestId` is required (it's the handle every
     *  later answer/resolve references); everything else degrades to null. */
    fun parsePermissionAsk(obj: JSONObject): CockpitPermissionAsk? {
        val requestId = obj.optStringOrNull("requestId") ?: return null
        return CockpitPermissionAsk(
            requestId = requestId,
            sessionId = obj.optStringOrNull("sessionId"),
            tool = obj.optStringOrNull("tool"),
            summary = obj.optStringOrNull("summary"),
            createdTs = obj.optLongOrNull("createdTs"),
            timeoutMs = obj.optLongOrNull("timeoutMs"),
            cwd = obj.optStringOrNull("cwd")?.takeIf { it.isNotBlank() },
        )
    }

    /** Idea 27, slice D: `claude.usage.get`'s result / `claude.usage.update`'s `data` (`Usage`,
     *  protocol.ts). `limits` missing or empty degrades to an empty list -- `UsageRail.tsx`'s own
     *  rule ("hide rather than show a broken rail") is a rendering decision for the view, not
     *  this parser, so it never throws or substitutes a placeholder tape. */
    fun parseUsage(obj: JSONObject): CockpitUsage {
        val limits = obj.optJSONArray("limits")?.let { arr ->
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseUsageLimit) }
        } ?: emptyList()
        return CockpitUsage(
            limits = limits,
            stale = obj.optBooleanOrNull("stale") ?: false,
            error = obj.optStringOrNull("error"),
        )
    }

    private fun parseUsageLimit(obj: JSONObject): CockpitUsageLimit =
        CockpitUsageLimit(
            key = obj.optStringOrNull("key"),
            label = obj.optStringOrNull("label"),
            used = obj.optDoubleOrNull("used"),
            detail = obj.optStringOrNull("detail"),
            resetsAtMs = obj.optLongOrNull("resetsAtMs"),
            windowMs = obj.optLongOrNull("windowMs"),
        )
}

/** Pure "send hello first" ordering, extracted so [CockpitLink] doesn't need a live socket to
 *  prove it: the daemon logs a client as role `unknown` unless `bridge.hello` is the very first
 *  frame it sees on that connection. One instance per connection attempt. */
class CockpitHelloGate {
    private var sent = false

    /** True exactly once per instance -- the caller must send `bridge.hello` iff this returns
     *  true, and must not send anything else on this connection before it has. */
    fun shouldSendHelloFirst(): Boolean {
        if (sent) return false
        sent = true
        return true
    }
}
