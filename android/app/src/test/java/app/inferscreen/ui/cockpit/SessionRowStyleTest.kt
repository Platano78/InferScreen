package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitSessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pi-versus-Claude row rules: which rows are pi, how a pi row's name reads
 *  once the chip beside it has said PI, and when the state line grows a
 *  provider. A Claude row must come out of all three exactly as it went in. */
class SessionRowStyleTest {

    private fun summary(
        id: String,
        name: String? = null,
        agent: String? = null,
        via: String? = null,
    ) = CockpitSessionSummary(
        id = id,
        name = name,
        state = "busy",
        lastActivityTs = 0L,
        tokensIn = 0L,
        tokensOut = 0L,
        context = null,
        pendingPermission = false,
        permissionMode = null,
        ended = false,
        agent = agent,
        via = via,
    )

    @Test
    fun `isPi reads the agent field and falls back to the id prefix`() {
        assertTrue(SessionRowStyle.isPi(summary(id = "a", agent = "pi")))
        assertTrue(SessionRowStyle.isPi(summary(id = "pi:b")))
        assertFalse(SessionRowStyle.isPi(summary(id = "abc")))
    }

    @Test
    fun `agentLabel is PI for a pi row and CLAUDE for every other`() {
        assertEquals("PI", SessionRowStyle.agentLabel(summary(id = "a", agent = "pi")))
        assertEquals("PI", SessionRowStyle.agentLabel(summary(id = "pi:b", agent = null)))
        assertEquals("CLAUDE", SessionRowStyle.agentLabel(summary(id = "c", agent = "claude")))
        assertEquals("CLAUDE", SessionRowStyle.agentLabel(summary(id = "abc", agent = null)))
    }

    @Test
    fun `displayName drops the pi prefix on a pi row and leaves a Claude name alone`() {
        assertEquals(
            "worker LoganModGarden",
            SessionRowStyle.displayName(summary(id = "pi:b", name = "pi worker LoganModGarden", agent = "pi")),
        )
        assertEquals(
            "pi still mine",
            SessionRowStyle.displayName(summary(id = "abc", name = "pi still mine")),
        )
        assertEquals("pi:b", SessionRowStyle.displayName(summary(id = "pi:b", name = null)))
        assertEquals("abc", SessionRowStyle.displayName(summary(id = "abc", name = null)))
    }

    @Test
    fun `stateLine adds the provider for a pi row and nothing else`() {
        assertEquals(
            "BUSY · MB-WORKER",
            SessionRowStyle.stateLine(summary(id = "pi:b", agent = "pi", via = "mb-worker"), "BUSY"),
        )
        assertEquals("BUSY", SessionRowStyle.stateLine(summary(id = "pi:b", agent = "pi", via = null), "BUSY"))
        assertEquals(
            "BUSY",
            SessionRowStyle.stateLine(summary(id = "abc", via = "mb-worker"), "BUSY"),
        )
    }
}