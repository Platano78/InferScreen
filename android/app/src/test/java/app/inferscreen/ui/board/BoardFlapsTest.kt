package app.inferscreen.ui.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun row(key: String, model: String, state: String = "SERVING", rate: String = "0") = BoardRow(
    key = key, kind = BoardRowKind.SEAT, dot = BoardDot.GREY, dim = false, model = model, machine = "MB",
    seatLabel = "s", state = state, rate = rate, rateFill = 0, down = false,
)

private fun frame(vararg r: BoardRow, status: BoardStatus = BoardStatus.ALL_QUIET, strip: StripCounts? = StripCounts(0, 0, 0)) =
    BoardFrame(status, null, false, r.toList(), strip, emptyList(), null)

class BoardFlapsTest {

    @Test fun `the first value snaps with no flip`() {
        val f = FlapField(8)
        assertTrue(f.set("QWEN4", 0, FlipKind.CASCADE, animate = true))
        assertFalse(f.animating)
        assertEquals("QWEN4", f.shown)
    }

    @Test fun `an unchanged value does not flip`() {
        val f = FlapField(8)
        f.set("QWEN4", 0, FlipKind.CASCADE, true)
        assertFalse(f.set("QWEN4", 10, FlipKind.CASCADE, true))
        assertFalse(f.animating)
        assertFalse(f.set("QWEN4   ", 10, FlipKind.CASCADE, true))   // trailing blanks are not a change
        assertFalse(f.animating)
    }

    @Test fun `only the changed cells half flip`() {
        val f = FlapField(8)
        f.set("QWEN4", 0, FlipKind.HALF, true)
        assertTrue(f.set("QWEN5", 100, FlipKind.HALF, true))
        assertTrue(f.animating)
        assertEquals(listOf(4), (0 until 8).filter { f.cellFlipping(it) })
        assertEquals('4', f.prevCharAt(4))
        assertEquals('5', f.charAt(4))
    }

    @Test fun `a half flip lasts 180 ms and ends on the target`() {
        val f = FlapField(4)
        f.set("12", 0, FlipKind.HALF, true)
        f.set("13", 1_000, FlipKind.HALF, true)
        assertTrue(f.advance(1_090))
        assertEquals(0.5f, f.halfProgress(1_090), 1e-3f)
        assertFalse(f.advance(1_180))
        assertEquals("13", f.shown)
        assertFalse(f.animating)
    }

    @Test fun `a cascade steps through the ring and settles on the target in about 1_2 s`() {
        val f = FlapField(9)
        f.set("FLASHNEXT", 0, FlipKind.CASCADE, true)
        f.set("QWEN4", 1_000, FlipKind.CASCADE, true)
        assertEquals("FLASHNEXT", f.shown)
        assertTrue(f.advance(1_600))
        assertNotEquals("FLASHNEXT", f.shown)
        assertNotEquals("QWEN4", f.shown)
        assertFalse(f.advance(1_000 + FlapField.CASCADE_MS))
        assertEquals("QWEN4", f.shown)
        assertTrue(FlapField.CASCADE_MS in 1_000L..1_400L)
    }

    @Test fun `animate false snaps a change`() {
        val f = FlapField(8)
        f.set("A", 0, FlipKind.CASCADE, true)
        assertTrue(f.set("B", 5, FlipKind.CASCADE, animate = false))
        assertFalse(f.animating)
        assertEquals("B", f.shown)
    }

    @Test fun `right aligned digits pad on the left`() {
        val f = FlapField(3, alignRight = true)
        f.set("7", 0, FlipKind.HALF, true)
        assertEquals("  7", f.target)
        f.set("12", 10, FlipKind.HALF, true)
        assertEquals(listOf(1, 2), (0 until 3).filter { f.cellFlipping(it) })
    }

    // ---- the whole board ----

    @Test fun `an identical document flips nothing`() {
        val b = FlapBoard()
        val fr = frame(row("a/s", "QWEN4"), row("a/t", "GEMMA12B"))
        b.update(fr, 0, animate = true)
        b.update(fr, 8_000, animate = true)
        assertFalse(b.animating)
    }

    @Test fun `a changed model name cascades that row only`() {
        val b = FlapBoard()
        b.update(frame(row("a/s", "QWEN4"), row("a/t", "GEMMA12B")), 0, true)
        b.update(frame(row("a/s", "QWEN4"), row("a/t", "LLAMA3")), 8_000, true)
        assertTrue(b.animating)
        assertEquals(FlipKind.NONE, b.rows[0].model.kind)
        assertEquals(FlipKind.CASCADE, b.rows[1].model.kind)
        assertEquals(FlipKind.NONE, b.rows[1].state.kind)
    }

    @Test fun `a changed state half flips only that cell group`() {
        val b = FlapBoard()
        b.update(frame(row("a/s", "QWEN4", state = "SERVING")), 0, true)
        b.update(frame(row("a/s", "QWEN4", state = "LOADING")), 8_000, true)
        assertEquals(FlipKind.HALF, b.rows[0].state.kind)
        assertEquals(FlipKind.NONE, b.rows[0].model.kind)
    }

    @Test fun `a row that moves keeps its fields and does not flip`() {
        val b = FlapBoard()
        b.update(frame(row("a/s", "QWEN4"), row("a/t", "GEMMA12B")), 0, true)
        b.update(frame(row("a/t", "GEMMA12B"), row("a/s", "QWEN4")), 8_000, true)
        assertFalse(b.animating)
        assertEquals("GEMMA12B", b.rows[0].model.shown)
    }

    @Test fun `a status word change cascades and the strip digits half flip`() {
        val b = FlapBoard()
        b.update(frame(row("a/s", "Q"), status = BoardStatus.ALL_QUIET, strip = StripCounts(0, 0, 0)), 0, true)
        b.update(frame(row("a/s", "Q"), status = BoardStatus.WORKING, strip = StripCounts(0, 1, 0)), 5_000, true)
        assertEquals(FlipKind.CASCADE, b.status.kind)
        assertEquals(FlipKind.NONE, b.strip[0].kind)
        assertEquals(FlipKind.HALF, b.strip[1].kind)
        assertEquals("WORKING", b.status.target)
    }

    @Test fun `no snapshot draws dashes in the strip`() {
        val b = FlapBoard()
        b.update(frame(strip = null), 0, true)
        assertEquals("--", b.strip[0].target)
    }

    @Test fun `model flips start the cascade early and the document then finds nothing to do`() {
        val b = FlapBoard()
        b.update(frame(row("a/s", "QWEN4")), 0, true)
        b.startModelFlip("a/s", "LLAMA3", 1_000, animate = true)
        assertEquals(FlipKind.CASCADE, b.rows[0].model.kind)
        val startedAt = b.rows[0].model.startMs
        b.update(frame(row("a/s", "LLAMA3")), 1_050, true)
        assertEquals(startedAt, b.rows[0].model.startMs)   // not restarted
    }

    @Test fun `snapAll ends every flip on its target`() {
        val b = FlapBoard()
        b.update(frame(row("a/s", "QWEN4")), 0, true)
        b.update(frame(row("a/s", "LLAMA3")), 5_000, true)
        b.snapAll()
        assertFalse(b.animating)
        assertEquals("LLAMA3", b.rows[0].model.shown)
    }

    @Test fun `the clock flips only the changed digit`() {
        val b = FlapBoard()
        b.setClock("23:38", 0, true)
        b.setClock("23:39", 60_000, true)
        assertEquals(listOf(3), (0 until 4).filter { b.clock.cellFlipping(it) })
    }
}
