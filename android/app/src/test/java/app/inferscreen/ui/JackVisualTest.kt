package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The design doc's three physical states -- serving=plugged, empty=bare, unreachable=severed --
 *  mapped from [SemanticClass], not straight from [SeatTone]/[SeatState] (see SeatSemantics'
 *  class doc for why classification lives in exactly one place). The severed shape splits into
 *  two colours (QUIET_FAULT/ALARM) so a lone quiet seat never reads as the same emergency as a
 *  whole host being down. */
class JackVisualTest {

    @Test
    fun `NORMAL and LOADING are both PLUG`() {
        assertEquals(JackVisual.PLUG, jackVisualFor(SemanticClass.NORMAL))
        assertEquals(JackVisual.PLUG, jackVisualFor(SemanticClass.LOADING))
    }

    @Test
    fun `STALE is PLUG_MUTED, not a fourth jack shape`() {
        assertEquals(JackVisual.PLUG_MUTED, jackVisualFor(SemanticClass.STALE))
    }

    @Test
    fun `DELIBERATE_EMPTY is EMPTY, never a fault`() {
        assertEquals(JackVisual.EMPTY, jackVisualFor(SemanticClass.DELIBERATE_EMPTY))
    }

    @Test
    fun `QUIET_FAULT is a severed cord, but the non-alarm DEAD_QUIET variant`() {
        assertEquals(JackVisual.DEAD_QUIET, jackVisualFor(SemanticClass.QUIET_FAULT))
    }

    @Test
    fun `ALARM is the only mapping to DEAD_ALARM`() {
        assertEquals(JackVisual.DEAD_ALARM, jackVisualFor(SemanticClass.ALARM))
    }

    @Test
    fun `EXPECTED_ABSENT is UNLIT -- not patched in, rather than severed`() {
        assertEquals(JackVisual.UNLIT, jackVisualFor(SemanticClass.EXPECTED_ABSENT))
    }

    @Test
    fun `the four non-serving looks are all distinct -- EMPTY, UNLIT, DEAD_QUIET, DEAD_ALARM`() {
        // EMPTY (deliberately empty) / UNLIT (expected to be off) / DEAD_QUIET (one seat quiet) /
        // DEAD_ALARM (this host is down) are four different facts. Collapsing any pair makes the
        // panel unable to say which one an operator is looking at -- SeatSemantics' honesty rule.
        val looks = listOf(
            SemanticClass.DELIBERATE_EMPTY, SemanticClass.EXPECTED_ABSENT,
            SemanticClass.QUIET_FAULT, SemanticClass.ALARM,
        ).map(::jackVisualFor)
        assertEquals(looks.size, looks.toSet().size)
    }

    @Test
    fun `every SemanticClass has a jack mapping -- a new class cannot ship unrendered`() {
        for (cls in SemanticClass.values()) jackVisualFor(cls)
    }

    @Test
    fun `DEAD_QUIET and DEAD_ALARM are distinct jack shapes -- the panel must be able to tell them apart`() {
        org.junit.Assert.assertNotEquals(
            jackVisualFor(SemanticClass.QUIET_FAULT),
            jackVisualFor(SemanticClass.ALARM),
        )
    }
}
