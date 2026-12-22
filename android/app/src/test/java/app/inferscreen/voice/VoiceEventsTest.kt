package app.inferscreen.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceEventsTest {

    @Test
    fun `transcription_completed becomes a Transcript`() {
        val event = VoiceEvents.parse("""{"type":"transcription_completed","text":"turn the lights on"}""")
        assertEquals(VoiceEvent.Transcript("turn the lights on"), event)
    }

    @Test
    fun `assistant_text becomes an AssistantText`() {
        val event = VoiceEvents.parse("""{"type":"assistant_text","text":"done"}""")
        assertEquals(VoiceEvent.AssistantText("done"), event)
    }

    @Test
    fun `an unknown type is Ignored`() {
        // Deliberately a type the server really does send and this client really does not want
        // (websocket_streamer's token_usage) -- this test used to name wakeword_state, which was
        // the defect it was gating: the one event ARM depends on, asserted to be dropped.
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"token_usage","input_tokens":4}"""))
    }

    @Test
    fun `malformed non-JSON is Ignored and does not throw`() {
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("not json at all"))
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse(""))
    }

    @Test
    fun `a known type missing its text field is Ignored, not an empty bubble`() {
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"assistant_text"}"""))
    }

    // ---- the schema's real field name (this bug survived because nobody checked it) -------

    @Test
    fun `transcription_completed's real field is transcript, not text`() {
        // The DEPLOYED server: speech_to_speech/pipeline/events.py:57-63's
        // TranscriptionCompletedEvent declares `transcript: str`. The owner-approved reference
        // client reads it the same way: webclient/index.html:6404,
        // `els.transcript.textContent = ev.transcript || "-"`. And patches/transcript_buffer.py:
        // 80-81 reads `payload.get("transcript")`. `text` was never the schema's field for this
        // event -- it only happens to be assistant_text's, which is why REPLY always worked.
        assertEquals(
            VoiceEvent.Transcript("turn the lights on"),
            VoiceEvents.parse("""{"type":"transcription_completed","transcript":"turn the lights on"}"""),
        )
    }

    @Test
    fun `transcript is preferred over text when a payload somehow carries both`() {
        assertEquals(
            VoiceEvent.Transcript("real"),
            VoiceEvents.parse("""{"type":"transcription_completed","transcript":"real","text":"stale"}"""),
        )
    }

    @Test
    fun `falls back to transcription then content when text is absent`() {
        assertEquals(
            VoiceEvent.Transcript("hi"),
            VoiceEvents.parse("""{"type":"transcription_completed","transcription":"hi"}"""),
        )
        assertEquals(
            VoiceEvent.AssistantText("hey"),
            VoiceEvents.parse("""{"type":"assistant_text","content":"hey"}"""),
        )
    }

    // ---- the wake-word contract (webclient/index.html:6454, :5524-5548) --------------------

    @Test
    fun `wakeword_state asleep carries the phrase the owner has to say`() {
        assertEquals(
            VoiceEvent.Wakeword(WakeState.ASLEEP, "hey jarvis"),
            VoiceEvents.parse("""{"type":"wakeword_state","state":"asleep","phrase":"hey jarvis"}"""),
        )
    }

    @Test
    fun `wakeword_state awake arrives without a phrase and says so`() {
        // websocket_streamer.py:349 sends state + score only.
        assertEquals(
            VoiceEvent.Wakeword(WakeState.AWAKE, null),
            VoiceEvents.parse("""{"type":"wakeword_state","state":"awake","score":0.83}"""),
        )
    }

    @Test
    fun `wakeword_state off is the gate reporting itself unavailable or turned off`() {
        assertEquals(
            VoiceEvent.Wakeword(WakeState.OFF, null),
            VoiceEvents.parse("""{"type":"wakeword_state","state":"off"}"""),
        )
    }

    @Test
    fun `a wakeword_state this client has no word for is Ignored, never guessed`() {
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"wakeword_state","state":"dozing"}"""))
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"wakeword_state"}"""))
    }

    @Test
    fun `config_state's wake_word block is the authority on connect`() {
        assertEquals(
            VoiceEvent.Wakeword(WakeState.ASLEEP, "hey jarvis"),
            VoiceEvents.parse(
                """{"type":"config_state","wake_word":{"enabled":true,"state":"asleep",""" +
                    """"phrase":"hey jarvis","model":"hey_jarvis","models":["hey_jarvis"]}}""",
            ),
        )
    }

    @Test
    fun `a config_ack carries the same block and is read the same way`() {
        // brain_control.py builds `wake_word` with one helper for both frames, and the reference
        // renders both through one renderConfigState (index.html:5376).
        assertEquals(
            VoiceEvent.Wakeword(WakeState.AWAKE, "hey jarvis"),
            VoiceEvents.parse(
                """{"type":"config_ack","ok":true,"wake_word":{"enabled":true,"state":"awake","phrase":"hey jarvis"}}""",
            ),
        )
    }

    @Test
    fun `wake_word null is real news -- there is no gate to arm`() {
        assertEquals(
            VoiceEvent.Wakeword(WakeState.OFF, null),
            VoiceEvents.parse("""{"type":"config_state","wake_word":null}"""),
        )
    }

    @Test
    fun `an ABSENT wake_word key is not news and must not read as off`() {
        // index.html:5524-5527 spells out why: disarming a live mic because a frame stayed
        // silent would kill the microphone mid-session.
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"config_state","voice":"jarvis"}"""))
    }

    @Test
    fun `a block without a state field falls back to enabled`() {
        assertEquals(
            VoiceEvent.Wakeword(WakeState.ASLEEP, "hey jarvis"),
            VoiceEvents.parse("""{"type":"config_state","wake_word":{"enabled":true,"phrase":"hey jarvis"}}"""),
        )
        assertEquals(
            VoiceEvent.Wakeword(WakeState.OFF, "hey jarvis"),
            VoiceEvents.parse("""{"type":"config_state","wake_word":{"enabled":false,"phrase":"hey jarvis"}}"""),
        )
    }

    // ---- partial_transcription (webclient/index.html:6447) --------------------------------

    @Test
    fun `partial_transcription becomes a PartialTranscript`() {
        assertEquals(
            VoiceEvent.PartialTranscript("turn the"),
            VoiceEvents.parse("""{"type":"partial_transcription","delta":"turn the"}"""),
        )
    }

    @Test
    fun `partial_transcription with no delta is Ignored`() {
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"partial_transcription"}"""))
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"partial_transcription","delta":""}"""))
    }

    // ---- history_replay (transcript_buffer.py:106-113, index.html:6430-6443) --------------

    @Test
    fun `a real history_replay captured off the live socket parses to its last entry`() {
        // ws://10.0.0.5:8765 on connect -- a 50-entry buffer at cap, keys user/assistant/ts.
        val event = VoiceEvents.parse(
            """{"type":"history_replay","entries":[""" +
                """{"user":"earlier","assistant":"earlier reply","ts":1788141600.0},""" +
                """{"user":"Can you tell me that in Fahrenheit?",""" +
                """"assistant":"The high for tomorrow in Springfield, New Jersey, will be approximately 75F, My Liege.",""" +
                """"ts":1788141638.241541}]}""",
        )
        assertEquals(
            VoiceEvent.HistoryReplay(
                "Can you tell me that in Fahrenheit?",
                "The high for tomorrow in Springfield, New Jersey, will be approximately 75F, My Liege.",
            ),
            event,
        )
    }

    @Test
    fun `history_replay takes the MOST RECENT entry -- entries are oldest-first`() {
        val event = VoiceEvents.parse(
            """{"type":"history_replay","entries":[""" +
                """{"user":"first","assistant":"first reply","ts":1},""" +
                """{"user":"latest","assistant":"latest reply","ts":2}]}""",
        )
        assertEquals(VoiceEvent.HistoryReplay("latest", "latest reply"), event)
    }

    @Test
    fun `history_replay with one entry is that entry`() {
        val event = VoiceEvents.parse(
            """{"type":"history_replay","entries":[{"user":"hi","assistant":"— (interrupted)","ts":1}]}""",
        )
        assertEquals(VoiceEvent.HistoryReplay("hi", "— (interrupted)"), event)
    }

    @Test
    fun `history_replay with empty entries is Ignored`() {
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"history_replay","entries":[]}"""))
    }

    @Test
    fun `history_replay with entries missing or malformed is Ignored, not a throw`() {
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"history_replay"}"""))
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"history_replay","entries":"not a list"}"""))
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"history_replay","entries":[1,2,3]}"""))
    }

    @Test
    fun `history_replay entry with no user is Ignored`() {
        assertEquals(
            VoiceEvent.Ignored,
            VoiceEvents.parse("""{"type":"history_replay","entries":[{"assistant":"reply"}]}"""),
        )
    }
}
