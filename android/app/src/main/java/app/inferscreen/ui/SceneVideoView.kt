package app.inferscreen.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File

/** Executes clip decisions on two stacked TextureViews with one MediaPlayer each (A/B).
 *  The hidden slot prepares the next clip while the current one plays; at completion the
 *  prepared slot is started and, once its first frame renders, raised above the other, so a
 *  clip change has no black gap. TextureView, never SurfaceView: the pager drags the overview
 *  with translationX, which a SurfaceView cannot follow. At most two MediaPlayers exist. */
class SceneVideoView(ctx: Context, var clipDir: File) : FrameLayout(ctx) {

    interface Listener {
        /** The current (non-looping) clip finished. */
        fun onCompleted()
        /** [clip] was asked to play and could not (missing, unreadable, decoder error). */
        fun onClipFailed(clip: Clip)
        /** [clip] became the current clip. */
        fun onClipShown(clip: Clip)
    }

    var listener: Listener? = null

    private val handler = Handler(Looper.getMainLooper())
    private val stage = FrameLayout(ctx)
    private val slots = arrayOf(Slot(TextureView(ctx)), Slot(TextureView(ctx)))
    private var current: Slot? = null
    private var visibleToUser = false
    private var still = false

    // The pack's frame size (the space the placement is measured in) and the cover-fit transform
    // both slots get, so the video and the overlay crop identically.
    private var frameW = DEFAULT_FRAME_W
    private var frameH = DEFAULT_FRAME_H
    private val transform = Matrix()

    private val veil = View(ctx).apply { setBackgroundColor(VEIL_COLOR); visibility = GONE }
    private val labelText = TextView(ctx).apply {
        textSize = 26f
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        visibility = GONE
    }
    private val reasonText = TextView(ctx).apply {
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(Color.LTGRAY)
        visibility = GONE
    }
    private val simBadge = TextView(ctx).apply {
        text = "SIM"
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.BLACK)
        setBackgroundColor(Color.YELLOW)
        val p = (6 * resources.displayMetrics.density).toInt()
        setPadding(p * 2, p, p * 2, p)
        visibility = GONE
    }

    init {
        setBackgroundColor(Color.BLACK)
        for (s in slots) stage.addView(s.tv, LayoutParams(MATCH, MATCH))
        addView(stage, LayoutParams(MATCH, MATCH))
        addView(veil, LayoutParams(MATCH, MATCH))
        addView(labelText, LayoutParams(MATCH, WRAP, Gravity.CENTER).also { it.bottomMargin = dp(14) })
        addView(reasonText, LayoutParams(MATCH, WRAP, Gravity.CENTER).also { it.topMargin = dp(40) })
        addView(simBadge, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).also {
            it.topMargin = dp(10); it.marginEnd = dp(10)
        })
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---- cover fit ----

    /** [w]x[h] is the pack's frame size, the space the overlay's placement is measured in. */
    fun setFrameSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || (w == frameW && h == frameH)) return
        frameW = w
        frameH = h
        applySceneFit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applySceneFit()
    }

    /** Cover-fit each slot about its centre: the video is stretched to the view first, this
     *  rescales it to the frame's cover size, so the overflow is cropped, never letterboxed. */
    private fun applySceneFit() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val fit = SceneFit.cover(w, h, frameW, frameH)
        transform.setScale(frameW * fit.scale / w, frameH * fit.scale / h, w / 2f, h / 2f)
        for (s in slots) s.tv.setTransform(transform)
    }

    // ---- overlay state ----

    fun setSim(on: Boolean) {
        simBadge.visibility = if (on) VISIBLE else GONE
    }

    /** Null [label] hides the veil. */
    fun setVeil(label: String?, reason: String?) {
        val show = label != null
        veil.visibility = if (show) VISIBLE else GONE
        labelText.visibility = if (show) VISIBLE else GONE
        labelText.text = label ?: ""
        reasonText.visibility = if (show && !reason.isNullOrEmpty()) VISIBLE else GONE
        reasonText.text = reason ?: ""
    }

    fun setTextColors(label: Int, reason: Int) {
        labelText.setTextColor(label)
        reasonText.setTextColor(reason)
    }

    // ---- playback control ----

    fun setVisibleToUser(v: Boolean) {
        visibleToUser = v
        applyPlayable()
    }

    fun setStill(v: Boolean) {
        still = v
        applyPlayable()
    }

    private fun playable() = visibleToUser && !still

    private fun applyPlayable() {
        val s = current ?: return
        val mp = s.mp ?: return
        if (!s.ready) return
        try {
            if (playable()) mp.start() else if (mp.isPlaying) mp.pause()
        } catch (e: IllegalStateException) {
            // Player in a state that cannot start/pause; the next clip change recovers.
        }
    }

    fun setCurrentLooping(loop: Boolean) {
        try {
            current?.mp?.isLooping = loop
        } catch (e: IllegalStateException) {
        }
    }

    /** True when there is no current clip (nothing was ever shown, or the current one failed). */
    fun isIdle(): Boolean = current == null

    /** True while a switch is loading into the hidden slot (a clip was asked for and is not yet shown). */
    fun isPreparing(): Boolean = slots.any { it.startWhenReady }

    /** A pack was resolved (a switch, or a reload of the same id after its files changed). Clip identity is a
     *  file name, and two packs share names, so neither slot may keep matching by name. The hidden slot is
     *  released and forgotten; the current slot keeps playing its old player (no black flash) with its clip
     *  nulled, so the next [switchTo] or [prepareAhead] loads from [dir] and replaces it when ready. */
    fun newPack(dir: File) {
        clipDir = dir
        val h = hidden()
        release(h)
        h.clip = null
        h.failedClip = null
        h.startWhenReady = false
        current?.let { it.clip = null; it.failedClip = null }
    }

    /** Prepare [clip] on the hidden slot while the current one plays. Null cancels. */
    fun prepareAhead(clip: Clip?) {
        val h = hidden()
        // A switch is loading into the hidden slot; onClipShown refreshes the lookahead after.
        if (h.startWhenReady) return
        if (clip == null) {
            if (h.clip != null && !h.startWhenReady) { release(h); h.clip = null; h.failedClip = null }
            return
        }
        if (h.clip == clip || h.failedClip == clip) return
        h.clip = clip
        h.startWhenReady = false
        h.failedClip = null
        release(h)
        if (h.surface != null) startLoad(h)
    }

    /** Make [clip] the current one: use the prepared hidden slot if it holds it, else load. */
    fun switchTo(clip: Clip) {
        val h = hidden()
        val cur = current
        when {
            h.clip == clip && h.ready -> activate(h)
            h.clip == clip && h.mp != null -> h.startWhenReady = true
            cur != null && cur.clip == clip && cur.ready && cur.mp != null -> restart(cur)
            else -> {
                h.clip = clip
                h.startWhenReady = true
                h.failedClip = null
                release(h)
                if (h.surface != null) startLoad(h)
            }
        }
    }

    private fun restart(s: Slot) {
        val mp = s.mp ?: return
        try {
            mp.seekTo(0)
            if (playable()) mp.start()
        } catch (e: IllegalStateException) {
        }
    }

    private fun hidden(): Slot = if (current === slots[0]) slots[1] else slots[0]

    private fun release(s: Slot) {
        s.gen++
        handler.removeCallbacks(s.frontRunnable)
        val m = s.mp
        s.mp = null
        s.ready = false
        s.awaitSeek = false
        if (m != null) {
            try { m.setOnCompletionListener(null); m.setOnErrorListener(null); m.release() } catch (e: Exception) { }
        }
    }

    private fun startLoad(s: Slot) {
        val clip = s.clip ?: return
        val surface = s.surface ?: return
        val file = File(clipDir, clip.name)
        if (!file.isFile || !file.canRead()) { failed(s); return }
        val g = ++s.gen
        val mp = MediaPlayer()
        try {
            mp.setSurface(surface)
            mp.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
            )
            val vol = if (clip.muted) 0f else 1f
            mp.setVolume(vol, vol)
            mp.setOnPreparedListener { if (g == s.gen) onPrepared(s) }
            mp.setOnCompletionListener { if (g == s.gen && s === current) listener?.onCompleted() }
            mp.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && g == s.gen) front(s)
                false
            }
            mp.setOnSeekCompleteListener { if (g == s.gen && s.awaitSeek) front(s) }
            mp.setOnErrorListener { _, _, _ -> if (g == s.gen) failed(s); true }
            mp.setDataSource(file.path)
            s.mp = mp
            mp.prepareAsync()
        } catch (e: Exception) {
            try { mp.release() } catch (e2: Exception) { }
            s.mp = null
            failed(s)
        }
    }

    private fun onPrepared(s: Slot) {
        s.ready = true
        if (s === current) startPlayback(s)
        else if (s.startWhenReady) activate(s)
    }

    private fun activate(s: Slot) {
        s.startWhenReady = false
        val old = current
        current = s
        startPlayback(s)
        if (old != null && old !== s) {
            release(old)
            old.clip = null
        }
        s.clip?.let { listener?.onClipShown(it) }
    }

    /** Start (or, hidden/reduce-motion, park on the first frame) and raise above the other
     *  slot once a frame is on screen. A timeout raises it anyway so a missing callback cannot
     *  leave the old frame up forever. */
    private fun startPlayback(s: Slot) {
        val mp = s.mp ?: return
        try {
            if (playable()) {
                s.awaitSeek = false
                mp.start()
            } else {
                s.awaitSeek = true
                mp.seekTo(0)
            }
        } catch (e: IllegalStateException) {
            failed(s)
            return
        }
        handler.removeCallbacks(s.frontRunnable)
        handler.postDelayed(s.frontRunnable, FRONT_TIMEOUT_MS)
    }

    private fun front(s: Slot) {
        handler.removeCallbacks(s.frontRunnable)
        s.awaitSeek = false
        if (s === current) s.tv.bringToFront()
    }

    private fun failed(s: Slot) {
        val clip = s.clip
        release(s)
        val wanted = s.startWhenReady || s === current
        s.startWhenReady = false
        if (clip == null) {
            // The current slot of a replaced pack has no clip identity; its error still ends it.
            if (s === current) current = null
            return
        }
        s.failedClip = clip
        s.clip = null
        if (s === current) current = null
        if (wanted) listener?.onClipFailed(clip)
    }

    /** Releases both players and surfaces. The view must not be used afterwards. */
    fun releaseAll() {
        listener = null
        handler.removeCallbacksAndMessages(null)
        for (s in slots) {
            release(s)
            s.clip = null
            s.tv.surfaceTextureListener = null
            s.surface?.release()
            s.surface = null
        }
        current = null
    }

    private inner class Slot(val tv: TextureView) : TextureView.SurfaceTextureListener {
        var surface: Surface? = null
        var mp: MediaPlayer? = null
        var clip: Clip? = null
        var failedClip: Clip? = null
        var ready = false
        var startWhenReady = false
        var awaitSeek = false
        var gen = 0
        val frontRunnable = Runnable { front(this) }

        init { tv.surfaceTextureListener = this }

        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
            surface = Surface(st)
            // A clip was waiting for a surface (first start, or the surface was recreated).
            if (clip != null && mp == null) startLoad(this)
        }

        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            release(this)
            surface?.release()
            surface = null
            return true
        }

        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    }

    private companion object {
        const val MATCH = LayoutParams.MATCH_PARENT
        const val WRAP = LayoutParams.WRAP_CONTENT
        const val VEIL_COLOR = 0x8C000000.toInt() // about 55% black
        const val FRONT_TIMEOUT_MS = 600L
        const val DEFAULT_FRAME_W = 960
        const val DEFAULT_FRAME_H = 480
    }
}
