package app.inferscreen.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushToTalkControllerTest {

    private data class Rig(
        val controller: PushToTalkController,
        val capture: FakeCapture,
        val playback: FakePlayback,
        val transport: FakeTransport,
        val ui: FakeUi,
        val scheduler: FakeScheduler,
    )

    private fun build(voiceUrl: String? = "ws://test:8766", autoOpen: Boolean = true): Rig {
        val capture = FakeCapture()
        val playback = FakePlayback()
        val transport = FakeTransport(autoOpen)
        val ui = FakeUi()
        val scheduler = FakeScheduler()
        val controller = PushToTalkController(voiceUrl, capture, playback, transport, ui, scheduler)
        return Rig(controller, capture, playback, transport, ui, scheduler)
    }

    @Test
    fun `press transitions to LISTENING`() {
        val rig = build()
        rig.controller.onPress()
        assertEquals(PttState.LISTENING, rig.controller.state)
    }

    @Test
    fun `release sends EOT exactly once then WAITING`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        assertEquals(PttState.WAITING, rig.controller.state)
        val eotFrames = rig.transport.sent.count { it.size == EOT_BLOCK_BYTES }
        assertEquals(1, eotFrames)
    }

    @Test
    fun `the EOT block is exactly 32000 bytes and all zero`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        val eot = rig.transport.sent.last()
        assertEquals(EOT_BLOCK_BYTES, eot.size)
        assertTrue(eot.all { it == 0.toByte() })
    }

    @Test
    fun `a binary frame while WAITING transitions to SPEAKING`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        rig.transport.listener!!.onBinaryFrame(byteArrayOf(1, 2))
        assertEquals(PttState.SPEAKING, rig.controller.state)
        assertEquals(1, rig.playback.played.size)
    }

    @Test
    fun `press while SPEAKING supersedes -- playback stopped, epoch bumped, new capture started`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        rig.transport.listener!!.onBinaryFrame(byteArrayOf(9))
        assertEquals(PttState.SPEAKING, rig.controller.state)

        rig.controller.onPress() // second press, mid-playback -- must NOT be ignored

        assertEquals(1, rig.playback.stopCount)
        assertEquals(2, rig.capture.startCount)
        assertEquals(PttState.LISTENING, rig.controller.state)
    }

    @Test
    fun `frames from a superseded turn are dropped, not played`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        val listener = rig.transport.listener!!
        listener.onBinaryFrame(byteArrayOf(1))
        assertEquals(1, rig.playback.played.size)

        rig.controller.onPress() // supersedes -- back to LISTENING on a fresh turn
        listener.onBinaryFrame(byteArrayOf(2)) // a late frame from the OLD turn

        assertEquals(1, rig.playback.played.size) // unchanged -- dropped, not played
    }

    @Test
    fun `unconfigured voice URL leaves the controller UNCONFIGURED and press inert`() {
        val rig = build(voiceUrl = null)
        assertEquals(PttState.UNCONFIGURED, rig.controller.state)
        rig.controller.onPress()
        assertEquals(PttState.UNCONFIGURED, rig.controller.state)
        assertEquals(0, rig.capture.startCount)
    }

    @Test
    fun `onRelease closes the turn the same way for ACTION_UP and ACTION_CANCEL`() {
        // PttStripBinder routes both ACTION_UP and ACTION_CANCEL to this SAME onRelease() --
        // there is only one release path in the controller, so exercising it once covers both
        // (a finger sliding off the band must still close the turn).
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        assertEquals(PttState.WAITING, rig.controller.state)
        assertEquals(1, rig.capture.stopCount)
    }

    @Test
    fun `WAITING timeout fires -- state is ERROR with reason NO RESPONSE`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        rig.scheduler.fire() // the WAITING timeout
        assertEquals(PttState.ERROR, rig.controller.state)
        assertEquals("NO RESPONSE", rig.ui.reason)
    }

    @Test
    fun `after the NO RESPONSE ERROR hop fires -- state is IDLE`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        rig.scheduler.fire() // WAITING timeout -> ERROR, schedules the ERROR -> IDLE hop
        rig.scheduler.fire() // ERROR -> IDLE hop
        assertEquals(PttState.IDLE, rig.controller.state)
    }

    @Test
    fun `a downlink frame before the timeout cancels it -- state goes SPEAKING and a stale fire does nothing`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        val staleWaitingTimeout = rig.scheduler.pendingAction!!

        rig.transport.listener!!.onBinaryFrame(byteArrayOf(1))
        assertEquals(PttState.SPEAKING, rig.controller.state)

        staleWaitingTimeout.invoke() // simulates the stale timer firing anyway
        assertEquals(PttState.SPEAKING, rig.controller.state)
        assertTrue("NO RESPONSE" != rig.ui.reason)
    }

    @Test
    fun `a press during WAITING supersedes -- a later stale timeout doesn't clobber LISTENING`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        val staleWaitingTimeout = rig.scheduler.pendingAction!!

        rig.controller.onPress() // supersedes WAITING -- new turn starts
        assertEquals(PttState.LISTENING, rig.controller.state)

        staleWaitingTimeout.invoke()
        assertEquals(PttState.LISTENING, rig.controller.state)
    }

    @Test
    fun `onFailure during WAITING -- ERROR from the failure reason, stale timeout doesn't overwrite it`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        val staleWaitingTimeout = rig.scheduler.pendingAction!!

        rig.transport.listener!!.onFailure("CONNECTION LOST")
        assertEquals(PttState.ERROR, rig.controller.state)
        assertEquals("CONNECTION LOST", rig.ui.reason)

        staleWaitingTimeout.invoke()
        assertEquals(PttState.ERROR, rig.controller.state)
        assertEquals("CONNECTION LOST", rig.ui.reason)
    }

    // ---- teardown inertness (voice port) --------------------------------------------------
    // ARM's OFF tears the controller down and builds a fresh one in its place, which makes what
    // a torn-down instance does with late callbacks a routine question rather than a rare one.

    @Test
    fun `a torn-down controller does not report the close it was told to make as an error`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.teardown()
        // The socket close teardown just asked for lands here, after the fact. Before this
        // guard it painted "CONNECTION CLOSED" over a channel the user deliberately shut.
        rig.transport.listener?.onClosed()
        assertEquals(PttState.LISTENING, rig.controller.state)
        assertTrue(rig.controller.isTornDown())
    }

    @Test
    fun `a torn-down controller ignores a late transport failure`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.teardown()
        rig.transport.listener?.onFailure("boom")
        assertEquals(PttState.LISTENING, rig.controller.state)
    }

    @Test
    fun `a torn-down controller neither presses nor releases`() {
        val rig = build()
        rig.controller.teardown()
        rig.controller.onPress()
        assertEquals(0, rig.capture.startCount)
        assertEquals(PttState.IDLE, rig.controller.state)
        rig.controller.onRelease()
        assertTrue(rig.transport.sent.isEmpty())
    }

    @Test
    fun `a torn-down controller plays nothing that arrives after it`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        rig.controller.teardown()
        rig.transport.listener?.onBinaryFrame(byteArrayOf(1, 2, 3, 4))
        assertTrue(rig.playback.played.isEmpty())
    }

    @Test
    fun `teardown stops capture, playback and the transport -- OFF is a kill, not a mute`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.teardown()
        assertEquals(1, rig.capture.stopCount)
        assertEquals(1, rig.playback.stopCount)
        assertEquals(1, rig.transport.closeCount)
    }

    // ---- ARMED: the ported wake-word path -------------------------------------------------
    // Every case below is one the owner would otherwise have to reproduce by standing at the
    // wall talking to a live fleet, and the port it is checking is
    // `voice-agent-cockpit/webclient/index.html` -- cited per test.

    /** Drives an arm all the way to streaming: switch thrown, server answers. */
    private fun Rig.armAndWake(state: String = "asleep", phrase: String? = "hey jarvis") {
        controller.arm()
        wakeEvent(state, phrase)
    }

    private fun Rig.wakeEvent(state: String, phrase: String? = null, extra: String = "") {
        val phraseField = if (phrase == null) "" else ",\"phrase\":\"" + phrase + "\""
        transport.listener!!.onEvent(
            VoiceEvents.parse("{\"type\":\"wakeword_state\",\"state\":\"" + state + "\"" + phraseField + extra + "}"),
        )
    }

    @Test
    fun `arming sends the exact config_set text frame the working client sends`() {
        val rig = build()
        rig.controller.arm()
        // webclient/index.html:5837 -- byte for byte, not a reconstruction.
        assertEquals(listOf("""{"type":"config_set","wake_word":true}"""), rig.transport.sentText)
        assertEquals(PushToTalkController.CONFIG_SET_WAKE_WORD_ON, rig.transport.sentText.single())
    }

    @Test
    fun `arming opens no mic by itself -- the SERVER's answer does that`() {
        val rig = build()
        rig.controller.arm()
        assertEquals(0, rig.capture.startCount)
        assertEquals(WakeState.PENDING, rig.ui.wake)
    }

    @Test
    fun `an arm that lands before the socket exists is sent when it opens`() {
        val rig = build(autoOpen = false)
        rig.controller.arm()
        assertTrue(rig.transport.sentText.isEmpty()) // nothing to send it on yet
        rig.transport.open()
        assertEquals(PushToTalkController.CONFIG_SET_WAKE_WORD_ON, rig.transport.sentText.single())
    }

    @Test
    fun `a wakeword_state awake event starts the continuous stream`() {
        val rig = build()
        rig.armAndWake(state = "awake", phrase = null)
        assertEquals(1, rig.capture.startCount)
        assertEquals(PttState.LISTENING, rig.controller.state)
        assertEquals(WakeState.AWAKE, rig.ui.wake)
    }

    @Test
    fun `asleep opens the mic too -- the server hears the wake phrase IN this stream`() {
        // websocket_streamer.py:340-352 feeds the client's own binary frames to the wakeword
        // gate while asleep. A client that stopped streaming here could never be woken again,
        // and index.html:6455 accordingly calls setOpenMicMode(TRUE) on asleep.
        val rig = build()
        rig.armAndWake()
        assertEquals(1, rig.capture.startCount)
        assertEquals(0, rig.capture.stopCount)
        assertEquals(WakeState.ASLEEP, rig.ui.wake)
        assertEquals("hey jarvis", rig.ui.wakePhrase)
    }

    @Test
    fun `going back to asleep after a wake does NOT close the mic`() {
        val rig = build()
        rig.armAndWake(state = "awake", phrase = null)
        rig.wakeEvent("asleep", "hey jarvis")
        assertEquals(0, rig.capture.stopCount)
        assertEquals(1, rig.capture.startCount) // idempotent -- not a second graph either
        assertEquals(WakeState.ASLEEP, rig.ui.wake)
    }

    @Test
    fun `the phrase survives an awake event that does not carry one`() {
        val rig = build()
        rig.armAndWake() // asleep, phrase "hey jarvis"
        rig.wakeEvent("awake", phrase = null, extra = ",\"score\":0.71")
        assertEquals("hey jarvis", rig.ui.wakePhrase)
    }

    @Test
    fun `state off stops the stream and reports the gate off`() {
        val rig = build()
        rig.armAndWake()
        rig.wakeEvent("off")
        assertEquals(1, rig.capture.stopCount)
        assertEquals(WakeState.OFF, rig.ui.wake)
    }

    @Test
    fun `a stale config_state landing on an unanswered arm does not spring the switch off`() {
        // brain_control.py:944 broadcasts a full config_state on unrelated events (a brain
        // probe), and one landing between the arm and the gate flipping still says
        // enabled:false. Reading it would disarm the switch the owner just threw.
        val rig = build()
        rig.controller.arm()
        rig.transport.listener!!.onEvent(
            VoiceEvents.parse("{\"type\":\"config_state\",\"wake_word\":{\"enabled\":false,\"state\":\"off\"}}"),
        )
        assertEquals(WakeState.PENDING, rig.ui.wake)
        rig.wakeEvent("asleep", "hey jarvis") // the arm's own answer, arriving next
        assertEquals(WakeState.ASLEEP, rig.ui.wake)
        assertEquals(1, rig.capture.startCount)
    }

    @Test
    fun `a wake broadcast for a gate this panel never armed opens nothing`() {
        // broadcast_wakeword_state fans out to EVERY connected client, so the browser arming the
        // gate must not open the wall panel's mic. Deliberate deviation from the reference.
        val rig = build()
        rig.controller.onPress() // a plain push-to-talk turn, never armed
        rig.controller.onRelease()
        rig.wakeEvent("asleep", "hey jarvis")
        assertEquals(1, rig.capture.startCount) // the PTT press only -- no armed graph
        assertNull(rig.ui.wake) // and the instrument is told nothing it should show
    }

    @Test
    fun `the armed path never sends an EOT block`() {
        val rig = build()
        rig.armAndWake()
        rig.capture.emit(byteArrayOf(1, 2, 3, 4))
        rig.controller.onRelease() // a stray release must not close the turn either
        rig.controller.onPress()
        rig.controller.disarm()
        assertEquals(0, rig.transport.sent.count { it.size == EOT_BLOCK_BYTES })
    }

    @Test
    fun `armed capture streams frames continuously`() {
        val rig = build()
        rig.armAndWake()
        rig.capture.emit(byteArrayOf(1))
        rig.capture.emit(byteArrayOf(2))
        assertEquals(2, rig.transport.sent.size)
    }

    @Test
    fun `armed frames are dropped while the assistant is speaking -- client-side half-duplex`() {
        // index.html:7044 gates open-mic sends on !assistantAudioActive(): an always-hot mic
        // 10cm from the speaker would otherwise hear the reply and loop on itself.
        val rig = build()
        rig.armAndWake()
        rig.transport.listener!!.onBinaryFrame(byteArrayOf(9)) // reply audio starts
        assertEquals(PttState.SPEAKING, rig.controller.state)
        rig.capture.emit(byteArrayOf(1))
        assertTrue(rig.transport.sent.isEmpty())

        rig.scheduler.fire() // the tail elapses
        assertEquals(PttState.LISTENING, rig.controller.state)
        rig.capture.emit(byteArrayOf(2))
        assertEquals(1, rig.transport.sent.size)
    }

    @Test
    fun `a reply arrives on the armed path without any WAITING to leave`() {
        val rig = build()
        rig.armAndWake()
        rig.transport.listener!!.onBinaryFrame(byteArrayOf(7))
        assertEquals(1, rig.playback.played.size)
        assertEquals(PttState.SPEAKING, rig.controller.state)
    }

    @Test
    fun `an armed transcript retires the last exchange and lights THINK`() {
        val rig = build()
        // AWAKE, not the helper's default asleep: a turn can only be THIS panel's once the gate
        // is awake. While the gate is asleep the server scores our frames for the wake phrase and
        // `continue`s -- the audio never reaches the VAD at all
        // (`websocket_streamer.py:341-355`) -- so a transcript arriving then cannot have come
        // from this panel's microphone, and is another surface's turn by construction. That case
        // is covered by its own test below.
        rig.armAndWake(state = "awake", phrase = null)
        rig.transport.listener!!.onEvent(
            VoiceEvents.parse("""{"type":"transcription_completed","transcript":"what's the weather"}"""),
        )
        assertEquals("what's the weather", rig.ui.transcript)
        assertEquals(1, rig.ui.clearCount)
        assertEquals(PttState.WAITING, rig.controller.state)
    }

    @Test
    fun `an armed-but-asleep panel shows another surface's turn without taking it as its own`() {
        val rig = build()
        rig.armAndWake() // asleep: our frames are wake-scored, never reaching the VAD
        val before = rig.controller.state
        rig.transport.listener!!.onEvent(
            VoiceEvents.parse("""{"type":"transcription_completed","transcript":"what's the weather"}"""),
        )
        // Shown, because one shared conversation means this IS the exchange to display...
        assertEquals("what's the weather", rig.ui.transcript)
        // ...but NOT owned: no WAITING, so no ARMED_THINK_MAX_MS return is scheduled and this
        // panel's own uplink is never stood down for a turn nobody spoke at this wall.
        assertEquals(before, rig.controller.state)
        assertEquals(RemoteTurn.THINKING, rig.ui.remote)
    }

    @Test
    fun `a slow brain falls back to LISTEN rather than erroring the latch off`() {
        val rig = build()
        rig.armAndWake()
        rig.transport.listener!!.onEvent(
            VoiceEvents.parse("""{"type":"transcription_completed","text":"hello"}"""),
        )
        rig.scheduler.fire()
        assertEquals(PttState.LISTENING, rig.controller.state)
        assertTrue("NO RESPONSE" != rig.ui.reason)
    }

    @Test
    fun `disarm turns the gate off on the wire and stops everything`() {
        val rig = build()
        rig.armAndWake()
        rig.controller.disarm()
        assertEquals(
            listOf(
                PushToTalkController.CONFIG_SET_WAKE_WORD_ON,
                PushToTalkController.CONFIG_SET_WAKE_WORD_OFF,
            ),
            rig.transport.sentText,
        )
        assertEquals(1, rig.capture.stopCount)
        assertEquals(1, rig.playback.stopCount)
        assertEquals(WakeState.OFF, rig.ui.wake)
    }

    @Test
    fun `arming is refused outright while there is no voice URL`() {
        val rig = build(voiceUrl = null)
        rig.controller.arm()
        assertTrue(rig.transport.sentText.isEmpty())
        assertEquals(0, rig.transport.connectCount)
    }

    @Test
    fun `a TALK press while armed opens no second capture graph`() {
        val rig = build()
        rig.armAndWake()
        rig.controller.onPress()
        assertEquals(1, rig.capture.startCount)
    }

    @Test
    fun `a TALK press retries the mic when the arm is live but the graph is not`() {
        // index.html:7146-7152 -- the one-tap fallback after a failed getUserMedia.
        val capture = FakeCapture(succeeds = false)
        val transport = FakeTransport()
        val ui = FakeUi()
        val controller = PushToTalkController(
            "ws://test:8766", capture, FakePlayback(), transport, ui, FakeScheduler(),
        )
        controller.arm()
        transport.listener!!.onEvent(
            VoiceEvents.parse("{\"type\":\"wakeword_state\",\"state\":\"asleep\",\"phrase\":\"hey jarvis\"}"),
        )
        assertEquals(1, capture.startCount)
        assertEquals(PttState.ERROR, controller.state)
        controller.onPress()
        assertEquals(2, capture.startCount)
    }

    @Test
    fun `push-to-talk still sends its EOT on release -- the regression guard`() {
        // Ruling 2: PTT is device-proven and is the fallback if the armed path misbehaves.
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        assertEquals(1, rig.transport.sent.count { it.size == EOT_BLOCK_BYTES })
        assertTrue(rig.transport.sent.last().all { it == 0.toByte() })
        assertEquals(PttState.WAITING, rig.controller.state)
        assertTrue(rig.transport.sentText.isEmpty()) // and it never touches the wake-word gate
    }

    @Test
    fun `the stream is UNBROKEN across the awake transition -- one breath, not two`() {
        // websocket_streamer.py:336-340: detection fires MID-utterance and the remainder of the
        // same breath flows through the normal listen path on the very next binary frame, so
        // "hey jarvis, what's the weather" is one utterance. A capture restart, a dropped frame
        // or a closed uplink gate here would split it in half.
        val rig = build()
        rig.armAndWake() // asleep -- the mic is already open and streaming
        rig.capture.emit(byteArrayOf(1)) // "hey jar..."
        rig.wakeEvent("awake", phrase = null, extra = ",\"score\":0.62")
        rig.capture.emit(byteArrayOf(2)) // "...vis, what's the weather" -- same breath
        rig.capture.emit(byteArrayOf(3))

        assertEquals(1, rig.capture.startCount) // no restart
        assertEquals(0, rig.capture.stopCount) // no teardown
        assertEquals(3, rig.transport.sent.size) // every frame, none dropped by an epoch bump
        assertEquals(listOf<Byte>(1, 2, 3), rig.transport.sent.map { it.single() })
        assertEquals(PttState.LISTENING, rig.controller.state) // the uplink gate never closed
    }

    @Test
    fun `off is a distinct case from asleep -- the switch follows the gate back to unarmed`() {
        val rig = build()
        rig.armAndWake()
        rig.wakeEvent("asleep", "hey jarvis")
        assertEquals(0, rig.capture.stopCount) // asleep: still armed, still streaming

        rig.wakeEvent("off")
        assertEquals(1, rig.capture.stopCount)
        assertEquals(1, rig.playback.stopCount)
        assertEquals(WakeState.OFF, rig.ui.wake)
        // And it is genuinely unarmed now, not merely reported so: a later wake broadcast for
        // somebody else's arm must not re-open this panel's mic.
        rig.wakeEvent("asleep", "hey jarvis")
        assertEquals(1, rig.capture.startCount)
    }

    @Test
    fun `a torn-down controller neither arms nor disarms`() {
        val rig = build()
        rig.controller.teardown()
        rig.controller.arm()
        rig.controller.disarm()
        assertTrue(rig.transport.sentText.isEmpty())
    }

    // ---- REMOTE TURN: another surface's live turn on the shared conversation --------------

    /** Drives a plain PTT turn all the way to this panel's own IDLE rest, socket left open --
     *  the "at rest ... after a completed press-and-hold turn" case root cause #2 names. */
    private fun Rig.settleToIdleAfterOwnTurn() {
        controller.onPress()
        controller.onRelease()
        transport.listener!!.onBinaryFrame(byteArrayOf(1))
        scheduler.fire() // SPEAKING -> IDLE grace
        assertEquals(PttState.IDLE, controller.state)
    }

    @Test
    fun `a remote transcript at true rest is shown as remote, not dropped`() {
        val rig = build()
        rig.settleToIdleAfterOwnTurn()

        rig.transport.listener!!.onEvent(
            VoiceEvents.parse("""{"type":"transcription_completed","transcript":"someone else"}"""),
        )
        assertEquals(RemoteTurn.THINKING, rig.ui.remote)
        assertEquals("someone else", rig.ui.transcript) // the LCD gets it too
    }

    @Test
    fun `a remote partial transcription sets RemoteTurn LISTENING`() {
        val rig = build()
        rig.settleToIdleAfterOwnTurn()

        rig.transport.listener!!.onEvent(VoiceEvents.parse("""{"type":"partial_transcription","delta":"turn the"}"""))
        assertEquals(RemoteTurn.LISTENING, rig.ui.remote)
    }

    @Test
    fun `a remote assistant_text sets RemoteTurn REPLYING`() {
        val rig = build()
        rig.settleToIdleAfterOwnTurn()

        rig.transport.listener!!.onEvent(VoiceEvents.parse("""{"type":"assistant_text","text":"done"}"""))
        assertEquals(RemoteTurn.REPLYING, rig.ui.remote)
    }

    @Test
    fun `after this panel disarms, a remote transcript is shown as remote instead of silently dropped`() {
        // ROOT CAUSE #2's other case: stopArmedCapture bumps the epoch without moving turnEpoch,
        // so the mismatch persists long after the panel is back at rest. Before the fix this
        // dropped every remote event from here on.
        val rig = build()
        rig.armAndWake()
        rig.controller.disarm()
        assertEquals(PttState.IDLE, rig.controller.state)

        rig.transport.listener!!.onEvent(
            VoiceEvents.parse("""{"type":"transcription_completed","transcript":"another surface"}"""),
        )
        assertEquals(RemoteTurn.THINKING, rig.ui.remote)
        assertEquals("another surface", rig.ui.transcript)
    }

    @Test
    fun `a superseded LOCAL turn's stray downlink is still dropped, not read as remote`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        val listener = rig.transport.listener!!
        rig.controller.onPress() // supersedes -- back to LISTENING on a fresh turn

        listener.onEvent(VoiceEvents.parse("""{"type":"transcription_completed","transcript":"stale"}"""))
        assertNull(rig.ui.transcript) // never painted -- still the superseded old turn's stray
        assertNull(rig.ui.remote) // and never misread as a remote turn either
    }

    @Test
    fun `a remote turn decays back to NONE after the quiet timer fires`() {
        val rig = build()
        rig.settleToIdleAfterOwnTurn()
        rig.transport.listener!!.onEvent(
            VoiceEvents.parse("""{"type":"transcription_completed","transcript":"x"}"""),
        )
        assertEquals(RemoteTurn.THINKING, rig.ui.remote)

        rig.scheduler.fire() // the remote-decay timer
        assertEquals(RemoteTurn.NONE, rig.ui.remote)
    }

    @Test
    fun `history_replay reaches the UI regardless of epoch, and is not epoch-filtered`() {
        val rig = build()
        rig.controller.onPress()
        rig.controller.onRelease()
        val listener = rig.transport.listener!!
        // Epoch mismatch in force, same as the stray-drop case above -- but NOT mid a turn, which
        // is the one thing that suppresses a replay (it would paint over an exchange the owner
        // just cleared by starting to speak). ARM is the real path here: it opens the socket
        // without clearing the window.
        rig.controller.arm()

        listener.onEvent(
            VoiceEvents.parse(
                """{"type":"history_replay","entries":[{"user":"hi","assistant":"hey there"}]}""",
            ),
        )
        assertEquals("hi", rig.ui.historyUser)
        assertEquals("hey there", rig.ui.historyAssistant)
    }

    @Test
    fun `history_replay works as the very first frame on the socket -- no config_state needed first`() {
        // Measured off the live socket (ws://10.0.0.5:8765): history_replay was the ONLY
        // frame sent on connect, no config_state arrived alongside it.
        val rig = build()
        rig.controller.arm() // opens the socket; no wakeword/config_state ever sent
        rig.transport.listener!!.onEvent(
            VoiceEvents.parse(
                """{"type":"history_replay","entries":[""" +
                    """{"user":"Can you tell me that in Fahrenheit?",""" +
                    """"assistant":"The high for tomorrow in Springfield, New Jersey, will be approximately 75F, My Liege.",""" +
                    """"ts":1788141638.241541}]}""",
            ),
        )
        assertEquals("Can you tell me that in Fahrenheit?", rig.ui.historyUser)
        assertEquals(
            "The high for tomorrow in Springfield, New Jersey, will be approximately 75F, My Liege.",
            rig.ui.historyAssistant,
        )
    }

    // ---- the armed tail waits for the audio to actually finish, not for the wire to go quiet --

    @Test
    fun `the armed return waits out the audio still queued, not just the tail`() {
        val rig = build()
        rig.armAndWake(state = "awake", phrase = null)
        // Mid-reply: the wire has delivered 2s of audio the speaker has not reached yet. MEASURED
        // at the wall 2026-08-31 -- replies arrive ~1.7x faster than they play, so a healthy lead
        // is the normal case, not an edge one.
        rig.playback.queued = 2_000L
        rig.transport.listener!!.onBinaryFrame(byteArrayOf(1, 2))
        // The tail is the wait AFTER the last word, so the queue has to be added to it. Keying on
        // the tail alone reopened the mic 2s early, over the assistant's own voice.
        assertEquals(2_000L + PushToTalkController.ARMED_SPEAKING_TAIL_MS, rig.scheduler.pendingDelayMs)
    }

    @Test
    fun `with nothing left queued the armed return is the bare tail`() {
        val rig = build()
        rig.armAndWake(state = "awake", phrase = null)
        rig.playback.queued = 0L
        rig.transport.listener!!.onBinaryFrame(byteArrayOf(1, 2))
        assertEquals(PushToTalkController.ARMED_SPEAKING_TAIL_MS, rig.scheduler.pendingDelayMs)
    }

    // ---- OWNER RULING 2026-08-31: "stay silent, show it" -- armed playback of a remote turn --

    @Test
    fun `armed and a remote turn in flight -- a binary frame is not played and does not fake SPEAKING`() {
        val rig = build()
        rig.armAndWake() // armed, asleep -- not this panel's own turn
        rig.transport.listener!!.onEvent(VoiceEvents.parse("""{"type":"assistant_text","text":"remote reply"}"""))
        assertEquals(RemoteTurn.REPLYING, rig.ui.remote)

        rig.transport.listener!!.onBinaryFrame(byteArrayOf(9))
        assertTrue(rig.playback.played.isEmpty())
        assertEquals(PttState.LISTENING, rig.controller.state) // untouched -- never faked SPEAKING
    }

    @Test
    fun `armed and the panel's own turn still plays -- unchanged`() {
        val rig = build()
        rig.armAndWake(state = "awake", phrase = null) // this panel's own utterance -- remote stays NONE
        rig.transport.listener!!.onBinaryFrame(byteArrayOf(7))
        assertEquals(1, rig.playback.played.size)
        assertEquals(PttState.SPEAKING, rig.controller.state)
    }
}
