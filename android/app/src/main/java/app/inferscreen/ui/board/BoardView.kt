package app.inferscreen.ui.board

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import app.inferscreen.R
import app.inferscreen.config.fitLetterSpacing
import app.inferscreen.owner.DetailLevel
import app.inferscreen.ui.PanelFonts
import java.util.TimeZone

/** THE BOARD: a station departure board drawn on one Canvas (no child views). Everything is laid out in a 960 px wide
 *  design space ([BoardLayout]) and scaled by width, so the 960x480 panel and a phone share one drawing.
 *
 *  Drawing cost rules: [onDraw] allocates nothing (paints, the hatch shader, the char buffer and the font metrics are
 *  built once; loops are indexed; strings come ready-made from the [BoardFrame]). The view invalidates only while a
 *  flap is turning (a 33 ms tick), when a different [BoardFrame] arrives, or when the clock minute changes; a steady
 *  board draws no frames. The tick itself allocates (SplitFlap.frame strings) but only while a cascade runs. */
class BoardView(context: Context) : View(context) {

    private val flaps = FlapBoard()
    private var frame: BoardFrame? = null
    private var ambient = false
    private var lowMotion = false
    private var visibleToUser = false
    private var sc = 1f
    private var designH = 480f

    /** Called when the number of rows that fit changed (size or detail level): the presenter rebuilds the frame. */
    var onFitChanged: (() -> Unit)? = null

    /** Called once a minute (the clock turned): the presenter refreshes the ages it prints. */
    var onMinute: (() -> Unit)? = null

    /** Row taps. [tapGate] is asked at every touch DOWN: false (the default) means this view does not take the touch at
     *  all, so every gesture behaves exactly as it did before row taps existed. [onRowTap] gets the key of the row
     *  of the frame on screen when a tap ends. */
    var tapGate: (() -> Boolean)? = null
    var onRowTap: ((String) -> Unit)? = null
    private var downRow = -1
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L

    private val display = PanelFonts.display(context)
    private val mono = PanelFonts.mono(context)
    private val brand = context.getString(R.string.brand_name)
    private val one = CharArray(1)
    private val fm = Paint.FontMetrics()
    private val pFace = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = display; textAlign = Paint.Align.CENTER }
    private val pLabel = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pHatch = Paint().apply {
        val s = 8
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        for (i in 0 until s) { bmp.setPixel(i, s - 1 - i, HATCH); bmp.setPixel((i + 1) % s, s - 1 - i, HATCH) }
        shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private var clockText = ""

    private val tickRunnable = Runnable { tick() }
    private var ticking = false
    private var tickPostedAt = 0L
    private val minuteRunnable = Runnable { onMinuteTick() }

    // ---- inputs ----

    /** Rows that fit under the header at the current size and detail level. */
    fun maxRows(): Int = BoardLayout.maxRows(designH, ambient)

    fun setDetail(level: DetailLevel) {
        val a = level == DetailLevel.AMBIENT
        if (a == ambient) return
        ambient = a
        invalidate()
        onFitChanged?.invoke()
    }

    fun setLowMotion(on: Boolean) {
        lowMotion = on
        if (on) { flaps.snapAll(); invalidate() }
    }

    fun setVisibleToUser(v: Boolean) {
        visibleToUser = v
        if (!v) flaps.snapAll() else invalidate()
    }

    /** A model name changed (delivered before its document): start its cascade now. */
    fun startModelFlip(rowKey: String, display: String) {
        flaps.startModelFlip(rowKey, display, now(), canAnimate())
        kick()
    }

    /** A different frame redraws once; the flaps that changed turn. An equal frame costs nothing. */
    fun setFrame(f: BoardFrame) {
        if (f == frame) return
        frame = f
        flaps.update(f, now(), canAnimate())
        kick()
    }

    private fun canAnimate() = visibleToUser && !lowMotion && isAttachedToWindow

    private fun now() = SystemClock.elapsedRealtime()

    private fun kick() {
        invalidate()
        if (flaps.animating) schedule()
    }

    private fun schedule() {
        val t = now()
        // A tick posted long ago and never run (view hidden, detached) must not block animation for good.
        if (ticking && t - tickPostedAt < 250L) return
        removeCallbacks(tickRunnable)
        ticking = true
        tickPostedAt = t
        postDelayed(tickRunnable, FRAME_MS)
    }

    private fun tick() {
        ticking = false
        val still = flaps.advance(now())
        invalidate()
        if (still && canAnimate()) schedule() else if (still) { flaps.snapAll(); invalidate() }
    }

    private fun updateClock() {
        clockText = BoardModel.clockText(System.currentTimeMillis(), TimeZone.getDefault())
        flaps.setClock(clockText, now(), canAnimate())
    }

    private fun scheduleMinute() {
        removeCallbacks(minuteRunnable)
        postDelayed(minuteRunnable, 60_000L - System.currentTimeMillis() % 60_000L + 50L)
    }

    private fun onMinuteTick() {
        updateClock()
        kick()
        onMinute?.invoke()
        scheduleMinute()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateClock()
        scheduleMinute()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        removeCallbacks(minuteRunnable)
        ticking = false
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        sc = if (w > 0) w / BoardLayout.DESIGN_W else 1f
        designH = if (h > 0) h / sc else 480f
        onFitChanged?.invoke()
    }

    // ---- touch ----

    /** A tap is a DOWN and an UP on the same row, within the touch slop and shorter than a long press. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRow = -1
                if (tapGate?.invoke() != true || onRowTap == null) return false
                val f = frame ?: return false
                val row = BoardLayout.rowAt(e.y / sc, ambient, f.rows.size) ?: return false
                downRow = row; downX = e.x; downY = e.y; downAt = e.eventTime
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (downRow >= 0 && Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > slop) downRow = -1
                return downRow >= 0
            }
            MotionEvent.ACTION_UP -> {
                val row = downRow
                downRow = -1
                if (row < 0 || e.eventTime - downAt >= ViewConfiguration.getLongPressTimeout()) return false
                val f = frame ?: return false
                if (BoardLayout.rowAt(e.y / sc, ambient, f.rows.size) != row) return false
                f.rows.getOrNull(row)?.let { onRowTap?.invoke(it.key) }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { downRow = -1; return false }
        }
        return downRow >= 0
    }

    // ---- drawing (design px; allocation free) ----

    override fun onDraw(c: Canvas) {
        c.drawColor(BG)
        val f = frame ?: return
        val t = now()
        c.save()
        c.scale(sc, sc)
        header(c, f, t)
        if (ambient) {
            ambientRows(c, f, t)
        } else {
            columnHeads(c)
            fullRows(c, f, t)
            val y0 = designH - BoardLayout.FULL_BOTTOM_H
            if (f.agents) {
                strip(c, f, y0, t)
                usage(c, f, y0 + 68f)
            }
        }
        c.restore()
        // Self-heal: a flip still pending after a draw always has a tick coming.
        if (flaps.animating && canAnimate()) schedule()
    }

    private fun setColor(p: Paint, color: Int, a: Int) {
        p.color = color
        if (a != 255) p.alpha = a
    }

    private fun hatch(c: Canvas, l: Float, t: Float, r: Float, b: Float, a: Int) {
        pHatch.alpha = a
        c.drawRect(l, t, r, b, pHatch)
    }

    private fun rect(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) {
        setColor(pFace, color, 255)
        c.drawRect(l, t, r, b, pFace)
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, px: Float, color: Int, tf: android.graphics.Typeface, align: Paint.Align, a: Int = 255) {
        pLabel.typeface = tf
        pLabel.textSize = px
        pLabel.textAlign = align
        setColor(pLabel, color, a)
        c.drawText(s, x, y, pLabel)
    }

    /** One half (or all) of a flap face: rounded plate and its character, centred. */
    private fun face(c: Canvas, x: Float, y: Float, w: Float, h: Float, ch: Char, bg: Int, fg: Int, px: Float, a: Int, half: Int) {
        c.save()
        if (half == 1) c.clipRect(x, y, x + w, y + h / 2f) else if (half == 2) c.clipRect(x, y + h / 2f, x + w, y + h)
        setColor(pFace, bg, a)
        c.drawRoundRect(x, y, x + w, y + h, 3f, 3f, pFace)
        if (ch != ' ') {
            pText.textSize = px
            setColor(pText, fg, a)
            pText.getFontMetrics(fm)
            one[0] = ch
            c.drawText(one, 0, 1, x + w / 2f, y + h / 2f - (fm.ascent + fm.descent) / 2f, pText)
        }
        c.restore()
    }

    /** A flap cell. Settled: the character. Flipping: static top = new, static bottom = old, and the turning flap
     *  (top half of the old squashing shut, then bottom half of the new opening). */
    private fun cell(
        c: Canvas, x: Float, y: Float, w: Float, h: Float, ch: Char, prev: Char, p: Float, flipping: Boolean,
        bg: Int, fg: Int, px: Float, a: Int,
    ) {
        if (!flipping) {
            face(c, x, y, w, h, ch, bg, fg, px, a, 0)
        } else {
            face(c, x, y, w, h, ch, bg, fg, px, a, 1)
            face(c, x, y, w, h, prev, bg, fg, px, a, 2)
            val mid = y + h / 2f
            val s = if (p < 0.5f) 1f - 2f * p else 2f * p - 1f
            if (s > 0.02f) {
                c.save()
                if (p < 0.5f) c.clipRect(x, y, x + w, mid) else c.clipRect(x, mid, x + w, y + h)
                c.scale(1f, s, x + w / 2f, mid)
                if (p < 0.5f) face(c, x, y, w, h, prev, bg, fg, px, a, 1) else face(c, x, y, w, h, ch, bg, fg, px, a, 2)
                c.restore()
            }
        }
        rect(c, x, y + h / 2f - 0.6f, x + w, y + h / 2f + 0.6f, SPLIT)
    }

    private fun flapRow(
        c: Canvas, f: FlapField, x: Float, y: Float, cw: Float, h: Float, gap: Float,
        bg: Int, fg: Int, px: Float, a: Int, t: Long, maxCells: Int = f.cells,
    ) {
        val p = if (f.kind == FlipKind.HALF) f.halfProgress(t) else 1f
        val half = f.kind == FlipKind.HALF && p < 1f // a flip past its end is drawn settled
        for (i in 0 until maxCells) {
            cell(c, x + i * (cw + gap), y, cw, h, f.charAt(i), f.prevCharAt(i), p, half && f.cellFlipping(i), bg, fg, px, a)
        }
    }

    private fun bandColor(s: BoardStatus) = when (s) {
        BoardStatus.NEEDS_YOU -> AMBER
        BoardStatus.NO_SIGNAL -> 0xFF14171C.toInt()
        BoardStatus.HOST_DOWN -> RED
        BoardStatus.HEAVY_LOAD -> CYAN
        BoardStatus.WORKING -> 0xFF0A1A1E.toInt()
        BoardStatus.ALL_QUIET -> 0xFF0E0E0E.toInt()
    }

    private fun cellBg(s: BoardStatus) = when (s) {
        BoardStatus.NEEDS_YOU -> 0xFF2B1A00.toInt()
        BoardStatus.NO_SIGNAL -> 0xFF1E222A.toInt()
        BoardStatus.HOST_DOWN -> 0xFF3A0712.toInt()
        BoardStatus.HEAVY_LOAD -> 0xFF03252B.toInt()
        BoardStatus.WORKING -> 0xFF0E242A.toInt()
        BoardStatus.ALL_QUIET -> 0xFF1F1F1F.toInt()
    }

    private fun cellFg(s: BoardStatus) = when (s) {
        BoardStatus.NEEDS_YOU -> AMBER
        BoardStatus.NO_SIGNAL -> 0xFF8B93A7.toInt()
        BoardStatus.HOST_DOWN -> 0xFFFFE4E9.toInt()
        BoardStatus.HEAVY_LOAD, BoardStatus.WORKING -> CYAN
        BoardStatus.ALL_QUIET -> OFFWHITE
    }

    private fun header(c: Canvas, f: BoardFrame, t: Long) {
        val s = f.status
        val h = if (ambient) BoardLayout.AMB_HEADER_H else BoardLayout.FULL_HEADER_H
        rect(c, 0f, 0f, BoardLayout.DESIGN_W, h, bandColor(s))
        if (s == BoardStatus.NO_SIGNAL) hatch(c, 0f, 0f, BoardLayout.DESIGN_W, h, 70)
        if (s == BoardStatus.WORKING) rect(c, 0f, h - 3f, BoardLayout.DESIGN_W, h, CYAN)
        val bg = cellBg(s)
        val fg = cellFg(s)
        val onBand = s == BoardStatus.NEEDS_YOU || s == BoardStatus.HOST_DOWN || s == BoardStatus.HEAVY_LOAD
        val ink = if (onBand) 0xFF1A1200.toInt() else GREY
        val clockFg = if (s == BoardStatus.NO_SIGNAL) fg else OFFWHITE
        if (ambient) {
            val cw = 24f; val ch = 40f; val cy = (h - ch) / 2f
            clockFlaps(c, 16f, cy, cw, ch, 2f, bg, clockFg, t)
            flapRow(c, flaps.status, 200f, 6f, 70f, h - 12f, 3f, bg, fg, (h - 12f) * 0.98f, 255, t)
            return
        }
        // The name is laid out for 8 characters ending before the tag at x=136; a longer name
        // (the public build) tightens its spacing to fit, a short name keeps 0.25 exactly.
        pLabel.typeface = mono; pLabel.textSize = 16f; pLabel.letterSpacing = 0f
        pLabel.letterSpacing = fitLetterSpacing(pLabel.measureText(brand), brand.length, 16f, BRAND_MAX_W, 0.25f)
        label(c, brand, 24f, 34f, 16f, ink, mono, Paint.Align.LEFT)
        pLabel.letterSpacing = 0f
        val tag = f.downTag
        if (tag != null && s != BoardStatus.HOST_DOWN) {
            val w = pLabel.apply { typeface = mono; textSize = 13f }.measureText(tag) + 12f
            rect(c, 136f, 16f, 136f + w, 40f, RED)
            label(c, tag, 142f, 33f, 13f, 0xFFFFFFFF.toInt(), mono, Paint.Align.LEFT)
        }
        val load = f.loadTag
        if (load != null && tag == null) {
            val w = pLabel.apply { typeface = mono; textSize = 11f }.measureText(load) + 10f
            rect(c, 138f, 16f, 138f + w, 40f, CYAN)
            label(c, load, 143f, 32f, 11f, 0xFF03252B.toInt(), mono, Paint.Align.LEFT)
        }
        if (f.sim) label(c, "SIM", 180f, 78f, 14f, ink, mono, Paint.Align.LEFT)
        clockFlaps(c, 24f, 52f, 29f, 46f, 4f, bg, clockFg, t)
        flapRow(c, flaps.status, 262f, 6f, 64f, 100f, 3f, bg, fg, 98f, 255, t)
    }

    /** HH colon MM: four flap cells and two dots. [gap] is the space between cells of a pair. */
    private fun clockFlaps(c: Canvas, x: Float, y: Float, cw: Float, ch: Float, gap: Float, bg: Int, fg: Int, t: Long) {
        val px = ch * 0.98f
        val f = flaps.clock
        val p = if (f.kind == FlipKind.HALF) f.halfProgress(t) else 1f
        val half = f.kind == FlipKind.HALF && p < 1f
        for (i in 0 until 4) {
            val cx = if (i < 2) x + i * (cw + gap) else x + 2 * cw + gap + COLON_W + (i - 2) * (cw + gap)
            cell(c, cx, y, cw, ch, f.charAt(i), f.prevCharAt(i), p, half && f.cellFlipping(i), bg, fg, px, 255)
        }
        val mx = x + 2 * cw + gap + COLON_W / 2f
        rect(c, mx - 2f, y + ch * 0.33f, mx + 2f, y + ch * 0.33f + 4f, fg)
        rect(c, mx - 2f, y + ch * 0.66f, mx + 2f, y + ch * 0.66f + 4f, fg)
    }

    private fun columnHeads(c: Canvas) {
        val y = BoardLayout.FULL_HEADER_H + 16f
        label(c, "MODEL", 48f, y, 12f, GREY, mono, Paint.Align.LEFT)
        label(c, "MACHINE", 288f, y, 12f, GREY, mono, Paint.Align.LEFT)
        label(c, "STATE", 560f, y, 12f, GREY, mono, Paint.Align.LEFT)
        label(c, "DEC/S", 716f, y, 12f, GREY, mono, Paint.Align.LEFT)
        rect(c, 24f, BoardLayout.FULL_HEADER_H + BoardLayout.FULL_COLHEAD_H - 1f, 936f, BoardLayout.FULL_HEADER_H + BoardLayout.FULL_COLHEAD_H, RULE)
    }

    private fun dot(c: Canvas, d: BoardDot, x: Float, y: Float, s: Float, a: Int) {
        when (d) {
            BoardDot.CYAN -> { setColor(pFace, CYAN, a); c.drawRect(x, y, x + s, y + s, pFace) }
            BoardDot.GREY -> { setColor(pFace, GREY, a); c.drawRect(x, y, x + s, y + s, pFace) }
            BoardDot.RED -> { setColor(pFace, RED, a); c.drawRect(x, y, x + s, y + s, pFace) }
            BoardDot.OFF -> { setColor(pFace, SLATE, a); c.drawRect(x, y, x + s, y + s, pFace) }
            BoardDot.LOADING -> { setColor(pStroke, AMBER, a); c.drawRect(x + 1f, y + 1f, x + s - 1f, y + s - 1f, pStroke) }
            BoardDot.UNKNOWN -> {
                hatch(c, x, y, x + s, y + s, 200)
                setColor(pStroke, GREY, a)
                c.drawRect(x + 1f, y + 1f, x + s - 1f, y + s - 1f, pStroke)
            }
        }
    }

    private fun stateFg(r: BoardRow) = when {
        r.down -> RED
        r.state == "LOADING" -> AMBER
        r.dot == BoardDot.OFF -> SLATE
        r.dot == BoardDot.UNKNOWN -> GREY
        else -> OFFWHITE
    }

    private fun fullRows(c: Canvas, f: BoardFrame, t: Long) {
        val y0 = BoardLayout.FULL_HEADER_H + BoardLayout.FULL_COLHEAD_H
        val n = minOf(f.rows.size, flaps.rows.size)
        for (i in 0 until n) {
            val r = f.rows[i]
            val rf = flaps.rows[i]
            val y = y0 + i * BoardLayout.FULL_ROW_H
            val a = if (r.dim) 110 else 255
            when (r.kind) {
                BoardRowKind.SEAT -> {
                    dot(c, r.dot, 24f, y + 9f, 14f, a)
                    flapRow(c, rf.model, 48f, y + 3f, 21f, 26f, 2f, CELL, OFFWHITE, 25f, a, t)
                    val mfg = if (r.down) RED else if (r.dot == BoardDot.OFF) SLATE else OFFWHITE
                    flapRow(c, rf.machine, 288f, y + 5f, 15f, 22f, 2f, CELL, mfg, 21f, a, t)
                    label(c, r.seatLabel, 484f, y + 21f, 13f, GREY, mono, Paint.Align.LEFT, a)
                    flapRow(c, rf.state, 560f, y + 5f, 15f, 22f, 2f, CELL, stateFg(r), 21f, a, t)
                    flapRow(c, rf.rate, 716f, y + 3f, 19f, 26f, 2f, CELL, if (r.dot == BoardDot.CYAN) CYAN else OFFWHITE, 25f, a, t)
                    rateBar(c, r, 790f, y + 9f)
                }
                BoardRowKind.EMPTY_BAYS -> {
                    rect(c, 24f, y + 15f, 38f, y + 17f, SLATE)
                    label(c, r.model, 48f, y + 23f, 24f, GREY, display, Paint.Align.LEFT, 160)
                    label(c, r.seatLabel, 288f, y + 21f, 14f, GREY, mono, Paint.Align.LEFT, 160)
                }
                BoardRowKind.MORE -> label(c, r.model, 48f, y + 23f, 24f, GREY, display, Paint.Align.LEFT, 200)
            }
        }
    }

    private fun rateBar(c: Canvas, r: BoardRow, x: Float, y: Float) {
        val fill = r.rateFill
        val on = if (r.dot == BoardDot.CYAN) CYAN else GREY
        for (i in 0 until BoardModel.RATE_SEGMENTS) {
            val sx = x + i * 14f
            rect(c, sx, y, sx + 11f, y + 14f, if (fill != null && i < fill) on else CELL)
        }
        if (fill == null) hatch(c, x, y, x + 137f, y + 14f, 160)
    }

    private fun ambientRows(c: Canvas, f: BoardFrame, t: Long) {
        val n = minOf(f.rows.size, flaps.rows.size)
        for (i in 0 until n) {
            val r = f.rows[i]
            val rf = flaps.rows[i]
            val y = BoardLayout.AMB_HEADER_H + 8f + i * BoardLayout.AMB_ROW_H
            val a = if (r.dim) 110 else 255
            when (r.kind) {
                BoardRowKind.SEAT -> {
                    dot(c, r.dot, 20f, y + 12f, 22f, a)
                    flapRow(c, rf.model, 56f, y + 3f, 36f, 46f, 2f, CELL, OFFWHITE, 45f, a, t)
                    val mfg = if (r.down) RED else if (r.dot == BoardDot.OFF) SLATE else OFFWHITE
                    flapRow(c, rf.machine, 452f, y + 9f, 24f, 34f, 2f, CELL, mfg, 33f, a, t)
                    // A DOWN host keeps its red word, even when away.
                    if (r.down) flapRow(c, rf.state, 752f, y + 9f, 24f, 34f, 2f, CELL, RED, 33f, a, t, maxCells = 4)
                }
                BoardRowKind.EMPTY_BAYS, BoardRowKind.MORE ->
                    label(c, r.model, 56f, y + 36f, 32f, GREY, display, Paint.Align.LEFT, 170)
            }
        }
    }

    private fun strip(c: Canvas, f: BoardFrame, y: Float, t: Long) {
        val counts = f.strip
        tile(c, 24f, y, 214f, "NEEDS", "YOU", 0, counts?.needs, AMBER, t)
        tile(c, 246f, y, 196f, "WORKING", null, 1, counts?.working, CYAN, t)
        tile(c, 450f, y, 148f, "DONE", null, 2, counts?.done, GREEN, t)
        val sx = 614f
        if (counts == null) {
            label(c, "SESSIONS UNKNOWN", sx, y + 36f, 16f, GREY, mono, Paint.Align.LEFT, 180)
            return
        }
        val lines = f.sessionLines
        if (lines.isEmpty()) {
            label(c, "NO ACTIVE SESSIONS", sx, y + 36f, 16f, GREY, mono, Paint.Align.LEFT)
            return
        }
        for (i in 0 until lines.size) {
            val ln = lines[i]
            val by = y + 12f + i * 21f
            rect(c, sx, by - 9f, sx + 10f, by + 1f, if (ln.needs) AMBER else CYAN)
            c.save()
            c.clipRect(sx + 18f, by - 20f, 880f, by + 6f)
            label(c, ln.name, sx + 18f, by + 1f, 21f, if (ln.needs) AMBER else OFFWHITE, display, Paint.Align.LEFT)
            c.restore()
            label(c, ln.age, 936f, by, 14f, GREY, mono, Paint.Align.RIGHT)
        }
    }

    private fun tile(c: Canvas, x: Float, y: Float, w: Float, l1: String, l2: String?, idx: Int, n: Int?, color: Int, t: Long) {
        val lit = n != null && n > 0
        val edge = if (lit) color else RULE
        setColor(pStroke, edge, 255)
        c.drawRect(x + 1f, y + 1f, x + w - 1f, y + 61f, pStroke)
        val fg = if (lit) color else GREY
        flapRow(c, flaps.strip[idx], x + 10f, y + 9f, 26f, 44f, 4f, 0xFF1A1A1A.toInt(), fg, 43f, 255, t)
        val lx = x + 78f
        if (l2 == null) {
            label(c, l1, lx, y + 40f, 22f, fg, display, Paint.Align.LEFT)
        } else {
            label(c, l1, lx, y + 29f, 21f, fg, display, Paint.Align.LEFT)
            label(c, l2, lx, y + 50f, 21f, fg, display, Paint.Align.LEFT)
        }
        if (n == null) hatch(c, x, y, x + w, y + 62f, 90)
    }

    private fun usage(c: Canvas, f: BoardFrame, y: Float) {
        val u = f.usage
        if (u == null) {
            // No usage reading yet: one hatched bar, never a number.
            label(c, "USAGE", 24f, y + 17f, 17f, GREY, display, Paint.Align.LEFT)
            usageBar(c, 196f, y + 4f, null, UsageLevel.NORMAL, null)
            label(c, "--", 356f, y + 20f, 24f, GREY, display, Paint.Align.LEFT)
            return
        }
        val n = minOf(u.size, MAX_USAGE_ROWS)
        for (i in 0 until n) {
            val r = u[i]
            val ry = y + i * 30f
            c.save()
            c.clipRect(24f, ry, 190f, ry + 26f)
            label(c, r.label, 24f, ry + 17f, 17f, GREY, display, Paint.Align.LEFT)
            c.restore()
            usageBar(c, 196f, ry + 4f, r.fraction, r.level, r.pace)
            val fg = when {
                r.fraction == null -> GREY
                r.level == UsageLevel.CRIT -> RED
                r.level == UsageLevel.WARN -> AMBER
                else -> OFFWHITE
            }
            label(c, r.pct, 356f, ry + 20f, 24f, fg, display, Paint.Align.LEFT)
            val d = r.detail
            if (d != null) {
                c.save()
                c.clipRect(408f, ry, 590f, ry + 26f)
                label(c, d, 408f, ry + 18f, 12f, GREY, mono, Paint.Align.LEFT)
                c.restore()
            }
        }
    }

    private fun usageBar(c: Canvas, x: Float, y: Float, fraction: Double?, level: UsageLevel, pace: Double?) {
        rect(c, x, y, x + 150f, y + 14f, CELL)
        if (fraction == null) {
            hatch(c, x, y, x + 150f, y + 14f, 200)
            return
        }
        val color = when (level) {
            UsageLevel.CRIT -> RED
            UsageLevel.WARN -> AMBER
            UsageLevel.NORMAL -> OFFWHITE
        }
        rect(c, x, y, x + 150f * fraction.toFloat(), y + 14f, color)
        if (pace != null) {
            val px = x + 150f * pace.toFloat()
            rect(c, px - 1f, y - 4f, px + 1f, y + 18f, 0xFFFFFFFF.toInt())
        }
    }

    private companion object {
        const val FRAME_MS = 33L
        const val COLON_W = 14f
        /** Right edge budget for the corner name: x=24 start, down tag begins at x=136. */
        const val BRAND_MAX_W = 111f
        const val MAX_USAGE_ROWS = 2
        val HATCH = 0xFF8B93A7.toInt()
        val BG = 0xFF0A0A0A.toInt()
        val CELL = 0xFF1B1B1B.toInt()
        val SPLIT = 0xFF070707.toInt()
        val RULE = 0xFF2A2A2A.toInt()
        val OFFWHITE = 0xFFF2EFE6.toInt()
        val GREY = 0xFF8A877E.toInt()
        val SLATE = 0xFF475569.toInt()
        val AMBER = 0xFFFFB020.toInt()
        val CYAN = 0xFF22D3EE.toInt()
        val GREEN = 0xFF34D399.toInt()
        val RED = 0xFFF43F5E.toInt()
    }
}
