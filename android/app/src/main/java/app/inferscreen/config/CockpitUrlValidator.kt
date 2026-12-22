package app.inferscreen.config

import java.net.URI

/** The cockpit URL sibling of [VoiceUrlValidator]: ws/wss with a host, but the PATH is part of the
 *  address (`ws://10.0.0.5:8793/ws`), so it is kept. Query and fragment are dropped. Blank means
 *  off and validates to null; anything else invalid also returns null, and the caller must tell the
 *  two apart by checking for blank first. Output validates to itself unchanged. */
object CockpitUrlValidator {
    fun validate(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val uri = try { URI(trimmed) } catch (e: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "ws" && scheme != "wss") return null
        val host = uri.host ?: return null
        if (host.isBlank()) return null
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$portPart${uri.rawPath ?: ""}"
    }
}
