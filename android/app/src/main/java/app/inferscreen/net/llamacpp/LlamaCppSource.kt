package app.inferscreen.net.llamacpp

import android.os.Handler
import android.os.Looper
import app.inferscreen.net.FetchResult
import app.inferscreen.net.FleetSource
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Watches llama.cpp, Ollama and llama-swap servers directly, read-only: GET only, never a POST. Which paths are
 *  asked, and of which kind of server, is [DirectProber]'s job. Endpoints are queried in parallel (max 4 threads) so a dead host does not delay
 *  the rest; one [FetchResult] per cycle goes to the main thread, the next cycle starts [INTERVAL_MS] after the
 *  previous one finished. RAM only. After [stop] no callback fires. */
class LlamaCppSource(
    private val endpoints: List<LlamaEndpoint>,
    private val onResult: (FetchResult) -> Unit,
) : FleetSource {
    private val io = Executors.newSingleThreadExecutor()
    private val pool = Executors.newFixedThreadPool(endpoints.size.coerceIn(1, MAX_THREADS))
    private val main = Handler(Looper.getMainLooper())
    private val adapter = LlamaCppAdapter()
    private val prober = DirectProber({ DirectHttp.get(it) })
    @Volatile private var stopped = false

    override fun start() {
        stopped = false
        scheduleNow()
    }

    override fun stop() {
        stopped = true
        io.shutdownNow()
        pool.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }

    private fun scheduleNow() {
        if (stopped) return
        try {
            io.execute {
                val result = try { cycle() } catch (e: Exception) { if (stopped) return@execute; FetchResult.Failure(e.message ?: e.javaClass.simpleName) }
                if (stopped) return@execute
                main.post {
                    if (stopped) return@post
                    onResult(result)
                    main.postDelayed({ scheduleNow() }, INTERVAL_MS)
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // stopped between the check and the submit: nothing to do
        }
    }

    private fun cycle(): FetchResult {
        val futures = endpoints.map { ep -> pool.submit(Callable { prober.probe(ep) }) }
        val samples = futures.map { it.get() }
        return adapter.build(samples, System.currentTimeMillis())
    }

    companion object {
        private const val INTERVAL_MS = 5000L
        private const val MAX_THREADS = 4
    }
}
