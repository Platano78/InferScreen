package app.inferscreen.ui.presence

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer
import java.util.Locale

/** Thin platform.camera2 adapter (R2's "thin adapter" half) -- everything decision-worthy lives
 *  in [PresenceDetector], which knows nothing about a camera. This class opens the one front
 *  camera, starts a single repeating request (R1 -- a one-shot capture per frame re-runs 3A/AE
 *  convergence on this device's HAL1-wrapped camera stack and delivers frames ~200x slower than
 *  intended), discards an AE warm-up window and then subsamples the stream so frames reach
 *  [PresenceDetector] [FRAME_SPACING_MS] apart regardless of sensor rate (R2/R3, [shouldAcceptFrame]
 *  / [isWarmupFrame]), and closes the camera again once [PresenceTuning.framesPerProbe] frames
 *  have been accepted (R3: never held open between probes -- it competes with the voice path for
 *  memory on a 1 GB device). A per-probe watchdog ([PresenceTuning.probeTimeoutMs]) guarantees
 *  that even a probe that never gets a single frame still closes the camera and reschedules
 *  (R4) -- without it, a stalled stream holds the camera open forever and presence dies silently.
 *  No CameraX (not a project dependency, and unneeded for a fixed single front camera) --
 *  platform camera2 only.
 *
 *  R5 (degrade silently): every failure path below closes the camera and either backs off or
 *  gives up for this activity's lifetime; it never throws out of a callback and never leaves the
 *  camera open. R6: [onCameraOpenChanged] is the one source of truth an indicator may render
 *  from, driven by real device-open state, not by "presence is enabled".
 *
 *  Threading contract for BOTH constructor callbacks ([onState] and [onCameraOpenChanged]):
 *  always delivered on the MAIN thread, even though camera2 calls back on the private camera
 *  [HandlerThread] this class owns -- a caller may touch Views from either callback without its
 *  own marshalling. Every internal emission site must go through [emitCameraOpen] /
 *  `mainHandler.post`, with no exceptions -- a raw same-thread call from a camera2 callback
 *  crashes the instant something wired to it (e.g. PatchbayPresenter.setCameraIndicator) touches
 *  a View (device-verified 2026-08-28: CalledFromWrongThreadException from cameraStateCallback's
 *  onOpened, which ran on the camera thread). */
class CameraPresenceAdapter(
    private val context: Context,
    private val tuning: PresenceTuning,
    private val onState: (PresenceState, Double) -> Unit,
    private val onCameraOpenChanged: (Boolean) -> Unit,
) {
    private val detector = PresenceDetector(tuning)
    private val mainHandler = Handler(context.mainLooper)
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    // Written on the camera HandlerThread (onOpened, startSession, onConfigured) but read on the
    // main thread by closeCameraNow() -- reachable from there via the R4 watchdog. @Volatile
    // gives the visibility guarantee a plain var doesn't: without it the main thread could read a
    // stale (e.g. null) reference and skip closing a camera that is actually open.
    @Volatile private var cameraDevice: CameraDevice? = null
    @Volatile private var captureSession: CameraCaptureSession? = null
    @Volatile private var imageReader: android.media.ImageReader? = null
    /** Frames accepted into [PresenceDetector] this probe (R4 blind-spot ruling: this counts
     *  submitted frames, not listener invocations -- framesPerProbe is a request for that many
     *  real samples, and warm-up/subsampled drops must not count toward it). */
    private var framesCapturedThisProbe = 0
    /** Raw listener-invocation count this probe, used only to size the warm-up window
     *  ([isWarmupFrame]) -- distinct from [framesCapturedThisProbe] above. */
    private var rawFramesThisProbe = 0
    private var lastAcceptedFrameMs: Long? = null
    private var watchdog: Runnable? = null

    // Idea-12 instrument fields (R5: read from onCaptureCompleted on the camera HandlerThread,
    // logged from the same thread via logProbeSample -- @Volatile only for visibility if a future
    // caller ever reads them cross-thread, consistent with the camera fields above). Every one of
    // these may legitimately be null: this device's HAL1-wrapped MediaTek stack is very likely
    // camera2 hardware level LEGACY, on which SENSOR_SENSITIVITY / SENSOR_EXPOSURE_TIME /
    // CONTROL_AE_STATE are all allowed to come back null. A null here logs as "na", not as a
    // leftover number from a previous frame -- see the reset in startSession.
    @Volatile private var lastIso: Int? = null
    @Volatile private var lastExpNs: Long? = null
    @Volatile private var lastAeState: Int? = null

    /** Last state emitted through [onState], for transition logging only -- null until the first
     *  frame of this adapter's lifetime. Written and read solely on the camera HandlerThread
     *  (inside [imageListener]), so no @Volatile needed. */
    private var lastEmittedState: PresenceState? = null

    /** Surface arbiter input (idea 22 / tablet-half backlog): the most recent accepted frame's
     *  mean luma, so MainActivity can feed the arbiter's dark-room gate without this adapter
     *  knowing anything about art or surfaces. Written on the camera [HandlerThread] in the
     *  accepted-frame path below (the same [LumaFrame.meanLuma] call [logProbeSample] already
     *  makes), read from the main thread -- @Volatile for that cross-thread visibility, same
     *  reasoning as the camera fields above. */
    @Volatile var lastMeanLuma: Double = 0.0
        private set

    @Volatile private var running = false
    @Volatile private var suspended = false

    /** True while this adapter owns the camera and keeps [lastMeanLuma] fresh (started, not suspended). */
    val holdsCamera: Boolean get() = running && !suspended
    private var consecutiveFailures = 0
    private var backoffMs = INITIAL_BACKOFF_MS
    private var stoppedForLifetime = false
    private var logCounter = 0
    // One-time camcaps log guard (R5's "camera capability nobody has ever checked" ask) -- fires
    // on the first successful camera open this adapter's lifetime, never again.
    private var camCapsLogged = false

    /** Human-readable reason presence probing gave up for this activity lifetime, or null while
     *  still running/never having failed enough to stop (R5). */
    var stopReason: String? = null
        private set

    private val probeRunnable = Runnable { runProbe() }

    fun start() {
        if (running) return
        running = true
        stoppedForLifetime = false
        stopReason = null
        consecutiveFailures = 0
        backoffMs = INITIAL_BACKOFF_MS
        cameraThread = HandlerThread("presence-camera").also { it.start() }
        cameraHandler = Handler(cameraThread!!.looper)
        scheduleNext(tuning.probeIntervalMs)
    }

    /** Unconditional, including mid-probe (R3) -- MainActivity.onStop calls this regardless of
     *  what state a probe was in. */
    fun stop() {
        running = false
        mainHandler.removeCallbacks(probeRunnable)
        cancelWatchdog()
        closeCameraNow()
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    /** Suspend probing while push-to-talk is active (R3) -- resumed on the next scheduled probe
     *  once released. */
    fun setSuspended(value: Boolean) {
        suspended = value
    }

    private fun scheduleNext(delayMs: Long) {
        if (!running || stoppedForLifetime) return
        mainHandler.postDelayed(probeRunnable, delayMs)
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun runProbe() {
        if (!running || stoppedForLifetime) return
        if (suspended || !hasCameraPermission()) {
            scheduleNext(tuning.probeIntervalMs)
            return
        }
        val handler = cameraHandler ?: run { scheduleNext(tuning.probeIntervalMs); return }
        handler.post { openAndCapture() }
    }

    private fun openAndCapture() {
        armWatchdog()
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (manager == null) { failProbe("no CameraManager"); return }
        val camId = try { resolveFrontCameraId(manager) } catch (e: Exception) { null }
        if (camId == null) { failProbe("no usable camera"); return }
        try {
            manager.openCamera(camId, cameraStateCallback, cameraHandler)
        } catch (e: SecurityException) {
            failProbe("permission revoked mid-probe")
        } catch (e: Exception) {
            failProbe("openCamera threw: ${e.message}")
        }
    }

    /** The device this ships on has exactly one, front, camera -- resolved by lens facing
     *  (falling back to the first reported id) rather than hardcoded, so this doesn't silently
     *  assume a specific device's camera id. */
    private fun resolveFrontCameraId(manager: CameraManager): String? {
        for (id in manager.cameraIdList) {
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_FRONT) return id
        }
        return manager.cameraIdList.firstOrNull()
    }

    /** Posts every [onCameraOpenChanged] emission to the main thread -- see the class doc's
     *  threading contract. Camera2's StateCallback/CaptureSession callbacks below all run on the
     *  private camera [HandlerThread], and [closeCameraNow] (the other emission site) is reached
     *  from both that thread (via [failProbe]) and the main thread (via [stop]), so this must be
     *  the ONLY place that calls [onCameraOpenChanged] directly -- posting from the main thread
     *  is harmless, which is what makes this safe for the mixed-thread call site too. */
    private fun emitCameraOpen(active: Boolean) {
        mainHandler.post { onCameraOpenChanged(active) }
    }

    /** R4: armed once per probe, cancelled on every exit path (success or [failProbe]). Covers
     *  the whole probe -- camera open, session config and the repeating stream -- since any of
     *  those, not just a stalled stream, can hang and hold the camera open otherwise. */
    private fun armWatchdog() {
        cancelWatchdog()
        val runnable = Runnable { onProbeTimeout() }
        watchdog = runnable
        mainHandler.postDelayed(runnable, tuning.probeTimeoutMs)
    }

    private fun cancelWatchdog() {
        watchdog?.let { mainHandler.removeCallbacks(it) }
        watchdog = null
    }

    /** 🔴 Runs on the MAIN thread, and must keep doing so -- do NOT "fix" this into a
     *  `cameraHandler.post { ... }`. This fires exactly when the camera path is not progressing,
     *  so if that thread were ever blocked the post would never run and the watchdog would be
     *  useless in precisely the case it exists for. **A watchdog must never depend on the health
     *  of the thing it is watching.** The cross-thread field reads that follow are made safe by
     *  the @Volatile camera fields above, not by hopping threads. */
    private fun onProbeTimeout() {
        watchdog = null
        failProbe("probe timed out after ${tuning.probeTimeoutMs}ms without finishing")
    }

    private val cameraStateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(device: CameraDevice) {
            cameraDevice = device
            emitCameraOpen(true)
            logCameraCapabilitiesOnce(device)
            startSession(device)
        }

        override fun onDisconnected(device: CameraDevice) {
            device.close()
            cameraDevice = null
            emitCameraOpen(false)
        }

        override fun onError(device: CameraDevice, error: Int) {
            device.close()
            cameraDevice = null
            emitCameraOpen(false)
            failProbe("camera onError $error")
        }
    }

    private fun startSession(device: CameraDevice) {
        try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val map = manager.getCameraCharacteristics(device.id)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val size = map?.getOutputSizes(ImageFormat.YUV_420_888)
                ?.minByOrNull { it.width.toLong() * it.height }
                ?: Size(320, 240)
            val reader = android.media.ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader.setOnImageAvailableListener(imageListener, cameraHandler)
            imageReader = reader
            framesCapturedThisProbe = 0
            rawFramesThisProbe = 0
            lastAcceptedFrameMs = null
            // A stale iso/expNs/aeState from a previous probe must never be logged against this
            // one's frames -- reset alongside the frame counters above, not left to be
            // overwritten (or not) by whatever onCaptureCompleted happens to deliver next.
            lastIso = null
            lastExpNs = null
            lastAeState = null
            @Suppress("DEPRECATION") // simplest stable overload; no session-config APIs needed for one output
            device.createCaptureSession(listOf(reader.surface), sessionStateCallback, cameraHandler)
        } catch (e: Exception) {
            failProbe("startSession threw: ${e.message}")
        }
    }

    private val sessionStateCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) {
            captureSession = session
            startRepeating(session)
        }

        override fun onConfigureFailed(session: CameraCaptureSession) {
            failProbe("capture session configure failed")
        }
    }

    /** R1: one repeating request for the whole burst instead of a one-shot capture per frame --
     *  see the class doc for why the one-shot loop this replaced was ~200x slower on this
     *  device's camera stack. [imageListener] subsamples the resulting stream (R2/R3) and calls
     *  [CameraCaptureSession.stopRepeating] (via [closeCameraNow]) once the probe has enough. */
    private fun startRepeating(session: CameraCaptureSession) {
        val device = cameraDevice
        val reader = imageReader
        if (device == null || reader == null) { failProbe("torn down before repeating request"); return }
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                .apply { addTarget(reader.surface) }
                .build()
            session.setRepeatingRequest(request, captureCallback, cameraHandler)
        } catch (e: Exception) {
            failProbe("setRepeatingRequest threw: ${e.message}")
        }
    }

    /** Idea-12 instrument: captures the AE state that produced each frame's mean luma, so a flat
     *  reading can be told apart from "AE absorbed the change" (see [LumaFrame.meanLuma] doc).
     *  Runs on the camera [HandlerThread] -- never posts to main, never touches a View. R5: every
     *  read is wrapped so a throwing or absent key can never propagate out of this callback. */
    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            try {
                lastIso = result.get(CaptureResult.SENSOR_SENSITIVITY)
                lastExpNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                lastAeState = result.get(CaptureResult.CONTROL_AE_STATE)
            } catch (e: Exception) {
                // R5: a throwing key on this LEGACY HAL must never propagate out of a camera2
                // callback -- leave whatever was already captured (possibly still null from the
                // per-probe reset above) rather than crash.
            }
        }
    }

    /** One-time-per-adapter-lifetime log of what this HAL actually reports for AE/exposure
     *  control, so the idea-12 night retest knows going in whether AE can be locked or exposure
     *  driven at all on this device -- nobody has ever checked. R5: any throw while reading
     *  characteristics is swallowed and reported as its own single line, never propagated. */
    private fun logCameraCapabilitiesOnce(device: CameraDevice) {
        if (camCapsLogged) return
        camCapsLogged = true
        try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val chars = manager.getCameraCharacteristics(device.id)
            val hwLevel = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL) ?: "na"
            val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: "na"
            val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: "na"
            val aeLock = chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) ?: "na"
            val aeModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.toList() ?: "na"
            val capabilities = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList() ?: "na"
            Log.i(
                TAG,
                "camcaps hwLevel=$hwLevel isoRange=$isoRange expRange=$expRange " +
                    "aeLock=$aeLock aeModes=$aeModes capabilities=$capabilities",
            )
        } catch (e: Exception) {
            Log.i(TAG, "camcaps unavailable: ${e.message}")
        }
    }

    /** Every acquired image is closed exactly once, on every path: warm-up drop, subsampled
     *  drop, or accepted-and-processed (R3/R2). [rawFramesThisProbe] counts invocations (for the
     *  warm-up window); [framesCapturedThisProbe] counts only frames actually submitted to
     *  [PresenceDetector], since that -- not raw listener calls -- is what framesPerProbe means. */
    private val imageListener = android.media.ImageReader.OnImageAvailableListener { reader ->
        val image = try { reader.acquireLatestImage() } catch (e: Exception) { null }
        if (image != null) {
            val elapsed = SystemClock.elapsedRealtime()
            val warmingUp = isWarmupFrame(rawFramesThisProbe, tuning.warmupFrames)
            rawFramesThisProbe++
            if (warmingUp) {
                image.close()
            } else if (!shouldAcceptFrame(elapsed, lastAcceptedFrameMs, FRAME_SPACING_MS)) {
                image.close()
            } else {
                lastAcceptedFrameMs = elapsed
                // R5: this whole block runs on the camera HandlerThread inside an
                // OnImageAvailableListener -- an exception escaping it (e.g. image.planes[0]
                // throwing, or a buffer-state exception out of toByteArray) is uncaught on that
                // thread and kills the process. A crashed process during an unattended overnight
                // run looks identical to "the experiment found nothing", which is exactly the
                // failure mode this whole slice exists to eliminate -- so one malformed frame
                // must be dropped and logged, never allowed to propagate. It must also NOT count
                // toward framesCapturedThisProbe (that counter means real samples reaching
                // PresenceDetector, per the class doc above) and must NOT call failProbe -- a
                // single bad frame is a transient, not a failed probe.
                var frameSucceeded = false
                try {
                    val plane = image.planes[0]
                    val frame = downsampleLuma(
                        toByteArray(plane.buffer), image.width, image.height,
                        plane.rowStride, plane.pixelStride, tuning.gridW, tuning.gridH,
                    )
                    val state = detector.submit(frame, elapsed)
                    lastMeanLuma = frame.meanLuma()
                    logTransition(state, frame)
                    logProbeSample(frame)
                    mainHandler.post { onState(state, detector.motionScore) }
                    frameSucceeded = true
                } catch (e: Exception) {
                    Log.w(TAG, "dropped frame: ${e.message}")
                } finally {
                    image.close()
                }
                if (frameSucceeded) {
                    framesCapturedThisProbe++
                    if (framesCapturedThisProbe >= tuning.framesPerProbe) {
                        finishProbeSuccessfully()
                    }
                }
            }
        }
    }

    private fun toByteArray(buffer: ByteBuffer): ByteArray = ByteArray(buffer.remaining()).also { buffer.get(it) }

    /** Idea-12 instrument line -- key=value shape and names are a contract, parsed by a host-side
     *  script. [frame] is the one already built at the call site (no recompute, never stored).
     *  Doubles are formatted with [Locale.US] so a comma-decimal locale can't corrupt the numbers.
     *  iso/expNs/aeState log "na" instead of a leftover value when this HAL's LEGACY level (or a
     *  probe boundary reset -- see startSession) leaves them null. */
    private fun logProbeSample(frame: LumaFrame) {
        logCounter++
        if (logCounter % LOG_EVERY_N_PROBES != 0) return
        val motionScore = String.format(Locale.US, "%.4f", detector.motionScore)
        val meanLuma = String.format(Locale.US, "%.2f", frame.meanLuma())
        val sdLuma = String.format(Locale.US, "%.2f", frame.stdDevLuma())
        val minLuma = frame.minLuma()
        val maxLuma = frame.maxLuma()
        val iso = lastIso?.toString() ?: "na"
        val expNs = lastExpNs?.toString() ?: "na"
        val aeState = lastAeState?.toString() ?: "na"
        Log.d(
            TAG,
            "probe motionScore=$motionScore meanLuma=$meanLuma sdLuma=$sdLuma minLuma=$minLuma " +
                "maxLuma=$maxLuma iso=$iso expNs=$expNs aeState=$aeState",
        )
    }

    /** Night-presence probe instrument: one Log.i line per PresenceState TRANSITION, unsampled
     *  (unlike [logProbeSample]'s every-Nth line) -- transitions are rare and are exactly what the
     *  dark-room watch needs to count. Same key=value contract and [Locale.US] discipline as
     *  [logProbeSample]. Runs on the camera HandlerThread; Log is thread-safe. */
    private fun logTransition(state: PresenceState, frame: LumaFrame) {
        val prior = lastEmittedState
        if (state == prior) return
        lastEmittedState = state
        val motionScore = String.format(Locale.US, "%.4f", detector.motionScore)
        val meanLuma = String.format(Locale.US, "%.2f", frame.meanLuma())
        Log.i(TAG, "presence transition from=${prior ?: "INIT"} to=$state motionScore=$motionScore meanLuma=$meanLuma")
    }

    private fun finishProbeSuccessfully() {
        cancelWatchdog()
        closeCameraNow()
        consecutiveFailures = 0
        backoffMs = INITIAL_BACKOFF_MS
        scheduleNext(tuning.probeIntervalMs)
    }

    private fun failProbe(reason: String) {
        Log.w(TAG, "presence probe failed: $reason")
        cancelWatchdog()
        closeCameraNow()
        consecutiveFailures++
        if (consecutiveFailures >= tuning.maxConsecutiveFailures) {
            stoppedForLifetime = true
            stopReason = reason
            return
        }
        scheduleNext(backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
    }

    private fun closeCameraNow() {
        // R1/blind-spot: stopRepeating() before close() -- session.close() alone would stop the
        // stream too, but a stop() mid-probe (repeating request in flight) must not let
        // stopRepeating throw past this if the session is already gone (R5).
        try { captureSession?.stopRepeating() } catch (e: Exception) { /* R5 */ }
        try { captureSession?.close() } catch (e: Exception) { /* R5: never let teardown wedge the panel */ }
        captureSession = null
        // Device first, ImageReader LAST: the legacy camera shim keeps writing frames into the
        // reader's surface until the DEVICE is closed, so closing the reader first logs a burst
        // of BufferQueueAbandoned / Surface abandoned errors that flood the 64 KiB logcat buffer.
        try { cameraDevice?.close() } catch (e: Exception) { }
        cameraDevice = null
        try { imageReader?.close() } catch (e: Exception) { }
        imageReader = null
        emitCameraOpen(false)
    }

    private companion object {
        const val TAG = "PresenceCamera"
        const val INITIAL_BACKOFF_MS = 2000L
        const val MAX_BACKOFF_MS = 60000L
        const val FRAME_SPACING_MS = 150L
        const val LOG_EVERY_N_PROBES = 10
    }
}
