package app.inferscreen.ui.arbiter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.View
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** [SurfaceArbiter]'s ART surface: one full-screen, centre-cropped bitmap, slow-rotating from a
 *  local cache FORGE fills opportunistically (idea 22 -- this view never summons that lane, it
 *  only ever reads what's already on disk at `filesDir/artframe`).
 *
 *  1 GB device discipline: decoding runs on a single background [decodeExecutor] thread, never
 *  the UI thread, at [Bitmap.Config.RGB_565] with an `inSampleSize` chosen so a decoded bitmap
 *  is never far above [TARGET_W]x[TARGET_H] -- a full-resolution generated-art PNG decoded at
 *  ARGB_8888 would be several times this device's whole art budget. Exactly one decoded bitmap
 *  is ever held at a time: the previous one is recycled the moment a new one lands, never left
 *  for the GC to notice eventually. [onDraw] only ever draws an already-decoded bitmap -- it
 *  never allocates and never touches the filesystem.
 *
 *  Unmount law (matches every other self-scheduling view in this app -- see
 *  [app.inferscreen.ui.PatchbayCableView]),
 *  but keyed to VISIBILITY, not window attachment: MainActivity toggles this view between VISIBLE
 *  and GONE, and a GONE view stays attached to the window for the activity's whole life -- keying
 *  off [onAttachedToWindow]/[onDetachedFromWindow] alone would decode an image at cold start and
 *  every [ROTATE_MS] forever, holding a resident bitmap even on a panel that never once shows
 *  art. [onVisibilityAggregated] is the real lifecycle: on visible, a fresh [advance] plus arming
 *  the rotation runnable; on not-visible, the rotation [Handler] callback is removed, any
 *  outstanding decode [Future] is cancelled, and [current] is recycled and nulled -- freeing the
 *  resident bitmap the moment art stops being shown, not whenever the GC gets to it. The one-beat
 *  black frame this produces on the next show is accepted: art only ever enters from a quiet idle
 *  room (see [SurfaceArbiter]'s idle dwell), never from a state where that beat is visible as a
 *  glitch. [onDetachedFromWindow] is kept only as a defence-in-depth backstop (same precedent as
 *  PatchbayCableView's own stopAnimation call there) for a REAL teardown -- it is not the primary
 *  lifecycle driver here. A decode already mid-flight when either fires is allowed to finish on
 *  its background thread (it never touches a View off the main thread) but its result is dropped
 *  by the `active` guard in [deliverDecoded] -- it can land, but it can't draw.
 *
 *  Deviation from the literal spec wording ("a constructor callback"): this view is inflated
 *  from XML (`activity_main.xml`, the same idiom as `identityBadge`), which only ever invokes
 *  the (Context, AttributeSet) constructor -- there is no call site to pass a lambda into at
 *  inflation time. [setOnPoke] is the same shape MainActivity already uses for every other
 *  post-construction wiring (`ui.bindTouch`, `Presenter.mount`), so the callback is *set*, not
 *  *constructed*. */
class ArtFrameView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var onPoke: () -> Unit = {}

    private val decodeExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var decodeTask: Future<*>? = null

    private var order: List<File> = emptyList()
    private var orderIndex = 0
    private var active = false
    private var current: Bitmap? = null
    private var consecutiveDecodeFailures = 0

    private val dstRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }

    private val rotateRunnable = object : Runnable {
        override fun run() {
            advance()
            if (active) mainHandler.postDelayed(this, ROTATE_MS)
        }
    }

    init {
        isClickable = true
        setOnClickListener { onPoke() }
    }

    /** MainActivity wires the arbiter poke here, after `findViewById` -- see the class doc's
     *  deviation note. */
    fun setOnPoke(callback: () -> Unit) {
        onPoke = callback
    }

    /** The real lifecycle driver -- see the class doc for why visibility, not window attachment,
     *  is what "mounted" means for this view. */
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) startActive() else stopActive()
    }

    private fun startActive() {
        if (active) return
        active = true
        advance()
        mainHandler.postDelayed(rotateRunnable, ROTATE_MS)
    }

    /** Idempotent -- called from both [onVisibilityAggregated](false) and, as a backstop, from
     *  [onDetachedFromWindow]. Resets [consecutiveDecodeFailures] too, so a corrupt-cache stall
     *  (see [deliverDecoded]) doesn't carry over pre-exhausted into the next time art is shown. */
    private fun stopActive() {
        active = false
        mainHandler.removeCallbacks(rotateRunnable)
        decodeTask?.cancel(false)
        current?.recycle()
        current = null
        consecutiveDecodeFailures = 0
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopActive()
    }

    /** Advances to the next file in [order], rescanning `filesDir/artframe` the first time (or
     *  after the cache turned out to be empty) and reshuffling once a full cycle completes --
     *  "reshuffled each full cycle" per spec, so consecutive passes don't repeat the same order. */
    private fun advance() {
        val file = nextFile() ?: return
        decodeTask = decodeExecutor.submit {
            val bitmap = decodeSampled(file)
            mainHandler.post { deliverDecoded(file, bitmap) }
        }
    }

    private fun nextFile(): File? {
        if (order.isEmpty()) {
            val dir = File(context.filesDir, CACHE_DIR_NAME)
            val files = dir.listFiles { f -> f.isFile && isImageFile(f) }?.toList().orEmpty()
            if (files.isEmpty()) return null
            order = files.shuffled()
            orderIndex = 0
        }
        val file = order[orderIndex]
        orderIndex++
        if (orderIndex >= order.size) {
            order = order.shuffled()
            orderIndex = 0
        }
        return file
    }

    private fun isImageFile(f: File): Boolean {
        val ext = f.extension
        return ext.equals("jpg", ignoreCase = true) || ext.equals("jpeg", ignoreCase = true) ||
            ext.equals("png", ignoreCase = true)
    }

    /** Runs on [decodeExecutor], never the main thread. A decode failure (corrupt file, an
     *  unsupported format) is skipped forward to the next file rather than retried -- retrying
     *  the same file in a loop is exactly the failure mode the spec calls out. Skipping forward
     *  is itself bounded by [shouldStopArtRotation]: once [consecutiveDecodeFailures] reaches
     *  [order]'s size, every file in the cache has failed at least once with no success in
     *  between, so this stops advancing (one log line) rather than spin forever bouncing between
     *  the main thread and [decodeExecutor] -- the next rotation tick or the next time this view
     *  becomes visible ([startActive]) gets a fresh attempt budget via [stopActive]'s reset. */
    private fun deliverDecoded(file: File, bitmap: Bitmap?) {
        if (!active) {
            bitmap?.recycle()
            return
        }
        if (bitmap == null) {
            consecutiveDecodeFailures++
            Log.w(TAG, "art skip file=${file.name}")
            if (shouldStopArtRotation(consecutiveDecodeFailures, order.size)) {
                Log.w(TAG, "art cache unusable files=${order.size}")
                return
            }
            advance()
            return
        }
        consecutiveDecodeFailures = 0
        current?.recycle()
        current = bitmap
        Log.i(TAG, "art image=${file.name}")
        invalidate()
    }

    private fun decodeSampled(file: File): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, TARGET_W, TARGET_H)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /** Standard power-of-two downsample: the smallest `inSampleSize` that still leaves the
     *  decoded bitmap at or above [reqWidth]x[reqHeight] -- big enough to fill this 960x480
     *  screen at any source aspect ratio, never decoded at a source's full (often far larger)
     *  resolution. */
    private fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    /** Centre-crop: scale up to COVER the view, then centre the overflow -- the canvas clips
     *  whatever falls outside the view bounds, so no explicit crop rect is needed. [dstRect] is
     *  mutated in place, never reallocated, matching every onDraw in this app's zero-allocation
     *  rule. */
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = current ?: return
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (bw <= 0f || bh <= 0f || vw <= 0f || vh <= 0f) return
        val scale = maxOf(vw / bw, vh / bh)
        val scaledW = bw * scale
        val scaledH = bh * scale
        val left = (vw - scaledW) / 2f
        val top = (vh - scaledH) / 2f
        dstRect.set(left, top, left + scaledW, top + scaledH)
        canvas.drawBitmap(bmp, null, dstRect, paint)
    }

    private companion object {
        const val TAG = "Surface"
        const val CACHE_DIR_NAME = "artframe"
        const val ROTATE_MS = 600_000L
        const val TARGET_W = 960
        const val TARGET_H = 480
    }
}
