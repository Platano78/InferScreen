package app.inferscreen.ui.board

import app.inferscreen.ui.SplitFlap

/** How a field's changed cells turn. HALF: one half flip (about [FlapField.HALF_MS]) of exactly the cells whose
 *  character changed. CASCADE: the model-name show, the existing [SplitFlap] stepping left to right through the ring
 *  over [FlapField.CASCADE_MS]. */
enum class FlipKind { NONE, HALF, CASCADE }

/** One row of split-flap cells. Pure: it holds text and timing, never pixels, so the diff rule (a cell flips ONLY when
 *  its value changed; the first value just appears) is unit tested on the JVM.
 *
 *  [advance] is called from the view's animation tick, never from onDraw; [charAt], [prevCharAt], [cellFlipping] and
 *  [halfProgress] allocate nothing, so onDraw can read them. */
class FlapField(val cells: Int, private val alignRight: Boolean = false) {
    /** What the field reads once settled. */
    var target = ""
        private set

    /** What it reads right now: the SplitFlap frame while a cascade runs, else the target. */
    var shown = ""
        private set
    var kind = FlipKind.NONE
        private set
    var startMs = 0L
        private set
    private var from = ""
    private var seeded = false

    val animating: Boolean get() = kind != FlipKind.NONE

    private fun norm(text: String): String =
        if (alignRight) text.take(cells).padStart(cells) else text.take(cells).trimEnd()

    /** Show [text]. Returns true when the value changed (the first value counts, but only appears). An unchanged value
     *  never flips and never restarts a flip in progress. With [animate] false a change snaps. */
    fun set(text: String, nowMs: Long, want: FlipKind, animate: Boolean): Boolean {
        val t = norm(text)
        if (!seeded) {
            seeded = true
            target = t; shown = t; from = t
            kind = FlipKind.NONE
            return true
        }
        if (t == target) return false
        if (!animate || want == FlipKind.NONE) {
            target = t; shown = t; from = t
            kind = FlipKind.NONE
            return true
        }
        from = if (kind == FlipKind.CASCADE) shown else target
        target = t
        kind = want
        startMs = nowMs
        shown = if (want == FlipKind.CASCADE) from else t
        return true
    }

    /** Move to [nowMs]. True while still flipping. */
    fun advance(nowMs: Long): Boolean {
        when (kind) {
            FlipKind.NONE -> return false
            FlipKind.HALF -> if (nowMs - startMs >= HALF_MS) snap()
            FlipKind.CASCADE -> {
                val e = nowMs - startMs
                if (e >= CASCADE_MS) snap() else shown = SplitFlap.frame(from, target, e.toDouble() / CASCADE_MS)
            }
        }
        return kind != FlipKind.NONE
    }

    /** End any flip on the target. */
    fun snap() {
        shown = target
        from = target
        kind = FlipKind.NONE
    }

    fun charAt(i: Int): Char { val s = shown; return if (i < s.length) s[i] else ' ' }

    fun prevCharAt(i: Int): Char { val s = from; return if (i < s.length) s[i] else ' ' }

    /** Is cell [i] mid-turn: a changed cell of a half flip, or a cascade cell not yet on its target. */
    fun cellFlipping(i: Int): Boolean = when (kind) {
        FlipKind.NONE -> false
        FlipKind.HALF -> charAt(i) != prevCharAt(i)
        FlipKind.CASCADE -> i < maxOf(shown.length, target.length) &&
            (if (i < shown.length) shown[i] else ' ') != (if (i < target.length) target[i] else ' ')
    }

    /** 0..1 through a half flip. */
    fun halfProgress(nowMs: Long): Float = ((nowMs - startMs).toFloat() / HALF_MS).coerceIn(0f, 1f)

    companion object {
        const val HALF_MS = 180L
        const val CASCADE_MS = 1_200L
    }
}

/** The fields of one board row. Kept by row key, so a row that moves keeps its fields and does not flip. */
class RowFlaps(val key: String) {
    val model = FlapField(BoardModel.MODEL_CELLS)
    val machine = FlapField(BoardModel.MACHINE_CELLS)
    val state = FlapField(BoardModel.STATE_CELLS)
    val rate = FlapField(BoardModel.RATE_CELLS, alignRight = true)
}

/** Every flap field on the board and the rule that decides which of them turn. [rows] is aligned by index to the frame
 *  last given to [update]. */
class FlapBoard {
    val status = FlapField(BoardModel.STATUS_CELLS)
    val clock = FlapField(4)
    val strip = Array(3) { FlapField(BoardModel.STRIP_CELLS, alignRight = true) }
    var rows: List<RowFlaps> = emptyList()
        private set
    private val byKey = HashMap<String, RowFlaps>()

    val animating: Boolean get() {
        if (status.animating || clock.animating) return true
        for (f in strip) if (f.animating) return true
        for (r in rows) if (r.model.animating || r.machine.animating || r.state.animating || r.rate.animating) return true
        return false
    }

    private inline fun each(f: (FlapField) -> Unit) {
        f(status); f(clock)
        for (s in strip) f(s)
        for (r in rows) { f(r.model); f(r.machine); f(r.state); f(r.rate) }
    }

    /** "HH:MM" (the colon is drawn, not flipped): only the digit that changed flips. */
    fun setClock(text: String, nowMs: Long, animate: Boolean) {
        clock.set(text.replace(":", ""), nowMs, FlipKind.HALF, animate)
    }

    /** Diff [frame] into the fields: a status word or model name that changed cascades; every other changed value half
     *  flips; unchanged values do nothing. The rate figure is a field set once per call (one call per document), so it
     *  turns at most once per document and never tweens. */
    fun update(frame: BoardFrame, nowMs: Long, animate: Boolean) {
        status.set(frame.status.word, nowMs, FlipKind.CASCADE, animate)
        val c = frame.strip
        for (i in 0 until 3) {
            val v = c?.let { listOf(it.needs, it.working, it.done)[i] }
            strip[i].set(if (v == null) "--" else v.coerceAtMost(99).toString(), nowMs, FlipKind.HALF, animate)
        }
        val next = ArrayList<RowFlaps>(frame.rows.size)
        val keep = HashSet<String>()
        for (row in frame.rows) {
            val rf = byKey.getOrPut(row.key) { RowFlaps(row.key) }
            keep.add(row.key)
            val seat = row.kind == BoardRowKind.SEAT
            rf.model.set(if (seat) row.model else "", nowMs, FlipKind.CASCADE, animate)
            rf.machine.set(if (seat) row.machine else "", nowMs, FlipKind.HALF, animate)
            rf.state.set(if (seat) row.state else "", nowMs, FlipKind.HALF, animate)
            rf.rate.set(if (seat) row.rate else "", nowMs, FlipKind.HALF, animate)
            next.add(rf)
        }
        byKey.keys.retainAll(keep)
        rows = next
    }

    /** A seat's served model changed ([app.inferscreen.ui.ModelFlip], delivered before its document): start
     *  the cascade now. The document that follows finds the same text and does not restart it. */
    fun startModelFlip(rowKey: String, display: String, nowMs: Long, animate: Boolean) {
        byKey[rowKey]?.model?.set(BoardModel.cellText(display), nowMs, FlipKind.CASCADE, animate)
    }

    /** Advance every field; true while any is still turning. */
    fun advance(nowMs: Long): Boolean {
        var any = false
        each { if (it.advance(nowMs)) any = true }
        return any
    }

    fun snapAll() = each { it.snap() }
}
