package app.inferscreen.owner

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import app.inferscreen.ui.presence.downsampleLuma
import java.nio.ByteBuffer

/** One-shot shutter check: open the front camera, wait [SETTLE_MS] after the first frame so AE
 *  has settled, take one frame, close. Reports the mean luma (0-255) to [onResult] on the main
 *  thread exactly once, or null when the camera is busy, unavailable, not permitted or no frame
 *  arrived within [TIMEOUT_MS]. Null must be treated as shutter closed by the caller. Only used
 *  while no CameraPresenceAdapter holds the camera. */
class ShutterProbe(private val context: Context, private val onResult: (Double?) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var done = false
    private var thread: HandlerThread? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var firstFrameMs = 0L

    private val watchdog = Runnable { finish(null, "timeout") }

    fun start() {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            finish(null, "no camera permission"); return
        }
        val t = HandlerThread("owner-shutter").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        main.postDelayed(watchdog, TIMEOUT_MS)
        h.post {
            try {
                val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val id = manager.cameraIdList.firstOrNull {
                    manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
                } ?: manager.cameraIdList.firstOrNull()
                if (id == null) { finish(null, "no camera"); return@post }
                manager.openCamera(id, stateCallback(h), h)
            } catch (e: Exception) {
                finish(null, "open threw: ${e.message}")
            }
        }
    }

    /** Abort without reporting (activity stopping). Safe to call at any time, and after done. */
    fun cancel() {
        synchronized(lock) { if (done) return; done = true }
        main.removeCallbacks(watchdog)
        release()
    }

    private fun stateCallback(h: Handler) = object : CameraDevice.StateCallback() {
        override fun onOpened(d: CameraDevice) {
            device = d
            if (isDone()) { release(); return }
            try {
                val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val size = manager.getCameraCharacteristics(d.id)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.getOutputSizes(ImageFormat.YUV_420_888)
                    ?.minByOrNull { it.width.toLong() * it.height } ?: Size(320, 240)
                val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
                reader = r
                r.setOnImageAvailableListener({ rd -> onImage(rd) }, h)
                @Suppress("DEPRECATION")
                d.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session = s
                        if (isDone()) { release(); return }
                        try {
                            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(r.surface)
                                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                            }.build()
                            s.setRepeatingRequest(req, null, h)
                        } catch (e: Exception) { finish(null, "request threw: ${e.message}") }
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) { finish(null, "configure failed") }
                }, h)
            } catch (e: Exception) { finish(null, "session threw: ${e.message}") }
        }

        override fun onDisconnected(d: CameraDevice) { finish(null, "disconnected") }
        override fun onError(d: CameraDevice, error: Int) { finish(null, "camera error $error") }
    }

    private fun onImage(rd: ImageReader) {
        val image = try { rd.acquireLatestImage() } catch (e: Exception) { null } ?: return
        var luma: Double? = null
        try {
            val now = SystemClock.elapsedRealtime()
            if (firstFrameMs == 0L) firstFrameMs = now
            if (!isDone() && now - firstFrameMs >= SETTLE_MS) {
                val plane = image.planes[0]
                val buf: ByteBuffer = plane.buffer
                val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                luma = downsampleLuma(bytes, image.width, image.height, plane.rowStride, plane.pixelStride, 16, 12).meanLuma()
            }
        } catch (e: Exception) {
            Log.w(TAG, "shutter frame dropped: ${e.message}")
        } finally {
            image.close()
        }
        if (luma != null) finish(luma, "ok")
    }

    private fun isDone() = synchronized(lock) { done }

    private fun finish(luma: Double?, why: String) {
        synchronized(lock) { if (done) return; done = true }
        main.removeCallbacks(watchdog)
        release()
        if (luma == null) Log.w(TAG, "shutter probe unavailable: $why")
        main.post { onResult(luma) }
    }

    /** Device first, ImageReader last (the legacy shim keeps writing frames into the reader). */
    private fun release() {
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        session = null; device = null; reader = null
        thread?.quitSafely(); thread = null
    }

    companion object {
        const val TAG = "Owner"
        const val SETTLE_MS = 500L
        const val TIMEOUT_MS = 2_000L
    }
}
