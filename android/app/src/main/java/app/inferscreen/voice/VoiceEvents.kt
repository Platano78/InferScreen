package app.inferscreen.voice

import org.json.JSONException
import org.json.JSONObject

/** Where the SERVER's wake-word gate stands, as it reports it.
 *
 *  [OFF], [ASLEEP] and [AWAKE] are `WakewordGate.state()`'s own three words
 *  (`voice-agent-cockpit/patches/wakeword_gate.py:129-134`) and arrive on the wire verbatim.
 *  [PENDING] is the one value that never comes off the wire: it is this client's own
 *  "`config_set` sent, the server has not answered yet" -- the window the reference leaves
 *  invisible because a browser tab and its server are on the same desk. On a wall panel that
 *  window is the difference between "armed" and "the arm did nothing", so it is a state the
 *  instrument names. */
enum class WakeState { OFF, PENDING, ASLEEP, AWAKE }

/** Downlink JSON events from the voice server, discriminated on `type` (NOT `event_type` --
 *  the server's other JSON channel uses that key, this one doesn't). Framework-free and
 *  exhaustively defensive: the schema is additive and the server already sends types this
 *  client doesn't care about, so an unknown type or a malformed payload is [Ignored], never a
 *  thrown exception on the socket thread. */
sealed class VoiceEvent {
    data class Transcript(val text: String) : VoiceEvent()
    data class AssistantText(val text: String) : VoiceEvent()

    /** `partial_transcription` -- a live in-progress utterance, [delta] being the growing text
     *  (`webclient/index.html:6447`, `ev.delta`). Not rendered to the LCD (there is no partial
     *  slot in [PttUi]'s contract); its only job on this client is a remote-liveness signal --
     *  "someone is speaking on another surface RIGHT NOW". */
    data class PartialTranscript(val delta: String) : VoiceEvent()

    /** The wake-word gate moved, or reported itself. [phrase] is what the owner has to SAY, and
     *  it is nullable because the server omits it on the `awake` event
     *  (`patches/websocket_streamer.py:349` sends `state` + `score` and nothing else) -- the
     *  last phrase seen is the one to keep, exactly as the reference caches `openMicPhrase`
     *  (`webclient/index.html:7126`). */
    data class Wakeword(val state: WakeState, val phrase: String?) : VoiceEvent()

    /** `history_replay` -- what a joining client is handed to catch up on the shared conversation
     *  (`patches/transcript_buffer.py:106-113`, `webclient/index.html:6430-6443`; entry keys
     *  `user`/`assistant`/`ts` confirmed live off the deployed socket, `ws://.79:8765`, a 50-entry
     *  buffer at cap arriving as the ONLY frame on connect -- so this event's handling must not
     *  depend on any other frame having been seen first). [user]/[assistant] are the MOST RECENT
     *  completed exchange only: the LCD holds one exchange window
     *  (D-d6b85d19), so this client takes the last entry rather than the list. */
    data class HistoryReplay(val user: String, val assistant: String) : VoiceEvent()

    /** `image_begin` / `image_chunk` / `image_end`: an image PatchBay wants shown (reassembled by
     *  [ImageReassembler]; contract `night-1203/briefs/contract.md`). Session-scoped, not turn-scoped. */
    data class ImageBegin(
        val id: String, val mime: String, val w: Int, val h: Int, val bytes: Int,
        val chunks: Int, val caption: String, val source: String,
    ) : VoiceEvent()
    data class ImageChunk(val id: String, val seq: Int, val data: String) : VoiceEvent()
    data class ImageEnd(val id: String, val sha256: String) : VoiceEvent()

    object Ignored : VoiceEvent()
}

object VoiceEvents {

    private const val TYPE_TRANSCRIPT = "transcription_completed"
    private const val TYPE_ASSISTANT_TEXT = "assistant_text"
    private const val TYPE_PARTIAL_TRANSCRIPTION = "partial_transcription"
    private const val TYPE_HISTORY_REPLAY = "history_replay"

    /** `webclient/index.html:6454`. */
    private const val TYPE_WAKEWORD_STATE = "wakeword_state"

    /** `webclient/index.html:6474` / `:5376` -- the server builds the SAME `wake_word` block for
     *  both (`patches/brain_control.py:845-860`, `_wake_word_state`, used by `config_state` and
     *  by a successful `config_ack`), and the reference renders both through the one
     *  `renderConfigState`. Parsing only one of the two would leave the panel reading the arm's
     *  own acknowledgement as an unknown type. */
    private const val TYPE_CONFIG_STATE = "config_state"
    private const val TYPE_CONFIG_ACK = "config_ack"

    fun parse(json: String): VoiceEvent {
        val obj = try {
            JSONObject(json)
        } catch (e: JSONException) {
            return VoiceEvent.Ignored
        }
        return when (obj.optString("type", "")) {
            TYPE_TRANSCRIPT -> textField(obj)?.let { VoiceEvent.Transcript(it) } ?: VoiceEvent.Ignored
            TYPE_ASSISTANT_TEXT -> textField(obj)?.let { VoiceEvent.AssistantText(it) } ?: VoiceEvent.Ignored
            TYPE_PARTIAL_TRANSCRIPTION -> partialTranscriptEvent(obj)
            TYPE_HISTORY_REPLAY -> historyReplayEvent(obj)
            TYPE_WAKEWORD_STATE -> wakewordEvent(obj)
            TYPE_CONFIG_STATE, TYPE_CONFIG_ACK -> configWakeword(obj)
            "image_begin" -> imageBegin(obj)
            "image_chunk" -> imageChunk(obj)
            "image_end" -> imageEnd(obj)
            else -> VoiceEvent.Ignored
        }
    }

    private fun imageBegin(o: JSONObject): VoiceEvent {
        val id = o.optString("id", "")
        if (id.isEmpty() || !o.has("bytes") || !o.has("chunks")) return VoiceEvent.Ignored
        return VoiceEvent.ImageBegin(
            id, o.optString("mime", ""), o.optInt("w", 0), o.optInt("h", 0), o.optInt("bytes", 0),
            o.optInt("chunks", 0), o.optString("caption", ""), o.optString("source", ""),
        )
    }

    private fun imageChunk(o: JSONObject): VoiceEvent {
        val id = o.optString("id", "")
        if (id.isEmpty() || !o.has("seq") || !o.has("data")) return VoiceEvent.Ignored
        return VoiceEvent.ImageChunk(id, o.optInt("seq", -1), o.optString("data", ""))
    }

    private fun imageEnd(o: JSONObject): VoiceEvent {
        val id = o.optString("id", "")
        val sha = o.optString("sha256", "")
        return if (id.isEmpty() || sha.isEmpty()) VoiceEvent.Ignored else VoiceEvent.ImageEnd(id, sha)
    }

    /** `{"type":"wakeword_state","state":"asleep","phrase":"hey jarvis"}` -- the live channel
     *  (`webclient/index.html:6454-6472`). A `state` this client doesn't know is [Ignored]
     *  rather than guessed at: the mic is on the other end of that guess. */
    private fun wakewordEvent(obj: JSONObject): VoiceEvent {
        val state = wakeStateOf(obj.optString("state", "")) ?: return VoiceEvent.Ignored
        return VoiceEvent.Wakeword(state, phraseOf(obj))
    }

    /** The `wake_word` block riding on a `config_state`/`config_ack` snapshot, which is the
     *  authority on connect and reconnect (`webclient/index.html:5524-5548`). Three cases, and
     *  the reference is explicit that they are three, not two:
     *
     *  - key ABSENT -> [VoiceEvent.Ignored]. "An absent key is not news, and must not be read as
     *    'off'" (:5524-5527) -- reading it as off would disarm a live mic because a frame stayed
     *    silent.
     *  - key present and NULL -> gate [WakeState.OFF]. Real news: there is no streamer, so
     *    wake-word control is unavailable.
     *  - key present as an object -> its own `state` ("off"/"asleep"/"awake", the same
     *    `gate.state()` string), falling back to `enabled` if a server sends the block without
     *    it. The reference reads `enabled` alone because a browser only needs on/off; the panel
     *    prefers `state` because asleep and awake are two different things to show at the wall. */
    private fun configWakeword(obj: JSONObject): VoiceEvent {
        if (!obj.has("wake_word")) return VoiceEvent.Ignored
        if (obj.isNull("wake_word")) return VoiceEvent.Wakeword(WakeState.OFF, null)
        val block = obj.optJSONObject("wake_word") ?: return VoiceEvent.Ignored
        val state = wakeStateOf(block.optString("state", ""))
            ?: if (block.optBoolean("enabled", false)) WakeState.ASLEEP else WakeState.OFF
        return VoiceEvent.Wakeword(state, phraseOf(block))
    }

    /** [WakeState.PENDING] is deliberately unreachable here -- it is a client-side state and the
     *  server has no word for it. */
    private fun wakeStateOf(raw: String): WakeState? = when (raw) {
        "off" -> WakeState.OFF
        "asleep" -> WakeState.ASLEEP
        "awake" -> WakeState.AWAKE
        else -> null
    }

    private fun phraseOf(obj: JSONObject): String? =
        obj.optString("phrase", "").takeIf { it.isNotEmpty() }

    /** `{"type":"partial_transcription","delta":"..."}` -- a live in-progress utterance
     *  (`webclient/index.html:6447`). Not the schema's committed text field, so it is parsed
     *  separately from [textField] rather than added to that list. */
    private fun partialTranscriptEvent(obj: JSONObject): VoiceEvent {
        val delta = obj.optString("delta", "")
        return if (delta.isNotEmpty()) VoiceEvent.PartialTranscript(delta) else VoiceEvent.Ignored
    }

    /** `entries` is chronological, oldest-first (`transcript_buffer.py:106-113`'s deque is only
     *  ever appended to) -- the MOST RECENT entry is the last one, not the first. A malformed or
     *  empty payload (missing/non-array `entries`, an empty list, an entry with no `user`) is
     *  [VoiceEvent.Ignored] like every other branch here -- never a throw on the socket thread. */
    private fun historyReplayEvent(obj: JSONObject): VoiceEvent {
        val entries = obj.optJSONArray("entries") ?: return VoiceEvent.Ignored
        if (entries.length() == 0) return VoiceEvent.Ignored
        val last = entries.optJSONObject(entries.length() - 1) ?: return VoiceEvent.Ignored
        val user = last.optString("user", "")
        if (user.isEmpty()) return VoiceEvent.Ignored
        return VoiceEvent.HistoryReplay(user, last.optString("assistant", ""))
    }

    /** Prefers `transcript` -- the schema's actual field name for `transcription_completed`
     *  (`transcript: str` at three independent sources: the DEPLOYED server's
     *  `speech_to_speech/pipeline/events.py:57-63` `TranscriptionCompletedEvent`; the
     *  owner-approved reference client, `webclient/index.html:6404`
     *  `els.transcript.textContent = ev.transcript || "-"`; and
     *  `patches/transcript_buffer.py:80-81`'s `payload.get("transcript")`) -- falling back to
     *  `text` (what `assistant_text` genuinely uses), then `transcription` / `content` for any
     *  other naming the server might still use. An empty bubble is worse than silently ignoring
     *  an event whose text field the server named differently. */
    private fun textField(obj: JSONObject): String? {
        for (key in arrayOf("transcript", "text", "transcription", "content")) {
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.optString(key, "")
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }
}
