package app.inferscreen.ui.board

import android.os.Handler
import android.os.Looper
import app.inferscreen.net.llamacpp.ActionResult
import app.inferscreen.net.llamacpp.BlockReason
import app.inferscreen.net.llamacpp.ControlAction
import app.inferscreen.net.llamacpp.ControlKind
import app.inferscreen.net.llamacpp.ControlOutcome
import app.inferscreen.net.llamacpp.DirectHttp
import app.inferscreen.net.llamacpp.Inspection
import app.inferscreen.net.llamacpp.LlamaEndpoint
import app.inferscreen.net.llamacpp.ModelController
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** Runs [ModelController] off the main thread and hands results back on it. Main thread only, except the work itself.
 *  Holds the one-action-per-endpoint rule. After [stop], or when a caller's [alive] says false, no callback fires. */
class ModelControlRunner(
    private val controller: ModelController = ModelController(
        get = { DirectHttp.get(it) },
        send = { DirectHttp.send(it.method, it.url, it.body, it.readTimeoutMs) },
    ),
) {
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(4)
    private val inFlight = HashSet<String>()
    @Volatile private var stopped = false

    fun isBusy(ep: LlamaEndpoint) = ep.baseUrl in inFlight

    /** Re-detects and lists each endpoint (read-only requests). [done] gets one Inspection per endpoint. */
    fun inspect(eps: List<LlamaEndpoint>, alive: () -> Boolean, done: (Map<LlamaEndpoint, Inspection>) -> Unit) {
        val out = java.util.concurrent.ConcurrentHashMap<LlamaEndpoint, Inspection>()
        val left = java.util.concurrent.atomic.AtomicInteger(eps.size)
        for (ep in eps) submit {
            out[ep] = try { controller.inspect(ep) } catch (e: Exception) { Inspection.Blocked(BlockReason.NO_ANSWER) }
            if (left.decrementAndGet() == 0) post { if (alive()) done(eps.associateWith { out.getValue(it) }) }
        }
    }

    /** One changing action. Returns false, sending nothing, when this endpoint already has one running. */
    fun act(ep: LlamaEndpoint, kind: ControlKind, action: ControlAction, modelId: String, alive: () -> Boolean, done: (ActionResult) -> Unit): Boolean {
        if (stopped || !inFlight.add(ep.baseUrl)) return false
        submit {
            val r = try { controller.act(ep, kind, action, modelId) } catch (e: Exception) { ActionResult.Sent(ControlOutcome.NoAnswer) }
            post { inFlight.remove(ep.baseUrl); if (alive()) done(r) }
        }
        return true
    }

    fun stop() {
        stopped = true
        pool.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }

    private fun submit(r: Runnable) { try { pool.execute(r) } catch (e: RejectedExecutionException) { /* stopped */ } }
    private fun submit(r: () -> Unit) = submit(Runnable { r() })
    private fun post(r: () -> Unit) { if (!stopped) main.post { if (!stopped) r() } }
}
