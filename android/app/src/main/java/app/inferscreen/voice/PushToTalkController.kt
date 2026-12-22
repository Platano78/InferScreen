package app.inferscreen.voice

import java.util.concurrent.atomic.AtomicInteger

/** R6: `IDLE -> LISTENING -> SENDING_EOT -> WAITING -> SPEAKING -> IDLE`, plus `UNCONFIGURED`
 *  and `ERROR`. */
enum class PttState { UNCONFIGURED, IDLE, LISTENING, SENDING_EOT, WAITING, SPEAKING, ERROR }

/** The phase of ANOTHER surface's live turn on the shared conversation ([NONE] when nothing
 *  remote is happening), projected onto the lamps and tag exactly as [WakeState] already is --
 *  see [VoiceLamps]'s own law that there is exactly one voice state machine in this app. Derived
 *  from the three downlink signals the wire actually carries for a remote turn
 *  (`webclient/index.html:6403+` is the definitive list of what the server sends): a
 *  [VoiceEvent.PartialTranscript] means [LISTENING] (someone is speaking elsewhere right now), a
 *  [VoiceEvent.Transcript] means [THINKING] (the utterance is over, the brain has it), a
 *  [VoiceEvent.AssistantText] means [REPLYING] (the reply exists and is being spoken there). */
enum class RemoteTurn { NONE, LISTENING, THINKING, REPLYING }

/** One 1s block of int16 zero samples at 16 kHz mono s16le = the server's end-of-turn signal
 *  (trips the Silero VAD in `patches/websocket_streamer.py`) -- NOT a JSON message and NOT a
 *  client timer. 16000 samples * 2 bytes = 32000. */
const val EOT_BLOCK_BYTES = 32000

/** Mic capture, abstracted so the state machine is unit-testable without a device. [start]
 *  returns false (and must not start) if the mic failed to initialise -- R3's "fail visibly". */
interface PttCapture {
    fun start(onFrame: (ByteArray) -> Unit): Boolean
    fun stop()
}

/** Playback sink, abstracted for the same reason. [stop] must flush and halt immediately --
 *  R6's supersede depends on it. */
interface PttPlayback {
    fun play(bytes: ByteArray)
    fun stop()

    /** Milliseconds of audio written but not yet heard. Defaulted to 0 so a fake that does not
     *  model a playback queue behaves as the tail timer always used to. See
     *  [PushToTalkController.scheduleArmedReturn]'s caller for why the real implementation
     *  matters: the wire cannot distinguish a TTS stall mid-sentence from a finished reply, but
     *  this can -- during a stall there is still audio queued, and after the last word there is
     *  not. */
    fun queuedMs(): Long = 0L
}

interface PttTransportListener {
    fun onOpen()
    fun onBinaryFrame(bytes: ByteArray)
    fun onEvent(event: VoiceEvent)
    fun onFailure(reason: String)
    fun onClosed()
}

/** The wire, abstracted. [VoiceLink] is the real chokepoint implementation (R9). */
interface PttTransport {
    fun connect(url: String, listener: PttTransportListener)
    fun sendBinary(bytes: ByteArray)

    /** A JSON text frame, already built. The uplink is otherwise raw PCM, but the wake-word gate
     *  is control, not audio: the reference turns it on with
     *  `ws.send(JSON.stringify({ type: "config_set", wake_word: <bool> }))`
     *  (`voice-agent-cockpit/webclient/index.html:5837`). The string is built by the caller that
     *  HAS the intent, never here -- the transport stays a chokepoint, not a message factory. */
    fun sendText(text: String)

    fun close()
}

/** R7's surface. `clearExchange` is called on every fresh press -- "show the last exchange,
 *  then forget it" (D-d6b85d19: no accumulation, no scrollback). */
interface PttUi {
    fun onState(state: PttState, reason: String?)
    fun onTranscript(text: String)
    fun onAssistantText(text: String)
    fun clearExchange()

    /** Where the wake-word gate stands, and what the owner has to SAY to wake it. Armed-but-
     *  asleep is a real state -- the panel is listening for a phrase, not for speech -- and it
     *  is not derivable from [PttState], which is why it has its own callback rather than being
     *  folded into [onState]. The reference reports the same thing in its own log and status
     *  line (`webclient/index.html:6455-6458`, `zzz — say "..." to wake`). */
    fun onWake(state: WakeState, phrase: String?)

    /** Another surface's live turn on the shared conversation, or [RemoteTurn.NONE] once it has
     *  gone quiet. Its own callback for the same reason [onWake] has one: not derivable from
     *  [PttState], which this panel's own turn (or lack of one) already fully accounts for. */
    fun onRemoteTurn(remote: RemoteTurn)

    /** `history_replay`'s most recent completed exchange, handed to a client that just joined the
     *  shared conversation -- "so technically I can pick up where I left off". The UI applies it
     *  only when the LCD is showing nothing already (a reconnect must not clobber live state). */
    fun onHistoryReplay(user: String, assistant: String)

    /** An `image_*` event (session-scoped, any thread). Default no-op so UIs that do not show
     *  images need nothing. */
    fun onImageEvent(event: VoiceEvent) {}
}

/** Delayed callback, abstracted purely so the SPEAKING -> IDLE grace period doesn't require a
 *  real `Handler` in JVM unit tests. Production wiring supplies a `Handler`-backed instance;
 *  tests may pass a no-op one since the grace transition isn't part of the required test list. */
interface PttScheduler {
    fun postDelayed(delayMs: Long, action: () -> Unit)
    fun cancel()
}

/** No-op scheduler: the grace-to-IDLE transition simply doesn't fire. Safe default for tests
 *  that don't care about it -- everything else in the state machine is unaffected. */
object NoOpScheduler : PttScheduler {
    override fun postDelayed(delayMs: Long, action: () -> Unit) {}
    override fun cancel() {}
}

/** R6: the push-to-talk state machine. Framework-free -- capture/playback/transport/scheduler
 *  are all injected interfaces -- so the transitions are unit-testable without a device.
 *
 *  ## Two paths, one machine
 *  **Push-to-talk** ([onPress]/[onRelease]) is unchanged and device-proven: the client opens the
 *  mic, the client closes the turn with the [EOT_BLOCK_BYTES] zero block.
 *
 *  **Armed** ([arm]/[disarm]) is a port of the client that demonstrably works,
 *  `voice-agent-cockpit/webclient/index.html`. The panel turns the SERVER's wake-word gate on
 *  (:5837), the server answers with `wakeword_state` (:6454), and only then does the mic open --
 *  streaming CONTINUOUSLY, asleep and awake alike, because the wake phrase is detected in the
 *  frames this client sends. The server owns end-of-turn from there (Silero VAD); this client
 *  sends no EOT and runs no timer that could close a turn. There is no client-side VAD anywhere
 *  in this path, which is the whole substance of the fix. */
class PushToTalkController(
    private val voiceUrl: String?,
    private val capture: PttCapture,
    private val playback: PttPlayback,
    private val transport: PttTransport,
    private val ui: PttUi,
    private val scheduler: PttScheduler = NoOpScheduler,
) {
    /** Volatile because the ARMED uplink gate reads it from the CAPTURE thread (see
     *  [startArmedCapture]) while the transport thread writes it. Everything else about it is
     *  unchanged. */
    @Volatile
    var state: PttState = if (voiceUrl == null) PttState.UNCONFIGURED else PttState.IDLE
        private set

    /** Monotonic turn counter. A press while WAITING/SPEAKING bumps this, and everything tied
     *  to the superseded turn (queued capture frames, in-flight downlink frames) is dropped by
     *  comparing against it -- "a second utterance cancels a wedged first one" (R6). */
    private val epoch = AtomicInteger(0)

    /** The epoch the current turn's downlink belongs to. Set once, at the moment EOT is sent
     *  (entering WAITING) -- it does not move again until the NEXT turn reaches that same point,
     *  so a late frame from a superseded turn compares against a stale value and is dropped. */
    private var turnEpoch = 0

    private var connected = false

    /** A connect is in flight. Without it, arming while a push-to-talk connect is still opening
     *  (or two presses in quick succession) opens a SECOND socket and leaks the first. */
    private var connecting = false

    /** The owner threw ARM and this controller has not been told otherwise. Volatile for the
     *  same reason as [state]. */
    @Volatile
    private var armed = false

    /** True while the continuous armed capture graph is live -- the reference's
     *  `openMicStreaming` (`webclient/index.html:6775`). Distinct from [armed]: between the
     *  `config_set` and the server's answer the switch is ARMED with no mic open, which is
     *  exactly the window [WakeState.PENDING] names.
     *
     *  🔴 Volatile, and it matters more than it looks: this is written on the TRANSPORT thread
     *  (a `wakeword_state` event) and read on the MAIN thread (a TALK press). A main thread that
     *  missed the write would take the press for the "tap to arm" retry and call
     *  [startArmedCapture] over a graph that is already live -- a second `AudioRecord`, a new
     *  epoch that silences the first, and an audible gap in the stream. Mid-breath, that gap
     *  lands between "hey jarvis" and the command it was said with. */
    @Volatile
    private var armedStreaming = false

    /** Read on the main thread ([onPress]) and written on the transport thread, same as
     *  [armedStreaming] and for the same reason. */
    @Volatile
    private var wake: WakeState = WakeState.OFF

    /** Last phrase the server named, kept because the `awake` event does not carry one
     *  (`patches/websocket_streamer.py:349`) -- the reference caches it the same way
     *  (`webclient/index.html:7126`). */
    private var wakePhrase: String? = null

    /** Where ANOTHER surface's turn stands, purely a projection reported to [ui] -- see
     *  [updateRemoteTurn]. Volatile for the same reason as [wake]: written from the TRANSPORT
     *  thread (a live signal) and from the [scheduler]'s own thread (the decay callback, which
     *  [HandlerPttScheduler] posts to the MAIN looper), so a read on either side without it could
     *  see a stale value. */
    @Volatile
    private var remote: RemoteTurn = RemoteTurn.NONE

    /** Set by [teardown] and never cleared: a torn-down controller is INERT, not merely stopped.
     *  Without this, a controller replaced by a fresh one (ARM going off, a voice URL change, a
     *  return to the dashboard) still holds a live transport listener, and its `onClosed` from
     *  the socket it was told to close arrives afterwards and paints "CONNECTION CLOSED" over
     *  the surface -- an ERROR reported for an orderly shutdown that the user asked for. Guarded
     *  at [setState] and at every listener entry point, so a late callback from a discarded
     *  instance changes nothing rather than being raced against. */
    @Volatile private var torn = false

    init {
        ui.onState(state, null)
    }

    /** ACTION_DOWN. Inert while [PttState.UNCONFIGURED]. Supersedes rather than being dropped
     *  when a turn is already in flight ([PttState.WAITING] / [PttState.SPEAKING]). */
    fun onPress() {
        if (torn || state == PttState.UNCONFIGURED) return
        // Open-mic owns the mic continuously while armed, so there are no hold semantics here --
        // the reference bails the same way (`webclient/index.html:7143-7152`). The one live case
        // is its "tap to arm" fallback: a real tap is a user gesture, so retry the continuous
        // capture. Only once the SERVER has confirmed the gate, though -- opening the mic while
        // the arm is still PENDING would stream into a server with no wake gate on, which
        // answers everything it hears.
        if (armed) {
            if (!armedStreaming && (wake == WakeState.ASLEEP || wake == WakeState.AWAKE)) startArmedCapture()
            return
        }
        if (state == PttState.WAITING || state == PttState.SPEAKING) supersede()
        if (state == PttState.LISTENING || state == PttState.SENDING_EOT) return

        ui.clearExchange()
        val myEpoch = epoch.incrementAndGet()
        val started = capture.start { frame ->
            if (epoch.get() == myEpoch) transport.sendBinary(frame)
        }
        if (!started) {
            setState(PttState.ERROR, "MIC UNAVAILABLE")
            return
        }
        ensureConnected()
        setState(PttState.LISTENING, null)
    }

    /** ACTION_UP and ACTION_CANCEL both route here -- a finger sliding off the band must still
     *  close the turn, or the mic stays hot with nobody watching. */
    fun onRelease() {
        // 🔴 The armed path NEVER closes a turn from here. Once the mic is open the SERVER's VAD
        // owns end-of-turn (`webclient/index.html:7116-7121`), so sending the zero-sample block
        // would be this client cutting the owner off mid-sentence. Push-to-talk below is
        // untouched and still sends it.
        if (torn || armed || state != PttState.LISTENING) return
        capture.stop()
        transport.sendBinary(ByteArray(EOT_BLOCK_BYTES))
        turnEpoch = epoch.get()
        setState(PttState.SENDING_EOT, null)
        setState(PttState.WAITING, null)
        scheduleWaitingTimeout()
    }

    /** The ARM switch was thrown ON. All this does is turn the gate on IN THE SERVER and wait:
     *  the mic opens when the server answers, never before (`webclient/index.html:5834-5839`
     *  sends it, `:5544-5548` and `:6454-6472` are the only two things that open the mic).
     *
     *  Arming an unconnected channel is normal -- the panel does not hold a socket open at rest
     *  -- so the `config_set` is sent from [PttTransportListener.onOpen] in that case. */
    fun arm() {
        if (torn || armed || state == PttState.UNCONFIGURED) return
        armed = true
        setWake(WakeState.PENDING)
        if (connected) sendWakeWord(true) else ensureConnected()
    }

    /** The ARM switch was thrown OFF (or the surface went away). Turns the gate off in the
     *  server and stops streaming. The host completes the kill by tearing this controller down
     *  and building a fresh one -- OFF is never a mute. */
    fun disarm() {
        if (torn || !armed) return
        armed = false
        if (connected) sendWakeWord(false)
        stopArmedCapture()
        setWake(WakeState.OFF)
        if (state != PttState.UNCONFIGURED) setState(PttState.IDLE, null)
    }

    /** R8: the runtime permission was denied. Never nags in a loop -- the band just reports it
     *  and stays pressable to retry. */
    fun onPermissionDenied() {
        setState(PttState.ERROR, "MIC PERMISSION DENIED")
    }

    /** True once [teardown] has run. The host reads this to tell "this controller is finished"
     *  from "this controller is idle" without keeping a second flag of its own in step. */
    fun isTornDown(): Boolean = torn

    /** Releases whatever this controller is holding -- called before a replacement is built
     *  (e.g. after the voice URL changes via setup), mirroring FleetClient/DemoFleetSource's
     *  own stop()-before-replace pattern in MainActivity. */
    fun teardown() {
        torn = true
        armed = false
        armedStreaming = false
        scheduler.cancel()
        capture.stop()
        playback.stop()
        transport.close()
    }

    /** Opens the mic and streams CONTINUOUSLY -- the reference's `startCapture(true)`
     *  (`webclient/index.html:7055-7060`). No end-of-turn block is ever sent from this path and
     *  no client timer closes a turn; the server segments.
     *
     *  Epoch-guarded like every other capture start, and the guard doubles as the armed
     *  session's [turnEpoch] so the downlink (transcript, reply text, reply audio) is not read as
     *  belonging to a superseded turn. */
    private fun startArmedCapture() {
        if (torn || armedStreaming) return
        val myEpoch = epoch.incrementAndGet()
        turnEpoch = myEpoch
        val started = capture.start { frame ->
            // Client-side half-duplex, ported from `webclient/index.html:7044`: an always-hot mic
            // 10cm from the speaker hears the assistant's own reply and loops on itself. Push-to-
            // talk is deliberately NOT gated this way -- holding the key through a reply is the
            // existing barge-in path.
            if (epoch.get() == myEpoch && state != PttState.SPEAKING) transport.sendBinary(frame)
        }
        if (!started) {
            setState(PttState.ERROR, "MIC UNAVAILABLE")
            return
        }
        armedStreaming = true
        setState(PttState.LISTENING, null)
    }

    private fun stopArmedCapture() {
        if (!armedStreaming) return
        armedStreaming = false
        epoch.incrementAndGet() // whatever is still in flight from the armed stream is now inert
        scheduler.cancel()
        capture.stop()
        playback.stop()
    }

    /** Tells the server which way an image went (it only logs it). Sent only on an open socket:
     *  the panel does not hold one at rest, and opening one just to report would be wrong. */
    fun sendImageChoice(id: String, choice: ImageChoice) {
        if (torn || !connected) return
        transport.sendText(
            org.json.JSONObject().put("type", "image_choice").put("id", id).put("choice", choice.wire).toString(),
        )
    }

    /** `{"type":"config_set","wake_word":<bool>}` -- byte-for-byte what
     *  `JSON.stringify({ type: "config_set", wake_word: els.wakeToggle.checked })` produces at
     *  `webclient/index.html:5837`. A constant rather than a built object: there is nothing
     *  variable in it, and the exact bytes are the contract. */
    private fun sendWakeWord(enabled: Boolean) {
        transport.sendText(if (enabled) CONFIG_SET_WAKE_WORD_ON else CONFIG_SET_WAKE_WORD_OFF)
    }

    private fun supersede() {
        scheduler.cancel()
        playback.stop()
        capture.stop()
        epoch.incrementAndGet()
    }

    private fun ensureConnected() {
        if (connected || connecting) return
        connectTransport()
    }

    private fun connectTransport() {
        val url = voiceUrl ?: return
        connecting = true
        transport.connect(url, object : PttTransportListener {
            override fun onOpen() {
                connected = true
                connecting = false
                // Armed before there was a socket to say so on: the gate can only be set on a
                // live connection, so this is where that arm actually lands.
                if (armed) sendWakeWord(true)
            }

            override fun onBinaryFrame(bytes: ByteArray) = handleBinaryFrame(bytes)

            override fun onEvent(event: VoiceEvent) = handleEvent(event)

            override fun onFailure(reason: String) {
                connected = false
                connecting = false
                scheduler.cancel()
                setState(PttState.ERROR, reason)
            }

            override fun onClosed() {
                connected = false
                connecting = false
                if (state != PttState.IDLE && state != PttState.UNCONFIGURED) {
                    scheduler.cancel()
                    setState(PttState.ERROR, "CONNECTION CLOSED")
                }
            }
        })
    }

    private fun handleBinaryFrame(bytes: ByteArray) {
        if (torn || epoch.get() != turnEpoch) return // superseded turn's downlink -- dropped, not played
        if (armed) {
            // 🔴 OWNER RULING 2026-08-31: "stay silent, show it." Reply audio is broadcast to
            // EVERY connected client (`websocket_streamer.py:622,672`), and while armed this
            // panel's own [turnEpoch] never moves for the length of the session (set once in
            // [startArmedCapture]), so the `epoch != turnEpoch` guard above does NOT filter
            // another surface's reply out here the way it drops a superseded turn's -- every
            // frame that arrives while armed reaches this branch. The wake gate cannot
            // discriminate either: `wakeword_gate` is ONE instance shared by every client, so
            // gate == AWAKE does not mean "this panel's turn" -- checked and declined as an
            // option. The discriminator is [remote], the projection this panel already builds:
            // [RemoteTurn.NONE] means the controller does not currently attribute the turn in
            // flight to another surface, which is the ONLY case this plays. Bias is toward
            // silence -- an ambiguous or stale attribution still suppresses. The lamps/tag/LCD
            // still show the remote turn ([updateRemoteTurn] runs on its own text events,
            // independent of this); only playback is gated, and [state] is left untouched here
            // rather than faking SPEAKING over audio that never sounds.
            if (remote != RemoteTurn.NONE) {
                // A reply can run well past REMOTE_TURN_DECAY_MS after the assistant_text event
                // that opened it -- keep the projection (and the suppression) alive for as long
                // as its audio keeps arriving, not just the text event's own decay window.
                scheduleRemoteDecay()
                return
            }
            // No WAITING to leave: the armed path never sent an EOT, so the reply simply starts.
            if (state != PttState.SPEAKING) setState(PttState.SPEAKING, null)
            playback.play(bytes)
            // MEASURED 2026-08-31 at the wall, 13 replies: the gap BETWEEN frames of one reply
            // runs 160-171ms at p90 but spikes to 512, 553, 1168 and 2159ms when the TTS stalls
            // mid-sentence. A pure network-quiet timer cannot tell that stall from a finished
            // reply -- they are both silence -- so any constant either reopens the mic mid-word
            // or leaves the panel deaf for over two seconds after every reply. Adding the audio
            // still queued for playback resolves it: during a stall there is a queue and the
            // return is pushed out, after the last word there is none and the tail is the whole
            // wait. That is what lets [ARMED_SPEAKING_TAIL_MS] be a real tail again.
            scheduleArmedReturn(playback.queuedMs() + ARMED_SPEAKING_TAIL_MS)
            return
        }
        if (state == PttState.WAITING) setState(PttState.SPEAKING, null)
        // 🔴 This is the UNARMED path's own guard against a remote turn's reply audio -- the
        // ARMED branch above has its own, separate guard (`remote != RemoteTurn.NONE`), because
        // an armed session has no WAITING to gate on. Both are deliberate and load-bearing (reply
        // audio really is broadcast to every client, `websocket_streamer.py:622,672`), and both
        // match the panel's standing "no unsolicited audio" law -- another surface's reply is
        // THEIR speaker's job, not this wall's. Do not change either to play remote audio.
        if (state != PttState.SPEAKING) return
        playback.play(bytes)
        scheduleGraceIdle()
    }

    private fun handleEvent(event: VoiceEvent) {
        if (torn) return
        // Wake state is SESSION-scoped, not turn-scoped: it arrives between turns (that is the
        // whole point of it) and must not be filtered by the turn epoch the way an utterance's
        // own transcript is.
        if (event is VoiceEvent.Wakeword) {
            handleWakeword(event)
            return
        }
        // Images are session-scoped too: another surface's request, never part of a local turn.
        if (event is VoiceEvent.ImageBegin || event is VoiceEvent.ImageChunk || event is VoiceEvent.ImageEnd) {
            ui.onImageEvent(event)
            return
        }
        // Same reasoning as Wakeword: a joining client's catch-up snapshot is not part of any
        // turn, local or remote, and must not be filtered by the turn epoch either.
        if (event is VoiceEvent.HistoryReplay) {
            // ⚠ Suppressed while this panel is mid a turn of its own. The socket is opened lazily
            // by [press] and [arm], never at rest, so a replay always lands moments after one of
            // those two -- and [press] calls `clearExchange` FIRST, which empties the LCD and so
            // satisfies the view's "only when nothing is showing" guard. Without this check the
            // catch-up snapshot would paint the PREVIOUS exchange onto the window the owner just
            // cleared by starting to speak. ARM is the path this is actually for: it connects
            // without clearing, so throwing the switch shows the conversation to pick up.
            if (!localTurnActive()) ui.onHistoryReplay(event.user, event.assistant)
            return
        }
        // A remote turn's liveness is judged independently of the epoch filter below: at true
        // rest epoch == turnEpoch by coincidence (both start at 0 and a completed local turn
        // leaves them equal too), so gating this on the epoch check the way the LOCAL branch
        // below is gated would mean a panel that has never pressed could never show one.
        updateRemoteTurn(event)
        // 🔴 `localTurnActive()`, not the epoch check alone: after `stopArmedCapture`/`supersede`
        // bump the epoch without moving `turnEpoch` (see their own KDoc), the mismatch persists
        // long after the panel has settled back to rest, and used alone it would silently drop
        // every remote event from that point on. The epoch check still does its real job -- a
        // superseded LOCAL turn's own stray downlink is dropped -- but only while this panel is
        // actually mid a turn of its own.
        if (epoch.get() != turnEpoch && localTurnActive()) return
        // 🔴 A turn that is not ours drives the DISPLAY and nothing else. Without this return the
        // branches below also run for another surface's turn, and while armed-and-asleep that is
        // not cosmetic: `epoch == turnEpoch` holds by construction there ([startArmedCapture]
        // sets both), so a remote transcript fell into the armed branch and put this panel in
        // WAITING with an ARMED_THINK_MAX_MS return scheduled -- standing its own uplink down for
        // a turn nobody spoke at this wall.
        //
        // ⚠ This became REACHABLE in the same slice that fixed the `transcript` key: before that,
        // every `transcription_completed` parsed to [VoiceEvent.Ignored] and died in the `when`
        // below, so the hijack could not fire. It is a regression this slice introduced, not a
        // pre-existing fault it inherited. Show both halves of the exchange, own neither.
        if (!localTurnActive() && isRemoteTurnSignal(event)) {
            when (event) {
                is VoiceEvent.Transcript -> {
                    // A remote transcript opens a new exchange, so it retires the previous one --
                    // the same one-exchange window (D-d6b85d19) the armed branch below applies,
                    // hung off the same end.
                    ui.clearExchange()
                    ui.onTranscript(event.text)
                }
                is VoiceEvent.AssistantText -> ui.onAssistantText(event.text)
                else -> {} // PartialTranscript: liveness only, the LCD has no partial slot
            }
            return
        }
        when (event) {
            is VoiceEvent.Transcript -> {
                // Armed turns have no press to clear on, so the transcript that opens a turn is
                // what retires the previous exchange -- "show the last exchange, then forget it"
                // (D-d6b85d19) with the same one-exchange window, just hung off the other end.
                if (armed) ui.clearExchange()
                ui.onTranscript(event.text)
                // The utterance is over and the brain has it. THINK is the truth here, and it
                // deliberately does NOT arm the WAITING timeout: that timeout exists to bound a
                // turn this client closed, and its ERROR would drop the latch over a fleet that
                // was merely slow.
                if (armed) {
                    setState(PttState.WAITING, null)
                    scheduleArmedReturn(ARMED_THINK_MAX_MS)
                }
            }
            is VoiceEvent.AssistantText -> ui.onAssistantText(event.text)
            is VoiceEvent.PartialTranscript -> {} // remote-liveness signal only, handled above
            is VoiceEvent.Wakeword -> {} // handled above
            is VoiceEvent.HistoryReplay -> {} // handled above
            is VoiceEvent.ImageBegin, is VoiceEvent.ImageChunk, is VoiceEvent.ImageEnd -> {} // handled above
            VoiceEvent.Ignored -> {}
        }
    }

    /** [PttState] values that mean THIS panel is itself mid a turn -- push-to-talk or armed-and-
     *  awake. Armed-and-asleep reports [PttState.LISTENING] too (the mic is open, waiting to be
     *  woken) but is not a turn, so it is excluded via [wake] the same way [VoiceLamps] excludes
     *  it from the local lamp bank. [PttState.ERROR] and [PttState.UNCONFIGURED] are resting in
     *  the same sense -- simply not named here -- which matters for [updateRemoteTurn]: without
     *  that exclusion a remote signal arriving during the WAITING_TIMEOUT's "NO RESPONSE" display
     *  would repost the shared [scheduler]'s single slot and cancel that ERROR's own fallback to
     *  IDLE. */
    /** ⚠ KNOWN LIMIT, measured 2026-08-31, and the reason this predicate is the best available
     *  rather than the correct one. ASLEEP is rigorous: the server scores our frames for the wake
     *  phrase and `continue`s, so the audio never reaches the VAD
     *  (`websocket_streamer.py:341-355`) and a transcript arriving then CANNOT be ours. AWAKE is
     *  not rigorous: `wakeword_gate` is ONE instance shared by every client and, once awake, stays
     *  awake for the whole session (the scoring branch is skipped on `not awake`, and `reset()`
     *  runs only when the last client leaves). So after the first wake word, an armed panel reads
     *  AWAKE indefinitely and cannot tell its own turn from another surface's by any signal on
     *  this wire -- `turn_id` rides the events but this client never sends one to compare against.
     *  In that window the pre-existing local handling stands. Closing it needs either a per-client
     *  turn id from the server or a local mic-activity test, which is an owner decision, not a
     *  thing to invent here. */
    private fun localTurnActive(): Boolean {
        if (wake == WakeState.ASLEEP || wake == WakeState.PENDING) return false
        return state == PttState.LISTENING || state == PttState.SENDING_EOT ||
            state == PttState.WAITING || state == PttState.SPEAKING
    }

    /** Turns [event] into a [RemoteTurn] projection when it belongs to ANOTHER surface's turn --
     *  i.e. whenever this panel is not [localTurnActive] itself, matching [VoiceLamps]'
     *  precedence (local outranks remote; ERROR/UNCONFIGURED outrank remote, hence excluded from
     *  [localTurnActive] deliberately reading false there too but this method further requires
     *  neither). A local turn is always the more urgent thing to show, so nothing here runs while
     *  one is in progress -- the projection is simply left as it was, which is harmless because
     *  [VoiceLamps] won't render it either. */
    private fun updateRemoteTurn(event: VoiceEvent) {
        if (localTurnActive() || state == PttState.ERROR || state == PttState.UNCONFIGURED) return
        val phase = when (event) {
            is VoiceEvent.PartialTranscript -> RemoteTurn.LISTENING
            is VoiceEvent.Transcript -> RemoteTurn.THINKING
            is VoiceEvent.AssistantText -> RemoteTurn.REPLYING
            else -> return // not a liveness signal
        }
        setRemoteTurn(phase)
        scheduleRemoteDecay()
    }

    /** The three downlink events that mean SOME surface's turn is progressing. Kept beside
     *  [updateRemoteTurn] so the display-only branch in [handleEvent] and the projection itself
     *  can never disagree about which events count as a turn signal. */
    private fun isRemoteTurnSignal(event: VoiceEvent): Boolean =
        event is VoiceEvent.Transcript || event is VoiceEvent.AssistantText ||
            event is VoiceEvent.PartialTranscript

    private fun setRemoteTurn(newRemote: RemoteTurn) {
        if (torn) return
        remote = newRemote
        ui.onRemoteTurn(newRemote)
    }

    /** There is no end-of-turn event on this wire for a remote surface's turn (only THIS panel's
     *  own turns get one, from the EOT block or the server's downlink audio ending), so a remote
     *  turn is aged out after a bounded quiet instead -- reusing the controller's single existing
     *  [scheduler] seam rather than a new timer. Every fresh remote signal re-arms it. [REMOTE_TURN_DECAY_MS]
     *  is untuned -- picked to bridge an ordinary pause between a partial and the next signal
     *  without leaving a stale "live" lamp lit long after the other surface's conversation ended;
     *  it needs an ear at the wall. */
    private fun scheduleRemoteDecay() {
        scheduler.postDelayed(REMOTE_TURN_DECAY_MS) {
            if (remote != RemoteTurn.NONE) setRemoteTurn(RemoteTurn.NONE)
        }
    }

    /** The server's own report of its wake-word gate -- the only thing that opens or closes the
     *  armed mic (`webclient/index.html:6454-6472`).
     *
     *  🔴 `asleep` KEEPS THE MIC OPEN. The wake phrase is detected server-side IN THE FRAMES THIS
     *  CLIENT SENDS (`patches/websocket_streamer.py:340-352` feeds them to the gate and drops
     *  them before the VAD), so a client that stopped streaming while asleep could never be
     *  woken. The reference is explicit about it: both `asleep` and `awake` call
     *  `setOpenMicMode(true, ...)`; only `off` tears the mic down.
     *
     *  Deviation from the reference, deliberate: a wake broadcast fans out to EVERY connected
     *  client, so the browser arming the gate would otherwise open this panel's mic without
     *  anyone touching this panel. The wall panel opens its mic only when ITS OWN switch is
     *  armed. */
    private fun handleWakeword(event: VoiceEvent.Wakeword) {
        if (event.phrase != null) wakePhrase = event.phrase
        when (event.state) {
            WakeState.OFF -> {
                // 🔴 Not while our own `config_set` is still unanswered. The server broadcasts a
                // full `config_state` on unrelated events too (`patches/brain_control.py:944`,
                // `:1048` -- a brain probe is enough), and one of those landing in the window
                // between the arm and the gate flipping carries `enabled: false` and would
                // spring the switch straight back off. The authoritative answer to an arm is the
                // broadcast that `config_set` itself triggers, and it is never OFF.
                if (wake == WakeState.PENDING) return
                // Already off and nobody asked otherwise: a routine `config_state` broadcast is
                // not news, and reporting it would churn the instrument once per brain probe.
                if (!armed && wake == WakeState.OFF) return
                // The gate went off under us (another client, or a server restart). The switch
                // springs back rather than sitting ARMED over a dead gate -- the reference
                // unchecks its own toggle for the same reason (:6469-6472).
                armed = false
                stopArmedCapture()
                setWake(WakeState.OFF)
            }
            // 🔴 ONE BREATH. Detection fires MID-utterance and the rest of the same breath
            // flows straight on through the server's normal listen path on the very next binary
            // frame (`patches/websocket_streamer.py:336-340`), so `hey jarvis, what's the
            // weather` is one utterance, not two. Nothing here may interrupt the stream across
            // this transition: [startArmedCapture] is a no-op once the graph is live (no
            // restart, no epoch bump, no dropped frame), the uplink gate does not close, and
            // [setWake] touches the instrument only. The awake event is a LAMP change and
            // nothing else.
            WakeState.ASLEEP, WakeState.AWAKE -> {
                if (!armed) return
                startArmedCapture()
                setWake(event.state)
            }
            // Never on the wire -- see WakeState's own doc.
            WakeState.PENDING -> {}
        }
    }

    private fun setWake(newWake: WakeState) {
        if (torn) return
        wake = newWake
        ui.onWake(newWake, wakePhrase)
    }

    /** Puts the armed instrument back to LISTEN after a reply (or after a reply that never came).
     *  Never an ERROR and never a disarm: while armed the mic is open regardless, so the only
     *  thing at stake is which lamp is lit. */
    private fun scheduleArmedReturn(delayMs: Long) {
        val myEpoch = turnEpoch
        scheduler.cancel()
        scheduler.postDelayed(delayMs) {
            if (armedStreaming && epoch.get() == myEpoch && state != PttState.LISTENING) {
                setState(PttState.LISTENING, null)
            }
        }
    }

    private fun scheduleGraceIdle() {
        val myEpoch = turnEpoch
        scheduler.cancel()
        scheduler.postDelayed(SPEAKING_GRACE_MS) {
            if (state == PttState.SPEAKING && epoch.get() == myEpoch) setState(PttState.IDLE, null)
        }
    }

    /** Bounds WAITING -- a silent network drop delivers none of the transport's own exit signals
     *  (no frame, no onFailure/onClosed), so without this the strip sticks on THINKING forever.
     *  Epoch-guarded the same way as [scheduleGraceIdle]: a superseded turn's timer must be inert
     *  even if it fires. */
    private fun scheduleWaitingTimeout() {
        val myEpoch = turnEpoch
        scheduler.cancel()
        scheduler.postDelayed(WAITING_TIMEOUT_MS) {
            if (state == PttState.WAITING && epoch.get() == myEpoch) {
                setState(PttState.ERROR, "NO RESPONSE")
                scheduleErrorIdle(myEpoch)
            }
        }
    }

    /** Falls the "NO RESPONSE" ERROR back to IDLE after [ERROR_DISPLAY_MS] -- unlike the other
     *  ERROR entries (mic/permission/connection), which are sticky until the user retries, this
     *  one self-resolves because it's a bounded-wait timeout, not an actionable failure. A press
     *  during the display window wins: it moves state off ERROR, so the epoch/state guard here
     *  goes inert rather than clobbering the new turn. */
    private fun scheduleErrorIdle(myEpoch: Int) {
        scheduler.postDelayed(ERROR_DISPLAY_MS) {
            if (state == PttState.ERROR && epoch.get() == myEpoch) setState(PttState.IDLE, null)
        }
    }

    private fun setState(newState: PttState, reason: String?) {
        if (torn) return
        state = newState
        ui.onState(newState, reason)
    }

    companion object {
        /** The exact text frames the reference sends for the ARM switch
         *  (`webclient/index.html:5837`). Public so the gate that checks them can compare the
         *  bytes rather than a reconstruction of them. */
        const val CONFIG_SET_WAKE_WORD_ON = """{"type":"config_set","wake_word":true}"""
        const val CONFIG_SET_WAKE_WORD_OFF = """{"type":"config_set","wake_word":false}"""

        /** How long after the audio actually FINISHES the armed mic resumes sending -- the
         *  reference's own `PLAYBACK_TAIL_MARGIN_SEC` (0.35s, `webclient/index.html:6568`) plus a
         *  little, and it can be this short ONLY because the caller adds [PttPlayback.queuedMs]
         *  to it.
         *
         *  Judged at the wall 2026-08-31 against measured delivery, after 1200 was carried
         *  untuned. The wire cannot tell a TTS stall mid-sentence from a finished reply -- both
         *  are silence -- and the gap between one reply's own frames measured 160-171ms at p90
         *  but spiked to 512, 553, 1168 and 2159ms. So a network-quiet timer had NO good value:
         *  under ~2.2s it reopened the mic mid-word, at ~2.2s it left the panel deaf after every
         *  reply. Worse, replies arrive ~1.7x faster than they play, so a long one finishes on
         *  the wire while seconds of it are still queued -- a 17s poem was delivered in 9.4s, and
         *  any constant-only tail would have opened the mic ~7.5s before its last word.
         *  Adding the queue is what fixed that; this number is only the tail after it drains. */
        const val ARMED_SPEAKING_TAIL_MS = 400L

        /** Longest the armed instrument shows THINK before falling back to LISTEN. Not a
         *  timeout in the [WAITING_TIMEOUT_MS] sense -- nothing fails, no error is reported,
         *  the mic never closed. It exists so a reply that is text-only (or never comes) leaves
         *  a truthful lamp instead of a THINK that stays lit until the next utterance. */
        private const val ARMED_THINK_MAX_MS = 20_000L

        private const val SPEAKING_GRACE_MS = 700L

        /** See [scheduleRemoteDecay]. */
        private const val REMOTE_TURN_DECAY_MS = 6_000L

        /** 20s -- well past any real local-fleet STT+LLM+TTS round trip on modest hardware, so a
         *  legitimately slow turn won't false-trip it, but far short of "forever" on a wall panel. */
        private const val WAITING_TIMEOUT_MS = 20_000L

        /** How long "NO RESPONSE" stays up before falling back to IDLE -- long enough to read
         *  from across a room. */
        private const val ERROR_DISPLAY_MS = 4_000L
    }
}
