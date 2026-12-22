package app.inferscreen.config

import java.net.URI

/** D2: "validate before persisting; never auto-repair a malformed URL". A prior project here
 *  lost real time to a malformed URL silently accepted and retried forever -- rewriting what
 *  someone typed is its own kind of lying, so this REJECTS rather than "fixes" (no trimming a
 *  trailing slash, no adding a missing scheme). The only normalisation is stripping a trailing
 *  slash from an otherwise-valid URL, done once, visibly, before it is ever persisted -- not a
 *  silent repair of something wrong. */
object UrlValidator {

    /** Returns the normalised base URL (scheme+host+port, no trailing slash) or null if the
     *  input is not a valid http/https URL with a host. Caller shows the raw input back to the
     *  user on rejection -- this never mutates what they typed except to report success. */
    fun validate(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host ?: return null
        if (host.isBlank()) return null
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$portPart"
    }
}
