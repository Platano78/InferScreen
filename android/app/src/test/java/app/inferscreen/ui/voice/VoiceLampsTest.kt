package app.inferscreen.ui.voice

import app.inferscreen.voice.PttState
import app.inferscreen.voice.RemoteTurn
import app.inferscreen.voice.WakeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the faceplate shows for each controller state. Gated here because provoking all seven
 *  states at the wall costs a fleet outage and a denied permission, and because a lamp that
 *  quietly stopped tracking a state would look exactly like a lamp that was simply off. */
class VoiceLampsTest {

    @Test
    fun `each running state lights exactly one lamp`() {
        val single = listOf(
            PttState.IDLE, PttState.LISTENING, PttState.SENDING_EOT,
            PttState.WAITING, PttState.SPEAKING, PttState.ERROR,
        )
        for (state in single) {
            val bank = VoiceLamps.bankFor(state)
            val lit = listOf(bank.idle, bank.listen, bank.think, bank.speak).count { it != LampState.OFF }
            assertEquals("state $state", 1, lit)
        }
    }

    @Test
    fun `the lamps follow the state machine's own transitions`() {
        assertEquals(LampState.LIT, VoiceLamps.bankFor(PttState.IDLE).idle)
        assertEquals(LampState.LIT, VoiceLamps.bankFor(PttState.LISTENING).listen)
        assertEquals(LampState.LIT, VoiceLamps.bankFor(PttState.SENDING_EOT).think)
        assertEquals(LampState.LIT, VoiceLamps.bankFor(PttState.WAITING).think)
        assertEquals(LampState.LIT, VoiceLamps.bankFor(PttState.SPEAKING).speak)
    }

    @Test
    fun `SENDING_EOT and WAITING are one lamp -- they are one moment to a person at the wall`() {
        assertEquals(VoiceLamps.bankFor(PttState.SENDING_EOT), VoiceLamps.bankFor(PttState.WAITING))
    }

    @Test
    fun `UNCONFIGURED lights nothing and ERROR does not -- the two are never confusable`() {
        val unconfigured = VoiceLamps.bankFor(PttState.UNCONFIGURED)
        assertEquals(LampState.OFF, unconfigured.idle)
        assertEquals(LampState.FAULT, VoiceLamps.bankFor(PttState.ERROR).idle)
    }

    @Test
    fun `ERROR renders in the fault variant of the accent, not a second colour family`() {
        assertEquals(LampState.FAULT, VoiceLamps.bankFor(PttState.ERROR).idle)
        assertTrue(VoiceLamps.tagIsFault(PttState.ERROR))
        assertFalse(VoiceLamps.tagIsFault(PttState.IDLE))
    }

    @Test
    fun `the state tag carries the controller's own reason on ERROR`() {
        // The 20s WAITING timeout's "NO RESPONSE" is the only report the wall gets of a fleet
        // that stopped answering; a generic word in its place would throw that away.
        assertEquals("NO RESPONSE", VoiceLamps.stateTag(PttState.ERROR, "NO RESPONSE"))
        assertEquals("MIC PERMISSION DENIED", VoiceLamps.stateTag(PttState.ERROR, "mic permission denied"))
        assertEquals("FAULT", VoiceLamps.stateTag(PttState.ERROR, null))
    }

    @Test
    fun `the state tag uses the reference's own vocabulary`() {
        assertEquals("STANDBY", VoiceLamps.stateTag(PttState.IDLE, null))
        assertEquals("NO LINK", VoiceLamps.stateTag(PttState.UNCONFIGURED, null))
        assertEquals("LISTEN", VoiceLamps.stateTag(PttState.LISTENING, null))
        assertEquals("THINK", VoiceLamps.stateTag(PttState.WAITING, null))
        assertEquals("SPEAK", VoiceLamps.stateTag(PttState.SPEAKING, null))
    }

    @Test
    fun `ARM is unavailable exactly when there is no channel to arm`() {
        assertFalse(VoiceLamps.armAvailable(PttState.UNCONFIGURED))
        for (state in PttState.values().filter { it != PttState.UNCONFIGURED }) {
            assertTrue("state $state", VoiceLamps.armAvailable(state))
        }
    }

    // ---- armed-but-asleep: a real state, not a flavour of STANDBY -------------------------

    @Test
    fun `armed and asleep prints the phrase, not a generic word`() {
        // The owner is standing in front of an instrument listening for one specific thing and
        // cannot know what it is otherwise (index.html:6456, `zzz -- say "..." to wake`).
        assertEquals(
            "SAY \"HEY JARVIS\"",
            VoiceLamps.stateTag(PttState.LISTENING, null, WakeState.ASLEEP, "hey jarvis"),
        )
    }

    @Test
    fun `an asleep gate that named no phrase still says what to do`() {
        assertEquals(
            "SAY \"THE WAKE WORD\"",
            VoiceLamps.stateTag(PttState.LISTENING, null, WakeState.ASLEEP, null),
        )
    }

    @Test
    fun `the arm that has not been answered yet reads ARMING, never STANDBY`() {
        assertEquals("ARMING", VoiceLamps.stateTag(PttState.IDLE, null, WakeState.PENDING, null))
    }

    @Test
    fun `asleep does not read as LISTEN -- the panel is not hearing speech`() {
        val bank = VoiceLamps.bankFor(PttState.LISTENING, WakeState.ASLEEP)
        assertEquals(LampState.OFF, bank.listen)
        assertEquals(LampState.LIT, bank.idle)
    }

    @Test
    fun `awake is the ordinary projection again -- the turn is real from here`() {
        assertEquals(
            VoiceLamps.bankFor(PttState.LISTENING),
            VoiceLamps.bankFor(PttState.LISTENING, WakeState.AWAKE),
        )
        assertEquals("LISTEN", VoiceLamps.stateTag(PttState.LISTENING, null, WakeState.AWAKE, "hey jarvis"))
        assertEquals("SPEAK", VoiceLamps.stateTag(PttState.SPEAKING, null, WakeState.AWAKE, "hey jarvis"))
    }

    @Test
    fun `a fault outranks the wake prompt -- the switch cannot do what it would be showing`() {
        assertEquals("MIC UNAVAILABLE", VoiceLamps.stateTag(PttState.ERROR, "MIC UNAVAILABLE", WakeState.ASLEEP, "hey jarvis"))
        assertEquals(LampState.FAULT, VoiceLamps.bankFor(PttState.ERROR, WakeState.ASLEEP).idle)
        assertEquals("NO LINK", VoiceLamps.stateTag(PttState.UNCONFIGURED, null, WakeState.PENDING, null))
    }

    @Test
    fun `a pathological phrase cannot run under the readouts either side of the tag`() {
        val tag = VoiceLamps.stateTag(PttState.LISTENING, null, WakeState.ASLEEP, "a".repeat(200))
        assertTrue(tag.length <= 24)
    }

    // ---- remote turn precedence -- exhaustive, per the four rules in the slice's spec -----
    // 1. a LOCAL turn outranks remote.
    // 2. ERROR and UNCONFIGURED outrank remote.
    // 3. remote outranks BOTH resting projections: ordinary IDLE/STANDBY, and armed-asleep.
    // 4. remote NONE changes nothing -- every case above this block already covers it implicitly
    //    (the default argument), so it is not repeated per-state here.

    @Test
    fun `remote lights the matching lamp while the panel is resting IDLE`() {
        assertEquals(
            LampBank(LampState.OFF, LampState.LIT, LampState.OFF, LampState.OFF),
            VoiceLamps.bankFor(PttState.IDLE, remote = RemoteTurn.LISTENING),
        )
        assertEquals(
            LampBank(LampState.OFF, LampState.OFF, LampState.LIT, LampState.OFF),
            VoiceLamps.bankFor(PttState.IDLE, remote = RemoteTurn.THINKING),
        )
        assertEquals(
            LampBank(LampState.OFF, LampState.OFF, LampState.OFF, LampState.LIT),
            VoiceLamps.bankFor(PttState.IDLE, remote = RemoteTurn.REPLYING),
        )
        assertEquals("LISTEN - REMOTE", VoiceLamps.stateTag(PttState.IDLE, null, remote = RemoteTurn.LISTENING))
        assertEquals("THINK - REMOTE", VoiceLamps.stateTag(PttState.IDLE, null, remote = RemoteTurn.THINKING))
        assertEquals("SPEAK - REMOTE", VoiceLamps.stateTag(PttState.IDLE, null, remote = RemoteTurn.REPLYING))
    }

    @Test
    fun `remote lights the matching lamp while armed and asleep -- it outranks that resting projection too`() {
        assertEquals(
            LampBank(LampState.OFF, LampState.OFF, LampState.LIT, LampState.OFF),
            VoiceLamps.bankFor(PttState.LISTENING, WakeState.ASLEEP, RemoteTurn.THINKING),
        )
        assertEquals(
            "THINK - REMOTE",
            VoiceLamps.stateTag(PttState.LISTENING, null, WakeState.ASLEEP, "hey jarvis", RemoteTurn.THINKING),
        )
    }

    @Test
    fun `a LOCAL turn outranks remote -- this panel's own turn is what shows`() {
        for (state in listOf(PttState.LISTENING, PttState.SENDING_EOT, PttState.WAITING, PttState.SPEAKING)) {
            assertEquals(
                "state $state",
                VoiceLamps.bankFor(state),
                VoiceLamps.bankFor(state, remote = RemoteTurn.REPLYING),
            )
            assertEquals(
                "state $state",
                VoiceLamps.stateTag(state, null),
                VoiceLamps.stateTag(state, null, remote = RemoteTurn.REPLYING),
            )
        }
    }

    @Test
    fun `ERROR and UNCONFIGURED outrank remote -- the switch cannot do what it would be showing`() {
        assertEquals(
            VoiceLamps.bankFor(PttState.ERROR),
            VoiceLamps.bankFor(PttState.ERROR, remote = RemoteTurn.LISTENING),
        )
        assertEquals(
            VoiceLamps.bankFor(PttState.UNCONFIGURED),
            VoiceLamps.bankFor(PttState.UNCONFIGURED, remote = RemoteTurn.LISTENING),
        )
        assertEquals(
            "NO RESPONSE",
            VoiceLamps.stateTag(PttState.ERROR, "NO RESPONSE", remote = RemoteTurn.REPLYING),
        )
        assertEquals(
            "NO LINK",
            VoiceLamps.stateTag(PttState.UNCONFIGURED, null, remote = RemoteTurn.REPLYING),
        )
    }

    @Test
    fun `remote NONE changes nothing -- the ordinary projection is unaffected`() {
        for (state in PttState.values()) {
            assertEquals("state $state", VoiceLamps.bankFor(state), VoiceLamps.bankFor(state, remote = RemoteTurn.NONE))
            assertEquals(
                "state $state",
                VoiceLamps.stateTag(state, "X"),
                VoiceLamps.stateTag(state, "X", remote = RemoteTurn.NONE),
            )
        }
    }
}
