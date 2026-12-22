package app.inferscreen.voice

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** R9: the ONE chokepoint that builds the `Request` and opens the socket. Slice 4C: [token], when
 *  non-null/non-blank, rides along as `Authorization: Bearer <token>` on the WS upgrade request --
 *  the gateway 401s without it. Defaults to null so existing tests/constructions still compile
 *  and stay unauthenticated, same as before this slice. Do not scatter connect logic outside this
 *  class. */
class VoiceLink(
    private val client: OkHttpClient = OkHttpClient(),
    private val token: String? = null,
) : PttTransport {

    private var webSocket: WebSocket? = null

    /** Pure request-building, split out from [connect] so the auth-header wiring is unit-testable
     *  without opening a real socket. */
    internal fun buildRequest(url: String): Request {
        val builder = Request.Builder().url(url)
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        return builder.build()
    }

    override fun connect(url: String, listener: PttTransportListener) {
        val request = buildRequest(url)
        webSocket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) =
                    listener.onBinaryFrame(bytes.toByteArray())

                override fun onMessage(webSocket: WebSocket, text: String) =
                    listener.onEvent(VoiceEvents.parse(text))

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    listener.onFailure(t.message ?: t.javaClass.simpleName)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
                    listener.onClosed()
            },
        )
    }

    override fun sendBinary(bytes: ByteArray) {
        webSocket?.send(bytes.toByteString())
    }

    /** The one thing this socket sends that isn't audio. OkHttp's `send(String)` writes a TEXT
     *  frame, which is what the server's control channel reads
     *  (`patches/websocket_streamer.py` handles `isinstance(message, bytes)` as audio and
     *  everything else as JSON control). No JSON is built here -- the caller passes the finished
     *  string, same chokepoint discipline as [connect]. */
    override fun sendText(text: String) {
        webSocket?.send(text)
    }

    override fun close() {
        webSocket?.close(1000, null)
        webSocket = null
    }
}
