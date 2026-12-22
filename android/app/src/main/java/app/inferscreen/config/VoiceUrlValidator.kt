package app.inferscreen.config

import java.net.URI

/** Slice 4B (R2): the voice URL sibling of [UrlValidator]. Same reject-don't-rewrite
 *  discipline -- accept `ws://`/`wss://` with a host, reject everything else (never silently
 *  swap a typed `http://` for `ws://`). A blank field is not an error: voice is optional, so
 *  blank means "off" and validates to null rather than being flagged. */
object VoiceUrlValidator {

    /** Returns the normalised voice URL (scheme+host+port, no trailing slash), or null if the
     *  input is blank (voice off) or not a valid ws/wss URL with a host. */
    fun validate(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "ws" && scheme != "wss") return null
        val host = uri.host ?: return null
        if (host.isBlank()) return null
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$portPart"
    }
}
