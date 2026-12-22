package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The three invariants from the owner's review of this slice (2026-08-27), asserted directly
 *  so two presenters CANNOT disagree about meaning, rather than relying on them happening to
 *  agree -- the same move PanelThemeContrastTest already makes for contrast + distinctness. */
class SeatSemanticsTest {

    @Test
    fun `per-seat UNREACHABLE is not in the alarm family`() {
        val seatClass = SeatSemantics.seatClass(SeatTone.UNREACHABLE)
        assertFalse(SeatSemantics.isAlarm(seatClass))
        // Still reachable host -- must stay non-alarm after escalation too.
        assertFalse(SeatSemantics.isAlarm(SeatSemantics.escalate(seatClass, hostReachable = true, hostRole = "primary")))
    }

    @Test
    fun `UNKNOWN never shares a visual with DELIBERATE_EMPTY`() {
        val unknownClass = SeatSemantics.seatClass(SeatTone.UNKNOWN)
        assertNotEquals(SemanticClass.DELIBERATE_EMPTY, unknownClass)
        assertFalse(SeatSemantics.isDeliberateEmpty(unknownClass))
        assertNotEquals(
            jackVisualFor(unknownClass),
            jackVisualFor(SeatSemantics.seatClass(SeatTone.NEUTRAL)),
        )
    }

    @Test
    fun `host-level unreachable IS alarm -- a QUIET_FAULT seat escalates when its host is down`() {
        val seatClass = SeatSemantics.seatClass(SeatTone.UNREACHABLE)
        assertTrue(SeatSemantics.isAlarm(SeatSemantics.escalate(seatClass, hostReachable = false, hostRole = "primary")))
    }

    @Test
    fun `NORMAL, STALE, LOADING and DELIBERATE_EMPTY never escalate to ALARM, even on a down host`() {
        val nonFaultTones = listOf(SeatTone.NORMAL, SeatTone.STALE, SeatTone.LOADING, SeatTone.NEUTRAL)
        for (tone in nonFaultTones) {
            val escalated = SeatSemantics.escalate(SeatSemantics.seatClass(tone), hostReachable = false, hostRole = "primary")
            assertFalse("$tone escalated to ALARM on a down host", SeatSemantics.isAlarm(escalated))
        }
    }

    @Test
    fun `UNREACHABLE and UNKNOWN classify identically -- mirrors HostColumnBinder's shipped precedent`() {
        assertEquals(SeatSemantics.seatClass(SeatTone.UNREACHABLE), SeatSemantics.seatClass(SeatTone.UNKNOWN))
    }

    // ---- owner ruling 2026-08-30: a bench host's absence is EXPECTED, not an alarm -------------

    @Test
    fun `bench + unreachable + QUIET_FAULT seat is EXPECTED_ABSENT, and that is NOT an alarm`() {
        val seatClass = SeatSemantics.seatClass(SeatTone.UNREACHABLE)
        val escalated = SeatSemantics.escalate(seatClass, hostReachable = false, hostRole = "bench")
        assertEquals(SemanticClass.EXPECTED_ABSENT, escalated)
        assertFalse(SeatSemantics.isAlarm(escalated))
    }

    @Test
    fun `lifeline + unreachable STILL alarms -- only bench is expected-absent`() {
        // The regression that matters most: the exception is one ROLE, not "any host that's down".
        for (role in listOf("lifeline", "primary", "agent-host", "benchmark", "workbench")) {
            val escalated = SeatSemantics.escalate(SeatSemantics.seatClass(SeatTone.UNREACHABLE), hostReachable = false, hostRole = role)
            assertTrue("role '$role' stopped alarming", SeatSemantics.isAlarm(escalated))
            assertEquals(SeatSemantics.HostNameClass.ALARM, SeatSemantics.hostNameClass(hostReachable = false, hostRole = role))
        }
    }

    @Test
    fun `an unknown or absent role fails SAFE -- it alarms, it is never silenced`() {
        for (role in listOf(null, "", "   ", "unknown", "BENCHED")) {
            assertFalse("role '$role' was treated as expected-absent", SeatSemantics.isExpectedAbsentRole(role))
            assertTrue(SeatSemantics.isAlarm(SeatSemantics.escalate(SeatSemantics.seatClass(SeatTone.UNREACHABLE), hostReachable = false, hostRole = role)))
        }
    }

    @Test
    fun `role matching is case-insensitive -- the role is producer text, not a client enum`() {
        for (role in listOf("bench", "BENCH", "Bench", " bench ")) {
            assertTrue("role '$role' was not recognised", SeatSemantics.isExpectedAbsentRole(role))
        }
    }

    @Test
    fun `a REACHABLE bench host classifies completely normally -- only its ABSENCE is unremarkable`() {
        for (tone in SeatTone.values()) {
            val escalated = SeatSemantics.escalate(SeatSemantics.seatClass(tone), hostReachable = true, hostRole = "bench")
            assertEquals("$tone changed on a reachable bench host", SeatSemantics.seatClass(tone), escalated)
            assertNotEquals(SemanticClass.EXPECTED_ABSENT, escalated)
        }
        assertEquals(SeatSemantics.HostNameClass.PRESENT, SeatSemantics.hostNameClass(hostReachable = true, hostRole = "bench"))
    }

    @Test
    fun `only QUIET_FAULT becomes EXPECTED_ABSENT -- an empty seat on a bench host stays empty`() {
        for (tone in listOf(SeatTone.NORMAL, SeatTone.STALE, SeatTone.LOADING, SeatTone.NEUTRAL)) {
            val escalated = SeatSemantics.escalate(SeatSemantics.seatClass(tone), hostReachable = false, hostRole = "bench")
            assertEquals("$tone was rewritten on a down bench host", SeatSemantics.seatClass(tone), escalated)
        }
    }

    @Test
    fun `EXPECTED_ABSENT is UNLIT, and UNLIT is neither EMPTY nor a severed cord`() {
        assertEquals(JackVisual.UNLIT, jackVisualFor(SemanticClass.EXPECTED_ABSENT))
        // isDeliberateEmpty's honesty rule: a cannot-reach must never look deliberately empty.
        assertFalse(SeatSemantics.isDeliberateEmpty(SemanticClass.EXPECTED_ABSENT))
        assertNotEquals(jackVisualFor(SemanticClass.DELIBERATE_EMPTY), jackVisualFor(SemanticClass.EXPECTED_ABSENT))
        assertNotEquals(jackVisualFor(SemanticClass.QUIET_FAULT), jackVisualFor(SemanticClass.EXPECTED_ABSENT))
        assertNotEquals(jackVisualFor(SemanticClass.ALARM), jackVisualFor(SemanticClass.EXPECTED_ABSENT))
    }

    @Test
    fun `hostNameClass gives the bench host the quiet middle register, never the alarm one`() {
        assertEquals(SeatSemantics.HostNameClass.EXPECTED_ABSENT, SeatSemantics.hostNameClass(hostReachable = false, hostRole = "bench"))
    }

    @Test
    fun `Classic's own per-seat colours never use the alarm pair for UNREACHABLE or UNKNOWN`() {
        // Cross-presenter guard, not a Classic behaviour change: locks the invariant this whole
        // slice exists to fix, against the OTHER presenter, without touching HostColumnBinder.
        for (theme in listOf(PanelTheme.ORIGINAL, PanelTheme.BANTAM, PanelTheme.BLUEPRINT, PanelTheme.DAYLIGHT)) {
            val alarmPair = theme.oxide to theme.oxideLit
            assertNotEquals(alarmPair, HostColumnBinder.toneColors(theme, SeatTone.UNREACHABLE))
            assertNotEquals(alarmPair, HostColumnBinder.toneColors(theme, SeatTone.UNKNOWN))
        }
    }
}
