package app.inferscreen.ui

import java.io.File

/** Where the panel is, decimal degrees. Read from a device file, never from prefs or source. */
data class GeoPoint(val lat: Double, val lon: Double) {
    companion object {
        const val FILE = "location"

        /** One line `lat,lon`, whitespace tolerated. Anything unparseable or out of range is null. */
        fun parse(text: String?): GeoPoint? {
            val parts = (text ?: return null).trim().split(',')
            if (parts.size != 2) return null
            val lat = parts[0].trim().toDoubleOrNull() ?: return null
            val lon = parts[1].trim().toDoubleOrNull() ?: return null
            if (lat.isNaN() || lon.isNaN() || lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) return null
            return GeoPoint(lat, lon)
        }

        /** filesDir/location, or null when missing, unreadable or invalid. */
        fun load(filesDir: File): GeoPoint? =
            try { parse(File(filesDir, FILE).takeIf { it.isFile }?.readText()) } catch (_: Exception) { null }
    }
}
