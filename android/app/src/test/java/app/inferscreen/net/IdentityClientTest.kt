package app.inferscreen.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildMultipartBodyTest {

    @Test
    fun `pins the exact multipart byte shape for one file field`() {
        val body = buildMultipartBody(
            boundary = "B1",
            fieldName = "file",
            filename = "frame.jpg",
            contentType = "image/jpeg",
            payload = byteArrayOf(1, 2, 3),
        )
        val expected = (
            "--B1\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"frame.jpg\"\r\n" +
                "Content-Type: image/jpeg\r\n" +
                "\r\n"
            ).toByteArray(Charsets.UTF_8) +
            byteArrayOf(1, 2, 3) +
            "\r\n--B1--\r\n".toByteArray(Charsets.UTF_8)
        assertTrue(expected.contentEquals(body))
    }

    @Test
    fun `the raw payload bytes are copied through unmodified`() {
        val payload = ByteArray(300) { (it % 256).toByte() }
        val body = buildMultipartBody("boundaryXYZ", "file", "frame.jpg", "image/jpeg", payload)
        val bodyText = String(body, Charsets.ISO_8859_1)
        val headerEnd = bodyText.indexOf("\r\n\r\n") + 4
        val extracted = body.copyOfRange(headerEnd, headerEnd + payload.size)
        assertTrue(payload.contentEquals(extracted))
    }
}

class ParseRecognizeResponseTest {

    @Test
    fun `a matched subject parses to Match with its subject and similarity`() {
        val body = """
            { "result" : [ { "box" : { "probability" : 0.93259, "x_max" : 385, "y_max" : 417, "x_min" : 174, "y_min" : 158 },
                "subjects" : [ { "subject" : "testsubject", "similarity" : 1.0 } ] } ] }
        """.trimIndent()
        val result = parseRecognizeResponse(body) as IdentityResult.Match
        assertEquals("testsubject", result.subject)
        assertEquals(1.0, result.similarity, 1e-9)
    }

    @Test
    fun `empty subjects on a detected face parses to Unknown`() {
        val body = """{ "result" : [ { "box" : {}, "subjects" : [] } ] }"""
        assertEquals(IdentityResult.Unknown, parseRecognizeResponse(body))
    }

    @Test
    fun `an empty result array parses to Unknown`() {
        assertEquals(IdentityResult.Unknown, parseRecognizeResponse("""{ "result" : [] }"""))
    }

    @Test
    fun `a missing result key parses to Unknown`() {
        assertEquals(IdentityResult.Unknown, parseRecognizeResponse("""{}"""))
    }

    @Test
    fun `the highest-similarity subject wins when more than one is present`() {
        val body = """
            { "result" : [ { "subjects" : [
                { "subject" : "low", "similarity" : 0.4 },
                { "subject" : "high", "similarity" : 0.9 }
            ] } ] }
        """.trimIndent()
        val result = parseRecognizeResponse(body) as IdentityResult.Match
        assertEquals("high", result.subject)
        assertEquals(0.9, result.similarity, 1e-9)
    }

    @Test
    fun `malformed (non-JSON) body parses to Failure, never throws`() {
        val result = parseRecognizeResponse("not json at all")
        assertTrue(result is IdentityResult.Failure)
    }
}
