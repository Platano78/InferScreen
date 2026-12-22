package app.inferscreen.net

import android.os.Handler
import android.os.Looper
import app.inferscreen.model.optDoubleOrNull
import app.inferscreen.model.optStringOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** One recognition outcome. Mirrors [FetchResult]'s discipline of never collapsing distinct
 *  facts into one bit: a network [Failure] and a clean 200-with-nobody-matched ([Unknown]) read
 *  very differently to a caller deciding whether to retry. Threshold comparison is NOT this
 *  client's job -- [Match] always carries the server's raw similarity; IdentityController
 *  compares it against ConfigStore's configured threshold. */
sealed class IdentityResult {
    data class Match(val subject: String, val similarity: Double) : IdentityResult()
    object NoFace : IdentityResult()
    object Unknown : IdentityResult()
    data class Failure(val message: String) : IdentityResult()
}

/** Talks to one CompreFace recognition endpoint. Mirrors [FleetClient]'s idioms deliberately --
 *  single-thread executor for I/O, plain `HttpURLConnection`, every result posted to the main
 *  thread via `Handler(Looper.getMainLooper())` -- so this reads as the same kind of class as
 *  the fleet client it sits beside, not a one-off.
 *
 *  Verified server contract (owner ran these against the real server): `POST
 *  {baseUrl}/api/v1/recognition/recognize?limit=1`, header `x-api-key`, `multipart/form-data`
 *  field `file`. A 400 response means "no face found" -- treated as [IdentityResult.NoFace]
 *  regardless of its body, per the spec ruling (any 400 = no face). */
class IdentityClient(private val baseUrl: String, private val apiKey: String) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun recognize(jpeg: ByteArray, onResult: (IdentityResult) -> Unit) {
        io.execute {
            val result = recognizeOnce(jpeg)
            main.post { onResult(result) }
        }
    }

    /** GRACEFUL shutdown (not shutdownNow) -- this class is one-shot, one request per instance,
     *  so a caller may (and should, to bound this executor's thread to one request's lifetime on
     *  a 1 GB device) call this immediately after [recognize]: it stops new tasks from being
     *  accepted but lets the just-submitted request finish, rather than interrupting the network
     *  call mid-flight the way FleetClient's shutdownNow (built for cancelling an ongoing POLL
     *  LOOP, not a single request) would. */
    fun shutdown() {
        io.shutdown()
    }

    private fun recognizeOnce(jpeg: ByteArray): IdentityResult {
        return try {
            val boundary = "----InferScreenIdentity${System.nanoTime()}"
            val body = buildMultipartBody(boundary, "file", "frame.jpg", "image/jpeg", jpeg)
            val url = URL("$baseUrl/api/v1/recognition/recognize?limit=1")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("x-api-key", apiKey)
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }
            try {
                conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                if (code == 400) return IdentityResult.NoFace
                if (code !in 200..299) return IdentityResult.Failure("HTTP $code")
                val text = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                parseRecognizeResponse(text)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            IdentityResult.Failure(e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        private const val TIMEOUT_MS = 10_000
    }
}

/** Builds the raw bytes of a single-field `multipart/form-data` body. Pure -- no HttpURLConnection
 *  involved -- so the exact byte shape can be pinned by a JVM test independent of any network
 *  stack. */
fun buildMultipartBody(boundary: String, fieldName: String, filename: String, contentType: String, payload: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    fun line(s: String) = out.write((s + "\r\n").toByteArray(Charsets.UTF_8))
    line("--$boundary")
    line("Content-Disposition: form-data; name=\"$fieldName\"; filename=\"$filename\"")
    line("Content-Type: $contentType")
    line("")
    out.write(payload)
    line("")
    line("--$boundary--")
    return out.toByteArray()
}

/** Parses a 200 response body from `/api/v1/recognition/recognize`. Picks the highest-similarity
 *  subject across all detected faces' `subjects[]` (the endpoint is called with `limit=1` per
 *  face, so in practice there is at most one candidate per face, but this doesn't assume that).
 *  [IdentityResult.Unknown] on an empty/absent `result`/`subjects` (no match, or CompreFace saw
 *  the face but knows no matching subject) -- [IdentityResult.Failure] only for a body that isn't
 *  even parseable JSON in the expected shape, never a thrown exception (same "never throw, never
 *  guess further than the data supports" rule as FleetDocParser). */
fun parseRecognizeResponse(body: String): IdentityResult {
    return try {
        val root = JSONObject(body)
        val faces = root.optJSONArray("result") ?: return IdentityResult.Unknown
        var best: JSONObject? = null
        var bestSimilarity = -1.0
        for (i in 0 until faces.length()) {
            val subjects = faces.optJSONObject(i)?.optJSONArray("subjects") ?: continue
            for (j in 0 until subjects.length()) {
                val subject = subjects.optJSONObject(j) ?: continue
                val similarity = subject.optDoubleOrNull("similarity") ?: continue
                if (similarity > bestSimilarity) {
                    bestSimilarity = similarity
                    best = subject
                }
            }
        }
        val subjectName = best?.optStringOrNull("subject") ?: return IdentityResult.Unknown
        IdentityResult.Match(subjectName, bestSimilarity)
    } catch (e: Exception) {
        IdentityResult.Failure("malformed recognize response: ${e.message}")
    }
}
