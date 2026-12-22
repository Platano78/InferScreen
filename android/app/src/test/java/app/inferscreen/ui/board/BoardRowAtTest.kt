package app.inferscreen.ui.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoardRowAtTest {
    @Test fun `full layout rows start under the column heads and each is one row tall`() {
        val top = BoardLayout.FULL_HEADER_H + BoardLayout.FULL_COLHEAD_H
        assertNull(BoardLayout.rowAt(0f, false, 3))
        assertNull(BoardLayout.rowAt(top - 1f, false, 3))
        assertEquals(0, BoardLayout.rowAt(top, false, 3))
        assertEquals(0, BoardLayout.rowAt(top + BoardLayout.FULL_ROW_H - 0.5f, false, 3))
        assertEquals(2, BoardLayout.rowAt(top + 2 * BoardLayout.FULL_ROW_H + 1f, false, 3))
        assertNull(BoardLayout.rowAt(top + 3 * BoardLayout.FULL_ROW_H + 1f, false, 3))
    }

    @Test fun `ambient layout rows`() {
        val top = BoardLayout.AMB_HEADER_H + 8f
        assertNull(BoardLayout.rowAt(top - 1f, true, 2))
        assertEquals(0, BoardLayout.rowAt(top + 1f, true, 2))
        assertEquals(1, BoardLayout.rowAt(top + BoardLayout.AMB_ROW_H + 1f, true, 2))
        assertNull(BoardLayout.rowAt(top + 2 * BoardLayout.AMB_ROW_H + 1f, true, 2))
        assertNull(BoardLayout.rowAt(top + 1f, true, 0))
    }
}
