package app.inferscreen.net.llamacpp

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

/** The real [DirectHttp.send] against a real loopback HTTP server. The fakes in the other tests never ran it, and a
 *  first version set the body up after connect(): every request with a body died with "Already connected". */
class DirectHttpSendTest {
    private lateinit var server: ServerSocket
    private val seen = java.util.Collections.synchronizedList(ArrayList<String>())

    /** A plain socket speaking just enough HTTP/1.1: reads the head, then Content-Length bytes, answers 200. */
    @Before fun up() {
        server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        Thread {
            try {
                while (true) server.accept().use { s ->
                    val inp = s.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) { val c = inp.read(); if (c < 0) break; head.append(c.toChar()) }
                    val lines = head.toString().split("\r\n")
                    fun header(n: String) = lines.firstOrNull { it.startsWith("$n:", ignoreCase = true) }?.substringAfter(":")?.trim()
                    val len = header("Content-Length")?.toInt() ?: 0
                    val body = ByteArray(len); var off = 0
                    while (off < len) { val n = inp.read(body, off, len - off); if (n < 0) break; off += n }
                    val first = lines[0].split(" ")
                    seen += "${first[0]} ${first[1]} ct=${header("Content-Type")} body=${String(body, Charsets.UTF_8)}"
                    val out = "{\"success\":true}"
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${out.length}\r\nConnection: close\r\n\r\n$out".toByteArray())
                    s.getOutputStream().flush()
                }
            } catch (e: Exception) { /* closed */ }
        }.apply { isDaemon = true }.start()
    }

    @After fun down() { server.close() }

    private fun base() = "http://127.0.0.1:${server.localPort}"

    @Test fun `a POST with a JSON body arrives with its body and content type`() {
        val r = DirectHttp.send("POST", base() + "/models/load", "{\"model\":\"tiny-a\"}", 5000)
        assertEquals(LlamaReply.Http(200, "{\"success\":true}"), r)
        assertEquals(listOf("POST /models/load ct=application/json body={\"model\":\"tiny-a\"}"), seen.toList())
    }

    @Test fun `a POST without a body arrives empty`() {
        val r = DirectHttp.send("POST", base() + "/api/models/unload/org/tiny-c", null, 5000)
        assertTrue(r is LlamaReply.Http && r.code == 200)
        // The platform may add its own default Content-Type to an empty POST; what matters is method, path and no body.
        assertEquals(1, seen.size)
        assertTrue(seen[0], seen[0].startsWith("POST /api/models/unload/org/tiny-c ct=") && seen[0].endsWith(" body="))
    }

    @Test fun `a GET arrives as a GET`() {
        val r = DirectHttp.send("GET", base() + "/upstream/tiny-a/health", null, 5000)
        assertTrue(r is LlamaReply.Http && r.code == 200)
        assertEquals(listOf("GET /upstream/tiny-a/health ct=null body="), seen.toList())
    }

    @Test fun `no other method is accepted`() {
        try { DirectHttp.send("DELETE", base() + "/x", null, 5000); assertTrue("must throw", false) } catch (e: IllegalArgumentException) { }
        assertTrue(seen.isEmpty())
    }

    @Test fun `an id with a part made only of dots is not sendable`() {
        for (bad in listOf("..", ".", "../running", "a/../b", "a/./b", "...")) assertFalse(bad, ModelControl.sendable(bad))
        for (ok in listOf("tiny-a", "org/tiny-c", "smollm:135m", "a..b", ".hidden", "v1.5")) assertTrue(ok, ModelControl.sendable(ok))
    }
}
