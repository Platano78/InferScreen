package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitSessionSummary
import org.junit.Assert.assertEquals
import org.junit.Test

private fun session(id: String, name: String?) = CockpitSessionSummary(
    id = id, name = name, state = null, lastActivityTs = null, tokensIn = null, tokensOut = null,
    context = null, pendingPermission = false, permissionMode = null, ended = false,
)

/** Idea 27 slice G3: `resolveAskSessionLabel`'s join against the sessions snapshot. */
class AskSessionLookupTest {

    @Test
    fun `matches by id and returns the session name`() {
        val sessions = listOf(session("s1", "my-session"), session("s2", "other"))
        assertEquals("my-session", resolveAskSessionLabel("s1", sessions))
    }

    @Test
    fun `no snapshot match falls back to the bare id`() {
        assertEquals("s9", resolveAskSessionLabel("s9", listOf(session("s1", "my-session"))))
    }

    @Test
    fun `empty snapshot falls back to the bare id`() {
        assertEquals("s1", resolveAskSessionLabel("s1", emptyList()))
    }

    @Test
    fun `null sessionId renders empty, never a crash`() {
        assertEquals("", resolveAskSessionLabel(null, listOf(session("s1", "my-session"))))
    }

    @Test
    fun `a matched session with a blank or null name still falls back to the id`() {
        assertEquals("s1", resolveAskSessionLabel("s1", listOf(session("s1", null))))
        assertEquals("s2", resolveAskSessionLabel("s2", listOf(session("s2", ""))))
    }
}
