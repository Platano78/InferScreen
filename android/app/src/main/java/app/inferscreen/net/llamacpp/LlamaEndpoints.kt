package app.inferscreen.net.llamacpp

import java.net.URI

/** One llama.cpp server to watch. [baseUrl] is normalised to `scheme://host:port` (explicit port). */
data class LlamaEndpoint(val baseUrl: String, val host: String, val port: Int, val label: String?)

data class LlamaRejected(val entry: String, val reason: String)

data class LlamaEndpointsParse(val endpoints: List<LlamaEndpoint>, val rejected: List<LlamaRejected>)

/** Pure parser for the `llama_endpoints` setting: entries separated by commas or newlines, each
 *  `http(s)://host[:port][=label]`. Nothing is guessed: a bad entry is reported with its reason, never repaired. */
object LlamaEndpoints {
    const val MAX = 12

    fun parse(raw: String?): LlamaEndpointsParse {
        val good = ArrayList<LlamaEndpoint>()
        val bad = ArrayList<LlamaRejected>()
        val seen = HashSet<String>()
        for (piece in (raw ?: "").split(',', '\n', '\r')) {
            val entry = piece.trim()
            if (entry.isEmpty()) continue
            val eq = entry.indexOf('=')
            val urlPart = (if (eq >= 0) entry.substring(0, eq) else entry).trim()
            val label = if (eq >= 0) entry.substring(eq + 1).trim().ifEmpty { null } else null
            val ep = try { build(urlPart, label) } catch (e: IllegalArgumentException) {
                bad += LlamaRejected(entry, e.message ?: "invalid"); continue
            }
            if (!seen.add(ep.baseUrl)) continue
            if (good.size >= MAX) { bad += LlamaRejected(entry, "more than $MAX endpoints"); continue }
            good += ep
        }
        return LlamaEndpointsParse(good, bad)
    }

    private fun build(url: String, label: String?): LlamaEndpoint {
        val uri = try { URI(url) } catch (e: Exception) { throw IllegalArgumentException("not a URL") }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") { "only http or https" }
        require(uri.userInfo == null) { "no credentials in the URL" }
        val host = uri.host?.lowercase()
        require(!host.isNullOrEmpty()) { "missing host" }
        require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") { "no path, just host and port" }
        require(uri.rawQuery == null && uri.rawFragment == null) { "no query or fragment" }
        val port = if (uri.port == -1) (if (scheme == "https") 443 else 80) else uri.port
        require(port in 1..65535) { "port out of range" }
        return LlamaEndpoint("$scheme://$host:$port", host, port, label)
    }
}
