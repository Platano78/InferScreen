package app.inferscreen.ui

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class ShelfPhase { DOWNLOADING, INSTALLING }

enum class ShelfState { NEW, REPLACES, SAME }

enum class Verified { OK, SIZE_MISMATCH, CHECKSUM_MISMATCH }

/** Fetches the shelf index and downloads one pack into the app's cache, then hands the verified
 *  directory to [PackInstaller]. Nothing reaches the installer unless every file's size and sha256
 *  match the index; the cache copy is always deleted afterwards. Blocking: call from a background
 *  thread. Plain HttpURLConnection, no redirects (a redirect could leave the shelf host). */
object ShelfDownloader {
    private const val CONNECT_MS = 5_000
    private const val READ_MS = 20_000
    private const val INDEX_CAP = 1024 * 1024
    private const val CACHE_DIR = "shelf-dl"

    /** The download lands in the cache and is copied again by the installer: two copies at once. */
    fun enoughSpace(freeBytes: Long, packBytes: Long): Boolean = freeBytes - 2 * packBytes >= PackInstaller.MIN_FREE_AFTER

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = CONNECT_MS
        c.readTimeout = READ_MS
        c.instanceFollowRedirects = false
        c.requestMethod = "GET"
        return c
    }

    /** Fetches and parses `<shelfUrl>/index.json`, capped at 1 MiB. Failures come back as [ShelfParse.Err]. */
    fun fetchIndex(shelfUrl: String): ShelfParse {
        var c: HttpURLConnection? = null
        return try {
            c = open("$shelfUrl/index.json")
            if (c.responseCode != 200) return ShelfParse.Err("HTTP ${c.responseCode}")
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > INDEX_CAP) return ShelfParse.Err("index is larger than 1 MiB")
                }
            }
            ShelfIndex.parse(String(out.toByteArray(), Charsets.UTF_8))
        } catch (e: IOException) {
            ShelfParse.Err(e.message ?: e.javaClass.simpleName)
        } finally {
            c?.disconnect()
        }
    }

    /** Streams [ins] into [target] through SHA-256 while counting. Aborts as soon as more than
     *  [declaredBytes] arrive. On anything but [Verified.OK] the target is deleted. */
    fun verifyToFile(ins: InputStream, declaredBytes: Long, sha256: String, target: File): Verified {
        val md = MessageDigest.getInstance("SHA-256")
        var count = 0L
        var result = Verified.OK
        try {
            target.outputStream().use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    // Never ask for more than one byte past the declared size: that byte is the proof of "too long".
                    val want = minOf(buf.size.toLong(), declaredBytes - count + 1).toInt()
                    val n = ins.read(buf, 0, want)
                    if (n < 0) break
                    count += n
                    if (count > declaredBytes) { result = Verified.SIZE_MISMATCH; return@use }
                    md.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
            if (result == Verified.OK) {
                if (count != declaredBytes || target.length() != declaredBytes) result = Verified.SIZE_MISMATCH
                else if (!hex(md.digest()).equals(sha256, ignoreCase = true)) result = Verified.CHECKSUM_MISMATCH
            }
        } catch (e: IOException) {
            target.delete()
            throw e
        }
        if (result != Verified.OK) target.delete()
        return result
    }

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    fun sha256Hex(f: File): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(16 * 1024)
            while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        hex(md.digest())
    } catch (e: IOException) { null }

    /** SAME only when every file the index lists is installed with the same size and sha256 and the
     *  install holds no other .mp4. Sizes are checked first (no hashing on a mismatch). File reads:
     *  call off the main thread. */
    fun state(filesDir: File, pack: ShelfPack): ShelfState {
        val dir = File(File(filesDir, SceneLocator.SCENES_DIR), pack.id)
        if (!File(dir, SceneLocator.PACK_FILE).isFile) return ShelfState.NEW
        val names = pack.files.map { it.name }.toSet()
        val extra = dir.listFiles()?.any { it.isFile && it.name.endsWith(".mp4", ignoreCase = true) && it.name !in names } ?: true
        if (extra) return ShelfState.REPLACES
        for (f in pack.files) {
            val i = File(dir, f.name)
            if (!i.isFile || i.length() != f.bytes) return ShelfState.REPLACES
        }
        for (f in pack.files) {
            if (!sha256Hex(File(dir, f.name)).equals(f.sha256, ignoreCase = true)) return ShelfState.REPLACES
        }
        return ShelfState.SAME
    }

    /** Downloads, verifies and installs [pack]. Never activates. The cache directory for this pack is
     *  wiped before and deleted after, whatever happens. */
    fun download(
        shelfUrl: String,
        pack: ShelfPack,
        filesDir: File,
        cacheDir: File,
        progress: (ShelfPhase, Int, Int) -> Unit,
    ): InstallResult {
        if (!SceneLocator.isValidId(pack.id)) return InstallResult.Refused("invalid pack id")
        if (!enoughSpace(filesDir.usableSpace, pack.bytes)) return InstallResult.Refused("not enough space")
        val dir = File(File(cacheDir, CACHE_DIR), pack.id)
        try {
            dir.deleteRecursively()
            if (!dir.mkdirs()) return InstallResult.Refused("cannot create the download directory")
            val total = pack.files.size
            progress(ShelfPhase.DOWNLOADING, 0, total)
            for ((k, f) in pack.files.withIndex()) {
                val target = File(dir, f.name)
                var c: HttpURLConnection? = null
                try {
                    c = open("$shelfUrl/${pack.id}/${f.name}")
                    if (c.responseCode != 200) return InstallResult.Refused("${f.name}: HTTP ${c.responseCode}")
                    val v = c.inputStream.use { verifyToFile(it, f.bytes, f.sha256, target) }
                    when (v) {
                        Verified.OK -> {}
                        Verified.SIZE_MISMATCH -> return InstallResult.Refused("${f.name}: size mismatch")
                        Verified.CHECKSUM_MISMATCH -> return InstallResult.Refused("${f.name}: checksum mismatch")
                    }
                } finally {
                    c?.disconnect()
                }
                progress(ShelfPhase.DOWNLOADING, k + 1, total)
                if (f.name == SceneLocator.PACK_FILE) {
                    // The installer files the pack under the id INSIDE pack.json: it must be the one the shelf listed.
                    val parsed = ScenePack.parse(target.readText())
                    if (parsed !is PackParse.Ok || parsed.pack.id != pack.id) {
                        return InstallResult.Refused("pack.json does not match the shelf entry")
                    }
                }
            }
            return PackInstaller.install(dir, filesDir, filesDir.usableSpace) { done, n -> progress(ShelfPhase.INSTALLING, done, n) }
        } catch (e: IOException) {
            return InstallResult.Refused(e.message ?: "I/O error")
        } finally {
            dir.deleteRecursively()
        }
    }
}
