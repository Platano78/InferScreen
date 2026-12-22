package app.inferscreen.ui.cockpit

import app.inferscreen.net.cockpit.DeviceInfoProtocol

/** Idea 27 slice G5: pure logic behind [DeckSurfaceView]'s COMPOSE section, ported from
 *  `ComposePage.tsx`. No Android runtime needed -- same house style as [ControlTileLogic]. */
object ComposeLogic {

    /** `ComposePage.tsx:24`, verbatim (NOT `[8081, 8082, 8083, 8084]` -- the reference's own
     *  fourth port is 8080, matching the senior seat, not a fourth worker-class port). */
    val PORTS = listOf(8081, 8082, 8083, 8080)

    data class Notice(val title: String, val detail: String)

    /** `ComposePage.tsx:31-35`'s `notice` -- null means the roster is ready to render. */
    fun noticeFor(compose: DeviceInfoProtocol.ComposeState?): Notice? = when {
        compose == null || !compose.configured -> Notice("NOT CONFIGURED", "set MB_HOST and MB_SSH_HOST to enable")
        compose.roster == null -> Notice("NO ROSTER", compose.rosterError ?: "host roster not loaded")
        else -> null
    }

    /** `ComposePage.tsx:53-54`'s `toggle` -- selecting past [PORTS]'s size drops the OLDEST
     *  selection (`.slice(0, PORTS.length)` keeps the first N of `cur.concat([key])`, i.e. the
     *  new key always fits by trimming from the end -- ported exactly, not re-derived). */
    fun toggleSelection(selected: List<String>, key: String): List<String> =
        if (key in selected) selected.filter { it != key } else (selected + key).take(PORTS.size)

    /** `ComposePage.tsx:64`'s port-column label: `on ? ':${PORTS[idx]}' : m.present ? '' : 'ABSENT'`. */
    fun portLabel(selectedIndex: Int?, present: Boolean): String = when {
        selectedIndex != null -> ":${PORTS[selectedIndex]}"
        present -> ""
        else -> "ABSENT"
    }

    enum class ResultTone { OK, REFUSED, OTHER }

    /** `ComposePage.tsx:73`'s inline ternary: `ok` -> emerald, `refused` -> amber, everything
     *  else (`gate-failure`/`transport`) -> red -- both fall into the ELSE branch of the
     *  reference's own two-armed ternary, not two separate cases. */
    fun resultTone(kind: String?): ResultTone = when (kind) {
        "ok" -> ResultTone.OK
        "refused" -> ResultTone.REFUSED
        else -> ResultTone.OTHER
    }

    /** One entry of the `selection` payload -- `ComposePage.tsx:48-51`'s `{port, key, ctx}`,
     *  `ctx` defaulting to 0 for a key the roster doesn't (yet) recognize. */
    data class SelectionEntry(val port: Int, val key: String, val ctx: Long)

    fun buildSelection(selected: List<String>, roster: List<DeviceInfoProtocol.ComposeModel>): List<SelectionEntry> =
        selected.mapIndexed { i, key ->
            SelectionEntry(port = PORTS[i], key = key, ctx = roster.firstOrNull { it.key == key }?.defaultCtx ?: 0L)
        }
}
