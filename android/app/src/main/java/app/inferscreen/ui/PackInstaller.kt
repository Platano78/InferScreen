package app.inferscreen.ui

import java.io.File
import java.io.IOException

/** One folder under the import directory that holds a pack.json. [error] non-null = not installable
 *  (shown with its reason, no button). [id] and [title] are null when the manifest did not parse. */
data class ImportCandidate(
    val folder: File,
    val id: String?,
    val title: String?,
    val clips: Int,
    val bytes: Long,
    val installed: Boolean,
    val error: String?,
)

sealed class InstallResult {
    data class Ok(val id: String, val clips: Int) : InstallResult()
    data class Refused(val reason: String) : InstallResult()
}

/** Installs a scene pack from "a directory of files" into files/scenes/<id>/ without root. The source is
 *  only a folder (today Android/data/<pkg>/files/import/<name>/, later an HTTP download target). Plain
 *  java.io, no Android imports.
 *
 *  File set (same contract as scripts/scene-push.sh): pack.json plus every regular file named like a safe
 *  .mp4 in clips/panel/ when that directory exists, else in the folder root. Nothing else is copied, and
 *  nothing whose canonical path leaves the folder.
 *
 *  Atomic: copy into scenes/.staging-<id>, then swap by rename, so the presenter sees the whole old pack
 *  or the whole new one. Never writes scenes/active: the owner picks the pack like any other. */
object PackInstaller {
    const val MAX_BYTES = 512L * 1024 * 1024
    const val MIN_FREE_AFTER = 100L * 1024 * 1024
    private const val STAGING = ".staging-"
    private const val OLD = ".old-"
    private val CLIP_NAME = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}\\.mp4")

    private class Plan(val id: String, val title: String?, val manifest: ByteArray, val clips: List<File>) {
        val bytes: Long get() = manifest.size.toLong() + clips.sumOf { it.length() }
    }

    private class Inspected(val plan: Plan?, val id: String?, val title: String?, val clips: Int, val bytes: Long, val error: String?)

    private fun inside(root: File, f: File): Boolean = try {
        f.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())
    } catch (e: IOException) { false }

    private fun inspect(folder: File): Inspected {
        val manifestFile = File(folder, SceneLocator.PACK_FILE)
        if (!manifestFile.isFile) return Inspected(null, null, null, 0, 0, "pack.json is missing")
        if (!inside(folder, manifestFile)) return Inspected(null, null, null, 0, 0, "pack.json is outside the folder")
        val bytes = try { manifestFile.readBytes() } catch (e: IOException) {
            return Inspected(null, null, null, 0, 0, "pack.json is unreadable")
        }
        val pack = when (val r = ScenePack.parse(String(bytes, Charsets.UTF_8))) {
            is PackParse.Ok -> r.pack
            is PackParse.Err -> return Inspected(null, null, null, 0, 0, r.error.reason)
        }
        val title = pack.title?.takeIf { it.isNotBlank() }
        if (!SceneLocator.isValidId(pack.id)) return Inspected(null, null, title, 0, 0, "invalid pack id")
        val panel = File(File(folder, "clips"), "panel")
        val srcDir = if (panel.isDirectory && inside(folder, panel)) panel else folder
        val clips = srcDir.listFiles().orEmpty()
            .filter { it.isFile && CLIP_NAME.matches(it.name) && inside(folder, it) }
            .sortedBy { it.name }
        val plan = Plan(pack.id, title, bytes, clips)
        if (clips.isEmpty()) return Inspected(null, pack.id, title, 0, plan.bytes, "no clips (.mp4) found")
        return Inspected(plan, pack.id, title, clips.size, plan.bytes, null)
    }

    /** One candidate per subfolder of [importDir] that holds a pack.json, sorted by folder name. */
    fun scan(importDir: File, filesDir: File): List<ImportCandidate> {
        val dirs = importDir.listFiles()?.filter { it.isDirectory && File(it, SceneLocator.PACK_FILE).exists() }.orEmpty()
        return dirs.sortedBy { it.name }.map { d ->
            val i = inspect(d)
            val installed = i.id != null && SceneLocator.isValidId(i.id) &&
                File(File(File(filesDir, SceneLocator.SCENES_DIR), i.id), SceneLocator.PACK_FILE).isFile
            ImportCandidate(d, i.id, i.title, i.clips, i.bytes, installed, i.error)
        }
    }

    fun mb(bytes: Long): Long = (bytes + 1024 * 1024 - 1) / (1024 * 1024)

    fun install(candidateDir: File, filesDir: File, freeBytes: Long, progress: (done: Int, total: Int) -> Unit): InstallResult {
        val i = inspect(candidateDir)
        val plan = i.plan ?: return InstallResult.Refused(i.error ?: "not installable")
        val total = plan.bytes
        if (total > MAX_BYTES) return InstallResult.Refused("pack is too large: ${mb(total)} MB, limit ${mb(MAX_BYTES)} MB")
        if (freeBytes - total < MIN_FREE_AFTER) {
            return InstallResult.Refused("not enough space: need ${mb(total + MIN_FREE_AFTER)} MB")
        }
        val scenes = File(filesDir, SceneLocator.SCENES_DIR)
        val staging = File(scenes, STAGING + plan.id)
        val old = File(scenes, OLD + plan.id)
        val live = File(scenes, plan.id)
        try {
            if (!scenes.isDirectory && !scenes.mkdirs()) return InstallResult.Refused("cannot create scenes directory")
            cleanStale(scenes)
            if (!staging.mkdirs()) return InstallResult.Refused("cannot create staging directory")
            val n = plan.clips.size + 1
            progress(0, n)
            // The manifest is written from the bytes that were parsed, not re-read from the source.
            File(staging, SceneLocator.PACK_FILE).writeBytes(plan.manifest)
            if (File(staging, SceneLocator.PACK_FILE).length() != plan.manifest.size.toLong()) throw IOException("pack.json length mismatch")
            progress(1, n)
            plan.clips.forEachIndexed { k, src ->
                val dst = File(staging, src.name)
                val expect = src.length()
                src.inputStream().use { ins -> dst.outputStream().use { ins.copyTo(it) } }
                if (dst.length() != expect || src.length() != expect) throw IOException("${src.name} changed or was copied short")
                progress(k + 2, n)
            }
        } catch (e: IOException) {
            staging.deleteRecursively()
            return InstallResult.Refused("copy failed: ${e.message ?: "I/O error"}")
        }
        val hadOld = live.exists()
        if (hadOld && !live.renameTo(old)) {
            staging.deleteRecursively()
            return InstallResult.Refused("could not move the installed pack aside")
        }
        if (!staging.renameTo(live)) {
            if (hadOld) old.renameTo(live)
            staging.deleteRecursively()
            return InstallResult.Refused("could not put the new pack in place")
        }
        if (hadOld) old.deleteRecursively()
        return InstallResult.Ok(plan.id, plan.clips.size)
    }

    /** Leftovers of an interrupted install. A `.old-<id>` whose `<id>` is gone is the pack a crash took
     *  away between the two renames: put it back rather than delete it. */
    private fun cleanStale(scenes: File) {
        for (d in scenes.listFiles().orEmpty()) {
            when {
                d.name.startsWith(STAGING) -> d.deleteRecursively()
                d.name.startsWith(OLD) -> {
                    val live = File(scenes, d.name.removePrefix(OLD))
                    if (!live.exists() && SceneLocator.isValidId(live.name) && d.renameTo(live)) Unit else d.deleteRecursively()
                }
            }
        }
    }
}
