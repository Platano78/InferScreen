package app.inferscreen.net.cockpit

import android.os.Handler
import android.os.Looper
import app.inferscreen.model.RealElapsedClock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Idea 27, slice E: HTTP client for the deviceinfo service (`../car-thing/docs/deviceinfo-protocol.md`),
 *  reached through the SAME gateway/bearer token [CockpitLink] uses -- `httpBase` is
 *  [DeviceInfoProtocol.deriveDeviceInfoHttpBase]'s output, never a second config key.
 *  Poll idiom mirrors [app.inferscreen.net.FleetClient] (single background executor,
 *  self-rescheduling `Handler.postDelayed`, results always delivered on the main thread) rather
 *  than reusing FleetClient itself -- different endpoint, different auth header, different
 *  document shape. [POLL_MS] is `deviceInfo.ts:265`'s own `POLL_MS`; the reference's accelerated
 *  `FAST_POLL_MS` window after an action fires (`deviceInfo.ts:266-280`) is ported via
 *  [FastPollWindow] -- see [requestFastPoll]. */
class DeviceInfoClient(
    private val httpBase: String,
    private val token: String,
    private val onState: (DeviceInfoProtocol.DeviceInfoState?) -> Unit,
) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopped = true
    private val fastPollWindow = FastPollWindow()

    /** Idea 27, slice E: MainActivity calls this only while [Surface.DECK] is visible --
     *  "fetch only while visible", same discipline [CockpitLink.requestUsage] documents for the
     *  cockpit usage rail. */
    fun start() {
        stopped = false
        scheduleNow()
    }

    fun stop() {
        stopped = true
        io.shutdownNow()
    }

    /** `deviceInfo.ts:278-280`'s `requestFastPoll()` -- MainActivity calls this the instant a
     *  CONTROL tap reaches the network (see [app.inferscreen.MainActivity]'s
     *  `onControlFireAction`), same moment the reference's `postAction`/`fireAction` call it,
     *  BEFORE the POST goes out. [nowMs] is elapsedRealtime -- this class's own clock for every
     *  other timing decision here too (poll scheduling), never wall-clock. */
    fun requestFastPoll(nowMs: Long) {
        fastPollWindow.requestFastPoll(nowMs)
    }

    /** `GET /deviceinfo/config` -- one-shot, NOT part of the poll loop (`ControlSlot.tsx`'s
     *  `useButtonsConfig`: "One-shot fetch on mount -- not a poll"). MainActivity calls this once
     *  per CONTROL-visible session, right after [start]. Null (fetch failed, or the response
     *  didn't parse) is a valid answer -- the caller renders "button config unavailable". */
    fun fetchButtonsConfig(onResult: (List<DeviceInfoProtocol.ButtonConfig>?) -> Unit) {
        io.execute {
            val result = try {
                val conn = openConnection("$httpBase/deviceinfo/config", "GET")
                try {
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) null
                    else DeviceInfoProtocol.parseButtonsConfig(
                        JSONObject(conn.inputStream.bufferedReader().use { it.readText() }),
                    )
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                null
            }
            main.post { if (!stopped) onResult(result) }
        }
    }

    private fun scheduleNow() {
        if (stopped) return
        io.execute {
            val result = fetchStateOnce()
            if (stopped) return@execute
            main.post {
                if (!stopped) onState(result)
                if (!stopped) {
                    val delay = fastPollWindow.delayMs(RealElapsedClock.elapsedRealtimeMs(), POLL_MS)
                    main.postDelayed({ scheduleNow() }, delay)
                }
            }
        }
    }

    private fun fetchStateOnce(): DeviceInfoProtocol.DeviceInfoState? = try {
        val conn = openConnection("$httpBase/deviceinfo/state", "GET")
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) null
            else DeviceInfoProtocol.parseState(JSONObject(conn.inputStream.bufferedReader().use { it.readText() }))
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    /** Fires `POST /deviceinfo/action`, delivering the parsed [DeviceInfoProtocol.ActionResult]
     *  on the main thread. [dryRun] is plumbed straight to [DeviceInfoProtocol.buildActionRequestBody]
     *  -- see that function's KDoc for why the UI never sets it. [extra] is idea 27 slice G5's
     *  addition (`ComposePage.tsx`'s `{selection}` payload) -- see that same KDoc. */
    fun fireAction(
        id: String,
        confirmToken: String? = null,
        dryRun: Boolean = false,
        extra: JSONObject? = null,
        onResult: (DeviceInfoProtocol.ActionResult) -> Unit,
    ) {
        io.execute {
            val result = postActionOnce(id, confirmToken, dryRun, extra)
            main.post { onResult(result) }
        }
    }

    private fun postActionOnce(id: String, confirmToken: String?, dryRun: Boolean, extra: JSONObject?): DeviceInfoProtocol.ActionResult = try {
        val conn = openConnection("$httpBase/deviceinfo/action", "POST")
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use {
                it.write(DeviceInfoProtocol.buildActionRequestBody(id, confirmToken, dryRun, extra).toString().toByteArray())
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bodyText = stream?.bufferedReader()?.use { it.readText() }
            val bodyJson = bodyText?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
            DeviceInfoProtocol.parseActionResponse(code, bodyJson)
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        DeviceInfoProtocol.ActionResult.Unknown
    }

    private fun openConnection(url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Authorization", "Bearer $token")
        }

    companion object {
        private const val TIMEOUT_MS = 4500
        private const val POLL_MS = 5000L
    }
}
