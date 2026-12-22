package app.inferscreen.ui

/** The runtime permissions the panel's features need, as settings rows. Pure (JVM-tested): one
 *  source for what a row asks for, what the BLE scanner requires, and what the manifest declares.
 *  Nothing here prompts; a row is asked only from a tap on its ALLOW button (R5). */
object PermissionRows {
    enum class Kind { CAMERA, NEARBY, LOCATION }

    class Row(val kind: Kind, val permissions: List<String>, val label: String, val purpose: String)

    /** THE fallback switch: below this SDK the owner scan needs location (the LOCATION row), from it
     *  on the "Nearby devices" pair (the NEARBY row). If BLE scanning with neverForLocation proves
     *  unreliable on Android 12+, raise this above every SDK (Int.MAX_VALUE) and S+ asks for location too. */
    const val NEARBY_MIN_SDK = 31

    const val CAMERA = "android.permission.CAMERA"
    const val BLUETOOTH_SCAN = "android.permission.BLUETOOTH_SCAN"
    const val BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
    const val FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"
    const val COARSE_LOCATION = "android.permission.ACCESS_COARSE_LOCATION"

    fun rows(sdkInt: Int, wallPanel: Boolean): List<Row> = buildList {
        if (wallPanel) add(Row(Kind.CAMERA, listOf(CAMERA), "Camera", "walk-up presence and the lens-cover check"))
        if (sdkInt >= NEARBY_MIN_SDK) {
            add(Row(Kind.NEARBY, listOf(BLUETOOTH_SCAN, BLUETOOTH_CONNECT), "Bluetooth scan", "hear the owner's phone; list paired phones"))
        } else {
            add(Row(Kind.LOCATION, listOf(FINE_LOCATION, COARSE_LOCATION), "Location", "Android needs it to scan for the owner's phone"))
        }
    }

    /** One request code per row kind (MainActivity.REQ_BLUETOOTH, 4101, is the paired-phone ALLOW button's). */
    fun requestCode(kind: Kind): Int = 4102 + kind.ordinal
    fun kindForCode(code: Int): Kind? = Kind.values().firstOrNull { requestCode(it) == code }

    /** What the owner scanner must hold to scan on this SDK: the NEARBY or LOCATION row's set, with
     *  coarse excluded (it only rides along with fine when asking). */
    fun scanPermissions(sdkInt: Int): List<String> =
        rows(sdkInt, wallPanel = false).first { it.kind != Kind.CAMERA }.permissions.filter { it != COARSE_LOCATION }
}
