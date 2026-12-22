package app.inferscreen.net.cockpit

import android.os.Handler
import android.os.Looper
import app.inferscreen.model.optStringOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Idea 27, slice B: what a connected panel does with each `claude.*` event. Log-only this
 *  slice (MainActivity's Cockpit tag) -- no UI, no arbiter wiring yet. */
interface CockpitLinkListener {
    fun onConnected()
    fun onSessions(snapshot: CockpitSnapshot)
    fun onPermissionAsk(ask: CockpitPermissionAsk)
    fun onPermissionResolved(requestId: String, resolution: String?)
    fun onFailure(reason: String)
    fun onClosed()

    /** Idea 27, slice D: fired for BOTH a [CockpitLink.requestUsage] response and the daemon's
     *  unprompted `claude.usage.update` push (doc: "pushed once a minute") -- one callback, same
     *  as the reference's `Daemon.state.usage`, which both paths write into. */
    fun onUsage(usage: CockpitUsage)
}

/** OkHttp WebSocket client for the `claude-thing` daemon's `claude.*` bridge, mirroring
 *  [app.inferscreen.voice.VoiceLink]'s chokepoint discipline: this is the ONE place
 *  that builds the `Request` and opens the socket. Unlike VoiceLink's LAN-unauthenticated gap,
 *  answering a permission here executes a tool call, so every connect attempt carries the
 *  bearer token (idea 27 OWNER RULING: "a LAN-visible endpoint that can APPROVE CLAUDE'S TOOL
 *  CALLS cannot ship authless") -- the gateway 401s without it.
 *
 *  Reconnects with exponential backoff (1s doubling, capped 60s) while [enabled] stays true.
 *  [stop] disables it unconditionally, closes the socket and drops any pending reconnect --
 *  nothing fires after, same discipline CameraPresenceAdapter taught the hard way. All listener
 *  callbacks are posted to the main thread (the project's threading contract). */
class CockpitLink(
    private val url: String,
    private val token: String,
    private val listener: CockpitLinkListener,
    private val client: OkHttpClient = OkHttpClient(),
) {
    private val main = Handler(Looper.getMainLooper())
    private var webSocket: WebSocket? = null
    @Volatile private var enabled = false
    private var backoffMs = INITIAL_BACKOFF_MS
    private var helloGate = CockpitHelloGate()

    // Idea 27, slice D: the ONE outstanding request this link ever correlates a response to --
    // permission answers and hello stay fire-and-forget (unchanged from slice B/C), so a single
    // id is enough rather than a full pending-map like the TS reference's `Daemon.pending`.
    private var pendingUsageRequestId: String? = null

    fun start() {
        if (enabled) return
        enabled = true
        backoffMs = INITIAL_BACKOFF_MS
        connectNow()
    }

    /** Unconditional -- including mid-reconnect-wait -- nothing this instance does may fire
     *  after this returns. */
    fun stop() {
        enabled = false
        main.removeCallbacksAndMessages(null)
        webSocket?.close(1000, null)
        webSocket = null
    }

    fun answerPermission(requestId: String, decision: String) {
        webSocket?.send(CockpitProtocol.buildPermissionAnswerFrame(requestId, decision))
    }

    /** Idea 27, slice D: `claude.usage.get` (doc's Requests table) -- MainActivity calls this
     *  once when [app.inferscreen.ui.arbiter.Surface.COCKPIT] becomes visible (the
     *  reference's own "fetch once up front" behaviour, `daemon.ts`'s `refresh()`), never on a
     *  repeating timer of this class's own -- the daemon's unprompted once-a-minute
     *  `claude.usage.update` push covers the rest. A no-op while disconnected, same as
     *  [answerPermission]. */
    fun requestUsage() {
        val ws = webSocket ?: return
        val id = java.util.UUID.randomUUID().toString()
        pendingUsageRequestId = id
        ws.send(CockpitProtocol.buildRequestFrame("claude.usage.get", id = id))
    }

    private fun connectNow() {
        if (!enabled) return
        helloGate = CockpitHelloGate()
        val request = Request.Builder().url(url).addHeader("Authorization", "Bearer $token").build()
        webSocket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    backoffMs = INITIAL_BACKOFF_MS
                    if (helloGate.shouldSendHelloFirst()) webSocket.send(CockpitProtocol.buildHelloFrame())
                    postIfEnabled { listener.onConnected() }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    when (val envelope = CockpitProtocol.parseEnvelope(text)) {
                        is CockpitEnvelope.Event -> handleEvent(envelope)
                        is CockpitEnvelope.Response -> handleResponse(envelope)
                        else -> Unit
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    postIfEnabled { listener.onFailure(t.message ?: t.javaClass.simpleName) }
                    scheduleReconnect()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    postIfEnabled { listener.onClosed() }
                    scheduleReconnect()
                }
            },
        )
    }

    private fun handleEvent(event: CockpitEnvelope.Event) {
        when (event.topic) {
            TOPIC_SESSIONS_UPDATE -> event.data?.let(CockpitProtocol::parseSnapshot)?.let { snap ->
                postIfEnabled { listener.onSessions(snap) }
            }
            TOPIC_PERMISSION_REQUEST -> event.data?.let(CockpitProtocol::parsePermissionAsk)?.let { ask ->
                postIfEnabled { listener.onPermissionAsk(ask) }
            }
            TOPIC_PERMISSION_RESOLVED -> event.data?.optStringOrNull("requestId")?.let { requestId ->
                val resolution = event.data.optStringOrNull("resolution")
                postIfEnabled { listener.onPermissionResolved(requestId, resolution) }
            }
            TOPIC_USAGE_UPDATE -> event.data?.let(CockpitProtocol::parseUsage)?.let { usage ->
                postIfEnabled { listener.onUsage(usage) }
            }
        }
    }

    /** Only [pendingUsageRequestId] is ever correlated -- hello and permission answers don't
     *  wait on their response (see the class doc), so any other response id is simply ignored. */
    private fun handleResponse(response: CockpitEnvelope.Response) {
        if (response.id != pendingUsageRequestId) return
        pendingUsageRequestId = null
        response.result?.let(CockpitProtocol::parseUsage)?.let { usage ->
            postIfEnabled { listener.onUsage(usage) }
        }
    }

    /** Only rescheduled while [enabled] -- a `stop()` mid-wait must not resurrect the socket. */
    private fun scheduleReconnect() {
        if (!enabled) return
        val delay = backoffMs
        backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        main.postDelayed({ connectNow() }, delay)
    }

    private fun postIfEnabled(action: () -> Unit) {
        main.post { if (enabled) action() }
    }

    companion object {
        private const val INITIAL_BACKOFF_MS = 1000L
        private const val MAX_BACKOFF_MS = 60_000L
        private const val TOPIC_SESSIONS_UPDATE = "claude.sessions.update"
        private const val TOPIC_PERMISSION_REQUEST = "claude.permission.request"
        private const val TOPIC_PERMISSION_RESOLVED = "claude.permission.resolved"
        private const val TOPIC_USAGE_UPDATE = "claude.usage.update"
    }
}
