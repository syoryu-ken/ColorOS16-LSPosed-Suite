package io.github.liquidnav.xposed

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

    fun findDeclaredMethodsByName(clazz: Class<*>, methodName: String): List<Method> {
        val out = mutableListOf<Method>()
        try {
            for (m in clazz.declaredMethods) {
                if (m.name != methodName) continue
                val mod = m.modifiers
                if (Modifier.isAbstract(mod) || m.isSynthetic || m.isBridge) continue
                m.isAccessible = true
                out.add(m)
            }
        } catch (_: Throwable) {
            // ignore inaccessible methods
        }
        return out
    }

    fun findMethodInHierarchy(
        clazz: Class<*>,
        methodName: String,
        vararg paramTypes: Class<*>
    ): Method? {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            val found = findDeclaredMethodExact(current, methodName, *paramTypes)
            if (found != null) return found
            current = current.superclass
        }
        return null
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
}
