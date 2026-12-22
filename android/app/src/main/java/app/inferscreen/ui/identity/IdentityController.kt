package app.inferscreen.ui.identity

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.TextView
import app.inferscreen.config.ConfigStore
import app.inferscreen.net.IdentityClient
import app.inferscreen.net.IdentityResult
import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind
import java.util.Locale

/** Glues walk-up presence to on-panel identity: [IdentityTrigger] decides WHEN, [IdentityCapture]
 *  gets a frame, [IdentityClient] asks the CompreFace server, and this class applies the result --
 *  showing a name chip and, when the recognized subject has a mapped [IdentityView] that differs
 *  from what's mounted, switching the panel to it. Lives on the main thread; runs for the
 *  activity's lifetime (created once in onCreate, NOT recreated on a presenter remount -- the
 *  identity badge in activity_main.xml overlays every presenter).
 *
 *  Runtime-only (owner ruling): this class NEVER writes ConfigStore. A recognition-driven view
 *  switch is a transient, in-memory-only override; the owner's configured presenter/theme stays
 *  the cold-start default. Config (identity_url/identity_api_key/identity_threshold/identity_map)
 *  is read fresh on every attempt rather than cached, so it always reflects the latest adb-pushed
 *  prefs without an activity restart -- these reads are cheap and off the camera/network hot path.
 *
 *  Suspension: while a capture is in flight, [suspendPresence] is called with true, and ALWAYS
 *  resumed (every outcome path routes through [finishAttempt]) -- the presence probe and the
 *  identity capture must never race for the one front camera (same pattern as the PTT press
 *  path in MainActivity). */
class IdentityController(
    private val context: Context,
    private val configStore: ConfigStore,
    private val badge: TextView,
    private val suspendPresence: (Boolean) -> Unit,
    private val onCameraOpenChanged: (Boolean) -> Unit,
    private val currentPresenterKind: () -> PresenterKind,
    private val currentThemeKind: () -> ThemeKind,
    private val applyView: (IdentityView) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val trigger = IdentityTrigger()
    private var lastPresent = false
    private var hideBadgeRunnable: Runnable? = null

    /** Call on every presence state change (MainActivity.onPresenceState) -- ABSENT maps to
     *  `present = false`, PRESENT to `true`. */
    fun onPresenceState(present: Boolean) {
        lastPresent = present
        maybeFire()
    }

    /** R3: nothing camera-touching may outlive the activity's started window -- call from
     *  MainActivity.onStop alongside the other teardowns. Presence frames stop arriving once
     *  the camera adapter is stopped, so without this a stale `lastPresent = true` combined with
     *  a pending NO_FACE retry [Handler.postDelayed] would fire ITS OWN camera open well after
     *  onStop (the retry is scheduled on a real-time Handler, not gated by activity lifecycle).
     *
     *  - Cancels every pending callback on [mainHandler] -- both the NO_FACE retry runnable and
     *    the badge auto-hide runnable. A cancelled hide would otherwise leave the badge visible
     *    forever on the next onStart, so the badge is also hidden immediately here.
     *  - Resets [lastPresent] to false so a stale PRESENT can't trigger anything on restart
     *    until a fresh presence frame says so again.
     *  - Deliberately does NOT cancel an in-flight capture: [IdentityCapture]'s own 4s watchdog
     *    bounds it, and its `finish()` already closes the camera on every path. The late result
     *    callback (arriving after this stop()) still routes through [finishAttempt] --
     *    `trigger.onAttemptFinished` and `suspendPresence(false)` are both harmless no-ops on a
     *    stopped activity, so there is nothing to guard against by cancelling it. */
    fun stop() {
        mainHandler.removeCallbacksAndMessages(null)
        badge.visibility = View.GONE
        lastPresent = false
    }

    private fun maybeFire() {
        val elapsed = SystemClock.elapsedRealtime()
        if (!trigger.evaluate(lastPresent, elapsed)) return
        val url = configStore.getIdentityUrl()
        val apiKey = configStore.getIdentityApiKey()
        if (url == null || apiKey == null) {
            // Not configured -- deliberately does NOT call onAttemptStarted, so the trigger's
            // episode/cooldown budget is never burned by a disabled feature; the next walk-up
            // (or retry check) re-evaluates cleanly once identity is configured.
            return
        }
        trigger.onAttemptStarted(elapsed)
        suspendPresence(true)
        Log.i(TAG, "identity attempt started")
        IdentityCapture(context, onCameraOpenChanged).capture { result -> onCaptureResult(url, apiKey, result) }
    }

    private fun onCaptureResult(url: String, apiKey: String, result: CaptureResult) {
        when (result) {
            is CaptureResult.Success -> {
                Log.i(TAG, "identity capture ok bytes=${result.jpeg.size}")
                val client = IdentityClient(url, apiKey)
                client.recognize(result.jpeg) { recognized -> onRecognizeResult(recognized) }
                client.shutdown() // graceful -- bounds this client's executor thread to this one request
            }
            is CaptureResult.Failure -> {
                Log.i(TAG, "identity capture failed reason=${result.reason}")
                finishAttempt(IdentityAttemptOutcome.OTHER)
            }
        }
    }

    private fun onRecognizeResult(result: IdentityResult) {
        when (result) {
            is IdentityResult.Match -> {
                val similarity = String.format(Locale.US, "%.4f", result.similarity)
                val threshold = configStore.getIdentityThreshold()
                if (result.similarity >= threshold) {
                    Log.i(TAG, "identity outcome=match subject=${result.subject} similarity=$similarity threshold=$threshold")
                    applyMatch(result.subject)
                } else {
                    Log.i(TAG, "identity outcome=below_threshold subject=${result.subject} similarity=$similarity threshold=$threshold")
                }
                finishAttempt(IdentityAttemptOutcome.OTHER)
            }
            IdentityResult.NoFace -> {
                Log.i(TAG, "identity outcome=no_face")
                finishAttempt(IdentityAttemptOutcome.NO_FACE)
            }
            IdentityResult.Unknown -> {
                Log.i(TAG, "identity outcome=unknown")
                finishAttempt(IdentityAttemptOutcome.OTHER)
            }
            is IdentityResult.Failure -> {
                Log.i(TAG, "identity outcome=failure message=${result.message}")
                finishAttempt(IdentityAttemptOutcome.OTHER)
            }
        }
    }

    /** Shows the name chip; if [subject] has a mapped [IdentityView] that differs from what's
     *  currently mounted, applies it. A recognized-but-unmapped subject (map has no entry) still
     *  shows the chip -- name chip only, no view change (spec ruling). */
    private fun applyMatch(subject: String) {
        showBadge(subject)
        val map = IdentityMap.parse(configStore.getIdentityMap())
        val view = IdentityMap.lookup(map, subject) ?: return
        val current = IdentityView(currentPresenterKind(), currentThemeKind())
        if (view != current) applyView(view)
    }

    private fun showBadge(subject: String) {
        hideBadgeRunnable?.let { mainHandler.removeCallbacks(it) }
        badge.text = subject.uppercase(Locale.US)
        badge.visibility = View.VISIBLE
        val hide = Runnable { badge.visibility = View.GONE }
        hideBadgeRunnable = hide
        mainHandler.postDelayed(hide, BADGE_VISIBLE_MS)
    }

    /** Runs on EVERY outcome path -- suspension must always be lifted (same discipline as the
     *  PTT press/release pair in MainActivity), and a NO_FACE outcome schedules the one allowed
     *  retry [IdentityTrigger.RETRY_DELAY_MS] later, re-checked against [lastPresent] at fire
     *  time so a person who has since walked away correctly gets no retry (IdentityTrigger
     *  itself also guards this -- see its class doc -- this is belt and suspenders on the
     *  scheduling side). */
    private fun finishAttempt(outcome: IdentityAttemptOutcome) {
        val elapsed = SystemClock.elapsedRealtime()
        trigger.onAttemptFinished(outcome, elapsed)
        suspendPresence(false)
        if (outcome == IdentityAttemptOutcome.NO_FACE) {
            mainHandler.postDelayed({ maybeFire() }, IdentityTrigger.RETRY_DELAY_MS)
        }
    }

    private companion object {
        const val TAG = "Identity"
        const val BADGE_VISIBLE_MS = 8000L
    }
}
