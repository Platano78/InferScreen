package app.inferscreen.config

import app.inferscreen.net.llamacpp.LlamaEndpoints
import app.inferscreen.owner.OwnerArrivalPolicy
import app.inferscreen.owner.PresenceThresholds
import app.inferscreen.ui.GeoPoint
import app.inferscreen.ui.PresenterKind
import app.inferscreen.ui.ThemeKind
import java.io.File

/** What the settings screen reads from storage when it opens. Location and owner are the PARSED
 *  values of their files (null when missing or invalid). */
data class SettingsCurrent(
    val baseUrl: String?,
    val voiceUrl: String?,
    val voiceToken: String?,
    val cockpitUrl: String?,
    val cockpitToken: String?,
    val shelfUrl: String?,
    val presenter: PresenterKind,
    val theme: ThemeKind,
    val location: GeoPoint?,
    val ownerAddress: String?,
    val scene: String?,
    val thresholds: PresenceThresholds? = null,
    val sourceKind: SourceKind = SourceKind.FLEET_STATE,
    val llamaEndpoints: String? = null,
    val allowModelControl: Boolean = false,
)

/** The raw text in the boxes plus the held chip/card selection. */
data class SettingsInput(
    val baseUrl: String,
    val voiceUrl: String,
    val voiceToken: String,
    val cockpitUrl: String,
    val cockpitToken: String,
    val shelfUrl: String,
    val location: String,
    val ownerPhone: String,
    val presenter: PresenterKind,
    val theme: ThemeKind,
    val scene: String?,
    val phoneSignal: String = "",
    val sourceKind: SourceKind = SourceKind.FLEET_STATE,
    val llamaEndpoints: String = "",
    val allowModelControl: Boolean = false,
)

enum class SettingsField { BASE_URL, VOICE_URL, COCKPIT_URL, SHELF_URL, LOCATION, OWNER_PHONE, PHONE_SIGNAL, LLAMA_ENDPOINTS }

sealed class FileOp {
    object Keep : FileOp()
    object Delete : FileOp()
    data class Write(val text: String) : FileOp()
}

data class SettingsPlan(
    /** Null when the selected source needs no fleet URL and the box is blank. */
    val baseUrl: String?,
    val voiceUrl: String?,
    val voiceToken: String?,
    val cockpitUrl: String?,
    val cockpitToken: String?,
    val shelfUrl: String?,
    val presenter: PresenterKind,
    val theme: ThemeKind,
    val locationOp: FileOp,
    val ownerOp: FileOp,
    val thresholdsOp: FileOp,
    /** Non-null only when the scene card selection differs from the active pack. */
    val sceneToWrite: String?,
    val presenterChanged: Boolean,
    val themeChanged: Boolean,
    val locationChanged: Boolean,
    val ownerChanged: Boolean,
    val thresholdsChanged: Boolean,
    val sceneChanged: Boolean,
    val sourceKind: SourceKind = SourceKind.FLEET_STATE,
    val llamaEndpoints: String? = null,
    val sourceKindChanged: Boolean = false,
    val llamaEndpointsChanged: Boolean = false,
    val allowModelControl: Boolean = false,
    val allowModelControlChanged: Boolean = false,
) {
    /** Apply the location and owner file ops under [filesDir]: write a temp file and rename it over
     *  the target (a reader never sees half a line); Delete removes; Keep touches nothing. */
    fun applyFiles(filesDir: File) {
        apply(filesDir, GeoPoint.FILE, locationOp)
        apply(filesDir, OwnerArrivalPolicy.OWNER_FILE, ownerOp)
        apply(filesDir, PresenceThresholds.FILE, thresholdsOp)
    }

    private fun apply(dir: File, name: String, op: FileOp) {
        when (op) {
            FileOp.Keep -> {}
            FileOp.Delete -> File(dir, name).delete()
            is FileOp.Write -> {
                val tmp = File(dir, "$name.tmp")
                tmp.writeText(op.text)
                if (!tmp.renameTo(File(dir, name))) { tmp.delete(); throw java.io.IOException("could not replace $name") }
            }
        }
    }
}

sealed class SettingsResult {
    /** Nothing was written; every listed field gets its own error line (declaration order). */
    data class Invalid(val fields: List<SettingsField>, val details: Map<SettingsField, String> = emptyMap()) : SettingsResult()
    data class Ok(val plan: SettingsPlan) : SettingsResult()
}

/** Validation and change detection for the settings screen, with no Android in it. Same discipline
 *  as the original relay/voice fields: an invalid non-blank field blocks the whole save and nothing is
 *  rewritten; blank means off. Fields that were not touched produce no change, so an untouched SAVE
 *  is a no-op. */
object SettingsForm {

    fun formatLocation(p: GeoPoint?): String = if (p == null) "" else "${p.lat},${p.lon}"

    /** [publicBuild]: the `open` flavor shows only the source chooser, servers box and look rows. Every other
     *  row is hidden there, so it is neither read nor validated here, and the plan carries what is stored. */
    fun evaluate(input: SettingsInput, current: SettingsCurrent, publicBuild: Boolean = false): SettingsResult {
        if (publicBuild) return evaluatePublic(input, current)
        val bad = ArrayList<SettingsField>()
        val kind = input.sourceKind
        // The fleet URL box is only read for the fleet feed (it is hidden for the other sources, so it cannot be blocked on).
        val base = UrlValidator.validate(input.baseUrl)
        val baseNeeded = kind == SourceKind.FLEET_STATE
        if (baseNeeded && base == null) bad += SettingsField.BASE_URL
        val details = HashMap<SettingsField, String>()
        val llamaRaw = input.llamaEndpoints.trim()
        if (kind == SourceKind.LLAMA_CPP) {
            val parsed = LlamaEndpoints.parse(llamaRaw)
            if (parsed.endpoints.isEmpty() || parsed.rejected.isNotEmpty()) {
                bad += SettingsField.LLAMA_ENDPOINTS
                details[SettingsField.LLAMA_ENDPOINTS] = if (parsed.rejected.isEmpty()) "Enter at least one server, e.g. http://10.0.1.50:8080 or http://10.0.1.50:11434"
                else parsed.rejected.joinToString("; ") { "${it.entry}: ${it.reason}" }
            }
        }
        if (input.voiceUrl.isNotBlank() && VoiceUrlValidator.validate(input.voiceUrl) == null) bad += SettingsField.VOICE_URL
        if (input.cockpitUrl.isNotBlank() && CockpitUrlValidator.validate(input.cockpitUrl) == null) bad += SettingsField.COCKPIT_URL
        if (input.shelfUrl.isNotBlank() && UrlValidator.validate(input.shelfUrl) == null) bad += SettingsField.SHELF_URL
        val loc = if (input.location.isBlank()) null else GeoPoint.parse(input.location)
        if (input.location.isNotBlank() && loc == null) bad += SettingsField.LOCATION
        val owner = if (input.ownerPhone.isBlank()) null else OwnerArrivalPolicy.parseOwnerAddress(input.ownerPhone)
        if (input.ownerPhone.isNotBlank() && owner == null) bad += SettingsField.OWNER_PHONE
        val th = if (input.phoneSignal.isBlank()) null else PresenceThresholds.parse(input.phoneSignal)
        if (input.phoneSignal.isNotBlank() && th == null) bad += SettingsField.PHONE_SIGNAL
        if (bad.isNotEmpty() || (baseNeeded && base == null)) return SettingsResult.Invalid(bad, details)

        val locationOp = when {
            loc == current.location -> FileOp.Keep
            loc == null -> FileOp.Delete
            else -> FileOp.Write(formatLocation(loc) + "\n")
        }
        val ownerOp = when {
            owner == current.ownerAddress -> FileOp.Keep
            owner == null -> FileOp.Delete
            else -> FileOp.Write(owner + "\n")
        }
        val thresholdsOp = when {
            th == current.thresholds -> FileOp.Keep
            th == null -> FileOp.Delete
            else -> FileOp.Write(PresenceThresholds.format(th) + "\n")
        }
        val presenter = input.presenter
        val allow = allowFor(kind, input, current)
        val sceneChanged = input.scene != null && input.scene != current.scene
        return SettingsResult.Ok(
            SettingsPlan(
                baseUrl = if (baseNeeded) base else null,
                voiceUrl = VoiceUrlValidator.validate(input.voiceUrl),
                voiceToken = input.voiceToken.trim().ifBlank { null },
                cockpitUrl = CockpitUrlValidator.validate(input.cockpitUrl),
                cockpitToken = input.cockpitToken.trim().ifBlank { null },
                shelfUrl = if (input.shelfUrl.isBlank()) null else UrlValidator.validate(input.shelfUrl),
                presenter = presenter,
                theme = input.theme,
                locationOp = locationOp,
                ownerOp = ownerOp,
                thresholdsOp = thresholdsOp,
                sceneToWrite = if (sceneChanged) input.scene else null,
                presenterChanged = presenter != current.presenter,
                themeChanged = input.theme != current.theme,
                locationChanged = locationOp != FileOp.Keep,
                ownerChanged = ownerOp != FileOp.Keep,
                thresholdsChanged = thresholdsOp != FileOp.Keep,
                sceneChanged = sceneChanged,
                sourceKind = kind,
                llamaEndpoints = llamaRaw.ifBlank { null },
                sourceKindChanged = kind != current.sourceKind,
                llamaEndpointsChanged = llamaRaw.ifBlank { null } != current.llamaEndpoints,
                allowModelControl = allow,
                allowModelControlChanged = allow != current.allowModelControl,
            )
        )
    }

    /** The loading switch is only shown for the direct-servers source, so it only changes there; otherwise what is stored stays. */
    private fun allowFor(kind: SourceKind, input: SettingsInput, current: SettingsCurrent): Boolean =
        if (kind == SourceKind.LLAMA_CPP) input.allowModelControl else current.allowModelControl

    private fun evaluatePublic(input: SettingsInput, current: SettingsCurrent): SettingsResult {
        val kind = SourceKind.forBuild(input.sourceKind, true)
        val llamaRaw = input.llamaEndpoints.trim()
        if (kind == SourceKind.LLAMA_CPP) {
            val parsed = LlamaEndpoints.parse(llamaRaw)
            if (parsed.endpoints.isEmpty() || parsed.rejected.isNotEmpty()) {
                val msg = if (parsed.rejected.isEmpty()) "Enter at least one server, e.g. http://10.0.1.50:8080 or http://10.0.1.50:11434"
                else parsed.rejected.joinToString("; ") { "${it.entry}: ${it.reason}" }
                return SettingsResult.Invalid(listOf(SettingsField.LLAMA_ENDPOINTS), mapOf(SettingsField.LLAMA_ENDPOINTS to msg))
            }
        }
        val presenter = lookForBuild(input.presenter, true)
        val allow = allowFor(kind, input, current)
        return SettingsResult.Ok(
            SettingsPlan(
                baseUrl = null,
                voiceUrl = current.voiceUrl,
                voiceToken = current.voiceToken,
                cockpitUrl = current.cockpitUrl,
                cockpitToken = current.cockpitToken,
                shelfUrl = current.shelfUrl,
                presenter = presenter,
                theme = input.theme,
                locationOp = FileOp.Keep,
                ownerOp = FileOp.Keep,
                thresholdsOp = FileOp.Keep,
                sceneToWrite = null,
                presenterChanged = presenter != current.presenter,
                themeChanged = input.theme != current.theme,
                locationChanged = false,
                ownerChanged = false,
                thresholdsChanged = false,
                sceneChanged = false,
                sourceKind = kind,
                llamaEndpoints = llamaRaw.ifBlank { null },
                sourceKindChanged = kind != current.sourceKind,
                llamaEndpointsChanged = llamaRaw.ifBlank { null } != current.llamaEndpoints,
                allowModelControl = allow,
                allowModelControlChanged = allow != current.allowModelControl,
            )
        )
    }
}
