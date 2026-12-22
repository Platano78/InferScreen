package app.inferscreen.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import app.inferscreen.owner.AwayDigest
import app.inferscreen.owner.AwayDigestFormat
import app.inferscreen.owner.DetailLevel
import app.inferscreen.owner.DigestTag
import app.inferscreen.owner.TagKind
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Draws a [SceneOverlay] over the scene video: rooftop signs (pre-rendered bitmaps), window lights, down darkening and
 *  ripples, steam, the moon's eclipse, birds. Draws only what the model says; never touches the
 *  video. Not clickable, so touches fall through to the pager. onDraw allocates nothing.
 *
 *  Redraws on a model change; ticks at [FRAME_INTERVAL_MS] only while the model has something
 *  moving, the view is active (OVERVIEW on screen), visible and attached, and reduce-motion is
 *  off. Reduce-motion draws one static frame (time frozen at 0). */
class SceneOverlayView(context: Context) : View(context) {

    private var model = SceneOverlay.EMPTY
    private var frameW = 960
    private var frameH = 480
    private var active = false
    private var ticking = false
    private var sx = 1f
    private var sy = 1f
    // Cover-fit crop of the view: the scene is one uniform scale, centred, so the view is smaller
    // than the scaled frame by these offsets (negative: crop that many pixels off each edge).
    private var offX = 0f
    private var offY = 0f
    private var shadowD = 2f
    private var moonCx = 0f
    private var moonCy = 0f
    private var moonR = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val moonPath = Path()
    private val rect = RectF()
    private val fm = Paint.FontMetrics() // getFontMetrics() with no argument allocates per call
    private var overflowLabel = ""
    private var overflowN = 0

    // Rooftop signs: one cached sprite per tower, rebuilt by syncSigns() (never from onDraw) when its
    // SignKey changes. onDraw only translates, rotates and blits.
    // [sprite] is the quiet named board for the AMBIENT level; [full] is the FULL sprite, kept only
    // when it differs (a DOWN sign is the same at both levels). The level never forces a re-render.
    private class SignSlot { var key: SignKey? = null; var sprite: SignSprite? = null; var full: SignSprite? = null }
    private val signs = ArrayList<SignSlot>()
    private var tod = Tod.DAY
    private val signRenderer = SignRenderer(context)
    private val signPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val plateFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = PanelFonts.display(context)
        textAlign = Paint.Align.CENTER
        textSize = PLATE_TEXT_PX
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mutedPath = android.graphics.Path()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val heatRect = RectF()

    // Away digest: tags under changed signs, unchanged signs dimmed, a caption. Silent; 10 s then a 1 s fade.
    private var digest: AwayDigest? = null
    private var digestShownMs = 0L
    private var digestAlpha = 0f
    private var digestCaption = ""
    private val digestTags = HashMap<String, List<DigestTag>>()
    private val digestTick = object : Runnable {
        override fun run() {
            val d = digest ?: return
            val el = SystemClock.uptimeMillis() - digestShownMs
            digestAlpha = AwayDigestFormat.alpha(el)
            if (digestAlpha <= 0f) { clearDigest(); return }
            invalidate()
            handler.postDelayed(this, if (el < AwayDigestFormat.HOLD_MS) AwayDigestFormat.HOLD_MS - el else FRAME_INTERVAL_MS)
        }
    }

    /** Shows [d] now, replacing any digest on screen. Runs even with reduce-motion on (the fade is only alpha). */
    fun showDigest(d: AwayDigest) {
        if (detailTarget == DetailLevel.AMBIENT) return
        handler.removeCallbacks(digestTick)
        digest = d
        digestShownMs = SystemClock.uptimeMillis()
        digestAlpha = 1f
        rebuildDigest()
        invalidate()
        handler.postDelayed(digestTick, AwayDigestFormat.HOLD_MS)
    }

    private fun clearDigest() {
        handler.removeCallbacks(digestTick)
        digest = null
        digestAlpha = 0f
        digestTags.clear()
        invalidate()
    }

    /** Tags per tower host and the caption (its changed count includes hosts with no tower). */
    private fun rebuildDigest() {
        val d = digest ?: return
        digestTags.clear()
        for (h in d.hosts) {
            val tags = AwayDigestFormat.tags(h)
            if (tags.isEmpty()) continue
            if (model.towers.any { it.hostId == h.id }) digestTags[h.id] = tags
        }
        digestCaption = AwayDigestFormat.caption(d)
    }

    // Detail by distance: [textAlpha] is how much of the FULL look (brighter ink, glow) shows over the quiet name board (1 = FULL, 0 = AMBIENT), eased over
    // DETAIL_FADE_MS toward [detailTarget]. Animates (invalidates) only while fading.
    private var detailTarget = DetailLevel.FULL
    private var textAlpha = 1f
    private var fadeFrom = 1f
    private var fadeStartMs = 0L
    private var sim = false
    private var shutterMuted = false
    private val fadeTick = object : Runnable {
        override fun run() {
            val to = if (detailTarget == DetailLevel.FULL) 1f else 0f
            val f = ((SystemClock.uptimeMillis() - fadeStartMs) / DETAIL_FADE_MS.toFloat()).coerceIn(0f, 1f)
            textAlpha = fadeFrom + (to - fadeFrom) * f
            invalidate()
            if (f < 1f) handler.postDelayed(this, FRAME_INTERVAL_MS)
        }
    }

    /** Crossfades the sign look to [level] over 1.5 s. AMBIENT also drops any digest (it is never drawn there). */
    fun setDetailLevel(level: DetailLevel) {
        if (level == detailTarget) return
        detailTarget = level
        if (level == DetailLevel.AMBIENT) clearDigest()
        fadeFrom = textAlpha
        fadeStartMs = SystemClock.uptimeMillis()
        handler.removeCallbacks(fadeTick)
        fadeTick.run()
    }

    /** A forced (debug) level shows a small SIM badge. */
    fun setDetailSim(forced: Boolean) {
        if (forced == sim) return
        sim = forced
        invalidate()
    }

    /** The last known shutter state is CLOSED: a muted-speaker badge, bottom left. */
    fun setShutterMuted(muted: Boolean) {
        if (muted == shutterMuted) return
        shutterMuted = muted
        invalidate()
    }

    // Model flips (split-flap): per host, the board spells the new model for a while. Time-based (uptimeMillis),
    // so a view that was off screen simply finds the show further along. [syncSigns] reads it; the flip tick only
    // asks for a re-sync (a sprite is re-rendered only when the spelled text changed).
    private class Flip(val from: String, val to: String, val startMs: Long, val animate: Boolean)
    private val flips = HashMap<String, Flip>()
    private var flipTicking = false
    private val flipTick = object : Runnable {
        override fun run() {
            flipTicking = false
            if (flips.isEmpty() || !isAttachedToWindow) return
            val now = SystemClock.uptimeMillis()
            var animating = false
            val it = flips.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                val el = now - e.value.startMs
                if (el >= (if (e.value.animate) FlipTimeline.TOTAL_MS else FlipTimeline.HOLD_MS)) it.remove()
                else if (e.value.animate && (el < FlipTimeline.FLIP_MS || el >= FlipTimeline.FLIP_MS + FlipTimeline.HOLD_MS)) animating = true
            }
            syncSigns()
            invalidate()
            if (flips.isNotEmpty()) {
                flipTicking = true
                handler.postDelayed(this, if (animating) FRAME_INTERVAL_MS else FLIP_IDLE_CHECK_MS)
            }
        }
    }

    /** What the tower of [o] spells while a flip is on it, else null (its normal name). */
    private fun flipName(o: TowerOverlay): String? {
        val f = flips[o.hostId] ?: return null
        return FlipTimeline.text(f.from, f.to, o.name, SystemClock.uptimeMillis() - f.startMs, f.animate)
    }

    /** Starts (or restarts, from what the board spells now) a flip on the host of each [ModelFlip] that has a tower
     *  here. Shows at every detail level; with reduce motion or away mode the text just swaps. Flips on several hosts
     *  run side by side. */
    fun startFlips(list: List<ModelFlip>) {
        if (list.isEmpty()) return
        val animate = !isReduceMotion() && !lowMotion
        val now = SystemClock.uptimeMillis()
        for (f in list) {
            val o = model.towers.firstOrNull { it.hostId == f.hostId } ?: continue
            val cur = flipName(o) ?: o.name
            flips[f.hostId] = Flip(cur, FlipTimeline.boardName(f.display), now, animate)
        }
        if (flips.isEmpty()) return
        syncSigns()
        invalidate()
        if (isAttachedToWindow && !flipTicking) { flipTicking = true; handler.post(flipTick) }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!shouldTick()) { ticking = false; return }
            invalidate()
            handler.postDelayed(this, FRAME_INTERVAL_MS)
        }
    }

    /** [fw]x[fh] is the pack's frame size, the space the placement is measured in. */
    fun setModel(m: SceneOverlay, fw: Int, fh: Int) {
        if (m == model && fw == frameW && fh == frameH) return
        isReduceMotion()
        model = m
        if (m.overflow != overflowN) { overflowN = m.overflow; overflowLabel = "+" + m.overflow }
        frameW = fw
        frameH = fh
        rebuildGeometry()
        rebuildDigest()
        invalidate()
        ensureTicking()
    }

    /** The time of day the scene is showing (the clip's tod): the neon comes on with the night clips. */
    fun setTod(t: Tod) {
        if (t == tod) return
        tod = t
        syncSigns()
        invalidate()
    }

    /** Called with (OVERVIEW on screen and started). False stops the tick; true resumes it. */
    fun setActive(a: Boolean) {
        active = a
        isReduceMotion()
        if (a) { ensureTicking(); invalidate() } else stopTicking()
    }

    /** Read from settings on model change, activation and attach (not per frame). */
    private var reduce = false

    private fun isReduceMotion(): Boolean {
        reduce = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        return reduce
    }

    /** Away mode: ambient animation (birds, steam) holds still; alarm animation (DOWN ripples, crit pulse) keeps going. */
    private var lowMotion = false

    fun setLowMotion(on: Boolean) {
        if (on == lowMotion) return
        lowMotion = on
        invalidate()
        if (on) { if (!shouldTick()) stopTicking() } else ensureTicking()
    }

    private fun shouldTick(): Boolean =
        active && (if (lowMotion) model.alarmMoves else model.moves) &&
            isAttachedToWindow && visibility == VISIBLE && !isReduceMotion()

    private fun ensureTicking() {
        if (ticking || !shouldTick()) return
        ticking = true
        handler.postDelayed(tick, FRAME_INTERVAL_MS)
    }

    private fun stopTicking() {
        ticking = false
        handler.removeCallbacks(tick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncSigns()
        ensureTicking()
        if (flips.isNotEmpty() && !flipTicking) { flipTicking = true; handler.post(flipTick) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopTicking()
        handler.removeCallbacks(flipTick)
        flipTicking = false
        clearDigest()
        handler.removeCallbacks(fadeTick)
        textAlpha = if (detailTarget == DetailLevel.FULL) 1f else 0f
        releaseSigns()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) ensureTicking() else stopTicking()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rebuildGeometry()
    }

    private fun rebuildGeometry() {
        // Cover, never letterbox: one uniform scale for x and y (the same fit SceneVideoView gives
        // the video), so the signs sit on the boards on any screen aspect.
        val fit = SceneFit.cover(width, height, frameW, frameH)
        sx = fit.scale
        sy = fit.scale
        offX = fit.offX
        offY = fit.offY
        val p = model.placement ?: return
        moonCx = p.moon.cx * sx
        moonCy = p.moon.cy * sy
        moonR = p.moon.r * min(sx, sy)
        moonPath.reset()
        moonPath.addCircle(moonCx, moonCy, moonR, Path.Direction.CW)
        val e = model.eclipse
        shadowD = if (e is Eclipse.Known) SceneOverlayModel.shadowOffsetInRadii(e.fraction).toFloat() else 2f
        syncSigns()
    }

    /** Re-render the sign of every tower whose [SignKey] changed; free the ones no host stands on.
     *  Runs on model, tod, size and attach changes: the only place a sprite is made. */
    private fun syncSigns() {
        val p = model.placement
        if (p == null || width == 0 || !isAttachedToWindow) { releaseSigns(); return }
        val ps = min(sx, sy)
        while (signs.size < p.towers.size) signs.add(SignSlot())
        for (i in signs.indices) {
            val slot = signs[i]
            val o = model.towers.firstOrNull { it.towerIndex == i }
            val tw = p.towers.getOrNull(i)
            if (o == null || tw == null) { releaseSlot(slot); continue }
            // A flip on this host: the board spells the flip text, at FULL detail even while the level is AMBIENT.
            val flipText = flipName(o)
            val key = SignKey.of(if (flipText != null) o.copy(name = flipText) else o, tod, ps, tw.box[2] * sx * SIGN_MAX_W_OF_BOX,
                if (flipText != null) DetailLevel.FULL else DetailLevel.AMBIENT)
            if (key == slot.key && slot.sprite != null) continue
            releaseSlot(slot)
            val style = SignStyles.of(key.status, key.night)
            slot.sprite = signRenderer.render(key, style)
            if (SignStyles.quiet(key.detail, key.status)) {
                slot.full = signRenderer.render(key.copy(detail = DetailLevel.FULL), style)
            }
            slot.key = key
        }
    }

    private fun releaseSlot(s: SignSlot) {
        s.sprite?.bitmap?.recycle()
        s.full?.bitmap?.recycle()
        s.sprite = null
        s.full = null
        s.key = null
    }

    private fun releaseSigns() {
        for (s in signs) releaseSlot(s)
    }

    override fun onDraw(canvas: Canvas) {
        val m = model
        val p = m.placement
        if (p == null) {
            m.note?.let { drawNote(canvas, it) }
            if (sim) drawSimBadge(canvas)
            if (shutterMuted) drawMutedBadge(canvas)
            return
        }
        val ta = if (reduce) 0f else (SystemClock.uptimeMillis() % 1_000_000L) / 1000f // alarm animation time
        val t = if (lowMotion) 0f else ta // ambient animation time: held in away mode
        val ps = min(sx, sy)
        val towers = p.towers
        // Scene anchors (everything measured in the pack's frame pixels) draw in the cover-fit
        // space; screen-anchored chrome below draws after the restore.
        canvas.save()
        try {
            canvas.translate(offX, offY)
            drawMoon(canvas, m, ps, t)
            for (i in m.towers.indices) {
                val o = m.towers[i]
                val tw = towers.getOrNull(o.towerIndex) ?: continue
                drawTower(canvas, o, tw, ps, t, ta)
            }
            drawBirds(canvas, m.birds, ps, t)
            if (m.overflow > 0) drawOverflow(canvas, towers, ps)
        } finally {
            canvas.restore()
        }
        if (digest != null) drawDigestCaption(canvas, ps)
        if (sim) drawSimBadge(canvas)
        if (shutterMuted) drawMutedBadge(canvas)
    }

    /** Muted speaker (drawn, no asset) on a plate, bottom left: the shutter is closed, so the panel is silent. */
    private fun drawMutedBadge(c: Canvas) {
        val ps = min(sx, sy)
        val u = PLATE_TEXT_PX * ps          // glyph unit
        val pad = PLATE_PAD_PX * ps + u * 0.35f
        val w = u * 2.2f
        val h = u * 1.4f
        rect.set(4f, height - h - 2 * pad - 4f, 4f + w + 2 * pad, height - 4f)
        plateFill.color = PLATE_COLOR
        plateFill.alpha = 210
        c.drawRoundRect(rect, 3f, 3f, plateFill)
        val l = rect.left + pad
        val cy = rect.centerY()
        fill.color = PLATE_TEXT
        fill.alpha = 255
        mutedPath.rewind()
        mutedPath.moveTo(l, cy - h * 0.2f)
        mutedPath.lineTo(l + w * 0.2f, cy - h * 0.2f)
        mutedPath.lineTo(l + w * 0.5f, cy - h * 0.5f)
        mutedPath.lineTo(l + w * 0.5f, cy + h * 0.5f)
        mutedPath.lineTo(l + w * 0.2f, cy + h * 0.2f)
        mutedPath.lineTo(l, cy + h * 0.2f)
        mutedPath.close()
        c.drawPath(mutedPath, fill)
        stroke.color = PLATE_TEXT
        stroke.alpha = 255
        stroke.strokeWidth = (u * 0.16f).coerceAtLeast(1.5f)
        val x0 = l + w * 0.64f
        c.drawLine(x0, cy - h * 0.28f, x0 + w * 0.36f, cy + h * 0.28f, stroke)
        c.drawLine(x0, cy + h * 0.28f, x0 + w * 0.36f, cy - h * 0.28f, stroke)
    }

    /** Small `SIM` plate, bottom right: a forced detail level is never mistaken for the owner's real distance. */
    private fun drawSimBadge(c: Canvas) {
        val ps = min(sx, sy)
        text.textSize = PLATE_TEXT_PX * ps
        val pad = PLATE_PAD_PX * ps
        val tw = text.measureText("SIM")
        text.getFontMetrics(fm)
        val h = fm.descent - fm.ascent + 2 * pad
        rect.set(width - tw - 2 * pad - 4f, height - h - 4f, width - 4f, height - 4f)
        plateFill.color = PLATE_COLOR
        plateFill.alpha = 210
        c.drawRoundRect(rect, 3f, 3f, plateFill)
        text.color = PLATE_TEXT
        text.alpha = 255
        c.drawText("SIM", rect.centerX(), rect.top + pad - fm.ascent, text)
    }

    // ---- towers ----

    private fun drawTower(c: Canvas, o: TowerOverlay, tw: Tower, ps: Float, t: Float, ta: Float) {
        val bx = tw.box[0] * sx
        val by = tw.box[1] * sy
        val bw = tw.box[2] * sx
        val bh = tw.box[3] * sy
        val wl = tw.waterlineY * sy

        if (o.down) {
            fill.color = DOWN_SHADE
            c.drawRect(bx, by, bx + bw, by + bh, fill)
        } else if (o.lit != null && o.lit > 0) {
            fill.color = LIGHT_COLOR
            for (i in 0 until o.lit) {
                val col = i % LIGHT_COLS
                val row = i / LIGHT_COLS
                val lx = bx + bw * (0.25f + 0.25f * col)
                val ly = by + bh * (0.80f - 0.15f * row)
                c.drawRect(lx - LIGHT_W * ps / 2, ly - LIGHT_H * ps / 2, lx + LIGHT_W * ps / 2, ly + LIGHT_H * ps / 2, fill)
            }
        }

        if (o.down) drawRipples(c, bx + bw / 2, wl, bw, ta)
        if (o.steam != SteamLevel.NONE) drawSteam(c, o.steam, bx, bw, wl, ps, t)
        drawSign(c, o, tw, bx, by, bw)
        if (o.memory.isNotEmpty()) {
            val roof = tw.roof
            drawMemory(c, o, if (roof != null) roof[0] * sx else bx + bw / 2, if (roof != null) roof[1] * sy else by, ps, ta)
        }
    }

    /** Memory pips under the sign (one bar per pool: neutral, amber at warn, red and pulsing at crit; an UNKNOWN pool
     *  stays neutral) and, below them, a tag per pool at warn or crit (AMBIENT keeps only crit: [MemoryPressure.tagShown]).
     *  Drawn independently of the sign sprite, so an alarm never waits on it. While a digest shows tags for this host
     *  the block starts below them (easing up as they fade) rather than hiding: the digest and an alarm never overlap. */
    private fun drawMemory(c: Canvas, o: TowerOverlay, rx: Float, ry: Float, ps: Float, t: Float) {
        text.textSize = DIGEST_TEXT_PX * ps
        text.getFontMetrics(fm)
        val lineH = fm.descent - fm.ascent + 6f * ps
        val pulse = if (reduce) 1f else 0.675f + 0.325f * sin(t * 2f * PI.toFloat() * MEM_PULSE_HZ)
        var top = ry + 4f * ps
        val dg = if (digest != null) digestTags[o.hostId] else null
        if (dg != null) top += dg.size * lineH * digestAlpha

        val n = o.memory.size
        val pipW = MEM_PIP_W * ps
        val pipH = MEM_PIP_H * ps
        val gap = MEM_PIP_GAP * ps
        val rowW = n * pipW + (n - 1) * gap
        var x = (rx - rowW / 2).coerceIn(2f, (width - rowW - 2f).coerceAtLeast(2f))
        for (pip in o.memory) {
            rect.set(x - 2f * ps, top - 2f * ps, x + pipW + 2f * ps, top + pipH + 2f * ps)
            plateFill.color = PLATE_COLOR
            plateFill.alpha = 215
            c.drawRoundRect(rect, 2f * ps, 2f * ps, plateFill)
            fill.color = memColor(pip.state)
            fill.alpha = if (pip.state == PoolState.CRIT) (255 * pulse).toInt() else 255
            c.drawRect(x, top, x + pipW * pip.fill, top + pipH, fill)
            stroke.color = memColor(pip.state)
            stroke.alpha = if (pip.state == PoolState.CRIT) (255 * pulse).toInt() else 150
            stroke.strokeWidth = ps.coerceAtLeast(1f)
            c.drawRect(x, top, x + pipW, top + pipH, stroke)
            x += pipW + gap
        }

        var line = 0
        val tagTop = top + pipH + 6f * ps
        for (pip in o.memory) {
            if (!MemoryPressure.tagShown(pip.state, detailTarget)) continue
            val w = text.measureText(pip.tag) + 12f * ps
            val cx = rx.coerceIn(w / 2, width - w / 2)
            val y = tagTop + line * lineH
            val a = if (pip.state == PoolState.CRIT) pulse else 1f
            rect.set(cx - w / 2, y, cx + w / 2, y + lineH - 2f * ps)
            plateFill.color = PLATE_COLOR
            plateFill.alpha = 225
            c.drawRoundRect(rect, 3f, 3f, plateFill)
            text.color = memColor(pip.state)
            text.alpha = (255 * a).toInt()
            c.drawText(pip.tag, cx, rect.top + 3f * ps - fm.ascent, text)
            line++
        }
        text.alpha = 255
    }

    private fun memColor(s: PoolState): Int = when (s) {
        PoolState.CRIT -> TAG_RED
        PoolState.WARN -> TAG_AMBER
        PoolState.NORMAL, PoolState.UNKNOWN -> MEM_NEUTRAL
    }

    /** Blit the tower's cached sign, rotated about its roof point by the tower's lean (Canvas.rotate
     *  is clockwise-positive, and lean_deg is measured so the same number leans the sign with the tower).
     *  No roof in the pack: upright at the top centre of the box. */
    private fun drawSign(c: Canvas, o: TowerOverlay, tw: Tower, bx: Float, by: Float, bw: Float) {
        val slot = signs.getOrNull(o.towerIndex)
        val sp = slot?.sprite ?: return
        val full = slot.full
        val roof = tw.roof
        val rx = if (roof != null) roof[0] * sx else bx + bw / 2
        val ry = if (roof != null) roof[1] * sy else by
        c.save()
        c.translate(rx, ry)
        c.rotate(tw.leanDeg?.toFloat() ?: 0f)
        // Digest on screen: signs of unchanged hosts dim to half, easing back to full over the fade.
        val dim = digest != null && !digestTags.containsKey(o.hostId)
        val base = if (dim) (255 * (AwayDigestFormat.UNCHANGED_ALPHA + (1f - AwayDigestFormat.UNCHANGED_ALPHA) * (1f - digestAlpha))).toInt() else 255
        if (o.hot) drawHeatGlow(c, if (full != null && textAlpha >= 1f) full else sp, base)
        // Detail: the quiet (named) sprite always shows; the FULL sprite fades its brighter ink and glow in over it. At full
        // detail only the FULL sprite is drawn (a plate under it would double the translucent board).
        if (full == null) {
            signPaint.alpha = base
            c.drawBitmap(sp.bitmap, -sp.anchorX, -sp.anchorY, signPaint)
        } else if (textAlpha >= 1f) {
            signPaint.alpha = base
            c.drawBitmap(full.bitmap, -full.anchorX, -full.anchorY, signPaint)
        } else {
            signPaint.alpha = base
            c.drawBitmap(sp.bitmap, -sp.anchorX, -sp.anchorY, signPaint)
            if (textAlpha > 0f) {
                signPaint.alpha = (base * textAlpha).toInt()
                c.drawBitmap(full.bitmap, -full.anchorX, -full.anchorY, signPaint)
            }
        }
        signPaint.alpha = 255
        c.restore()
        if (digest != null) drawDigestTags(c, o, rx, ry)
    }

    /** The heat treatment: an orange-red outline around the board, layered wide and faint to narrow and bright, drawn in
     *  the sign's own (rotated) space under the sprite. Pulses with [HeatGlow]; reduce motion and away mode hold it steady.
     *  [base] is the sign's alpha (a digest dims unchanged signs). */
    private fun drawHeatGlow(c: Canvas, sp: SignSprite, base: Int) {
        val a = if (reduce || lowMotion) HeatGlow.STEADY else HeatGlow.alpha(SystemClock.uptimeMillis())
        val ps = min(sx, sy)
        val b = sp.board
        for (i in HEAT_LAYERS.indices) {
            val grow = HEAT_LAYERS[i][0] * ps
            heatRect.set(b.left - sp.anchorX - grow, b.top - sp.anchorY - grow, b.right - sp.anchorX + grow, b.bottom - sp.anchorY + grow)
            stroke.color = HEAT_COLOR
            stroke.strokeWidth = HEAT_LAYERS[i][1] * ps
            stroke.alpha = (HEAT_LAYERS[i][2] * a * base / 255f).toInt()
            c.drawRoundRect(heatRect, grow + 2f * ps, grow + 2f * ps, stroke)
        }
    }

    private fun tagColor(k: TagKind): Int = when (k) {
        TagKind.DOWN_NOW -> TAG_RED
        TagKind.WAS_DOWN -> TAG_AMBER
        TagKind.SWAP -> TAG_BLUE
        TagKind.BACK_UP -> TAG_GREEN
        TagKind.HOT, TagKind.CRIT -> TAG_ORANGE
    }

    /** Up to two tag lines under the sign (from the roof point down), each on a dark plate. */
    private fun drawDigestTags(c: Canvas, o: TowerOverlay, rx: Float, ry: Float) {
        val tags = digestTags[o.hostId] ?: return
        val ps = min(sx, sy)
        text.textSize = DIGEST_TEXT_PX * ps
        text.getFontMetrics(fm)
        val lineH = fm.descent - fm.ascent + 6f * ps
        val a = (255 * digestAlpha).toInt()
        for (i in tags.indices) {
            val tg = tags[i]
            val w = text.measureText(tg.text) + 12f * ps
            val cx = rx.coerceIn(w / 2, width - w / 2)
            val top = ry + 4f * ps + i * lineH
            rect.set(cx - w / 2, top, cx + w / 2, top + lineH - 2f * ps)
            plateFill.color = PLATE_COLOR
            plateFill.alpha = (225 * digestAlpha).toInt()
            c.drawRoundRect(rect, 3f, 3f, plateFill)
            text.color = tagColor(tg.kind)
            text.alpha = a
            c.drawText(tg.text, cx, rect.top + 3f * ps - fm.ascent, text)
        }
        text.alpha = 255
    }

    /** The caption near the top centre, on a dark plate. */
    private fun drawDigestCaption(c: Canvas, ps: Float) {
        text.textSize = DIGEST_TEXT_PX * ps
        text.getFontMetrics(fm)
        val w = min(text.measureText(digestCaption) + 20f * ps, width.toFloat())
        val h = fm.descent - fm.ascent + 10f * ps
        val top = 8f * ps
        rect.set((width - w) / 2, top, (width + w) / 2, top + h)
        plateFill.color = PLATE_COLOR
        plateFill.alpha = (225 * digestAlpha).toInt()
        c.drawRoundRect(rect, 4f, 4f, plateFill)
        text.color = PLATE_TEXT
        text.alpha = (255 * digestAlpha).toInt()
        c.drawText(digestCaption, width / 2f, top + 5f * ps - fm.ascent, text)
        text.alpha = 255
    }

    private fun drawSteam(c: Canvas, level: SteamLevel, bx: Float, bw: Float, wl: Float, ps: Float, t: Float) {
        val n = when (level) { SteamLevel.LIGHT -> 3; SteamLevel.HEAVY -> 5; else -> 6 }
        val speed = when (level) { SteamLevel.LIGHT -> 0.25f; SteamLevel.HEAVY -> 0.35f; else -> 0.7f }
        val maxA = when (level) { SteamLevel.LIGHT -> 70; SteamLevel.HEAVY -> 120; else -> 150 }
        val rise = (if (level == SteamLevel.CRITICAL) 110f else 70f) * ps
        fill.color = STEAM_COLOR
        for (k in 0 until n) {
            val phase = (t * speed + k / n.toFloat()) % 1f
            val x = bx + bw * (0.2f + 0.6f * (k + 0.5f) / n) + sin((phase * 2 * PI + k * 1.7).toFloat()) * bw * 0.05f
            fill.alpha = ((1f - phase) * maxA).toInt()
            c.drawCircle(x, wl - phase * rise, (6f + phase * 14f) * ps, fill)
        }
    }

    private fun drawRipples(c: Canvas, cx: Float, wl: Float, bw: Float, t: Float) {
        stroke.color = 0xFFFFFFFF.toInt()
        stroke.strokeWidth = 2f
        for (k in 0 until 3) {
            val phase = (t * 0.5f + k / 3f) % 1f
            val rx = 10f + phase * bw * 0.5f
            rect.set(cx - rx, wl - rx * 0.25f, cx + rx, wl + rx * 0.25f)
            stroke.alpha = ((1f - phase) * 150).toInt()
            c.drawOval(rect, stroke)
        }
    }

    // ---- sky ----

    private fun drawMoon(c: Canvas, m: SceneOverlay, ps: Float, t: Float) {
        when (val e = m.eclipse) {
            is Eclipse.Known -> {
                if (e.fraction > 0.0) {
                    c.save()
                    c.clipPath(moonPath)
                    fill.color = SHADOW_COLOR
                    c.drawCircle(moonCx - shadowD * moonR, moonCy, moonR, fill)
                    c.restore()
                }
                if (e.full) {
                    stroke.color = RIM_COLOR
                    stroke.alpha = 255
                    stroke.strokeWidth = 3f * ps
                    c.drawCircle(moonCx, moonCy, moonR, stroke)
                }
            }
            Eclipse.Unknown -> {
                fill.color = HAZE_COLOR
                c.drawCircle(moonCx, moonCy, moonR, fill)
                text.textSize = 22f * ps
                text.color = PLATE_TEXT
                text.alpha = 255
                text.textAlign = Paint.Align.LEFT
                c.drawText("?", moonCx + moonR + 6f * ps, moonCy + 8f * ps, text)
                text.textAlign = Paint.Align.CENTER
            }
        }
        if (m.birds === Birds.Unknown) {
            text.textSize = 13f * ps
            text.color = PLATE_TEXT
            text.alpha = 230
            c.drawText("? IN FLIGHT", moonCx, moonCy + moonR + 16f * ps, text)
        }
    }

    private fun drawBirds(c: Canvas, b: Birds, ps: Float, t: Float) {
        val n = (b as? Birds.Count)?.n ?: return
        if (n == 0) return
        val flock = model.placement?.flockBox
        val span = if (flock == null) width + 40f * ps else flock[2] * sx
        for (i in 0 until n) {
            val u = ((t * BIRD_CYCLES_PER_S + i / n.toFloat()) % 1f) * span
            val x = if (flock == null) u - 20f * ps else flock[0] * sx + u
            val y = if (flock == null) (30f + (i * 47) % 110) * sy
                else (flock[1] + ((i * 47) % 110) / 110f * flock[3]) * sy
            val wing = sin(t * 9f + i) * 4f * ps
            val half = 8f * ps
            stroke.strokeWidth = 3.5f * ps
            stroke.color = BIRD_DARK
            c.drawLine(x - half, y - wing, x, y, stroke)
            c.drawLine(x, y, x + half, y - wing, stroke)
            stroke.strokeWidth = 1.5f * ps
            stroke.color = BIRD_LIGHT
            c.drawLine(x - half, y - wing, x, y, stroke)
            c.drawLine(x, y, x + half, y - wing, stroke)
        }
    }

    private fun drawOverflow(c: Canvas, towers: List<Tower>, ps: Float) {
        text.textSize = PLATE_TEXT_PX * ps
        val pad = PLATE_PAD_PX * ps
        val tw = text.measureText(overflowLabel)
        text.getFontMetrics(fm)
        val top = (towers.lastOrNull()?.box?.get(1) ?: 0) * sy
        rect.set(width - tw - 2 * pad - 4f, top, width - 4f, top + fm.descent - fm.ascent + 2 * pad)
        plateFill.color = PLATE_COLOR
        plateFill.alpha = 210
        c.drawRoundRect(rect, 3f, 3f, plateFill)
        text.color = PLATE_TEXT
        text.alpha = 255
        c.drawText(overflowLabel, rect.centerX(), rect.top + pad - fm.ascent, text)
    }

    private fun drawNote(c: Canvas, note: String) {
        text.textSize = 12f
        text.color = PLATE_TEXT
        text.alpha = 200
        text.textAlign = Paint.Align.LEFT
        c.drawText(note, 8f, height - 8f, text)
        text.textAlign = Paint.Align.CENTER
    }

    private companion object {
        const val FRAME_INTERVAL_MS = 50L
        const val FLIP_IDLE_CHECK_MS = 250L
        const val DETAIL_FADE_MS = 1_500L

        // Sizes live here: the wall check at 2 m adjusts these, nothing else.
        const val PLATE_TEXT_PX = 15f // the +N overflow badge only; the tower signs are sized in SignRenderer
        const val SIGN_MAX_W_OF_BOX = 1.15f // a sign may overhang its tower a little, never reach the next one
        const val PLATE_PAD_PX = 4f
        const val DIGEST_TEXT_PX = 24f // Barlow Condensed cap height is about 0.7 em: 24 px = 17 px caps on the 960x480 panel
        const val MEM_PIP_W = 34f
        const val MEM_PIP_H = 8f
        const val MEM_PIP_GAP = 8f
        const val MEM_PULSE_HZ = 1.5f
        const val HEAT_COLOR = 0xFFFF4A1C.toInt()
        /** Heat glow layers, outermost first: {grow beyond the board, stroke width, peak alpha}, in pack pixels. */
        val HEAT_LAYERS = arrayOf(floatArrayOf(6f, 9f, 70f), floatArrayOf(4f, 6f, 120f), floatArrayOf(2f, 3f, 255f))
        const val LIGHT_W = 3f
        const val LIGHT_H = 4f
        const val LIGHT_COLS = 3
        const val STALE_ALPHA = 110
        const val BIRD_CYCLES_PER_S = 0.04f

        val LIGHT_COLOR = 0xD9FFC86B.toInt() // #FFC86B at 85%
        val PLATE_COLOR = 0xFF10141A.toInt()
        val PLATE_TEXT = 0xFFEDE8DC.toInt()
        val DOWN_PLATE = 0xFFB3261E.toInt()
        val DOWN_SHADE = 0x80000000.toInt()
        val STEAM_COLOR = 0xFFE8EEF2.toInt()
        val SHADOW_COLOR = 0xF2050608.toInt()
        val RIM_COLOR = 0xFFD93025.toInt()
        val HAZE_COLOR = 0x40C8CCD4.toInt()
        val MEM_NEUTRAL = 0xFFB9C2CC.toInt()
        val TAG_RED = 0xFFFF5A4D.toInt()
        val TAG_AMBER = 0xFFFFC23D.toInt()
        val TAG_GREEN = 0xFF5CD68A.toInt()
        val TAG_BLUE = 0xFF5CB4FF.toInt()
        val TAG_ORANGE = 0xFFFF8A2B.toInt()
        val BIRD_DARK = 0x99000000.toInt()
        val BIRD_LIGHT = 0xFFE8E4D8.toInt()
    }
}
