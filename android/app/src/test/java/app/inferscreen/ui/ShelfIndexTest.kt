package app.inferscreen.ui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfIndexTest {
    private val H = "a".repeat(64)

    private fun file(name: String, bytes: Long, sha: Any? = H) =
        JSONObject().put("name", name).put("bytes", bytes).apply { if (sha != null) put("sha256", sha) }

    private fun pack(id: String = "rail", files: List<JSONObject>? = null, total: Long? = null, priv: Boolean = false): JSONObject {
        val fs = files ?: listOf(file("pack.json", 100), file("a.mp4", 900))
        val o = JSONObject().put("id", id).put("title", "T $id").put("private", priv).put("pack_schema", 1)
            .put("bytes", total ?: fs.sumOf { it.getLong("bytes") }).put("files", JSONArray(fs))
        return o
    }

    private fun index(vararg packs: JSONObject, schema: String = "inferscreen-shelf/1") =
        JSONObject().put("schema", schema).put("generated", "x").put("packs", JSONArray(packs.toList())).toString()

    private fun ok(json: String) = json.let { ShelfIndex.parse(it) as ShelfParse.Ok }
    private fun onlyReason(p: JSONObject): String {
        val r = ok(index(p))
        assertTrue(r.packs.isEmpty())
        return r.skipped.single().reason
    }

    @Test fun `valid index with two packs`() {
        val r = ok(index(pack("harbor", priv = true), pack("railyard", listOf(file("a.mp4", 5), file("pack.json", 7, "B".repeat(64))))))
        assertEquals(listOf("harbor", "railyard"), r.packs.map { it.id })
        assertTrue(r.skipped.isEmpty())
        val g = r.packs[0]
        assertTrue(g.private); assertEquals(1000L, g.bytes); assertEquals(1, g.clips); assertEquals("T harbor", g.title)
        val rail = r.packs[1]
        assertFalse(rail.private)
        assertEquals("pack.json", rail.files.first().name)
        assertEquals("b".repeat(64), rail.manifest.sha256)
    }

    @Test fun `wrong schema is a top level error`() {
        assertTrue(ShelfIndex.parse(index(pack(), schema = "inferscreen-shelf/2")) is ShelfParse.Err)
        assertTrue(ShelfIndex.parse("{\"packs\":[]}") is ShelfParse.Err)
        assertTrue(ShelfIndex.parse("not json") is ShelfParse.Err)
        assertTrue(ShelfIndex.parse("{\"schema\":\"inferscreen-shelf/1\"}") is ShelfParse.Err)
    }

    @Test fun `bad pack id is skipped and the good pack survives`() {
        for (bad in listOf("../x", "a/b", "", "-a", "a b", "a".repeat(65))) {
            val r = ok(index(pack(bad), pack("good")))
            assertEquals(listOf("good"), r.packs.map { it.id })
            assertEquals(1, r.skipped.size)
        }
    }

    @Test fun `unsafe file names are rejected`() {
        for (bad in listOf("../a.mp4", "a/b.mp4", "a.txt", "evil.sh", ".mp4", "a.mp4.exe", "PACK.JSON", "")) {
            assertEquals("unsafe file name", onlyReason(pack(files = listOf(file("pack.json", 1), file(bad, 1)))))
        }
    }

    @Test fun `missing or malformed sha256 is rejected`() {
        for (bad in listOf<Any?>(null, "abc", "g".repeat(64), "a".repeat(65), 5)) {
            assertTrue(onlyReason(pack(files = listOf(file("pack.json", 1), file("a.mp4", 1, bad)))).contains("sha256"))
        }
    }

    @Test fun `negative bytes are rejected`() {
        assertTrue(onlyReason(pack(files = listOf(file("pack.json", 1), file("a.mp4", -1)), total = 0)).contains("negative"))
        assertTrue(onlyReason(pack(total = -5)).contains("negative"))
    }

    @Test fun `missing pack json entry is rejected`() {
        assertEquals("no pack.json entry", onlyReason(pack(files = listOf(file("a.mp4", 1)))))
    }

    @Test fun `declared total over 512 MiB is rejected`() {
        val big = 512L * 1024 * 1024 + 1
        assertEquals("pack is too large", onlyReason(pack(files = listOf(file("pack.json", 1), file("a.mp4", big - 1)))))
        // Exactly the limit is allowed.
        val atLimit = 512L * 1024 * 1024
        assertEquals(1, ok(index(pack(files = listOf(file("pack.json", 1), file("a.mp4", atLimit - 1))))).packs.size)
    }

    @Test fun `file bytes must sum to the declared total`() {
        assertTrue(onlyReason(pack(total = 999)).contains("add up"))
    }

    @Test fun `duplicate file names and duplicate pack ids are rejected`() {
        assertTrue(onlyReason(pack(files = listOf(file("pack.json", 1), file("a.mp4", 1), file("a.mp4", 1)))).contains("twice"))
        val r = ok(index(pack("x"), pack("x")))
        assertEquals(1, r.packs.size); assertEquals("listed twice", r.skipped.single().reason)
    }
}
