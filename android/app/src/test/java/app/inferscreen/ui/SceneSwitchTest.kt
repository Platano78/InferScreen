package app.inferscreen.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SceneSwitchTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun realPackText(): String = TestPacks.V1_TEXT

    private fun install(filesDir: File, id: String, text: String) {
        val d = File(File(filesDir, "scenes"), id)
        d.mkdirs()
        File(d, "pack.json").writeText(text)
    }

    private fun withPrivate(flag: Boolean?, title: String?): String {
        val o = org.json.JSONObject(realPackText())
        if (flag != null) o.put("private", flag)
        if (title != null) o.put("title", title)
        return o.toString()
    }

    // --- list ---

    @Test fun listIsSortedAndFlagsBrokenPacksAndSkipsDirsWithoutManifest() {
        val fd = tmp.newFolder("files")
        install(fd, "zeta", withPrivate(true, "Zeta Town"))
        install(fd, "alpha", withPrivate(false, null))
        install(fd, "broken", "{ not json")
        File(File(fd, "scenes"), "empty").mkdirs()
        File(File(fd, "scenes"), "active").writeText("alpha\n")
        val l = SceneLocator.list(fd)
        assertEquals(listOf("alpha", "broken", "zeta"), l.map { it.id })
        val alpha = l[0]
        assertTrue(alpha.ok); assertFalse(alpha.`private`); assertNull(alpha.error)
        assertNotNull(alpha.title)
        assertFalse(l[1].ok); assertNotNull(l[1].error); assertEquals("broken", l[1].title)
        assertTrue(l[2].ok); assertTrue(l[2].`private`); assertEquals("Zeta Town", l[2].title)
    }

    @Test fun listOfMissingScenesDirIsEmpty() {
        assertTrue(SceneLocator.list(tmp.newFolder("none")).isEmpty())
    }

    // --- shouldReload ---

    @Test fun shouldReloadTable() {
        assertFalse(SceneLocator.shouldReload("a", 5L, "a", 5L))
        assertFalse(SceneLocator.shouldReload(null, 0L, null, 0L))
        assertTrue(SceneLocator.shouldReload("a", 5L, "b", 5L))
        assertTrue(SceneLocator.shouldReload("a", 5L, "a", 6L))
        assertTrue(SceneLocator.shouldReload(null, 0L, "a", 5L))
        assertTrue(SceneLocator.shouldReload("a", 5L, null, 0L))
    }

    // --- SceneSwitch.write ---

    @Test fun writeMakesAnInstalledPackActiveWithOneWholeLine() {
        val fd = tmp.newFolder("files")
        install(fd, "alpha", withPrivate(null, null))
        install(fd, "beta", withPrivate(null, null))
        assertNull(SceneSwitch.write(fd, "alpha", "debug"))
        assertEquals("alpha\n", File(File(fd, "scenes"), "active").readText())
        assertNull(SceneSwitch.write(fd, "beta", "settings"))
        assertEquals("beta\n", File(File(fd, "scenes"), "active").readText())
        assertFalse(File(File(fd, "scenes"), ".active.tmp").exists())
        assertTrue(SceneLocator.load(fd) is SceneState.Ready)
    }

    @Test fun writeRefusesNotInstalledBrokenAndInvalidIdsAndLeavesActiveAlone() {
        val fd = tmp.newFolder("files")
        install(fd, "alpha", withPrivate(null, null))
        install(fd, "broken", "{ not json")
        File(File(fd, "scenes"), "empty").mkdirs()
        assertNull(SceneSwitch.write(fd, "alpha", "debug"))
        for (id in listOf("ghost", "broken", "empty", "../alpha", "", "a b")) {
            assertNotNull("id '$id' must be refused", SceneSwitch.write(fd, id, "debug"))
        }
        assertEquals("alpha\n", File(File(fd, "scenes"), "active").readText())
    }

    @Test fun writeRefusalCreatesNoActiveFile() {
        val fd = tmp.newFolder("files")
        assertNotNull(SceneSwitch.write(fd, "ghost", "debug"))
        assertFalse(File(File(fd, "scenes"), "active").exists())
    }
}
