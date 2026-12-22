package app.inferscreen.ui.voice

import app.inferscreen.voice.PttState
import app.inferscreen.voice.RemoteTurn
import app.inferscreen.voice.WakeState

/** How one panel-mount lamp is rendered. [FAULT] is `--amber-deep`, the design language's own
 *  "red-zone / fault variant of the accent" -- it is not a second accent family, which is why
 *  the single-accent rule survives having a fault state at all. */
enum class LampState { OFF, LIT, FAULT }

/** The four lamps printed on the faceplate, in the order they are printed. */
data class LampBank(
    val idle: LampState,
    val listen: LampState,
    val think: LampState,
    val speak: LampState,
)

/** The faceplate's readouts, derived from [PttState] and nothing else.
 *
 *  There is exactly one voice state machine in this app ([app.inferscreen.voice.
 *  PushToTalkController]) and this file does not add a second: it is a projection of that
 *  machine's state onto four lamps and a printed tag, with no state of its own to fall out of
 *  step with it. Pure, so what the wall shows for a given controller state is decidable from a
 *  JVM test rather than by provoking each state at the panel. */
object VoiceLamps {

    /** Which lamps are lit for [state].
     *
     *  ERROR lights the IDLE lamp in [LampState.FAULT] rather than lighting nothing. Lighting
     *  nothing is what UNCONFIGURED already means, and the two states are not the same thing:
     *  "there is no voice URL" and "the turn failed" have different answers. The instrument is
     *  at rest either way, so the lamp that says at-rest is the one that carries the fault
     *  colour, and the printed tag beside it carries the reason.
     *
     *  [remote] is another surface's live turn on the SAME shared conversation ([RemoteTurn],
     *  projected exactly as [WakeState] already is -- see the class doc). Precedence, highest
     *  first: a fault or an unconfigured channel outranks remote (the switch cannot do what it
     *  would be showing, same rule [wakeOverlays] already follows); a LOCAL turn outranks remote
     *  (this panel's own turn is always the more urgent thing to show); remote outranks BOTH
     *  resting projections -- ordinary IDLE/STANDBY and armed-but-asleep alike -- because "a
     *  conversation is live" is more news at a wall than "standby", and a lamp bank stuck on
     *  IDLE during a live conversation elsewhere is the defect this parameter exists to fix. */
    fun bankFor(state: PttState, wake: WakeState = WakeState.OFF, remote: RemoteTurn = RemoteTurn.NONE): LampBank =
        when {
            state == PttState.ERROR || state == PttState.UNCONFIGURED -> bankForState(state)
            wakeOverlays(state, wake) -> if (remote != RemoteTurn.NONE) bankForRemote(remote) else ASLEEP_BANK
            isLocalTurn(state) -> bankForState(state)
            remote != RemoteTurn.NONE -> bankForRemote(remote)
            else -> bankForState(state)
        }

    private fun bankForRemote(remote: RemoteTurn): LampBank = when (remote) {
        RemoteTurn.LISTENING -> LampBank(LampState.OFF, LampState.LIT, LampState.OFF, LampState.OFF)
        RemoteTurn.THINKING -> LampBank(LampState.OFF, LampState.OFF, LampState.LIT, LampState.OFF)
        RemoteTurn.REPLYING -> LampBank(LampState.OFF, LampState.OFF, LampState.OFF, LampState.LIT)
        RemoteTurn.NONE -> ASLEEP_BANK // unreachable -- every caller above guards remote != NONE first
    }

    /** [PttState] values that mean THIS panel is itself mid a turn (push-to-talk or armed-and-
     *  awake) -- as opposed to armed-and-asleep, which reports [PttState.LISTENING] too (the mic
     *  is open, waiting to be woken) but is a RESTING projection, not a turn. [wakeOverlays] is
     *  checked before this in every caller, so by the time this runs a [PttState.LISTENING] here
     *  is never the asleep case. */
    private fun isLocalTurn(state: PttState): Boolean =
        state == PttState.LISTENING || state == PttState.SENDING_EOT ||
            state == PttState.WAITING || state == PttState.SPEAKING

    private fun bankForState(state: PttState): LampBank = when (state) {
        PttState.UNCONFIGURED -> LampBank(LampState.OFF, LampState.OFF, LampState.OFF, LampState.OFF)
        PttState.IDLE -> LampBank(LampState.LIT, LampState.OFF, LampState.OFF, LampState.OFF)
        PttState.LISTENING -> LampBank(LampState.OFF, LampState.LIT, LampState.OFF, LampState.OFF)
        PttState.SENDING_EOT, PttState.WAITING ->
            LampBank(LampState.OFF, LampState.OFF, LampState.LIT, LampState.OFF)
        PttState.SPEAKING -> LampBank(LampState.OFF, LampState.OFF, LampState.OFF, LampState.LIT)
        PttState.ERROR -> LampBank(LampState.FAULT, LampState.OFF, LampState.OFF, LampState.OFF)
    }

    /** The reference's `.state-tag` copy, in its own vocabulary (`STANDBY` for the resting
     *  state, not "IDLE"). ERROR shows [reason] verbatim -- the controller's reasons are already
     *  short uppercase panel copy ("NO RESPONSE", "MIC UNAVAILABLE", "CONNECTION CLOSED"), and
     *  substituting a generic word for the one the state machine actually gave would throw away
     *  the only part of the failure the wall can report. */
    fun stateTag(
        state: PttState,
        reason: String?,
        wake: WakeState = WakeState.OFF,
        phrase: String? = null,
        remote: RemoteTurn = RemoteTurn.NONE,
    ): String = when {
        state == PttState.ERROR || state == PttState.UNCONFIGURED -> when (state) {
            PttState.UNCONFIGURED -> "NO LINK"
            PttState.ERROR -> reason?.uppercase() ?: "FAULT"
            else -> "" // unreachable -- outer when already narrowed to these two
        }
        wakeOverlays(state, wake) -> when {
            remote != RemoteTurn.NONE -> remoteTag(remote)
            wake == WakeState.PENDING -> "ARMING"
            else -> wakePrompt(phrase)
        }
        isLocalTurn(state) -> when (state) {
            PttState.LISTENING -> "LISTEN"
            PttState.SENDING_EOT, PttState.WAITING -> "THINK"
            PttState.SPEAKING -> "SPEAK"
            else -> "" // unreachable -- isLocalTurn only admits the three cases above
        }
        remote != RemoteTurn.NONE -> remoteTag(remote)
        else -> "STANDBY" // PttState.IDLE, resting, no remote turn to report
    }

    /** The phase of ANOTHER surface's live turn, marked so it can never be read as local -- an
     *  ASCII hyphen (the design language bans em/en dashes in copy) and, at up to 16 characters,
     *  inside [MAX_PHRASE_CHARS]: the tag is drawn centred with no ellipsis between the PEAK/RMS
     *  readouts either side of it. */
    private fun remoteTag(remote: RemoteTurn): String = when (remote) {
        RemoteTurn.LISTENING -> "LISTEN - REMOTE"
        RemoteTurn.THINKING -> "THINK - REMOTE"
        RemoteTurn.REPLYING -> "SPEAK - REMOTE"
        RemoteTurn.NONE -> "STANDBY" // unreachable -- every caller above guards remote != NONE first
    }

    /** What the wall prints while the panel is armed and the gate is asleep. It has to be the
     *  PHRASE, not a word like "ARMED": the owner is standing in front of an instrument that is
     *  listening for one specific thing and cannot know what it is otherwise. The reference says
     *  the same thing in the same place -- `zzz — say "${ev.phrase}" to wake`
     *  (`webclient/index.html:6456`), falling back to the literal "the wake word" (:7126) when
     *  the server named none. Truncated because the tag is drawn centred without ellipsis and a
     *  pathological phrase would run under the PEAK/RMS readouts either side of it. */
    fun wakePrompt(phrase: String?): String {
        val said = (phrase?.takeIf { it.isNotBlank() } ?: DEFAULT_WAKE_PHRASE).uppercase()
        return "SAY \"" + said.take(MAX_PHRASE_CHARS) + "\""
    }

    /** Armed-but-asleep (and the ARMING window before it) replaces the resting projection, and
     *  ONLY the resting one: a fault or an unconfigured channel outranks it, because those say
     *  the switch cannot do what it is showing. */
    private fun wakeOverlays(state: PttState, wake: WakeState): Boolean =
        (wake == WakeState.PENDING || wake == WakeState.ASLEEP) &&
            state != PttState.ERROR && state != PttState.UNCONFIGURED

    /** At rest, waiting to be woken -- the panel is not hearing SPEECH, and the LISTEN lamp
     *  would say it was. The tag beside it carries the phrase. */
    private val ASLEEP_BANK =
        LampBank(LampState.LIT, LampState.OFF, LampState.OFF, LampState.OFF)

    private const val DEFAULT_WAKE_PHRASE = "the wake word"
    private const val MAX_PHRASE_CHARS = 18

    /** True when the tag is a fault and must be printed in `--amber-deep`. */
    fun tagIsFault(state: PttState): Boolean = state == PttState.ERROR

    /** Whether the ARM switch can be thrown at all. False renders it visibly unavailable
     *  ([InstrumentTokens.INK_DIM] nomenclature, dead lamp) rather than throwable-but-inert:
     *  with no voice URL configured there is no channel to latch, and a switch that moves
     *  without latching is exactly the defect this codebase already logged once. */
    fun armAvailable(state: PttState): Boolean = state != PttState.UNCONFIGURED
}
