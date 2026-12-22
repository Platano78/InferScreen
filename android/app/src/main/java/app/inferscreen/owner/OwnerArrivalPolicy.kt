package app.inferscreen.owner

import java.io.File
import java.time.DayOfWeek
import java.time.LocalDateTime

/** Pure decisions around an owner arrival: who the owner is, and whether the roar may be heard. */
object OwnerArrivalPolicy {
    const val OWNER_FILE = "owner_ble"

    /** Mean luma (0-255) of the one shutter-check frame below which the lens cover is deemed
     *  closed. Measured on the panel 2026-10-04 at night, room lit: shutter closed 0.4, open
     *  108.8 / 90.3. Kept low so a dark room does not read as a closed shutter. */
    const val SHUTTER_CLOSED_MAX_LUMA = 3.0

    /** Devices without a lens cover: the shutter can never be closed. */
    const val NO_SHUTTER_LUMA = 255.0

    private const val QUIET_START_MIN = 8 * 60
    private const val QUIET_END_MIN = 17 * 60 + 30

    private val MAC = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

    /** One line, a MAC address, case-insensitive, whitespace tolerated. Returns it upper-cased,
     *  or null when absent/invalid (feature off). */
    fun parseOwnerAddress(text: String?): String? {
        val t = text?.trim()?.uppercase() ?: return null
        return t.takeIf { MAC.matches(it) }
    }

    /** filesDir/owner_ble, or null when missing, unreadable or invalid. */
    fun loadOwnerAddress(filesDir: File): String? =
        try { parseOwnerAddress(File(filesDir, OWNER_FILE).takeIf { it.isFile }?.readText()) }
        catch (_: Exception) { null }

    /** Mon-Fri 08:00 <= t < 17:30 local (17:30 itself is outside). */
    fun isQuietWindow(local: LocalDateTime): Boolean {
        if (local.dayOfWeek == DayOfWeek.SATURDAY || local.dayOfWeek == DayOfWeek.SUNDAY) return false
        val m = local.hour * 60 + local.minute
        return m >= QUIET_START_MIN && m < QUIET_END_MIN
    }

    /** Shutter closed from the probe's luma. null (probe failed, busy, timed out) counts as
     *  closed: an unknown shutter must never make noise. */
    fun shutterClosed(meanLuma: Double?): Boolean =
        meanLuma == null || meanLuma < SHUTTER_CLOSED_MAX_LUMA

    fun muted(quietWindow: Boolean, shutterClosed: Boolean): Boolean = quietWindow || shutterClosed
}
