package app.inferscreen.ui

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One file the shelf promises for a pack. [sha256] is lowercase hex. */
data class ShelfFile(val name: String, val bytes: Long, val sha256: String)

/** One installable pack in the shelf index. [bytes] is the declared total of every file. */
data class ShelfPack(
    val id: String,
    val title: String,
    val private: Boolean,
    val bytes: Long,
    val files: List<ShelfFile>,
) {
    val clips: Int get() = files.size - 1
    val manifest: ShelfFile get() = files.first { it.name == SceneLocator.PACK_FILE }
}

/** A pack entry that was refused; [id] is null when it did not even have a usable id. */
data class ShelfSkip(val id: String?, val reason: String)

sealed class ShelfParse {
    data class Ok(val packs: List<ShelfPack>, val skipped: List<ShelfSkip>) : ShelfParse()
    data class Err(val reason: String) : ShelfParse()
}

/** Pure parser and validator for the shelf's index.json (schema inferscreen-shelf/1). Everything the
 *  downloader later trusts, it trusts only after passing here: ids and file names are the only things
 *  that become path segments, so they are matched against strict regexes. A bad top level is an Err; a
 *  bad pack entry is skipped with its reason so the other packs stay usable. */
object ShelfIndex {
    const val SCHEMA = "inferscreen-shelf/1"
    const val MAX_TOTAL = PackInstaller.MAX_BYTES
    private val ID = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")
    private val CLIP = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}\\.mp4")
    private val SHA256 = Regex("[0-9a-fA-F]{64}")

    fun isClipName(name: String): Boolean = CLIP.matches(name)

    fun parse(json: String): ShelfParse {
        val root = try { JSONObject(json) } catch (e: JSONException) {
            return ShelfParse.Err("index is not valid JSON")
        }
        if (root.opt("schema") != SCHEMA) return ShelfParse.Err("unsupported shelf schema")
        val arr = root.opt("packs") as? JSONArray ?: return ShelfParse.Err("index has no packs list")
        val packs = ArrayList<ShelfPack>()
        val skipped = ArrayList<ShelfSkip>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.opt(i) as? JSONObject
            if (o == null) { skipped += ShelfSkip(null, "pack entry ${i + 1} is not an object"); continue }
            val id = o.opt("id") as? String
            if (id == null || !ID.matches(id)) { skipped += ShelfSkip(null, "pack entry ${i + 1} has an invalid id"); continue }
            if (!seen.add(id)) { skipped += ShelfSkip(id, "listed twice"); continue }
            when (val r = parsePack(id, o)) {
                is Entry.Good -> packs += r.pack
                is Entry.Bad -> skipped += ShelfSkip(id, r.reason)
            }
        }
        return ShelfParse.Ok(packs, skipped)
    }

    private sealed class Entry {
        class Good(val pack: ShelfPack) : Entry()
        class Bad(val reason: String) : Entry()
    }

    private fun long(v: Any?): Long? = when (v) { is Int -> v.toLong(); is Long -> v; else -> null }

    private fun parsePack(id: String, o: JSONObject): Entry {
        val total = long(o.opt("bytes")) ?: return Entry.Bad("missing or invalid total bytes")
        if (total < 0) return Entry.Bad("negative total bytes")
        if (total > MAX_TOTAL) return Entry.Bad("pack is too large")
        val arr = o.opt("files") as? JSONArray ?: return Entry.Bad("no files list")
        val files = ArrayList<ShelfFile>()
        val names = HashSet<String>()
        var sum = 0L
        for (i in 0 until arr.length()) {
            val f = arr.opt(i) as? JSONObject ?: return Entry.Bad("file entry ${i + 1} is not an object")
            val name = f.opt("name") as? String ?: return Entry.Bad("file entry ${i + 1} has no name")
            if (name != SceneLocator.PACK_FILE && !CLIP.matches(name)) return Entry.Bad("unsafe file name")
            if (!names.add(name)) return Entry.Bad("$name is listed twice")
            val bytes = long(f.opt("bytes")) ?: return Entry.Bad("$name: missing or invalid bytes")
            if (bytes < 0) return Entry.Bad("$name: negative bytes")
            if (bytes > MAX_TOTAL) return Entry.Bad("$name: too large")
            val sha = f.opt("sha256") as? String
            if (sha == null || !SHA256.matches(sha)) return Entry.Bad("$name: missing or invalid sha256")
            sum += bytes
            files += ShelfFile(name, bytes, sha.lowercase())
        }
        if (SceneLocator.PACK_FILE !in names) return Entry.Bad("no pack.json entry")
        if (sum != total) return Entry.Bad("file sizes do not add up to the declared total")
        val title = (o.opt("title") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: id
        // pack.json first: it is parsed and checked before any clip is fetched.
        val ordered = files.sortedWith(compareBy({ it.name != SceneLocator.PACK_FILE }, { it.name }))
        return Entry.Good(ShelfPack(id, title, o.opt("private") == true, total, ordered))
    }
}
