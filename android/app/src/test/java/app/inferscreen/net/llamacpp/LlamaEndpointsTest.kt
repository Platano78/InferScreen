package app.inferscreen.net.llamacpp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaEndpointsTest {

    @Test fun `valid endpoint with an explicit port`() {
        val r = LlamaEndpoints.parse("http://10.0.1.50:8080")
        assertEquals(emptyList<LlamaRejected>(), r.rejected)
        assertEquals(listOf(LlamaEndpoint("http://10.0.1.50:8080", "10.0.1.50", 8080, null)), r.endpoints)
    }

    @Test fun `label after equals, comma and newline separators, default ports`() {
        val r = LlamaEndpoints.parse("http://a:8080=desk,\nhttps://b\nhttp://c")
        assertEquals(
            listOf(
                LlamaEndpoint("http://a:8080", "a", 8080, "desk"),
                LlamaEndpoint("https://b:443", "b", 443, null),
                LlamaEndpoint("http://c:80", "c", 80, null),
            ),
            r.endpoints,
        )
        assertTrue(r.rejected.isEmpty())
    }

    @Test fun `a bad scheme is rejected with the entry and a reason`() {
        val r = LlamaEndpoints.parse("ftp://h:1, http://ok:2")
        assertEquals(listOf("http://ok:2"), r.endpoints.map { it.baseUrl })
        assertEquals(1, r.rejected.size)
        assertEquals("ftp://h:1", r.rejected[0].entry)
        assertTrue(r.rejected[0].reason.contains("http"))
    }

    @Test fun `a missing host is rejected`() {
        val r = LlamaEndpoints.parse("http://:8080, http://")
        assertTrue(r.endpoints.isEmpty())
        assertEquals(2, r.rejected.size)
    }

    @Test fun `junk and a path are rejected`() {
        val r = LlamaEndpoints.parse("not a url, http://h:1/v1")
        assertTrue(r.endpoints.isEmpty())
        assertEquals(2, r.rejected.size)
    }

    @Test fun `duplicates are dropped and the first label wins`() {
        val r = LlamaEndpoints.parse("http://h:1=one, http://h:1=two, http://H:1")
        assertEquals(1, r.endpoints.size)
        assertEquals("one", r.endpoints[0].label)
        assertTrue(r.rejected.isEmpty())
    }

    @Test fun `more than twelve endpoints keeps twelve and rejects the rest`() {
        val raw = (1..14).joinToString(",") { "http://h:$it" }
        val r = LlamaEndpoints.parse(raw)
        assertEquals(12, r.endpoints.size)
        assertEquals(2, r.rejected.size)
        assertEquals("http://h:13", r.rejected[0].entry)
    }

    @Test fun `blank and null input is empty with nothing rejected`() {
        assertTrue(LlamaEndpoints.parse(null).endpoints.isEmpty())
        val r = LlamaEndpoints.parse("  ,\n ")
        assertTrue(r.endpoints.isEmpty()); assertTrue(r.rejected.isEmpty())
        assertNull(LlamaEndpoints.parse("http://h:1=").endpoints[0].label)
    }
}
