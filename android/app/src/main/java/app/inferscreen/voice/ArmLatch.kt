package app.inferscreen.voice

/** What the latch wants the caller to do next. */
enum class ArmAction {
    /** Nothing changes this call. */
    NONE,

    /** Turn the SERVER's wake-word gate on -- [PushToTalkController.arm]. */
    ARM,

    /** OFF, and OFF means gone: the gate is turned off, capture stopped, playback stopped,
     *  transport closed. Never a mute -- see [ArmLatch]'s class doc. */
    KILL,
}

/** The ARM throw switch's bookkeeping: which position the switch is in, and what the caller
 *  should do about a change. It holds no voice state and makes no audio decisions.
 *
 *  ## What ARM is, after the port
 *  ARM turns on the wake-word gate that lives in the SERVER, and nothing else. The panel then
 *  streams the mic continuously and the server decides both when the wake phrase was said and
 *  where each turn ends (Silero VAD, `--min_silence_ms 300`). This is a faithful port of the
 *  client that demonstrably works -- `voice-agent-cockpit/webclient/index.html`, where the ARM
 *  switch is a mirror of `#wakeToggle` (:5825-5839) and open-mic mode is entered and left ONLY
 *  from server-reported wake state (:7116-7135). [PushToTalkController] owns all of it; this
 *  class only remembers whether the owner asked for it.
 *
 *  🔴 What used to be here was a second, client-side VAD: per-frame level thresholding with a
 *  tracked noise floor, onset/release hysteresis, a hang timer and a minimum utterance, deciding
 *  locally when to send the end-of-turn block. It was tuned twice on real hardware and never
 *  worked, because it was the wrong mechanism rather than a wrong constant -- the working client
 *  has no client-side VAD at all. All of it is deleted. What survives is this: [isArmed], the
 *  refusal to arm an unconfigured channel, and the fault rule below.
 *
 *  ## What ARM honestly is, and is not
 *  ARM latches the mic open while the panel is in the FOREGROUND, on the voice surface. It is
 *  not background listening: background capture needs a `foregroundServiceType="microphone"`
 *  service, and this app's manifest has no `<service>` and no `FOREGROUND_SERVICE` permission at
 *  all. So the switch does exactly what it appears to do while you are looking at it, and the
 *  surface says so in engraved copy rather than implying more. The moment the surface stops
 *  being shown -- a swipe away, `onStop`, anything -- the caller disarms and the channel is
 *  killed.
 *
 *  ## A fault drops the latch
 *  [PttState.ERROR] disarms. A sticky error (mic unavailable, permission denied, connection
 *  closed) would otherwise leave the switch reading ARMED over a channel that can never take a
 *  turn -- the switch lying about its own state, which is the one thing it must never do. */
class ArmLatch {

    var isArmed: Boolean = false
        private set

    /** The switch was thrown to ARM. Refused outright while [PttState.UNCONFIGURED] -- there is
     *  no voice URL, so there is nothing to arm, and latching a switch over a channel that
     *  cannot exist is the inert-control failure this class's doc names. */
    fun arm(state: PttState): ArmAction {
        if (state == PttState.UNCONFIGURED) return ArmAction.NONE
        isArmed = true
        return ArmAction.ARM
    }

    /** The switch was thrown to OFF (or the surface went away, or the server reported the gate
     *  off from under us). */
    fun disarm(): ArmAction {
        isArmed = false
        return ArmAction.KILL
    }

    /** Fed every [PttUi.onState] callback, for the fault rule alone. The controller returning to
     *  [PttState.IDLE] is no longer a re-arm trigger: while armed the mic is already open and
     *  stays open, so there is nothing to re-open. */
    fun onState(state: PttState): ArmAction {
        if (!isArmed) return ArmAction.NONE
        return if (state == PttState.ERROR) disarm() else ArmAction.NONE
    }
}
