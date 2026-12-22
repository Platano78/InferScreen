package app.inferscreen.ui.firstrun

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstRunLogicTest {
    // ---- address plan
    @Test fun `one private address gives its 253 other hosts`() {
        val h = AddressPlan.hosts(listOf("10.0.1.49"))
        assertEquals(253, h.size)
        assertFalse("10.0.1.49" in h)
        assertTrue(h.all { it.startsWith("10.0.1.") })
        assertTrue("10.0.1.1" in h && "10.0.1.254" in h)
        assertFalse("10.0.1.0" in h || "10.0.1.255" in h)
    }

    @Test fun `10 and 172 16 to 31 are accepted`() {
        assertEquals(253, AddressPlan.hosts(listOf("10.4.5.6")).size)
        assertEquals(253, AddressPlan.hosts(listOf("172.16.0.9")).size)
        assertEquals(253, AddressPlan.hosts(listOf("172.31.9.9")).size)
    }

    @Test fun `public and link local and shared space are rejected`() {
        for (a in listOf("172.32.0.5", "172.15.0.5", "8.8.8.8", "169.254.3.4", "100.64.1.1", "127.0.0.1", "not an ip", "10.0.1", "10.0.1.300")) {
            assertTrue(a, AddressPlan.hosts(listOf(a)).isEmpty())
        }
    }

    @Test fun `two private interfaces give two subnets`() {
        val h = AddressPlan.hosts(listOf("10.0.1.49", "10.0.0.7"))
        assertEquals(506, h.size)
        assertEquals(253, h.count { it.startsWith("10.0.1.") })
        assertEquals(253, h.count { it.startsWith("10.0.0.") })
    }

    @Test fun `two addresses in one subnet scan it once and skip both`() {
        val h = AddressPlan.hosts(listOf("10.0.1.49", "10.0.1.50"))
        assertEquals(252, h.size)
        assertEquals(h.size, h.toSet().size)
    }

    @Test fun `a wide interface still yields one slash 24`() {
        // The device sits in a /16; only its own /24 is scanned.
        assertEquals(253, AddressPlan.hosts(listOf("10.20.30.40")).size)
    }

    @Test fun `no addresses means no scan`() {
        assertTrue(AddressPlan.hosts(emptyList()).isEmpty())
    }

    // ---- first-run decision
    @Test fun `first run only in the public build with nothing stored`() {
        assertTrue(FirstRunDecision.isFirstRun(publicBuild = true, hasStoredServers = false, storedSourceIsDemo = false))
        assertFalse(FirstRunDecision.isFirstRun(true, hasStoredServers = true, storedSourceIsDemo = false))
        assertFalse(FirstRunDecision.isFirstRun(true, hasStoredServers = false, storedSourceIsDemo = true))
        assertFalse(FirstRunDecision.isFirstRun(false, hasStoredServers = false, storedSourceIsDemo = false))
        assertFalse(FirstRunDecision.isFirstRun(false, hasStoredServers = true, storedSourceIsDemo = true))
    }

    // ---- continue
    private val a = "http://10.0.1.5:8080"
    private val b = "http://10.0.1.6:11434"

    @Test fun `selection alone continues`() {
        val r = FirstRunContinue.resolve(listOf(a, b), "")
        assertEquals(FirstRunContinue.Result.Ready("$a,$b"), r)
    }

    @Test fun `typed alone continues`() {
        assertEquals(FirstRunContinue.Result.Ready(a), FirstRunContinue.resolve(emptyList(), "  $a  "))
    }

    @Test fun `selection and typed merge and dedupe`() {
        val r = FirstRunContinue.resolve(listOf(a), "$a, $b=nas")
        assertEquals(FirstRunContinue.Result.Ready("$a,$b=nas"), r)
    }

    @Test fun `nothing selected and nothing typed is not ready`() {
        assertEquals(FirstRunContinue.Result.Nothing, FirstRunContinue.resolve(emptyList(), "  "))
    }

    @Test fun `a bad typed entry rejects even with a selection`() {
        val r = FirstRunContinue.resolve(listOf(a), "ftp://x")
        assertTrue(r is FirstRunContinue.Result.Rejected)
        assertTrue((r as FirstRunContinue.Result.Rejected).message.contains("ftp://x"))
    }

    @Test fun `typed entries come first then selected rows`() {
        assertEquals(FirstRunContinue.Result.Ready("$b,$a"), FirstRunContinue.resolve(listOf(a), b))
    }

    @Test fun `12 selected plus one typed is refused not truncated`() {
        val sel = (1..12).map { "http://10.0.0.$it:8080" }
        val r = FirstRunContinue.resolve(sel, "http://10.0.0.99:8080")
        assertEquals(FirstRunContinue.Result.TooMany, r)
    }

    @Test fun `exactly the maximum is fine and a duplicate does not count`() {
        val sel = (1..12).map { "http://10.0.0.$it:8080" }
        val r = FirstRunContinue.resolve(sel, "http://10.0.0.3:8080") as FirstRunContinue.Result.Ready
        assertEquals(12, r.raw.split(',').size)
        assertTrue(r.raw.startsWith("http://10.0.0.3:8080,"))
    }

    // ---- sentences
    @Test fun `chips`() {
        assertEquals("llama.cpp", FirstRunText.chip(app.inferscreen.net.llamacpp.DirectKind.LLAMA_CPP))
        assertEquals("Ollama", FirstRunText.chip(app.inferscreen.net.llamacpp.DirectKind.OLLAMA))
        assertEquals("llama-swap", FirstRunText.chip(app.inferscreen.net.llamacpp.DirectKind.LLAMA_SWAP))
    }
}
