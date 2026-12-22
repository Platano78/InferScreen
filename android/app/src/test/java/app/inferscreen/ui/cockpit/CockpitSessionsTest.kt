package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.CockpitSessionSummary
import app.inferscreen.net.cockpit.CockpitSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun session(
    id: String,
    state: String? = "idle",
    lastActivityTs: Long? = null,
    startedTs: Long? = null,
) = CockpitSessionSummary(
    id = id,
    name = id,
    state = state,
    lastActivityTs = lastActivityTs,
    tokensIn = null,
    tokensOut = null,
    context = null,
    pendingPermission = false,
    permissionMode = null,
    ended = false,
    startedTs = startedTs,
)

private const val NOW = 1_000_000_000L
private const val H2 = 2 * 60 * 60 * 1000L

class CockpitSessionsTest {

    @Test
    fun `sessionsNeedAttention -- true when stats-attention is positive`() {
        val snap = CockpitSnapshot(sessions = emptyList(), activeCount = 3, attentionCount = 1, serverNowMs = null, tzOffsetMin = null)
        assertTrue(sessionsNeedAttention(snap))
    }

    @Test
    fun `sessionsNeedAttention -- false when stats-attention is zero`() {
        val snap = CockpitSnapshot(sessions = listOf(session("a")), activeCount = 1, attentionCount = 0, serverNowMs = null, tzOffsetMin = null)
        assertFalse(sessionsNeedAttention(snap))
    }

    @Test
    fun `sessionsNeedAttention -- falls back to scanning session state when stats is absent`() {
        val snap = CockpitSnapshot(
            sessions = listOf(session("a", state = "busy"), session("b", state = "attention")),
            activeCount = null,
            attentionCount = null,
            serverNowMs = null,
            tzOffsetMin = null,
        )
        assertTrue(sessionsNeedAttention(snap))
    }

    @Test
    fun `sessionsNeedAttention -- no attention sessions and no stats -- false`() {
        val snap = CockpitSnapshot(sessions = listOf(session("a", state = "idle")), activeCount = null, attentionCount = null, serverNowMs = null, tzOffsetMin = null)
        assertFalse(sessionsNeedAttention(snap))
    }

    // Idea 27, slice I: sessionsAttentionCount must agree with sessionsNeedAttention on exactly
    // the same terms -- a count and a boolean reading of the same rule, never two rules.

    @Test
    fun `sessionsAttentionCount -- attentionCount set agrees with sessionsNeedAttention`() {
        val snap = CockpitSnapshot(sessions = emptyList(), activeCount = 3, attentionCount = 2, serverNowMs = null, tzOffsetMin = null)
        assertEquals(2, sessionsAttentionCount(snap))
        assertEquals(sessionsAttentionCount(snap) > 0, sessionsNeedAttention(snap))
    }

    @Test
    fun `sessionsAttentionCount -- attentionCount null falls back to counting attention states`() {
        val snap = CockpitSnapshot(
            sessions = listOf(session("a", state = "busy"), session("b", state = "attention"), session("c", state = "attention")),
            activeCount = null,
            attentionCount = null,
            serverNowMs = null,
            tzOffsetMin = null,
        )
        assertEquals(2, sessionsAttentionCount(snap))
        assertEquals(sessionsAttentionCount(snap) > 0, sessionsNeedAttention(snap))
    }

    @Test
    fun `sessionsAttentionCount -- neither attentionCount nor attention states -- zero`() {
        val snap = CockpitSnapshot(sessions = listOf(session("a", state = "idle")), activeCount = null, attentionCount = null, serverNowMs = null, tzOffsetMin = null)
        assertEquals(0, sessionsAttentionCount(snap))
        assertEquals(sessionsAttentionCount(snap) > 0, sessionsNeedAttention(snap))
    }

    @Test
    fun `orderSessionsForCockpit -- attention sessions sort before everything else`() {
        val busy = session("busy", state = "busy", lastActivityTs = NOW - 100)
        val attention = session("attention", state = "attention", lastActivityTs = NOW - 500)
        val ordered = orderSessionsForCockpit(listOf(busy, attention), NOW)
        assertEquals(listOf("attention", "busy"), ordered.map { it.id })
    }

    @Test
    fun `orderSessionsForCockpit -- within a group, most-recent activity first`() {
        val old = session("old", state = "idle", lastActivityTs = NOW - 900)
        val recent = session("recent", state = "idle", lastActivityTs = NOW - 100)
        val ordered = orderSessionsForCockpit(listOf(old, recent), NOW)
        assertEquals(listOf("recent", "old"), ordered.map { it.id })
    }

    @Test
    fun `orderSessionsForCockpit -- a null lastActivityTs sorts last in its group`() {
        val known = session("known", state = "idle", lastActivityTs = NOW - 100)
        val unknown = session("unknown", state = "idle", lastActivityTs = null)
        val ordered = orderSessionsForCockpit(listOf(unknown, known), NOW)
        assertEquals(listOf("known", "unknown"), ordered.map { it.id })
    }

    @Test
    fun `cockpitAgeLabel -- under a minute renders seconds`() {
        assertEquals("5s ago", cockpitAgeLabel(tsMs = 0, nowMs = 5_000))
    }

    @Test
    fun `cockpitAgeLabel -- under an hour renders minutes`() {
        assertEquals("2m ago", cockpitAgeLabel(tsMs = 0, nowMs = 130_000))
    }

    @Test
    fun `cockpitAgeLabel -- an hour or more renders hours`() {
        assertEquals("3h ago", cockpitAgeLabel(tsMs = 0, nowMs = 3 * 3_600_000L + 100_000))
    }

    @Test
    fun `cockpitAgeLabel -- null timestamp degrades to a placeholder`() {
        assertEquals("--", cockpitAgeLabel(tsMs = null, nowMs = 5_000))
    }

    @Test
    fun `order -- mixed states, startedTs present and absent`() {
        val ordered = orderSessionsForCockpit(
            listOf(
                session("idle-new", "idle", NOW - 1_000),
                session("busy-late", "busy", NOW - 10, startedTs = NOW - 5_000),
                session("dormant", "idle", NOW - H2 - 60_000),
                session("busy-early", "busy", NOW - 20, startedTs = NOW - 9_000),
                session("busy-nostart", "busy", NOW - 7_000),
                session("attn-old", "attention", NOW - 8_000),
                session("attn-new", "attention", NOW - 100),
                session("idle-old", "idle", NOW - 60_000),
            ),
            NOW,
        )
        // attention newest first; busy by startedTs asc with null falling back to lastActivityTs
        // (NOW-7000 sits between the two startedTs); idle by recency; dormant last.
        assertEquals(
            listOf("attn-new", "attn-old", "busy-early", "busy-nostart", "busy-late", "idle-new", "idle-old", "dormant"),
            ordered.map { it.id },
        )
    }

    @Test
    fun `order -- a busy row's activity changing does not move it`() {
        fun list(aTs: Long) = listOf(
            session("a", "busy", aTs, startedTs = NOW - 9_000),
            session("b", "busy", NOW - 50, startedTs = NOW - 5_000),
            session("c", "busy", NOW - 80, startedTs = NOW - 1_000),
        )
        val before = orderSessionsForCockpit(list(NOW - 4_000), NOW).map { it.id }
        val after = orderSessionsForCockpit(list(NOW), NOW).map { it.id }
        assertEquals(listOf("a", "b", "c"), before)
        assertEquals(before, after)
    }

    @Test
    fun `dormant -- threshold at 2h plus or minus a minute`() {
        assertFalse(isDormant(session("x", "idle", NOW - H2 + 60_000), NOW))
        assertTrue(isDormant(session("x", "idle", NOW - H2 - 60_000), NOW))
    }

    @Test
    fun `dormant -- only idle rows with a known timestamp`() {
        val old = NOW - H2 - 60_000
        assertFalse(isDormant(session("x", "busy", old), NOW))
        assertFalse(isDormant(session("x", "attention", old), NOW))
        assertFalse(isDormant(session("x", "celebrate", old), NOW))
        assertFalse(isDormant(session("x", "idle", null), NOW))
        assertTrue(isDormant(session("x", null, old), NOW))
    }
}
