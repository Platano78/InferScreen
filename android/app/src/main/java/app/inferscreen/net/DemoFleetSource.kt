package app.inferscreen.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.inferscreen.model.FleetDocParser

/** Fixture/demo mode (spec requirement): renders from a bundled asset instead of the relay, so
 *  the UI can be built and reviewed with no network at all. Same start()/stop() shape as
 *  FleetClient so MainActivity doesn't need to branch its lifecycle handling on which source is
 *  live -- only the caller-visible DEMO badge tells them apart. */
class DemoFleetSource(private val context: Context, private val onResult: (FetchResult) -> Unit) : FleetSource {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopped = false

    override fun start() {
        stopped = false
        tick()
    }

    override fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
    }

    private fun tick() {
        if (stopped) return
        val result = try {
            val text = context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
            FetchResult.Success(FleetDocParser.parse(text))
        } catch (e: Exception) {
            FetchResult.Failure("demo asset error: ${e.message ?: e.javaClass.simpleName}")
        }
        onResult(result)
        val intervalMs = ((result as? FetchResult.Success)?.doc?.pollIntervalS ?: 8.0).let { (it * 1000).toLong() }
        if (!stopped) main.postDelayed({ tick() }, intervalMs)
    }

    companion object {
        const val ASSET_NAME = "demo_fleet_state.json"
    }
}
