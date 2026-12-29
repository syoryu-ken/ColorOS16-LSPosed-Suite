package io.github.floatdock.xposed

import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Resilient reflection utilities for Android 16 / ColorOS 16 SystemUI hooks and system actions.
 */
internal object ReflectionUtil {

    fun loadClassOrNull(classLoader: ClassLoader?, className: String): Class<*>? {
        return try {
            Class.forName(className, false, classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    fun findMethodExact(clazz: Class<*>, name: String, vararg paramTypes: Class<*>): Method? {
        var cur: Class<*>? = clazz
        while (cur != null) {
            try {
                val m = cur.getDeclaredMethod(name, *paramTypes)
                m.isAccessible = true
                return m
            } catch (_: NoSuchMethodException) {
                cur = cur.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    fun findMethodsByName(clazz: Class<*>, name: String): List<Method> {
        val result = mutableListOf<Method>()
        try {
            for (m in clazz.declaredMethods) {
                if (m.name == name) {
                    m.isAccessible = true
                    result.add(m)
                }
            }
        } catch (_: Throwable) {
        }
        return result
    }

    fun findField(clazz: Class<*>, name: String): Field? {
        var cur: Class<*>? = clazz
        while (cur != null) {
            try {
                val f = cur.getDeclaredField(name)
                f.isAccessible = true
                return f
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    fun setIntField(target: Any, name: String, value: Int): Boolean {
        return try {
            val f = findField(target.javaClass, name) ?: return false
            f.setInt(target, value)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun getIntField(target: Any, name: String, defaultValue: Int = 0): Int {
        return try {
            val f = findField(target.javaClass, name) ?: return defaultValue
            f.getInt(target)
        } catch (_: Throwable) {
            defaultValue
        }
    }
}
