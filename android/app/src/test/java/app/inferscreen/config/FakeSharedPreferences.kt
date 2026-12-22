package app.inferscreen.config

import android.content.SharedPreferences

/** In-memory [SharedPreferences] for JVM unit tests -- ConfigStore's internal constructor takes
 *  a raw SharedPreferences precisely so a get/set round trip can be exercised without a live
 *  Android Context (none is available under this module's `isReturnDefaultValues = true` unit
 *  test setup, and there's no Robolectric dependency here to fake one). Only the subset of the
 *  interface ConfigStore actually calls is implemented. */
class FakeSharedPreferences : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue

    override fun edit(): SharedPreferences.Editor = FakeEditor()

    private inner class FakeEditor : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()

        override fun putString(key: String, value: String?): SharedPreferences.Editor {
            pending[key] = value
            return this
        }

        // Slice 4 (walk-up presence, R8): ConfigStore now also persists a boolean.
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
            pending[key] = value
            return this
        }

        override fun remove(key: String): SharedPreferences.Editor {
            removals += key
            return this
        }

        override fun apply() {
            removals.forEach { values.remove(it) }
            values.putAll(pending)
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun clear() = throw UnsupportedOperationException("not used by ConfigStore")
        override fun putInt(key: String, value: Int) = throw UnsupportedOperationException("not used by ConfigStore")
        override fun putLong(key: String, value: Long) = throw UnsupportedOperationException("not used by ConfigStore")
        override fun putFloat(key: String, value: Float) = throw UnsupportedOperationException("not used by ConfigStore")
        override fun putStringSet(key: String, values: MutableSet<String>?) = throw UnsupportedOperationException("not used by ConfigStore")
    }

    override fun getInt(key: String, defValue: Int) = throw UnsupportedOperationException("not used by ConfigStore")
    override fun getLong(key: String, defValue: Long) = throw UnsupportedOperationException("not used by ConfigStore")
    override fun getFloat(key: String, defValue: Float) = throw UnsupportedOperationException("not used by ConfigStore")
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = throw UnsupportedOperationException("not used by ConfigStore")
    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun contains(key: String) = values.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
}
