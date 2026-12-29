package io.github.quickflow.xposed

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

    fun getIntField(target: Any?, fieldName: String, defaultValue: Int = -1): Int {
        val v = getFieldValue(target, fieldName)
        return (v as? Int) ?: defaultValue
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

    fun findMethodsByName(clazz: Class<*>, methodName: String, declaredOnly: Boolean = false): List<Method> {
        val result = mutableListOf<Method>()
        val seenSignatures = HashSet<String>()
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                for (m in current.declaredMethods) {
                    if (m.name != methodName) continue
                    val mod = m.modifiers
                    if (Modifier.isAbstract(mod) || m.isSynthetic || m.isBridge) {
                        continue
                    }
                    val sig = m.parameterTypes.joinToString(",") { it.name }
                    if (seenSignatures.add(sig)) {
                        m.isAccessible = true
                        result.add(m)
                    }
                }
            } catch (_: Throwable) {
                // Ignore reflective failure on inaccessible classes
            }
            if (declaredOnly) break
            current = current.superclass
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

    fun invokeMethodOrNull(target: Any?, methodName: String, vararg args: Any?): Any? {
        if (target == null) return null
        val methods = findMethodsByName(target.javaClass, methodName)
        for (m in methods) {
            if (m.parameterTypes.size != args.size) continue
            try {
                return m.invoke(target, *args)
            } catch (_: Throwable) {
                // try next overload
            }
        }
        return null
    }
}
