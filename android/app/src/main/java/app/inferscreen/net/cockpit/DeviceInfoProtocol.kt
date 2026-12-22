package app.inferscreen.net.cockpit

import app.inferscreen.model.FleetDoc
import app.inferscreen.model.FleetDocParser
import app.inferscreen.model.optBooleanOrNull
import app.inferscreen.model.optIntOrNull
import app.inferscreen.model.optLongOrNull
import app.inferscreen.model.optStringOrNull
import org.json.JSONObject

/** Idea 27, slice E: the `:8791` deviceinfo protocol (`../car-thing/docs/deviceinfo-protocol.md`,
 *  `../car-thing/device/src/deviceInfo.ts`) -- plain HTTP JSON, zero framing (contrast
 *  [CockpitProtocol]'s `{type,id,method,params}` envelopes). Pure Kotlin, same
 *  degrade-to-null-never-throw discipline as [CockpitProtocol].
 *
 *  ⚠ Two doc-vs-client divergences this file resolves in favour of the actual reference
 *  CLIENT, not the doc's abbreviated JSON examples:
 *  1. The doc's `mb` block example (`deviceinfo-protocol.md` "mb block" section) shows only
 *     `switching`/`lastResult`. `deviceInfo.ts:228-232`'s own `MbState` type -- what the shipped
 *     client actually reads off the wire -- also carries `pcreate: MbPcreate {up,port,probedAtMs}`
 *     in that same object. [parseState] follows the type, not the abbreviated example.
 *  2. `deviceinfo-protocol.md`'s own rework note (the "mb block" section, "Everything previously
 *     invented here -- ... profile, ... herald, ... -- has been deleted; that information now
 *     lives in `fleet_state`") means profile/herald are NOT in the mb block any more.
 *     🔴 **The 2026-08-29 note that stood here -- "there is no `leaf` object anywhere in the live
 *     document" -- was FALSE**, and it is why this file used to substitute the worker seat's
 *     occupant for `leaf.name`. Re-verified against the live wire 2026-08-30 04:34Z:
 *     `hosts[0].leaf = {name:"unknown", inferred_from:":8081=- ... :8080=flashnext-uncapped",
 *     known_leaves:[...], transition:null}`. [parseFleetDoc] therefore hands the WHOLE embedded
 *     `fleet_state` to the app's own [FleetDocParser] -- seats, `leaf`, `aux` and the
 *     `commands` roster included -- instead of collapsing it into a pair of booleans. Owner
 *     ruling 2026-08-30: a seat's display keys on OCCUPIED/EMPTY/SERVING and the occupant name
 *     is a label, never a semantic; the senior seat's `herald` flag is a QUALIFIER on its verb,
 *     never its occupancy. Reading that flag as occupancy is exactly the defect the owner caught
 *     at the wall (`herald:false` on a live-serving senior seat rendered the spot OFF). */
object DeviceInfoProtocol {

    /** `GET /config`'s `{buttons:[...]}` -- `ButtonConfig` in `ControlSlot.tsx:48-58`. [icons]
     *  names the tile art (`cockpit_icons/<file>` in this app's assets, filename-keyed exactly
     *  as the server sends them) -- view-layer fidelity pass, idea 27 slice F, ruling 1. */
    data class ButtonConfig(
        val id: String,
        val displayName: String?,
        val subLabel: String?,
        val kind: String?,
        val expectedModel: String?,
        val requiresRouter: Boolean,
        val requiresLoadedModel: Boolean,
        val confirm: Boolean,
        val icons: ButtonIcons?,
        /** Where a toggle reads its on/off from: `"router"` or `"aux:<host>:<aux>"`. Null = the router. */
        val stateFrom: String? = null,
        /** The tile is dead while this source is on and the tile itself is off (the 5080 runs the
         *  router OR forge, never both). Same syntax as [stateFrom]. */
        val blockedWhen: String? = null,
        /** The server has a one-tap swap command for this tile (it stops the rival lane and starts
         *  this one). The device is told only THAT, never the command itself. */
        val canSwap: Boolean = false,
    )

    data class ButtonIcons(val active: String?, val inactive: String?)

    fun parseButtonsConfig(root: JSONObject): List<ButtonConfig> {
        val arr = root.optJSONArray("buttons") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseButtonConfig) }
    }

    private fun parseButtonConfig(obj: JSONObject): ButtonConfig? {
        val id = obj.optStringOrNull("id") ?: return null
        return ButtonConfig(
            id = id,
            displayName = obj.optStringOrNull("displayName"),
            subLabel = obj.optStringOrNull("subLabel"),
            kind = obj.optStringOrNull("kind"),
            expectedModel = obj.optStringOrNull("expectedModel"),
            requiresRouter = obj.optBooleanOrNull("requiresRouter") ?: false,
            requiresLoadedModel = obj.optBooleanOrNull("requiresLoadedModel") ?: false,
            confirm = obj.optBooleanOrNull("confirm") ?: false,
            icons = obj.optJSONObject("icons")?.let {
                ButtonIcons(active = it.optStringOrNull("active"), inactive = it.optStringOrNull("inactive"))
            },
            stateFrom = obj.optStringOrNull("stateFrom"),
            blockedWhen = obj.optStringOrNull("blockedWhen"),
            canSwap = obj.optBooleanOrNull("canSwap") ?: false,
        )
    }

    /** `fleet.router` -- `RouterInfo` in `deviceInfo.ts:12-19`. */
    data class RouterState(
        val available: Boolean,
        val loaded: String?,
        val loading: String?,
        val count: Int?,
        val error: String?,
        val ids: List<String>,
    )

    /** `mb.switching` -- `MbSwitching` in `deviceInfo.ts:39-46`. */
    data class MbSwitching(
        val id: String?,
        val target: String?,
        val phase: String?,
        val elapsedMs: Long?,
        val budgetMs: Long?,
    )

    /** `mb.lastResult` -- `MbLastResult` in `deviceInfo.ts:47`. */
    data class MbLastResult(val id: String?, val ok: Boolean, val ms: Long?, val error: String?)

    /** `mb` -- `MbState` in `deviceInfo.ts:228-232` (switching/lastResult/pcreate.up; see the
     *  class doc's divergence note 1). */
    data class MbState(val switching: MbSwitching?, val lastResult: MbLastResult?, val pcreateUp: Boolean?)

    /** The MB header's own reading -- see the class doc's divergence note 2. [leafName] is the
     *  primary host's INFERRED leaf (`leaf.name`, the same field `SeatsPage.tsx` headlines), and
     *  [leafInferredFrom] the basis string it was inferred from, shown small beside it so an
     *  "unknown" leaf still carries context instead of reading as a blank guess (law 2: `leaf` is
     *  inferred, never reported).
     *
     *  🔴 No `heraldActive` here on purpose. It was this app's occupancy signal and that was the
     *  defect; occupancy now comes from the seats in [DeviceInfoState.fleet], and `herald`
     *  qualifies the senior seat's verb only. */
    data class ProfileBadge(val hostLabel: String?, val leafName: String?, val leafInferredFrom: String?)

    /** The slice of `GET /deviceinfo/state` this surface actually renders -- NOT the full
     *  `DeviceInfoState` (`deviceInfo.ts:245-262`): queue/system/device and the rest of
     *  `fleet_state` (seats/leaves/aux/thermals paging) are MbSlot.tsx's multi-page nav, out of
     *  scope for this slice's single MB zone + ROUTER zone (owner ruling). [compose] is idea 27
     *  slice G5's own addition -- `deviceInfo.ts:220-227`'s `ComposeState`, undocumented in
     *  `deviceinfo-protocol.md` (a Phase D addition the doc never caught up to, same divergence
     *  pattern as the `mb` block's own rework note). */
    data class DeviceInfoState(
        val router: RouterState?,
        val mb: MbState?,
        val profile: ProfileBadge?,
        val compose: ComposeState?,
        /** The whole embedded `fleet_state` document, parsed by the app's OWN model
         *  ([FleetDocParser]) rather than re-derived here -- so the MB surface renders seats
         *  through the already-ported, already-tested [app.inferscreen.ui.SeatPresenter]
         *  path that the OVERVIEW presenters use, and the two can never disagree about what a
         *  seat's state means. null when the service sent no `fleet_state` (it reports that
         *  separately as `fleet_state_error`); the surface renders its own null-state panel. */
        val fleet: FleetDoc?,
    )

    /** `deviceInfo.ts:200-207`'s `ComposeModel` -- only the fields `ComposePage.tsx` actually
     *  renders (`key`/`class`/`present`/`default_ctx`), same minimal-parse convention as
     *  [ButtonConfig]/[RouterState]. */
    data class ComposeModel(val key: String, val klass: String?, val present: Boolean, val defaultCtx: Long?)

    /** `deviceInfo.ts:211-219`'s `ComposeResult` -- `launched`/`at` are parsed by no view in this
     *  app (`ComposePage.tsx` never reads them either), so they're not carried here. */
    data class ComposeResult(val verb: String?, val ok: Boolean, val kind: String?, val detail: String?, val recovery: String?)

    /** `deviceInfo.ts:220-227`'s `ComposeState` -- `rosterAgeMs`/`ports` are likewise unused by
     *  `ComposePage.tsx`'s own render (`ports` is the CLIENT's own literal `PORTS` constant, never
     *  read off the wire, `ComposePage.tsx:24`). */
    data class ComposeState(val configured: Boolean, val roster: List<ComposeModel>?, val rosterError: String?, val lastResult: ComposeResult?)

    fun parseState(root: JSONObject): DeviceInfoState =
        DeviceInfoState(
            router = root.optJSONObject("fleet")?.optJSONObject("router")?.let(::parseRouterState),
            mb = root.optJSONObject("mb")?.let(::parseMbState),
            profile = root.optJSONObject("fleet_state")?.let(::parseProfileBadge),
            compose = root.optJSONObject("compose")?.let(::parseComposeState),
            fleet = root.optJSONObject("fleet_state")?.let(FleetDocParser::parse),
        )

    private fun parseComposeState(obj: JSONObject): ComposeState {
        val roster = obj.optJSONArray("roster")?.let { arr ->
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::parseComposeModel) }
        }
        return ComposeState(
            configured = obj.optBooleanOrNull("configured") ?: false,
            roster = roster,
            rosterError = obj.optStringOrNull("rosterError"),
            lastResult = obj.optJSONObject("lastResult")?.let(::parseComposeResult),
        )
    }

    private fun parseComposeModel(obj: JSONObject): ComposeModel? {
        val key = obj.optStringOrNull("key") ?: return null
        return ComposeModel(
            key = key,
            klass = obj.optStringOrNull("class"),
            present = obj.optBooleanOrNull("present") ?: false,
            defaultCtx = obj.optLongOrNull("default_ctx"),
        )
    }

    private fun parseComposeResult(obj: JSONObject): ComposeResult =
        ComposeResult(
            verb = obj.optStringOrNull("verb"),
            ok = obj.optBooleanOrNull("ok") ?: false,
            kind = obj.optStringOrNull("kind"),
            detail = obj.optStringOrNull("detail"),
            recovery = obj.optStringOrNull("recovery"),
        )

    private fun parseRouterState(obj: JSONObject): RouterState {
        val ids = obj.optJSONArray("ids")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it, null) } }
        return RouterState(
            available = obj.optBooleanOrNull("available") ?: false,
            loaded = obj.optStringOrNull("loaded"),
            loading = obj.optStringOrNull("loading"),
            count = obj.optIntOrNull("count"),
            error = obj.optStringOrNull("error"),
            ids = ids ?: emptyList(),
        )
    }

    private fun parseMbState(obj: JSONObject): MbState =
        MbState(
            switching = obj.optJSONObject("switching")?.let { s ->
                MbSwitching(
                    id = s.optStringOrNull("id"),
                    target = s.optStringOrNull("target"),
                    phase = s.optStringOrNull("phase"),
                    elapsedMs = s.optLongOrNull("elapsedMs"),
                    budgetMs = s.optLongOrNull("budgetMs"),
                )
            },
            lastResult = obj.optJSONObject("lastResult")?.let { r ->
                MbLastResult(
                    id = r.optStringOrNull("id"),
                    ok = r.optBooleanOrNull("ok") ?: false,
                    ms = r.optLongOrNull("ms"),
                    error = r.optStringOrNull("error"),
                )
            },
            pcreateUp = obj.optJSONObject("pcreate")?.optBooleanOrNull("up"),
        )

    /** The primary host is whichever entry has `role == "primary"`, falling back to `hosts[0]`
     *  if none is marked (an older/degraded document, or a single-host fleet with `role`
     *  omitted) -- chosen by ROLE, never a hardcoded host id (`shared.ts`'s `primaryHost`). */
    private fun parseProfileBadge(fleetState: JSONObject): ProfileBadge? {
        val hosts = fleetState.optJSONArray("hosts") ?: return null
        val hostList = (0 until hosts.length()).mapNotNull { hosts.optJSONObject(it) }
        val host = hostList.firstOrNull { it.optStringOrNull("role") == "primary" } ?: hostList.firstOrNull() ?: return null
        val leaf = host.optJSONObject("leaf")
        return ProfileBadge(
            hostLabel = host.optStringOrNull("label"),
            leafName = leaf?.optStringOrNull("name"),
            leafInferredFrom = leaf?.optStringOrNull("inferred_from"),
        )
    }

    /** `POST /action` request body (`deviceinfo-protocol.md` "POST /action"): `{id, confirm_token?,
     *  dry_run?}`. [dryRun] is accepted for the client method's own testability (owner ruling: the
     *  VIEW never sends it) -- never surfaced in [DeckSurfaceView]. [extra] is idea 27 slice
     *  G5's addition -- `shared.ts`'s own `fireAction(id, extra?)`/`runTwoStep`'s `{ id, ...extra
     *  }` (`shared.ts:57-93`): `ComposePage.tsx`'s `{selection}` payload, riding the SAME `mb.*`
     *  two-step confirm_token flow every other `mb.*` action already uses, on BOTH the request
     *  and the confirm POST (`shared.ts:83,90` -- `extra` is spread into every `post()` call in
     *  `runTwoStep`, not just the first). */
    fun buildActionRequestBody(id: String, confirmToken: String? = null, dryRun: Boolean = false, extra: JSONObject? = null): JSONObject {
        val body = JSONObject().put("id", id)
        extra?.keys()?.forEach { key -> body.put(key, extra.get(key)) }
        if (confirmToken != null) body.put("confirm_token", confirmToken)
        if (dryRun) body.put("dry_run", true)
        return body
    }

    /** One outcome per `/action` response. [ConfirmRequired] is step 1's 200 (no `confirm_token`
     *  in the request); [Accepted] covers step 2's 202 AND a payload-`dry_run` echo alike (the
     *  view never distinguishes them -- see [buildActionRequestBody]'s KDoc); [Rejected] is the
     *  400 `{error}` shape (unknown id, switch in progress, or any of the five
     *  `confirm_token rejected: <reason>` strings the doc enumerates). */
    sealed class ActionResult {
        data class ConfirmRequired(
            val id: String,
            val target: String?,
            val confirmToken: String,
            val expiresInS: Int?,
            val wouldCmd: String?,
        ) : ActionResult()
        object Accepted : ActionResult()
        data class Rejected(val error: String) : ActionResult()
        object Unknown : ActionResult()
    }

    fun parseActionResponse(httpStatus: Int, body: JSONObject?): ActionResult {
        if (httpStatus in 400..499) {
            val error = body?.optStringOrNull("error") ?: return ActionResult.Unknown
            return ActionResult.Rejected(error)
        }
        if (body == null) return ActionResult.Accepted
        val confirmToken = body.optStringOrNull("confirm_token")
        if (confirmToken != null) {
            val id = body.optStringOrNull("id") ?: return ActionResult.Unknown
            return ActionResult.ConfirmRequired(
                id = id,
                target = body.optStringOrNull("target"),
                confirmToken = confirmToken,
                expiresInS = body.optIntOrNull("expires_in_s"),
                wouldCmd = body.optJSONObject("would")?.optStringOrNull("cmd"),
            )
        }
        return ActionResult.Accepted
    }

    /** Idea 27, slice E: `ws://host:port/ws` -> `http://host:port` (and `wss://` -> `https://`) --
     *  no new ConfigStore key, the deviceinfo endpoints are reached through the SAME gateway as
     *  [CockpitLink] (owner ruling: "derive the http(s) base from the configured ws cockpit_url").
     *  Null on anything that doesn't parse as `ws(s)://host[:port]` -- a malformed/absent
     *  cockpit_url must degrade to "CONTROL unconfigured", never a guessed endpoint (D2's
     *  standing rule). */
    fun deriveDeviceInfoHttpBase(cockpitWsUrl: String): String? {
        val match = WS_URL_REGEX.matchEntire(cockpitWsUrl.trim()) ?: return null
        val scheme = if (match.groupValues[1] == "wss") "https" else "http"
        return "$scheme://${match.groupValues[2]}"
    }

    private val WS_URL_REGEX = Regex("""^(ws|wss)://([^/]+)(?:/.*)?$""")
}
