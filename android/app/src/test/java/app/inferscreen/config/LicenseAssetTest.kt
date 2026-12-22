package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** The public APK carries the app's own MIT notice (the licence requires it to accompany copies). The asset must be
 *  that licence: in the public repository it is compared with the root LICENSE, which is the licence readers see. */
class LicenseAssetTest {
    private fun up(rel: String): File? {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null) {
            val f = File(d, rel)
            if (f.isFile) return f
            d = d.parentFile
        }
        return null
    }

    private val asset get() = up("app/src/open/assets/licenses/LICENSE-InferScreen-MIT.txt")
        ?: up("src/open/assets/licenses/LICENSE-InferScreen-MIT.txt")

    @Test fun `the open build ships the MIT notice as an asset`() {
        val f = asset
        assertTrue("licence asset missing from the open source set", f != null)
        val t = f!!.readText()
        assertTrue(t.startsWith("MIT License"))
        assertTrue(t.contains("Permission is hereby granted, free of charge"))
        assertTrue(t.contains("THE SOFTWARE IS PROVIDED \"AS IS\""))
    }

    @Test fun `the asset is identical to the repository LICENSE when there is one`() {
        val root = up("LICENSE")
        assumeTrue("no root LICENSE in this tree (the private repository)", root != null && root.parentFile.resolve("android").isDirectory)
        assertEquals(root!!.readText(), asset!!.readText())
    }

    @Test fun `the open build ships the Apache 2 text that covers the bundled libraries`() {
        val f = up("app/src/open/assets/licenses/Apache-2.0.txt") ?: up("src/open/assets/licenses/Apache-2.0.txt")
        assertTrue("Apache-2.0.txt missing from the open source set", f != null)
        val t = f!!.readText()
        assertTrue(t.contains("Apache License"))
        assertTrue(t.contains("Version 2.0, January 2004"))
        assertTrue(t.contains("END OF TERMS AND CONDITIONS"))
    }
}
