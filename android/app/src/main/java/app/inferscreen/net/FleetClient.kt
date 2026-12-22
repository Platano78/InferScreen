package app.inferscreen.net

import android.os.Handler
import android.os.Looper
import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetDocParser
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** One outcome per poll tick -- callers decide how to render each without collapsing them into
 *  a single "connected/disconnected" bit (rule 4: the relay being unreachable and the document
 *  parsing cleanly are different facts). */
sealed class FetchResult {
    data class Success(val doc: FleetDoc) : FetchResult()
    data class Failure(val message: String) : FetchResult()
}

/** Polls `<base>/fleet-state.json` at the cadence the DOCUMENT reports (never a hardcoded
 *  interval -- spec requirement). Zero filesystem writes (D5): everything here lives in RAM,
 *  nothing is cached to disk. All I/O runs on a single background thread; results are always
 *  delivered on the main thread so the UI never has to synchronise. */
class FleetClient(private val baseUrl: String, private val onResult: (FetchResult) -> Unit) : FleetSource {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopped = false
    @Volatile private var nextIntervalMs = DEFAULT_INTERVAL_MS

    override fun start() {
        stopped = false
        scheduleNow()
    }

    override fun stop() {
        stopped = true
        io.shutdownNow()
    }

    private fun scheduleNow() {
        if (stopped) return
        io.execute {
            val result = fetchOnce()
            if (stopped) return@execute
            (result as? FetchResult.Success)?.doc?.let {
                nextIntervalMs = (it.pollIntervalS * 1000).toLong().coerceAtLeast(MIN_INTERVAL_MS)
            }
            main.post {
                if (!stopped) onResult(result)
                if (!stopped) main.postDelayed({ scheduleNow() }, nextIntervalMs)
            }
        }
    }

    private fun fetchOnce(): FetchResult {
        return try {
            val url = URL("$baseUrl/fleet-state.json")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
            }
            try {
                val code = conn.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    return FetchResult.Failure("HTTP $code")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                FetchResult.Success(FleetDocParser.parse(body))
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            FetchResult.Failure(e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        private const val TIMEOUT_MS = 5000
        private const val DEFAULT_INTERVAL_MS = 8000L
        private const val MIN_INTERVAL_MS = 1000L
    }
}
