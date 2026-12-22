package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.DeviceInfoProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Idea 27 slice G5: `ComposeLogic` -- the pure pieces behind DeckSurfaceView's COMPOSE
 *  section, ported from `ComposePage.tsx`. */
class ComposeLogicTest {

    private fun model(key: String, present: Boolean = true, defaultCtx: Long? = 32768) =
        DeviceInfoProtocol.ComposeModel(key = key, klass = "instruct", present = present, defaultCtx = defaultCtx)

    @Test
    fun `noticeFor -- null or unconfigured compose is NOT CONFIGURED`() {
        assertEquals("NOT CONFIGURED", ComposeLogic.noticeFor(null)?.title)
        assertEquals(
            "NOT CONFIGURED",
            ComposeLogic.noticeFor(DeviceInfoProtocol.ComposeState(configured = false, roster = null, rosterError = null, lastResult = null))?.title,
        )
    }

    @Test
    fun `noticeFor -- configured with a null roster is NO ROSTER`() {
        val notice = ComposeLogic.noticeFor(DeviceInfoProtocol.ComposeState(configured = true, roster = null, rosterError = "timeout", lastResult = null))
        assertEquals("NO ROSTER", notice?.title)
        assertEquals("timeout", notice?.detail)
    }

    @Test
    fun `noticeFor -- configured with a roster is ready, no notice`() {
        assertNull(ComposeLogic.noticeFor(DeviceInfoProtocol.ComposeState(configured = true, roster = emptyList(), rosterError = null, lastResult = null)))
    }

    @Test
    fun `toggleSelection -- adds and removes by key`() {
        assertEquals(listOf("a"), ComposeLogic.toggleSelection(emptyList(), "a"))
        assertEquals(emptyList<String>(), ComposeLogic.toggleSelection(listOf("a"), "a"))
        assertEquals(listOf("a", "b"), ComposeLogic.toggleSelection(listOf("a"), "b"))
    }

    @Test
    fun `toggleSelection -- caps at PORTS-size, dropping the oldest`() {
        val full = listOf("a", "b", "c", "d")
        assertEquals(listOf("a", "b", "c", "d"), ComposeLogic.toggleSelection(full, "e"))
        assertEquals(4, ComposeLogic.PORTS.size)
    }

    @Test
    fun `portLabel -- selected shows the assigned port, present shows blank, absent shows ABSENT`() {
        assertEquals(":8081", ComposeLogic.portLabel(0, present = true))
        assertEquals(":8080", ComposeLogic.portLabel(3, present = true))
        assertEquals("", ComposeLogic.portLabel(null, present = true))
        assertEquals("ABSENT", ComposeLogic.portLabel(null, present = false))
    }

    @Test
    fun `resultTone -- ok, refused, and everything else`() {
        assertEquals(ComposeLogic.ResultTone.OK, ComposeLogic.resultTone("ok"))
        assertEquals(ComposeLogic.ResultTone.REFUSED, ComposeLogic.resultTone("refused"))
        assertEquals(ComposeLogic.ResultTone.OTHER, ComposeLogic.resultTone("gate-failure"))
        assertEquals(ComposeLogic.ResultTone.OTHER, ComposeLogic.resultTone("transport"))
        assertEquals(ComposeLogic.ResultTone.OTHER, ComposeLogic.resultTone(null))
    }

    @Test
    fun `buildSelection -- assigns ports by order and looks up ctx from the roster`() {
        val roster = listOf(model("chat", defaultCtx = 16384), model("prod", defaultCtx = 32768))
        val entries = ComposeLogic.buildSelection(listOf("chat", "prod"), roster)
        assertEquals(listOf(ComposeLogic.SelectionEntry(8081, "chat", 16384), ComposeLogic.SelectionEntry(8082, "prod", 32768)), entries)
    }

    @Test
    fun `buildSelection -- a key the roster no longer has defaults ctx to 0`() {
        val entries = ComposeLogic.buildSelection(listOf("gone"), emptyList())
        assertEquals(0L, entries[0].ctx)
    }
}
