package io.github.colorosnova.core

import android.content.Context
import android.content.res.Configuration
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared defensive reflection helpers used across all 6 ColorOSNova hook engines.
 * Uses thread-safe positive and negative caches for hot-path Field/Method lookups
 * to prevent 120Hz NoSuchFieldException / NoSuchMethodException allocation storms.
 */
internal object NovaReflectionUtil {

    private val MISSING_SENTINEL = Any()
    private val fieldCache = ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Any>>()
    private val exactMethodCache = ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Any>>()

    fun loadClassOrNull(classLoader: ClassLoader?, name: String): Class<*>? {
        if (classLoader == null) return null
        return try {
            Class.forName(name, false, classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    fun isInstanceOf(obj: Any?, className: String): Boolean {
        if (obj == null) return false
        var current: Class<*>? = obj.javaClass
        while (current != null && current != Any::class.java) {
            if (current.name == className) return true
            for (iface in current.interfaces) {
                if (iface.name == className) return true
            }
            current = current.superclass
        }
        return false
    }

    fun findField(clazz: Class<*>, fieldName: String): Field? {
        val perClass = fieldCache.computeIfAbsent(clazz) { ConcurrentHashMap() }
        val cached = perClass[fieldName]
        if (cached != null) {
            return if (cached === MISSING_SENTINEL) null else cached as Field
        }

        var current: Class<*>? = clazz
        var resolved: Field? = null
        while (current != null && current != Any::class.java) {
            try {
                resolved = current.getDeclaredField(fieldName).apply { isAccessible = true }
                break
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            } catch (_: Throwable) {
                resolved = null
                break
            }
        }
        perClass[fieldName] = resolved ?: MISSING_SENTINEL
        return resolved
    }

    fun getFieldValue(target: Any?, fieldName: String): Any? {
        if (target == null) return null
        val field = findField(target.javaClass, fieldName) ?: return null
        return try {
            field.get(target)
        } catch (_: Throwable) {
            null
        }
    }

    fun getIntField(target: Any?, fieldName: String, defaultValue: Int = -1): Int {
        val v = getFieldValue(target, fieldName)
        return (v as? Int) ?: defaultValue
    }

    fun getBooleanField(target: Any?, fieldName: String): Boolean? {
        val v = getFieldValue(target, fieldName)
        return v as? Boolean
    }

    fun setIntField(target: Any?, fieldName: String, value: Int): Boolean {
        if (target == null) return false
        val field = findField(target.javaClass, fieldName) ?: return false
        return try {
            field.setInt(target, value)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getFloatField(target: Any?, fieldNames: List<String>, defaultValue: Float): Float {
        if (target == null) return defaultValue
        for (name in fieldNames) {
            val field = findField(target.javaClass, name) ?: continue
            val v = try {
                field.get(target)
            } catch (_: Throwable) {
                null
            }
            if (v is Float && !v.isNaN()) return v
        }
        return defaultValue
    }

    fun findMethodsByName(clazz: Class<*>, methodName: String): List<Method> {
        val result = mutableListOf<Method>()
        val seenSignatures = HashSet<String>()
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                for (m in current.declaredMethods) {
                    if (m.name != methodName) continue
                    val mod = m.modifiers
                    if (Modifier.isAbstract(mod) || m.isSynthetic || m.isBridge) continue
                    val sig = m.parameterTypes.joinToString(",") { it.name }
                    if (seenSignatures.add(sig)) {
                        m.isAccessible = true
                        result.add(m)
                    }
                }
            } catch (_: Throwable) {
                // Ignore reflective lookup failure on inaccessible superclasses
            }
            current = current.superclass
        }
        return result
    }

    fun findDeclaredMethodsByName(clazz: Class<*>, methodName: String): List<Method> {
        val result = mutableListOf<Method>()
        try {
            for (m in clazz.declaredMethods) {
                if (m.name != methodName) continue
                val mod = m.modifiers
                if (Modifier.isAbstract(mod) || m.isSynthetic || m.isBridge) continue
                m.isAccessible = true
                result.add(m)
            }
        } catch (_: Throwable) {
            // ignore
        }
        return result
    }

    fun findDeclaredMethodExact(
        clazz: Class<*>,
        methodName: String,
        vararg paramTypes: Class<*>
    ): Method? {
        return try {
            val m = clazz.getDeclaredMethod(methodName, *paramTypes)
            val mod = m.modifiers
            if (Modifier.isAbstract(mod) || m.isSynthetic || m.isBridge) {
                null
            } else {
                m.isAccessible = true
                m
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun findMethodExact(clazz: Class<*>, methodName: String, vararg paramTypes: Class<*>): Method? {
        val key = if (paramTypes.isEmpty()) {
            "$methodName()"
        } else {
            "$methodName(${paramTypes.joinToString(",") { it.name }})"
        }
        val perClass = exactMethodCache.computeIfAbsent(clazz) { ConcurrentHashMap() }
        val cached = perClass[key]
        if (cached != null) {
            return if (cached === MISSING_SENTINEL) null else cached as Method
        }

        var current: Class<*>? = clazz
        var resolved: Method? = null
        while (current != null && current != Any::class.java) {
            try {
                resolved = current.getDeclaredMethod(methodName, *paramTypes).apply { isAccessible = true }
                break
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            } catch (_: Throwable) {
                resolved = null
                break
            }
        }
        perClass[key] = resolved ?: MISSING_SENTINEL
        return resolved
    }

    fun safeResourceEntryName(view: View?): String? {
        if (view == null || view.id == View.NO_ID || view.id == 0) return null
        return try {
            view.resources?.getResourceEntryName(view.id)
        } catch (_: Throwable) {
            null
        }
    }

    fun isDarkMode(context: Context?): Boolean {
        val cfg = context?.resources?.configuration ?: return false
        return isDarkMode(cfg)
    }

    fun isDarkMode(config: Configuration?): Boolean {
        if (config == null) return false
        return (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    fun isNavigationHandleView(view: View): Boolean {
        var current: Class<*>? = view.javaClass
        while (current != null && current != View::class.java && current != Any::class.java) {
            val name = current.simpleName
            if (name.contains("NavigationHandle", ignoreCase = true) ||
                name.contains("HomeHandle", ignoreCase = true)
            ) {
                return true
            }
            current = current.superclass
        }
        return false
    }

    /**
     * Pure testable view ID resolver that guarantees a positive ID distinct from all
     * existing sibling IDs, preventing Android 16 ConstraintSet.clone() crashes on
     * View.NO_ID (-1) children inside ConstraintLayout hosts such as KeyguardRootView.
     */
    fun resolveUniqueViewId(
        currentId: Int,
        existingSiblingIds: Set<Int>,
        generator: () -> Int
    ): Int {
        if (currentId > 0 && currentId !in existingSiblingIds) {
            return currentId
        }
        var candidate = generator()
        var attempts = 0
        while ((candidate <= 0 || candidate in existingSiblingIds) && attempts < 64) {
            candidate = generator()
            attempts++
        }
        return if (candidate > 0) candidate else 0x00FE0001
    }

    /**
     * Assigns a guaranteed positive, sibling-unique View ID before adding [view] into [host].
     */
    fun ensureUniqueViewId(view: View, host: android.view.ViewGroup? = null): Int {
        val siblingIds = if (host != null && host.childCount > 0) {
            HashSet<Int>(host.childCount).apply {
                for (i in 0 until host.childCount) {
                    val child = host.getChildAt(i)
                    if (child != null && child !== view && child.id > 0) {
                        add(child.id)
                    }
                }
            }
        } else {
            emptySet()
        }
        val resolved = resolveUniqueViewId(view.id, siblingIds) { View.generateViewId() }
        if (view.id != resolved) {
            view.id = resolved
        }
        return resolved
    }
}
