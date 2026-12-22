package app.inferscreen.ui.identity

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/** Outcome of one [IdentityCapture.capture] call. */
sealed class CaptureResult {
    data class Success(val jpeg: ByteArray) : CaptureResult()
    data class Failure(val reason: String) : CaptureResult()
}

/** One-shot camera capture for identity recognition -- structurally modeled on
 *  [app.inferscreen.ui.presence.CameraPresenceAdapter] (the proven pattern on this
 *  quirky HAL), but for a single frame instead of an ongoing probe loop: open the front camera,
 *  start ONE repeating PREVIEW request on a YUV_420_888 ImageReader, discard [WARMUP_FRAMES]
 *  frames (AE settling), take the first frame after that, close everything, deliver JPEG bytes.
 *
 *  Format ruling: YUV_420_888 at the LARGEST available size, NOT the HAL's own JPEG stream --
 *  this HAL is LEGACY (hwLevel=2), HAL1-wrapped, and the YUV streaming path is the only one this
 *  device has actually proven (CameraPresenceAdapter). [packNv21] converts the three YUV planes
 *  to NV21 (stride-aware), then `YuvImage.compressToJpeg` does the encode.
 *
 *  Threading contract -- copied from CameraPresenceAdapter exactly, for the exact same reason:
 *  camera2 calls back on a private [HandlerThread] this class owns; every callback a caller
 *  receives ([onCameraOpenChanged], and the `onResult` passed to [capture]) is always posted to
 *  the main thread. A raw same-thread call from a camera2 callback crashed this app before
 *  (CalledFromWrongThreadException, device-verified 2026-08-28 on the sibling presence path) --
 *  discipline here is the only guard, since the JVM test suite cannot catch this class of bug.
 *
 *  R5 (failure discipline, same rule as CameraPresenceAdapter): every failure path below closes
 *  the camera and reports failure via [onResult]; it never throws out of a callback, and the 4s
 *  watchdog guarantees a capture that never finishes still closes the camera -- it must never
 *  hold it open indefinitely, since it competes with the voice path for memory on a 1 GB
 *  device.
 *
 *  [finished] is an `AtomicBoolean`, not a plain var -- the watchdog can call [finish] on the
 *  main thread at the same moment a delivered frame calls it on the camera thread (a frame
 *  arriving right as the watchdog expires is a real race, not a hypothetical one). This class of
 *  bug is NOT visible to the JVM test suite (no real threads/camera2 there); the discipline is
 *  the guard, same as the CalledFromWrongThreadException note above. */
class IdentityCapture(
    private val context: Context,
    private val onCameraOpenChanged: (Boolean) -> Unit,
) {
    private val mainHandler = Handler(context.mainLooper)
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    @Volatile private var cameraDevice: CameraDevice? = null
    @Volatile private var captureSession: CameraCaptureSession? = null
    @Volatile private var imageReader: ImageReader? = null

    private var rawFramesThisCapture = 0
    private var onResult: ((CaptureResult) -> Unit)? = null
    // AtomicBoolean, not a plain var: the 4s watchdog fires finish() on the MAIN thread while a
    // delivered frame fires finish() on the camera HandlerThread -- two threads can legitimately
    // race to finish the same capture (a frame arrives right as the watchdog expires). A plain
    // Boolean's `if (finished) return; finished = true` is check-then-act, non-atomic across
    // threads, so both could pass and onResult could fire twice (double onAttemptFinished, a
    // spurious second retry arm on the caller's side). compareAndSet makes "am I the one who
    // gets to finish this" a single atomic operation.
    private val finished = AtomicBoolean(false)
    private var watchdog: Runnable? = null

    /** Starts one capture. [onResult] fires exactly once, always on the main thread -- a caller
     *  MUST NOT call [capture] again until it has fired. */
    fun capture(onResult: (CaptureResult) -> Unit) {
        this.onResult = onResult
        finished.set(false)
        rawFramesThisCapture = 0
        cameraThread = HandlerThread("identity-capture-camera").also { it.start() }
        cameraHandler = Handler(cameraThread!!.looper)
        armWatchdog()
        cameraHandler!!.post { openAndCapture() }
    }

    private fun armWatchdog() {
        val runnable = Runnable { finish(CaptureResult.Failure("capture timed out after ${WATCHDOG_MS}ms")) }
        watchdog = runnable
        mainHandler.postDelayed(runnable, WATCHDOG_MS)
    }

    private fun cancelWatchdog() {
        watchdog?.let { mainHandler.removeCallbacks(it) }
        watchdog = null
    }

    private fun emitCameraOpen(active: Boolean) {
        mainHandler.post { onCameraOpenChanged(active) }
    }

    private fun openAndCapture() {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (manager == null) { finish(CaptureResult.Failure("no CameraManager")); return }
        val camId = try { resolveFrontCameraId(manager) } catch (e: Exception) { null }
        if (camId == null) { finish(CaptureResult.Failure("no usable camera")); return }
        try {
            manager.openCamera(camId, cameraStateCallback, cameraHandler)
        } catch (e: SecurityException) {
            finish(CaptureResult.Failure("permission revoked"))
        } catch (e: Exception) {
            finish(CaptureResult.Failure("openCamera threw: ${e.message}"))
        }
    }

    private fun resolveFrontCameraId(manager: CameraManager): String? {
        for (id in manager.cameraIdList) {
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_FRONT) return id
        }
        return manager.cameraIdList.firstOrNull()
    }

    private val cameraStateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(device: CameraDevice) {
            cameraDevice = device
            emitCameraOpen(true)
            startSession(device)
        }

        override fun onDisconnected(device: CameraDevice) {
            device.close()
            cameraDevice = null
            emitCameraOpen(false)
            finish(CaptureResult.Failure("camera disconnected"))
        }

        override fun onError(device: CameraDevice, error: Int) {
            device.close()
            cameraDevice = null
            emitCameraOpen(false)
            finish(CaptureResult.Failure("camera onError $error"))
        }
    }

    private fun startSession(device: CameraDevice) {
        try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val map = manager.getCameraCharacteristics(device.id)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            // Largest available YUV_420_888 size, deliberately the opposite choice from
            // CameraPresenceAdapter's smallest-size probe stream -- recognition accuracy needs
            // resolution that motion-only presence detection doesn't.
            val size = map?.getOutputSizes(ImageFormat.YUV_420_888)
                ?.maxByOrNull { it.width.toLong() * it.height }
                ?: Size(640, 480)
            val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader.setOnImageAvailableListener(imageListener, cameraHandler)
            imageReader = reader
            @Suppress("DEPRECATION")
            device.createCaptureSession(listOf(reader.surface), sessionStateCallback, cameraHandler)
        } catch (e: Exception) {
            finish(CaptureResult.Failure("startSession threw: ${e.message}"))
        }
    }

    private val sessionStateCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) {
            captureSession = session
            startRepeating(session)
        }

        override fun onConfigureFailed(session: CameraCaptureSession) {
            finish(CaptureResult.Failure("capture session configure failed"))
        }
    }

    private fun startRepeating(session: CameraCaptureSession) {
        val device = cameraDevice
        val reader = imageReader
        if (device == null || reader == null) { finish(CaptureResult.Failure("torn down before repeating request")); return }
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                .apply { addTarget(reader.surface) }
                .build()
            session.setRepeatingRequest(request, null, cameraHandler)
        } catch (e: Exception) {
            finish(CaptureResult.Failure("setRepeatingRequest threw: ${e.message}"))
        }
    }

    private val imageListener = ImageReader.OnImageAvailableListener { reader ->
        val image = try { reader.acquireLatestImage() } catch (e: Exception) { null }
        if (image != null) {
            val warmingUp = rawFramesThisCapture < WARMUP_FRAMES
            rawFramesThisCapture++
            if (warmingUp) {
                image.close()
            } else {
                try {
                    val yPlane = image.planes[0]
                    val uPlane = image.planes[1]
                    val vPlane = image.planes[2]
                    val nv21 = packNv21(
                        yPlane = toByteArray(yPlane.buffer), yRowStride = yPlane.rowStride, yPixelStride = yPlane.pixelStride,
                        uPlane = toByteArray(uPlane.buffer), uRowStride = uPlane.rowStride, uPixelStride = uPlane.pixelStride,
                        vPlane = toByteArray(vPlane.buffer), vRowStride = vPlane.rowStride, vPixelStride = vPlane.pixelStride,
                        width = image.width, height = image.height,
                    )
                    val jpeg = ByteArrayOutputStream().use { stream ->
                        YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
                            .compressToJpeg(Rect(0, 0, image.width, image.height), JPEG_QUALITY, stream)
                        stream.toByteArray()
                    }
                    finish(CaptureResult.Success(jpeg))
                } catch (e: Exception) {
                    // R5: an exception in a camera2 callback must never propagate -- report
                    // failure through the normal channel instead of crashing the process.
                    finish(CaptureResult.Failure("frame processing threw: ${e.message}"))
                } finally {
                    image.close()
                }
            }
        }
    }

    private fun toByteArray(buffer: ByteBuffer): ByteArray = ByteArray(buffer.remaining()).also { buffer.get(it) }

    private fun finish(result: CaptureResult) {
        if (!finished.compareAndSet(false, true)) return // another thread already won the race to finish
        cancelWatchdog()
        closeCameraNow()
        val callback = onResult
        onResult = null
        mainHandler.post { callback?.invoke(result) }
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    private fun closeCameraNow() {
        try { captureSession?.stopRepeating() } catch (e: Exception) { /* R5 */ }
        try { captureSession?.close() } catch (e: Exception) { /* R5: never let teardown wedge the panel */ }
        captureSession = null
        try { imageReader?.close() } catch (e: Exception) { }
        imageReader = null
        try { cameraDevice?.close() } catch (e: Exception) { }
        cameraDevice = null
        emitCameraOpen(false)
    }

    private companion object {
        const val WARMUP_FRAMES = 2
        const val WATCHDOG_MS = 4000L
        const val JPEG_QUALITY = 85
    }
}
