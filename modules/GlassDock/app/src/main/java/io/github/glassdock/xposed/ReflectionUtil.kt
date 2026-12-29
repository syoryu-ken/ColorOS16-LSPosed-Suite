package io.github.glassdock.xposed

import android.content.Context
import android.content.res.Configuration
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal object ReflectionUtil {

    fun loadClassOrNull(classLoader: ClassLoader?, name: String): Class<*>? {
        if (classLoader == null) return null
        return try {
            Class.forName(name, false, classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    fun findField(clazz: Class<*>, fieldName: String): Field? {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                return current.getDeclaredField(fieldName).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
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

    fun getFloatField(target: Any?, fieldName: String, defaultValue: Float): Float {
        val value = getFieldValue(target, fieldName)
        return (value as? Float) ?: defaultValue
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
                // Ignore reflective failures on hidden/inaccessible supertypes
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

    fun findMethodExact(clazz: Class<*>, methodName: String, vararg paramTypes: Class<*>): Method? {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                return current.getDeclaredMethod(methodName, *paramTypes).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    fun safeResourceEntryName(view: View?): String? {
        if (view == null || view.id == View.NO_ID) return null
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
}
