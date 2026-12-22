package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest

class ShelfDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val data = ByteArray(100_000) { (it * 31).toByte() }

    @Test fun `matching stream is written and kept`() {
        val t = tmp.newFile("a.mp4")
        assertEquals(Verified.OK, ShelfDownloader.verifyToFile(ByteArrayInputStream(data), data.size.toLong(), sha(data), t))
        assertTrue(t.isFile); assertEquals(data.size.toLong(), t.length())
        assertTrue(data.contentEquals(t.readBytes()))
    }

    @Test fun `uppercase declared hash still matches`() {
        val t = tmp.newFile("a.mp4")
        assertEquals(Verified.OK, ShelfDownloader.verifyToFile(ByteArrayInputStream(data), data.size.toLong(), sha(data).uppercase(), t))
    }

    @Test fun `short stream is a size mismatch and the target is deleted`() {
        val t = tmp.newFile("a.mp4")
        val short = data.copyOf(data.size - 1)
        assertEquals(Verified.SIZE_MISMATCH, ShelfDownloader.verifyToFile(ByteArrayInputStream(short), data.size.toLong(), sha(data), t))
        assertFalse(t.exists())
    }

    /** Counts what was read, to prove the abort is early. */
    private class Counting(private val total: Int) : InputStream() {
        var read = 0L
        override fun read(): Int = if (read >= total) -1 else { read++; 7 }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (read >= total) return -1
            val n = minOf(len.toLong(), total - read).toInt()
            java.util.Arrays.fill(b, off, off + n, 7); read += n
            return n
        }
    }

    @Test fun `too long stream aborts before reading everything and deletes the target`() {
        val t = tmp.newFile("a.mp4")
        val s = Counting(50_000_000)
        assertEquals(Verified.SIZE_MISMATCH, ShelfDownloader.verifyToFile(s, 1000, sha(data), t))
        assertEquals(1001L, s.read)
        assertFalse(t.exists())
    }

    @Test fun `wrong hash is a checksum mismatch and the target is deleted`() {
        val t = tmp.newFile("a.mp4")
        assertEquals(Verified.CHECKSUM_MISMATCH, ShelfDownloader.verifyToFile(ByteArrayInputStream(data), data.size.toLong(), "0".repeat(64), t))
        assertFalse(t.exists())
    }

    @Test fun `a stream that fails midway deletes the target and rethrows`() {
        val t = tmp.newFile("a.mp4")
        val broken = object : InputStream() {
            var first = true
            override fun read(): Int = throw java.io.IOException("boom")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (first) { first = false; b[off] = 1; return 1 }
                throw java.io.IOException("boom")
            }
        }
        try { ShelfDownloader.verifyToFile(broken, 10, sha(data), t); org.junit.Assert.fail("expected IOException") }
        catch (e: java.io.IOException) { assertEquals("boom", e.message) }
        assertFalse(t.exists())
    }

    @Test fun `zero byte file with the empty hash verifies`() {
        val t = tmp.newFile("a.mp4")
        assertEquals(Verified.OK, ShelfDownloader.verifyToFile(ByteArrayInputStream(ByteArray(0)), 0, sha(ByteArray(0)), t))
    }

    @Test fun `free space rule counts the download and the install copy`() {
        val mb = 1024L * 1024
        assertTrue(ShelfDownloader.enoughSpace(100 * mb + 2 * 40 * mb, 40 * mb))
        assertFalse(ShelfDownloader.enoughSpace(100 * mb + 2 * 40 * mb - 1, 40 * mb))
    }

    private fun shelfPack(vararg files: Pair<String, ByteArray>) = ShelfPack(
        "yard", "Yard", false, files.sumOf { it.second.size.toLong() },
        files.map { ShelfFile(it.first, it.second.size.toLong(), sha(it.second)) },
    )

    private fun install(vararg files: Pair<String, ByteArray>): java.io.File {
        val root = tmp.newFolder()
        val d = java.io.File(java.io.File(root, SceneLocator.SCENES_DIR), "yard").also { it.mkdirs() }
        for ((n, b) in files) java.io.File(d, n).writeBytes(b)
        return root
    }

    private val pj = SceneLocator.PACK_FILE to "{}".toByteArray()
    private val c1 = "a.mp4" to ByteArray(50) { 1 }
    private val c2 = "b.mp4" to ByteArray(50) { 2 }

    @Test fun `state identical install is SAME`() {
        assertEquals(ShelfState.SAME, ShelfDownloader.state(install(pj, c1, c2), shelfPack(pj, c1, c2)))
    }

    @Test fun `state clip with same size but other content is REPLACES`() {
        val changed = "b.mp4" to ByteArray(50) { 3 }
        assertEquals(ShelfState.REPLACES, ShelfDownloader.state(install(pj, c1, changed), shelfPack(pj, c1, c2)))
    }

    @Test fun `state missing clip is REPLACES`() {
        assertEquals(ShelfState.REPLACES, ShelfDownloader.state(install(pj, c1), shelfPack(pj, c1, c2)))
    }

    @Test fun `state clip with another size is REPLACES`() {
        val longer = "b.mp4" to ByteArray(51) { 2 }
        assertEquals(ShelfState.REPLACES, ShelfDownloader.state(install(pj, c1, longer), shelfPack(pj, c1, c2)))
    }

    @Test fun `state extra installed mp4 is REPLACES`() {
        val extra = "old.mp4" to ByteArray(5)
        assertEquals(ShelfState.REPLACES, ShelfDownloader.state(install(pj, c1, c2, extra), shelfPack(pj, c1, c2)))
    }

    @Test fun `state different pack json is REPLACES`() {
        val other = SceneLocator.PACK_FILE to "{ }".toByteArray()
        assertEquals(ShelfState.REPLACES, ShelfDownloader.state(install(other, c1, c2), shelfPack(pj, c1, c2)))
    }

    @Test fun `state not installed is NEW`() {
        assertEquals(ShelfState.NEW, ShelfDownloader.state(tmp.newFolder(), shelfPack(pj, c1, c2)))
        assertEquals(ShelfState.NEW, ShelfDownloader.state(install(c1, c2), shelfPack(pj, c1, c2)))
    }
}
