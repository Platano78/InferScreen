package app.inferscreen.ui.cockpit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AskCwdFormatTest {

    @Test
    fun `home folder becomes tilde`() {
        assertEquals("~/project/inferscreen", AskCwdFormat.shorten("/home\u002Fuser/project/inferscreen"))
        assertEquals("~", AskCwdFormat.shorten("/home\u002Fuser"))
    }

    @Test
    fun `non-home path is kept`() {
        assertEquals("/etc/nginx", AskCwdFormat.shorten("/etc/nginx"))
        assertEquals("/homework/x", AskCwdFormat.shorten("/homework/x"))
    }

    @Test
    fun `exactly 44 characters is not cut`() {
        val p = "/" + "a".repeat(43)
        assertEquals(44, p.length)
        assertEquals(p, AskCwdFormat.shorten(p))
    }

    @Test
    fun `45 characters is cut to at most 44 with an ellipsis`() {
        val p = "/" + "a".repeat(44)
        val out = AskCwdFormat.shorten(p)
        assertTrue(out.length <= 44)
        assertTrue(out.contains("\u2026"))
    }

    @Test
    fun `long path keeps the last two segments whole and cuts the middle`() {
        val p = "/home\u002Fuser/project/some/very/deep/nested/folders/here/build/output"
        val out = AskCwdFormat.shorten(p)
        assertTrue(out.length <= 44)
        assertTrue(out, out.endsWith("/build/output"))
        assertTrue(out, out.startsWith("~/"))
        assertTrue(out.contains("\u2026"))
    }

    @Test
    fun `one very long segment keeps its end`() {
        val seg = "x".repeat(30) + "ENDOFSEGMENT"
        val p = "/srv/" + "y".repeat(80) + "/" + seg
        val out = AskCwdFormat.shorten(p)
        assertTrue(out.length <= 44)
        assertTrue(out, out.endsWith("ENDOFSEGMENT"))
        val lone = AskCwdFormat.shorten("/" + "z".repeat(100) + "TAIL")
        assertTrue(lone.length <= 44)
        assertTrue(lone.endsWith("TAIL"))
    }

    @Test
    fun `empty string stays empty`() {
        assertEquals("", AskCwdFormat.shorten(""))
    }

    private fun assertNoLoneSurrogate(s: String) {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) {
                assertTrue("lone high at $i in $s", i + 1 < s.length && Character.isLowSurrogate(s[i + 1]))
                i += 2
            } else {
                assertTrue("lone low at $i in $s", !Character.isLowSurrogate(c))
                i++
            }
        }
    }

    @Test
    fun `emoji segments never leave a lone surrogate`() {
        val e = "\uD83D\uDE00" // one emoji, two UTF-16 units
        for (headPad in 0..3) {
            val p = "/" + "a".repeat(headPad) + (e.repeat(6) + "/").repeat(5) + e.repeat(3)
            val out = AskCwdFormat.shorten(p)
            assertTrue(out.length <= 44)
            assertNoLoneSurrogate(out)
        }
        // single huge emoji-only segment: the tail fallback must not start on a low surrogate
        for (n in 30..60) {
            val out = AskCwdFormat.shorten("/" + e.repeat(n))
            assertTrue(out.length <= 44)
            assertNoLoneSurrogate(out)
        }
    }
}
