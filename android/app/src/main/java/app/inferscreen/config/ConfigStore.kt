package app.inferscreen.config

import android.content.Context
import android.content.SharedPreferences
import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind

/** Where the panel gets its data. FLEET_STATE is the default when nothing is stored, so every device that
 *  predates this setting behaves exactly as before; an unknown stored value also means FLEET_STATE. */
enum class SourceKind {
    FLEET_STATE, LLAMA_CPP, DEMO;

    companion object {
        fun parse(raw: String?): SourceKind = values().firstOrNull { it.name == raw } ?: FLEET_STATE

        /** The kind this build actually uses. The public build has no fleet feed (those services are not
         *  published), so a stored or default FLEET_STATE reads as LLAMA_CPP there; nothing else changes. */
        fun forBuild(stored: SourceKind, publicBuild: Boolean): SourceKind =
            if (publicBuild && stored == FLEET_STATE) LLAMA_CPP else stored
    }
}

/** D5: the ONLY thing this app ever persists, and the only filesystem write on the hot path
 *  avoids happening at all -- SharedPreferences is written once, on a config change, never per
 *  poll tick (an 8s poll persisting every tick would be ~3.9M write cycles/year on eMMC).
 *
 *  The internal constructor takes a raw [SharedPreferences] so a JVM unit test can exercise
 *  get/set round trips with a fake implementation, without a live Android [Context]. */
class ConfigStore internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("inferscreen_config", Context.MODE_PRIVATE))

    /** Null means "not configured yet" -- MainActivity's cold start reads this and lands on
     *  the setup screen, never a guessed/default endpoint (D2). */
    fun getBaseUrl(): String? = prefs.getString(KEY_BASE_URL, null)

    /** Caller MUST have already run this through UrlValidator -- this store does not validate,
     *  it only persists what it's given. */
    fun setBaseUrl(url: String) {
        prefs.edit().putString(KEY_BASE_URL, url).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_BASE_URL).apply()
    }

    /** Slice 4B: the voice server URL. Optional -- null means voice is unconfigured and the
     *  display still works fully (D-d6b85d19: no memory beyond this pair of endpoints). */
    fun getVoiceUrl(): String? = prefs.getString(KEY_VOICE_URL, null)

    /** Caller MUST have already run this through [VoiceUrlValidator] -- this store does not
     *  validate, it only persists what it's given. A null clears it (voice off). */
    fun setVoiceUrl(url: String?) {
        prefs.edit().putString(KEY_VOICE_URL, url).apply()
    }

    /** Slice 4C: the per-device bearer token the voice gateway 401s without -- mirrors
     *  [getCockpitToken]/[setCockpitToken] exactly. Null means no token is sent (the gateway
     *  rejects the connection in that case; this store doesn't enforce that, it only persists
     *  what it's given). */
    fun getVoiceToken(): String? = prefs.getString(KEY_VOICE_TOKEN, null)

    fun setVoiceToken(token: String?) {
        prefs.edit().putString(KEY_VOICE_TOKEN, token).apply()
    }

    /** Slice 1 (presenter seam): which Presenter/PanelTheme the panel last had selected.
     *  Defaults to CLASSIC/BANTAM -- Classic stays the default presenter (the design doc's
     *  eventual default is Patchbay), and BANTAM is the default theme because it is the
     *  approved amber design the panel ships as, not a recolour of it (ORIGINAL/Blueprint/
     *  Daylight are now the alternatives). An unparsable stored value (e.g. a future build wrote
     *  a kind this build doesn't know) falls back to the default rather than crashing. */
    fun getPresenterKind(): PresenterKind =
        prefs.getString(KEY_PRESENTER, null)?.let { PresenterKind.parse(it) }
            ?: PresenterKind.CLASSIC

    fun setPresenterKind(kind: PresenterKind) {
        prefs.edit().putString(KEY_PRESENTER, kind.name).apply()
    }

    fun getThemeKind(): ThemeKind =
        prefs.getString(KEY_THEME, null)?.let { runCatching { ThemeKind.valueOf(it) }.getOrNull() }
            ?: ThemeKind.BANTAM

    fun setThemeKind(kind: ThemeKind) {
        prefs.edit().putString(KEY_THEME, kind.name).apply()
    }

    /** Slice 4 (R8): default ON, meaning "on when permitted" -- CAMERA permission still gates
     *  actual probing (see CameraPresenceAdapter), this setting only decides whether the panel
     *  is ALLOWED to probe. Reversible on-device by owner ruling. */
    fun getWalkUpPresenceEnabled(): Boolean = prefs.getBoolean(KEY_WALK_UP_PRESENCE, true)

    fun setWalkUpPresenceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WALK_UP_PRESENCE, enabled).apply()
    }

    /** Idea 01 (identity): the CompreFace server's base URL, e.g. `http://host:port`. Null means
     *  identity is disabled -- there is no guessed/default endpoint, same rule as [getBaseUrl]. */
    fun getIdentityUrl(): String? = prefs.getString(KEY_IDENTITY_URL, null)

    fun setIdentityUrl(url: String?) {
        prefs.edit().putString(KEY_IDENTITY_URL, url).apply()
    }

    /** Null means identity is disabled -- identity requires BOTH a URL and a key, checked by the
     *  caller (this store only persists what it's given, per [setBaseUrl]'s doc). */
    fun getIdentityApiKey(): String? = prefs.getString(KEY_IDENTITY_API_KEY, null)

    fun setIdentityApiKey(key: String?) {
        prefs.edit().putString(KEY_IDENTITY_API_KEY, key).apply()
    }

    /** Stored as a string (adb-settable without a rebuild, matching the PresenceTuning intent
     *  extras' spirit) and parsed leniently: absent or unparsable both fall back to the owner's
     *  default 0.80 rather than crashing or silently matching everyone. */
    fun getIdentityThreshold(): Double =
        prefs.getString(KEY_IDENTITY_THRESHOLD, null)?.toDoubleOrNull() ?: DEFAULT_IDENTITY_THRESHOLD

    fun setIdentityThreshold(threshold: String) {
        prefs.edit().putString(KEY_IDENTITY_THRESHOLD, threshold).apply()
    }

    /** Raw `Name=PRESENTER:THEME,Other=PRESENTER:THEME` string -- parsed by [app.inferscreen.ui.identity.IdentityMap].
     *  Null/blank means no subject has a mapped view yet. */
    fun getIdentityMap(): String? = prefs.getString(KEY_IDENTITY_MAP, null)

    fun setIdentityMap(map: String?) {
        prefs.edit().putString(KEY_IDENTITY_MAP, map).apply()
    }

    /** Idea 27 (CockpitLink): the claude-thing gateway's base URL, e.g. `ws://host:port/ws`.
     *  Null means the cockpit feature is disabled -- same "no guessed/default endpoint" rule as
     *  [getBaseUrl]. Requires [getCockpitToken] too; the caller checks both, this store only
     *  persists what it's given. */
    fun getCockpitUrl(): String? = prefs.getString(KEY_COCKPIT_URL, null)

    fun setCockpitUrl(url: String?) {
        prefs.edit().putString(KEY_COCKPIT_URL, url).apply()
    }

    /** The bearer token the gateway 401s without -- answering a permission through this link
     *  executes a tool call, so an authless connection is not an option (idea 27 owner ruling). */
    fun getCockpitToken(): String? = prefs.getString(KEY_COCKPIT_TOKEN, null)

    fun setCockpitToken(token: String?) {
        prefs.edit().putString(KEY_COCKPIT_TOKEN, token).apply()
    }

    /** The LAN pack shelf's base URL, e.g. `http://host:8097`. An endpoint, not memory. Null/blank means
     *  the shelf section is hidden; the caller runs it through [UrlValidator] first. */
    fun getShelfUrl(): String? = prefs.getString(KEY_SHELF_URL, null)

    fun setShelfUrl(url: String?) {
        prefs.edit().putString(KEY_SHELF_URL, url).apply()
    }

    fun getSourceKind(): SourceKind = SourceKind.parse(prefs.getString(KEY_SOURCE_KIND, null))

    /** [getSourceKind] as this build reads it (see [SourceKind.forBuild]). The stored value is never rewritten. */
    fun getSourceKind(publicBuild: Boolean): SourceKind = SourceKind.forBuild(getSourceKind(), publicBuild)

    /** [getPresenterKind] as this build reads it: nothing stored means CLASSIC, or BOARD in the public build,
     *  and a stored SCENE reads as BOARD there (see [lookForBuild]). The stored value is never rewritten. */
    fun getPresenterKind(publicBuild: Boolean): PresenterKind =
        lookForBuild(prefs.getString(KEY_PRESENTER, null)?.let { PresenterKind.parse(it) }, publicBuild)

    fun setSourceKind(kind: SourceKind) {
        prefs.edit().putString(KEY_SOURCE_KIND, kind.name).apply()
    }

    /** Raw `http://host:port[=label],...` text for the llama.cpp source; parsed by [app.inferscreen.net.llamacpp.LlamaEndpoints]. */
    fun getLlamaEndpoints(): String? = prefs.getString(KEY_LLAMA_ENDPOINTS, null)

    fun setLlamaEndpoints(raw: String?) {
        prefs.edit().putString(KEY_LLAMA_ENDPOINTS, raw).apply()
    }

    /** Off by default: the app only reads. On: the Board's sheet may load or unload models on servers that offer it
     *  themselves (see ModelControl). Only a deliberate switch in settings turns it on. */
    fun getAllowModelControl(): Boolean = prefs.getBoolean(KEY_ALLOW_MODEL_CONTROL, false)

    fun setAllowModelControl(on: Boolean) {
        prefs.edit().putBoolean(KEY_ALLOW_MODEL_CONTROL, on).apply()
    }

    companion object {
        private const val KEY_ALLOW_MODEL_CONTROL = "allow_model_control"
        private const val KEY_SOURCE_KIND = "source_kind"
        private const val KEY_LLAMA_ENDPOINTS = "llama_endpoints"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_VOICE_URL = "voice_url"
        private const val KEY_VOICE_TOKEN = "voice_token"
        private const val KEY_PRESENTER = "presenter_kind"
        private const val KEY_THEME = "theme_kind"
        private const val KEY_WALK_UP_PRESENCE = "walk_up_presence_enabled"
        private const val KEY_IDENTITY_URL = "identity_url"
        private const val KEY_IDENTITY_API_KEY = "identity_api_key"
        private const val KEY_IDENTITY_THRESHOLD = "identity_threshold"
        private const val KEY_IDENTITY_MAP = "identity_map"
        private const val KEY_COCKPIT_URL = "cockpit_url"
        private const val KEY_COCKPIT_TOKEN = "cockpit_token"
        private const val KEY_SHELF_URL = "shelf_url"
        private const val DEFAULT_IDENTITY_THRESHOLD = 0.80

        /** Every SharedPreferences key this store ever writes -- exposed so a JVM unit test
         *  (no Android runtime available for a real SharedPreferences here) can assert
         *  D-d6b85d19 ("the client persists no conversation memory") without a live Context. */
        internal val PERSISTED_KEYS = setOf(
            KEY_BASE_URL, KEY_VOICE_URL, KEY_VOICE_TOKEN, KEY_PRESENTER, KEY_THEME, KEY_WALK_UP_PRESENCE,
            KEY_IDENTITY_URL, KEY_IDENTITY_API_KEY, KEY_IDENTITY_THRESHOLD, KEY_IDENTITY_MAP,
            KEY_COCKPIT_URL, KEY_COCKPIT_TOKEN, KEY_SHELF_URL, KEY_SOURCE_KIND, KEY_LLAMA_ENDPOINTS, KEY_ALLOW_MODEL_CONTROL,
        )
    }
}
