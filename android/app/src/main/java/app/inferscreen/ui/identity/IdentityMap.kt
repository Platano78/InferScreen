package app.inferscreen.ui.identity

import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind

/** The presenter/theme pair a recognized subject should switch the panel to. */
data class IdentityView(val presenter: PresenterKind, val theme: ThemeKind)

/** Parses ConfigStore's `identity_map` string: `Name=PRESENTER:THEME,Other=PRESENTER:THEME`
 *  (e.g. `alice=PATCHBAY:BANTAM`). Pure, JVM-testable, zero Android imports.
 *
 *  A malformed entry -- missing `=`/`:`, an empty name, or a PRESENTER/THEME name this build
 *  doesn't know -- is SKIPPED, never crashes and never guesses at what the owner meant (same
 *  "degrade, never guess" discipline as ConfigStore.getPresenterKind/getThemeKind and
 *  FleetDocParser). Names are matched case-insensitively against CompreFace subject names via
 *  [lookup] -- CompreFace subject names are owner-chosen at enrollment time and this app has no
 *  say in their casing. */
object IdentityMap {
    fun parse(raw: String?): Map<String, IdentityView> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = mutableMapOf<String, IdentityView>()
        for (rawEntry in raw.split(",")) {
            val entry = rawEntry.trim()
            if (entry.isEmpty()) continue
            val eq = entry.indexOf('=')
            if (eq <= 0 || eq == entry.length - 1) continue
            val name = entry.substring(0, eq).trim()
            if (name.isEmpty()) continue
            val pair = entry.substring(eq + 1).trim()
            val colon = pair.indexOf(':')
            if (colon <= 0 || colon == pair.length - 1) continue
            val presenter = PresenterKind.parse(pair.substring(0, colon).trim()) ?: continue
            val theme = runCatching { ThemeKind.valueOf(pair.substring(colon + 1).trim()) }.getOrNull() ?: continue
            out[name.lowercase()] = IdentityView(presenter, theme)
        }
        return out
    }

    fun lookup(map: Map<String, IdentityView>, subjectName: String): IdentityView? = map[subjectName.trim().lowercase()]
}
