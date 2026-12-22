package app.inferscreen.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PackInstallerTest {

    @get:Rule val tmp = TemporaryFolder()

    private val GIB = 1024L * 1024 * 1024

    private fun packText(): String {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val f = File(d, "art/scenes/railyard/pack.json")
            if (f.isFile) return f.readText()
            d = d.parentFile
        }
        fail("art/scenes/railyard/pack.json not reachable")
        error("unreachable")
    }

    private val id: String get() = (ScenePack.parse(packText()) as PackParse.Ok).pack.id

    private lateinit var files: File
    private lateinit var src: File

    private fun setup(): Unit {
        files = tmp.newFolder("files")
        src = tmp.newFolder("import", "mypack")
    }

    private fun clip(dir: File, name: String, text: String = name) { dir.mkdirs(); File(dir, name).writeText(text) }

    private fun flat(text: String = packText()) {
        File(src, "pack.json").writeText(text)
        clip(src, "a.mp4"); clip(src, "b_1.mp4")
    }

    private fun install(free: Long = GIB, onProgress: (Int, Int) -> Unit = { _, _ -> }) =
        PackInstaller.install(src, files, free, onProgress)

    private fun scenes() = File(files, "scenes")

    @Test fun flatLayoutInstallsManifestAndClips() {
        setup(); flat()
        val seen = ArrayList<Pair<Int, Int>>()
        val r = install { d, t -> seen.add(d to t) }
        assertEquals(InstallResult.Ok(id, 2), r)
        val dst = File(scenes(), id)
        assertEquals(setOf("pack.json", "a.mp4", "b_1.mp4"), dst.list()!!.toSet())
        assertEquals("a.mp4", File(dst, "a.mp4").readText())
        assertEquals(3 to 3, seen.last())
        assertTrue(File(src, "a.mp4").exists())
    }

    @Test fun panelLayoutUsedWhenPresent() {
        setup()
        File(src, "pack.json").writeText(packText())
        clip(src, "rootonly.mp4")
        clip(File(src, "clips/panel"), "p1.mp4")
        assertEquals(InstallResult.Ok(id, 1), install())
        assertEquals(setOf("pack.json", "p1.mp4"), File(scenes(), id).list()!!.toSet())
    }

    @Test fun unparseableManifestRefusedWritesNothing() {
        setup(); flat("{\"schema\":\"x/9\"}")
        val r = install()
        assertTrue(r is InstallResult.Refused)
        assertFalse((r as InstallResult.Refused).reason.isBlank())
        assertFalse(scenes().exists() && scenes().list()!!.isNotEmpty())
    }

    @Test fun invalidIdRefused() {
        setup()
        val bad = org.json.JSONObject(packText()).put("id", "../evil").toString()
        flat(bad)
        assertTrue(install() is InstallResult.Refused)
        assertFalse(scenes().exists() && scenes().list()!!.isNotEmpty())
        assertFalse(File(files, "evil").exists())
    }

    @Test fun zeroClipsRefused() {
        setup(); File(src, "pack.json").writeText(packText())
        assertTrue(install() is InstallResult.Refused)
        assertFalse(File(scenes(), id).exists())
    }

    @Test fun badNamesNotCopied() {
        setup(); flat()
        clip(src, "has space.mp4"); clip(src, ".hidden.mp4"); clip(src, "UP.MP4"); clip(src, "notes.txt"); clip(src, "x.mp4.part")
        File(src, "sub.mp4").mkdirs()
        assertEquals(InstallResult.Ok(id, 2), install())
        assertEquals(setOf("pack.json", "a.mp4", "b_1.mp4"), File(scenes(), id).list()!!.toSet())
    }

    @Test fun symlinkEscapeSkipped() {
        setup(); flat()
        val outside = tmp.newFile("outside.mp4")
        try { java.nio.file.Files.createSymbolicLink(File(src, "link.mp4").toPath(), outside.toPath()) } catch (e: Exception) { return }
        assertEquals(InstallResult.Ok(id, 2), install())
        assertFalse(File(scenes(), "$id/link.mp4").exists())
    }

    @Test fun sizeCapRefusedWritesNothing() {
        setup(); flat()
        java.io.RandomAccessFile(File(src, "big.mp4"), "rw").use { it.setLength(PackInstaller.MAX_BYTES + 1) }
        val r = install(free = 100 * GIB)
        assertTrue(r is InstallResult.Refused)
        assertFalse(scenes().exists() && scenes().list()!!.isNotEmpty())
    }

    @Test fun freeSpaceRefusedWritesNothing() {
        setup(); flat()
        val r = install(free = 50L * 1024 * 1024)
        assertTrue((r as InstallResult.Refused).reason.startsWith("not enough space: need "))
        assertFalse(scenes().exists() && scenes().list()!!.isNotEmpty())
    }

    @Test fun reinstallReplacesFullyAndLeavesNoTemps() {
        setup(); flat()
        val dst = File(scenes(), id)
        dst.mkdirs(); File(dst, "pack.json").writeText("old"); clip(dst, "oldonly.mp4")
        File(dst, "pack.json").setLastModified(1000L)
        clip(File(scenes(), ".staging-$id"), "junk.mp4")
        clip(File(scenes(), ".staging-zzz"), "junk.mp4")
        clip(File(scenes(), ".old-zzz"), "junk.mp4"); clip(File(scenes(), "zzz"), "z.mp4")
        File(src, "a.mp4").writeText("new-a")
        assertEquals(InstallResult.Ok(id, 2), install())
        assertEquals(setOf("pack.json", "a.mp4", "b_1.mp4"), dst.list()!!.toSet())
        assertEquals("new-a", File(dst, "a.mp4").readText())
        assertTrue(File(dst, "pack.json").lastModified() > 1000L)
        assertEquals(setOf(id, "zzz"), scenes().list()!!.toSet())
    }

    @Test fun orphanOldDirIsRestoredNotDeleted() {
        setup(); flat()
        clip(File(scenes(), ".old-keeper"), "k.mp4")
        assertEquals(InstallResult.Ok(id, 2), install())
        assertTrue(File(scenes(), "keeper/k.mp4").isFile)
    }

    @Test fun activeFileUntouched() {
        setup(); flat()
        scenes().mkdirs()
        val active = File(scenes(), "active"); active.writeText("harbor\n")
        val before = active.readBytes(); val mt = active.lastModified()
        assertEquals(InstallResult.Ok(id, 2), install())
        assertArrayEquals(before, active.readBytes())
        assertEquals(mt, active.lastModified())
    }

    @Test fun scanReportsInstalledAndErrors() {
        setup(); flat()
        val bad = File(src.parentFile, "broken"); bad.mkdirs(); File(bad, "pack.json").writeText("nope")
        File(src.parentFile, "nopack").mkdirs()
        var c = PackInstaller.scan(src.parentFile, files)
        assertEquals(listOf("broken", "mypack"), c.map { it.folder.name })
        assertTrue(c[0].error != null && c[0].id == null)
        assertEquals(id, c[1].id); assertEquals(2, c[1].clips); assertFalse(c[1].installed); assertEquals(null, c[1].error)
        install()
        c = PackInstaller.scan(src.parentFile, files)
        assertTrue(c[1].installed)
    }
}
