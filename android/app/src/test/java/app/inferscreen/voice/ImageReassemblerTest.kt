package app.inferscreen.voice

import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class ImageReassemblerTest {

    private fun jpeg(n: Int) = ByteArray(n) { (it * 7).toByte() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).toByteString().hex()
    private fun b64(b: ByteArray, from: Int, to: Int) = b.copyOfRange(from, to).toByteString().base64()

    private fun begin(id: String, bytes: Int, chunks: Int, mime: String = "image/jpeg") =
        VoiceEvent.ImageBegin(id, mime, 466, 466, bytes, chunks, "a cat", "generated")

    /** Feeds a whole good image; returns the final outcome. */
    private fun feed(r: ImageReassembler, id: String, data: ByteArray, t: Long = 0): ImageReassembler.Outcome {
        val chunks = (data.size + 8999) / 9000
        r.onBegin(begin(id, data.size, chunks), t)
        for (i in 0 until chunks) {
            r.onChunk(VoiceEvent.ImageChunk(id, i, b64(data, i * 9000, minOf(data.size, (i + 1) * 9000))), t)
        }
        return r.onEnd(VoiceEvent.ImageEnd(id, sha(data)), t)
    }

    @Test fun good_image_reassembles_byte_exact() {
        val data = jpeg(20_000)
        val out = feed(ImageReassembler(), "aaaaaaaaaaaa", data)
        val img = (out as ImageReassembler.Outcome.Ready).image
        assertTrue(data.contentEquals(img.jpeg))
        assertEquals("a cat", img.caption)
        assertEquals(466, img.width)
    }

    @Test fun gap_drops() {
        val r = ImageReassembler()
        val data = jpeg(20_000)
        r.onBegin(begin("g", 20_000, 3), 0)
        r.onChunk(VoiceEvent.ImageChunk("g", 0, b64(data, 0, 9000)), 0)
        val out = r.onChunk(VoiceEvent.ImageChunk("g", 2, b64(data, 18000, 20000)), 0)
        assertEquals("gap", (out as ImageReassembler.Outcome.Dropped).reason)
        assertNull(r.activeId)
    }

    @Test fun sha_mismatch_drops() {
        val r = ImageReassembler()
        val data = jpeg(5_000)
        r.onBegin(begin("s", 5_000, 1), 0)
        r.onChunk(VoiceEvent.ImageChunk("s", 0, b64(data, 0, 5000)), 0)
        val out = r.onEnd(VoiceEvent.ImageEnd("s", sha(jpeg(5_001))), 0)
        assertEquals("sha", (out as ImageReassembler.Outcome.Dropped).reason)
    }

    @Test fun short_total_drops() {
        val r = ImageReassembler()
        val data = jpeg(12_000)
        r.onBegin(begin("t", 12_000, 2), 0)
        r.onChunk(VoiceEvent.ImageChunk("t", 0, b64(data, 0, 9000)), 0)
        val out = r.onEnd(VoiceEvent.ImageEnd("t", sha(data)), 0)
        assertEquals("size", (out as ImageReassembler.Outcome.Dropped).reason)
    }

    @Test fun oversize_declared_drops_at_begin() {
        val out = ImageReassembler().onBegin(begin("o", 90_001, 11), 0)
        assertEquals("oversize", (out as ImageReassembler.Outcome.Dropped).reason)
    }

    @Test fun oversize_chunk_drops() {
        val r = ImageReassembler()
        r.onBegin(begin("o", 5_000, 1), 0)
        val out = r.onChunk(VoiceEvent.ImageChunk("o", 0, b64(jpeg(6_000), 0, 6_000)), 0)
        assertEquals("oversize", (out as ImageReassembler.Outcome.Dropped).reason)
    }

    @Test fun silence_for_15s_times_out_on_expire_and_on_late_chunk() {
        val r = ImageReassembler()
        val data = jpeg(12_000)
        r.onBegin(begin("x", 12_000, 2), 1_000)
        assertTrue(r.expire(16_000) is ImageReassembler.Outcome.None) // exactly 15 s: not yet
        val out = r.expire(16_001)
        assertEquals("timeout", (out as ImageReassembler.Outcome.Dropped).reason)
        r.onBegin(begin("y", 12_000, 2), 20_000)
        val late = r.onChunk(VoiceEvent.ImageChunk("y", 0, b64(data, 0, 9000)), 40_000)
        assertEquals("timeout", (late as ImageReassembler.Outcome.Dropped).reason)
    }

    @Test fun new_begin_replaces_unfinished_and_old_id_is_ignored() {
        val r = ImageReassembler()
        val old = jpeg(12_000)
        r.onBegin(begin("old", 12_000, 2), 0)
        r.onChunk(VoiceEvent.ImageChunk("old", 0, b64(old, 0, 9000)), 0)
        val fresh = jpeg(4_000)
        val out = feed(r, "new", fresh, 1)
        assertTrue(fresh.contentEquals((out as ImageReassembler.Outcome.Ready).image.jpeg))
        // a straggler from the dropped id changes nothing
        assertTrue(r.onEnd(VoiceEvent.ImageEnd("old", sha(old)), 2) is ImageReassembler.Outcome.None)
    }

    @Test fun parser_reads_all_three_events_and_ignores_malformed() {
        val b = VoiceEvents.parse(
            """{"type":"image_begin","id":"abc","mime":"image/jpeg","w":466,"h":466,"bytes":10,"chunks":1,"caption":"hi","source":"search"}""",
        ) as VoiceEvent.ImageBegin
        assertEquals("search", b.source)
        assertEquals(10, b.bytes)
        assertEquals(
            VoiceEvent.ImageChunk("abc", 0, "AA=="),
            VoiceEvents.parse("""{"type":"image_chunk","id":"abc","seq":0,"data":"AA=="}"""),
        )
        assertEquals(VoiceEvent.ImageEnd("abc", "ff"), VoiceEvents.parse("""{"type":"image_end","id":"abc","sha256":"ff"}"""))
        assertEquals(VoiceEvent.Ignored, VoiceEvents.parse("""{"type":"image_chunk","seq":0,"data":"AA=="}"""))
    }

    private fun img(id: String) = ReceivedImage(id, ByteArray(1), 466, 466, "", "generated")

    @Test fun card_ignores_taps_for_700ms() {
        val q = ImageCardQueue()
        q.offer(img("a"), hidden = false, nowMs = 1_000)
        assertNull(q.choose(1_699))
        assertEquals("a", q.choose(1_700)?.id)
        assertNull(q.shown)
    }

    @Test fun hidden_queues_only_newest_and_shows_when_unhidden() {
        val q = ImageCardQueue()
        assertTrue(!q.offer(img("1"), hidden = true, nowMs = 0))
        q.offer(img("2"), hidden = true, nowMs = 1)
        assertNull(q.shown)
        assertTrue(!q.tick(hidden = true, nowMs = 2))
        assertTrue(q.tick(hidden = false, nowMs = 3))
        assertEquals("2", q.shown?.id)
        assertNull(q.pending)
    }

    @Test fun new_image_replaces_shown_and_restarts_the_guard() {
        val q = ImageCardQueue()
        q.offer(img("a"), false, 0)
        q.offer(img("b"), false, 5_000)
        assertNull(q.choose(5_100))
        assertEquals("b", q.choose(5_700)?.id)
    }

    @Test fun shown_card_goes_back_to_pending_when_overlays_become_hidden() {
        val q = ImageCardQueue()
        q.offer(img("a"), false, 0)
        assertTrue(q.hideShown())
        assertNull(q.shown)
        assertEquals("a", q.pending?.id)
        assertTrue(q.tick(hidden = false, nowMs = 10_000))
        assertEquals("a", q.shown?.id)
    }

    @Test fun hiding_keeps_a_newer_pending_over_the_old_shown() {
        val q = ImageCardQueue()
        q.offer(img("a"), false, 0)
        q.offer(img("b"), true, 1) // arrives while hidden, but a is still up
        assertTrue(q.hideShown())
        assertEquals("b", q.pending?.id)
    }

    @Test fun hideShown_with_nothing_shown_does_nothing() {
        assertTrue(!ImageCardQueue().hideShown())
    }
}
