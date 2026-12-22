package app.inferscreen.voice

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.security.MessageDigest

/** A fully received, checksum-verified JPEG from PatchBay (`image_begin`/`image_chunk`/`image_end`,
 *  contract `night-1203/briefs/contract.md`). */
class ReceivedImage(
    val id: String,
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    val caption: String,
    val source: String,
)

/** Reassembles one image at a time from the downlink events. Pure Kotlin, clock passed in, so it is
 *  JVM-testable. Held in memory only, capped at [MAX_BYTES] (the server's own cap).
 *
 *  Drop rules (contract): a gap or out-of-order `seq`, a total that is not `bytes`, a sha256
 *  mismatch, or no event for [timeoutMs]. A new `image_begin` replaces any unfinished image, and
 *  stray events for an id that is no longer current are ignored (not a drop, they are just late).
 *  Every method is synchronized: the socket thread feeds it, the UI tick calls [expire]. */
class ImageReassembler(private val timeoutMs: Long = TIMEOUT_MS) {

    sealed class Outcome {
        object None : Outcome()
        class Ready(val image: ReceivedImage) : Outcome()
        class Dropped(val id: String?, val reason: String) : Outcome()
    }

    private var begin: VoiceEvent.ImageBegin? = null
    private var buf = ByteArray(0)
    private var filled = 0
    private var nextSeq = 0
    private var lastEventMs = 0L

    val activeId: String? @Synchronized get() = begin?.id

    @Synchronized
    fun onBegin(ev: VoiceEvent.ImageBegin, nowMs: Long): Outcome {
        begin = null // a new begin always supersedes an unfinished earlier id
        buf = ByteArray(0)
        if (ev.mime != "image/jpeg") return Outcome.Dropped(ev.id, "mime")
        if (ev.bytes <= 0 || ev.bytes > MAX_BYTES) return Outcome.Dropped(ev.id, "oversize")
        if (ev.chunks <= 0 || ev.chunks > ev.bytes || ev.chunks < (ev.bytes + CHUNK_BYTES - 1) / CHUNK_BYTES) {
            return Outcome.Dropped(ev.id, "chunks")
        }
        begin = ev
        buf = ByteArray(ev.bytes)
        filled = 0
        nextSeq = 0
        lastEventMs = nowMs
        return Outcome.None
    }

    @Synchronized
    fun onChunk(ev: VoiceEvent.ImageChunk, nowMs: Long): Outcome {
        val b = begin ?: return Outcome.None
        if (ev.id != b.id) return Outcome.None
        expireLocked(nowMs)?.let { return it }
        if (ev.seq != nextSeq) return drop(b.id, "gap")
        if (ev.data.length > MAX_B64_CHARS) return drop(b.id, "chunk_too_big")
        val raw = ev.data.decodeBase64()?.toByteArray() ?: return drop(b.id, "base64")
        if (raw.size > CHUNK_BYTES || filled + raw.size > b.bytes) return drop(b.id, "oversize")
        System.arraycopy(raw, 0, buf, filled, raw.size)
        filled += raw.size
        nextSeq++
        lastEventMs = nowMs
        return Outcome.None
    }

    @Synchronized
    fun onEnd(ev: VoiceEvent.ImageEnd, nowMs: Long): Outcome {
        val b = begin ?: return Outcome.None
        if (ev.id != b.id) return Outcome.None
        expireLocked(nowMs)?.let { return it }
        if (nextSeq != b.chunks || filled != b.bytes) return drop(b.id, "size")
        val sum = MessageDigest.getInstance("SHA-256").digest(buf).toByteString().hex()
        if (!sum.equals(ev.sha256, ignoreCase = true)) return drop(b.id, "sha")
        val img = ReceivedImage(b.id, buf, b.w, b.h, b.caption, b.source)
        clear()
        return Outcome.Ready(img)
    }

    /** Called from the 1 s tick: drops a stalled image even when no further event arrives. */
    @Synchronized
    fun expire(nowMs: Long): Outcome = expireLocked(nowMs) ?: Outcome.None

    private fun expireLocked(nowMs: Long): Outcome? {
        val b = begin ?: return null
        return if (nowMs - lastEventMs > timeoutMs) drop(b.id, "timeout") else null
    }

    private fun drop(id: String, reason: String): Outcome {
        clear()
        return Outcome.Dropped(id, reason)
    }

    private fun clear() {
        begin = null
        buf = ByteArray(0)
        filled = 0
        nextSeq = 0
    }

    companion object {
        const val MAX_BYTES = 90_000
        const val CHUNK_BYTES = 9_000
        const val MAX_B64_CHARS = 12_000
        const val TIMEOUT_MS = 15_000L
    }
}

/** Which of the new choices to report on the socket. */
enum class ImageChoice(val wire: String) { KEEP("keep"), TOSS("toss") }

/** The card's own rules, pure: one card at a time, a newer image replaces the shown one, taps are
 *  ignored for [tapGuardMs] after it appears, and while the panel hides overlays (away, an ask on
 *  screen) only the NEWEST image is held and shown when the hold ends. */
class ImageCardQueue(private val tapGuardMs: Long = TAP_GUARD_MS) {
    var shown: ReceivedImage? = null
        private set
    var pending: ReceivedImage? = null
        private set
    private var shownAtMs = 0L

    /** True when [shown] changed (the view must redraw). */
    fun offer(img: ReceivedImage, hidden: Boolean, nowMs: Long): Boolean {
        if (hidden) {
            pending = img
            return false
        }
        pending = null
        shown = img
        shownAtMs = nowMs
        return true
    }

    /** Promotes the held image once the panel stops hiding overlays. True when it did. */
    fun tick(hidden: Boolean, nowMs: Long): Boolean {
        val p = pending ?: return false
        if (hidden) return false
        return offer(p, false, nowMs)
    }

    fun tapAccepted(nowMs: Long): Boolean = shown != null && nowMs - shownAtMs >= tapGuardMs

    /** Overlays became hidden while a card is up: take it down and hold it as the pending image
     *  (unless a newer one is already pending). True when the view must hide the card. */
    fun hideShown(): Boolean {
        val s = shown ?: return false
        shown = null
        if (pending == null) pending = s
        return true
    }

    /** The shown image if a tap now counts, which also clears it. */
    fun choose(nowMs: Long): ReceivedImage? {
        if (!tapAccepted(nowMs)) return null
        val s = shown
        shown = null
        return s
    }

    companion object {
        const val TAP_GUARD_MS = 700L
    }
}
