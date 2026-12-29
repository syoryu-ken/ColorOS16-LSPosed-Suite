package io.github.appvault

import android.content.SharedPreferences
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Pure JVM in-memory [SharedPreferences] fake for unit-testing persistence & sync logic.
 */
class InMemorySharedPreferences : SharedPreferences {
    private val data = LinkedHashMap<String, Any?>()
    private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    @Synchronized
    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

    @Synchronized
    override fun getString(key: String?, defValue: String?): String? =
        (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    @Synchronized
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues

    @Synchronized
    override fun getInt(key: String?, defValue: Int): Int {
        val v = data[key] ?: return defValue
        return v as? Int ?: throw ClassCastException("Not an Int for key=$key")
    }

    @Synchronized
    override fun getLong(key: String?, defValue: Long): Long {
        val v = data[key] ?: return defValue
        return v as? Long ?: throw ClassCastException("Not a Long for key=$key")
    }

    @Synchronized
    override fun getFloat(key: String?, defValue: Float): Float {
        val v = data[key] ?: return defValue
        return v as? Float ?: throw ClassCastException("Not a Float for key=$key")
    }

    @Synchronized
    override fun getBoolean(key: String?, defValue: Boolean): Boolean {
        val v = data[key] ?: return defValue
        return v as? Boolean ?: throw ClassCastException("Not a Boolean for key=$key")
    }

    @Synchronized
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = InMemoryEditor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
        if (listener != null) listeners.add(listener)
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
        if (listener != null) listeners.remove(listener)
    }

    private inner class InMemoryEditor : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private val removals = LinkedHashSet<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (key != null) {
                if (value == null) removals.add(key) else pending[key] = value
            }
            return this
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
            if (key != null) {
                if (values == null) removals.add(key) else pending[key] = LinkedHashSet(values)
            }
            return this
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) {
                removals.add(key)
                pending.remove(key)
            }
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clearAll = true
            pending.clear()
            removals.clear()
            return this
        }

        override fun commit(): Boolean {
            val changedKeys = applyChanges()
            for (key in changedKeys) {
                for (l in listeners) {
                    l.onSharedPreferenceChanged(this@InMemorySharedPreferences, key)
                }
            }
            return true
        }

        override fun apply() {
            commit()
        }

        private fun applyChanges(): List<String> = synchronized(this@InMemorySharedPreferences) {
            val changed = ArrayList<String>()
            if (clearAll) {
                changed.addAll(data.keys)
                data.clear()
            }
            for (k in removals) {
                if (data.remove(k) != null) changed.add(k)
            }
            for ((k, v) in pending) {
                if (data[k] != v) {
                    data[k] = v
                    changed.add(k)
                }
            }
            changed
        }
    }
}
