package app.inferscreen.model

import org.json.JSONObject

/** org.json has no `optX(key): X?` -- only `optX(key, default)` -- so every "missing means
 *  null, not zero/false" read in this app goes through these, rather than each parser
 *  reinventing `if (has(key)) opt(key) else null`. This is where "null is not zero" is
 *  actually enforced at the parsing boundary. */
internal fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key, null)

internal fun JSONObject.optIntOrNull(key: String): Int? =
    if (isNull(key) || !has(key)) null else optInt(key)

internal fun JSONObject.optLongOrNull(key: String): Long? =
    if (isNull(key) || !has(key)) null else optLong(key)

internal fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (isNull(key) || !has(key)) null else optDouble(key).takeIf { !it.isNaN() }

internal fun JSONObject.optBooleanOrNull(key: String): Boolean? =
    if (isNull(key) || !has(key)) null else optBoolean(key)
