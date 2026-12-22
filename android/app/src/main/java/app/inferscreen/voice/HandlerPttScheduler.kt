package app.inferscreen.voice

import android.os.Handler
import android.os.Looper

/** Production [PttScheduler]: the SPEAKING -> IDLE grace period, via the main-thread Handler --
 *  matches [app.inferscreen.net.FleetClient]'s `Handler(Looper.getMainLooper())`
 *  pattern (no coroutines dependency). */
class HandlerPttScheduler : PttScheduler {
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null

    override fun postDelayed(delayMs: Long, action: () -> Unit) {
        cancel() // single-slot contract -- an un-cancelled prior runnable would be orphaned
        val runnable = Runnable { action() }
        pending = runnable
        handler.postDelayed(runnable, delayMs)
    }

    override fun cancel() {
        pending?.let(handler::removeCallbacks)
        pending = null
    }
}
