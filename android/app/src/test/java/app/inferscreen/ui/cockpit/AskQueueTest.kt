package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitPermissionAsk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun ask(id: String, sessionId: String = "s1") = CockpitPermissionAsk(
    requestId = id, sessionId = sessionId, tool = "Bash", summary = "rm -rf tmp", createdTs = 0, timeoutMs = 595000,
)

class AskQueueTest {

    @Test
    fun `empty queue -- no current, zero size`() {
        val q = AskQueue()
        assertNull(q.current)
        assertEquals(0, q.size)
    }

    @Test
    fun `FIFO -- current is always the oldest add`() {
        val q = AskQueue()
        q.add(ask("a"))
        q.add(ask("b"))
        q.add(ask("c"))
        assertEquals("a", q.current?.requestId)
        assertEquals(3, q.size)
    }

    @Test
    fun `duplicate add for an already-queued id does not requeue or double-count`() {
        val q = AskQueue()
        q.add(ask("a"))
        q.add(ask("b"))
        q.add(ask("a"))
        assertEquals(2, q.size)
        assertEquals("a", q.current?.requestId)
    }

    @Test
    fun `remove at the head advances current to the next oldest -- reports wasHead=true`() {
        val q = AskQueue()
        q.add(ask("a"))
        q.add(ask("b"))
        assertEquals(true, q.remove("a"))
        assertEquals("b", q.current?.requestId)
        assertEquals(1, q.size)
    }

    @Test
    fun `mid-queue resolve -- removes without disturbing the head, reports wasHead=false`() {
        val q = AskQueue()
        q.add(ask("a"))
        q.add(ask("b"))
        q.add(ask("c"))
        assertEquals(false, q.remove("b"))
        assertEquals("a", q.current?.requestId)
        assertEquals(2, q.size)
    }

    @Test
    fun `remove of an id never queued returns null and changes nothing`() {
        val q = AskQueue()
        q.add(ask("a"))
        assertNull(q.remove("does-not-exist"))
        assertEquals(1, q.size)
        assertEquals("a", q.current?.requestId)
    }

    @Test
    fun `removing the only entry empties the queue`() {
        val q = AskQueue()
        q.add(ask("a"))
        assertTrue(q.remove("a")!!)
        assertNull(q.current)
        assertEquals(0, q.size)
    }

    @Test
    fun `removing everything then adding again still works -- no stuck state`() {
        val q = AskQueue()
        q.add(ask("a"))
        q.remove("a")
        q.add(ask("b"))
        assertEquals("b", q.current?.requestId)
        assertEquals(1, q.size)
        assertNull(q.remove("a")) // already removed once above -- a repeat remove is a no-op
    }

    @Test
    fun `forSession -- finds an ask anywhere in the queue by sessionId, not just the head`() {
        val q = AskQueue()
        q.add(ask("a", sessionId = "s1"))
        q.add(ask("b", sessionId = "s2"))
        assertEquals("b", q.forSession("s2")?.requestId)
    }

    @Test
    fun `forSession -- no match for an unqueued sessionId`() {
        val q = AskQueue()
        q.add(ask("a", sessionId = "s1"))
        assertNull(q.forSession("s9"))
    }
}
