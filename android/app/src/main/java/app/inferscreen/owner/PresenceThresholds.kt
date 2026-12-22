package app.inferscreen.owner

import java.io.File

/** Per-device owner-presence RSSI floor: a report weaker than [floorDbm] is ignored (counts as
 *  silence). The phone's own radio decides how far out it still hears the owner, so each device may
 *  carry its own floor in `files/owner_rssi`: one integer dBm. */
data class PresenceThresholds(val floorDbm: Int) {
    companion object {
        const val FILE = "owner_rssi"
        const val MIN_DBM = -110
        const val MAX_DBM = -40

        val DEFAULT = PresenceThresholds(OwnerPresenceTracker.FLOOR_DBM)

        /** One integer dBm in [MIN_DBM, MAX_DBM], whitespace tolerated. The old `near,away` pair is invalid. */
        fun parse(text: String?): PresenceThresholds? {
            val v = (text ?: return null).trim().toIntOrNull() ?: return null
            return if (v in MIN_DBM..MAX_DBM) PresenceThresholds(v) else null
        }

        /** filesDir/owner_rssi, or null when missing, unreadable or invalid. */
        fun load(filesDir: File): PresenceThresholds? = parse(readRaw(filesDir))

        /** The file's text when it exists and is readable, else null (lets the caller log an invalid file). */
        fun readRaw(filesDir: File): String? =
            try { File(filesDir, FILE).takeIf { it.isFile }?.readText() } catch (_: Exception) { null }

        fun format(t: PresenceThresholds?): String = if (t == null) "" else "${t.floorDbm}"
    }
}
