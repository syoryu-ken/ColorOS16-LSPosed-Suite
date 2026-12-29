package io.github.appvault.xposed

import android.content.ComponentName
import android.content.Intent
import android.view.WindowManager
import io.github.appvault.model.PolicyResolver
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/**
 * Defensive reflection helpers with lightweight metadata caching for hot system_server hooks.
 * Never throws; returns null / fallback values if OEM ROMs rename or strip internal symbols.
 */
internal object ReflectionUtil {

    private val fieldCache = ConcurrentHashMap<String, Any>()
    private val methodCache = ConcurrentHashMap<String, Any>()
    private val NULL_SENTINEL = Any()

    fun loadClassOrNull(classLoader: ClassLoader?, name: String): Class<*>? {
        if (classLoader == null) return null
        return try {
            Class.forName(name, false, classLoader)
        } catch (_: Throwable) {
            null
        }
    }

    fun loadFirstClass(classLoader: ClassLoader?, vararg names: String): Class<*>? {
        for (name in names) {
            val cls = loadClassOrNull(classLoader, name)
            if (cls != null) return cls
        }
        return null
    }

    fun findField(clazz: Class<*>, fieldName: String): Field? {
        val key = "${clazz.name}#$fieldName"
        fieldCache[key]?.let { cached ->
            return if (cached === NULL_SENTINEL) null else cached as Field
        }
        var current: Class<*>? = clazz
        var found: Field? = null
        while (current != null && current != Any::class.java) {
            try {
                found = current.getDeclaredField(fieldName).apply { isAccessible = true }
                break
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            } catch (_: Throwable) {
                break
            }
        }
        fieldCache[key] = found ?: NULL_SENTINEL
        return found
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

    fun setFieldValue(target: Any?, fieldName: String, value: Any?): Boolean {
        if (target == null) return false
        val field = findField(target.javaClass, fieldName) ?: return false
        return try {
            field.set(target, value)
            true
        } catch (_: Throwable) {
            false
        }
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
                // ignore inaccessible superclass
            }
            current = current.superclass
        }
        return result
    }

    fun findMethodExact(clazz: Class<*>, methodName: String, vararg paramTypes: Class<*>): Method? {
        val key = "${clazz.name}#$methodName(${paramTypes.joinToString(",") { it.name }})"
        methodCache[key]?.let { cached ->
            return if (cached === NULL_SENTINEL) null else cached as Method
        }
        var current: Class<*>? = clazz
        var found: Method? = null
        while (current != null && current != Any::class.java) {
            try {
                found = current.getDeclaredMethod(methodName, *paramTypes).apply { isAccessible = true }
                break
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            } catch (_: Throwable) {
                break
            }
        }
        methodCache[key] = found ?: NULL_SENTINEL
        return found
    }

    fun invokeNoArg(target: Any?, methodName: String): Any? {
        if (target == null) return null
        val m = findMethodExact(target.javaClass, methodName) ?: return null
        return try {
            m.invoke(target)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Defensively extracts candidate package names from an AOSP/ColorOS `Task` or `ActivityRecord`.
     * Returns all distinct packages found (top activity, root activity, realActivity, origActivity, baseIntent)
     * in priority order so trampoline activities don't bypass Recents protection.
     */
    fun extractCandidatePackagesFromTaskOrActivity(obj: Any?): List<String> {
        if (obj == null) return emptyList()
        val result = LinkedHashSet<String>()

        fun addPkg(raw: Any?) {
            when (raw) {
                is String -> PolicyResolver.extractPackageName(raw)?.let { result.add(it) }
                is ComponentName -> raw.packageName.takeIf { it.isNotBlank() }?.let { result.add(it) }
                is Intent -> {
                    raw.component?.packageName?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                    raw.`package`?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                }
            }
        }

        // Direct ActivityRecord fields / getters
        addPkg(getFieldValue(obj, "packageName"))
        addPkg(getFieldValue(obj, "mActivityComponent"))
        addPkg(invokeNoArg(obj, "getPackageName"))

        // Task top / root activities
        for (getter in listOf("getTopMostActivity", "topRunningActivity", "getRootActivity")) {
            val activity = invokeNoArg(obj, getter)
            if (activity != null && activity !== obj) {
                addPkg(getFieldValue(activity, "packageName"))
                addPkg(getFieldValue(activity, "mActivityComponent"))
                addPkg(invokeNoArg(activity, "getPackageName"))
            }
        }

        // Task metadata fields (AOSP 14-16 Task / TaskFragment)
        for (fieldName in listOf("realActivity", "origActivity", "intent", "affinityIntent", "mBaseIntent")) {
            addPkg(getFieldValue(obj, fieldName))
        }
        addPkg(invokeNoArg(obj, "getBaseIntent"))

        return result.toList()
    }

    /**
     * Extracts the owning package name from a `WindowState` (or `WindowManager.LayoutParams`).
     */
    fun extractPackageFromWindowState(windowState: Any?, attrs: WindowManager.LayoutParams? = null): String? {
        if (windowState != null) {
            (invokeNoArg(windowState, "getOwningPackage") as? String)
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }

            val mAttrs = attrs ?: (getFieldValue(windowState, "mAttrs") as? WindowManager.LayoutParams)
            mAttrs?.packageName?.takeIf { it.isNotBlank() }?.let { return it }

            val activityRecord = getFieldValue(windowState, "mActivityRecord")
            if (activityRecord != null) {
                (getFieldValue(activityRecord, "packageName") as? String)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
            }
        }
        return attrs?.packageName?.takeIf { it.isNotBlank() }
    }

    /**
     * Extracts the top activity package name from an `android.window.TaskSnapshot` instance.
     */
    fun extractPackageFromTaskSnapshot(snapshot: Any?): String? {
        if (snapshot == null) return null
        val comp = (invokeNoArg(snapshot, "getTopActivityComponent") as? ComponentName)
            ?: (getFieldValue(snapshot, "mTopActivityComponent") as? ComponentName)
        return comp?.packageName?.takeIf { it.isNotBlank() }
    }

    /**
     * Checks whether a `TaskSnapshot` represents a real captured frame (vs. app-theme cover).
     */
    fun isRealTaskSnapshot(snapshot: Any?): Boolean {
        if (snapshot == null) return false
        val viaMethod = invokeNoArg(snapshot, "isRealSnapshot") as? Boolean
        if (viaMethod != null) return viaMethod
        val viaField = getFieldValue(snapshot, "mIsRealSnapshot") as? Boolean
        return viaField ?: true
    }

    /**
     * Checks whether [type] is a standard application window (`TYPE_BASE_APPLICATION..LAST_APPLICATION_WINDOW`).
     */
    fun isApplicationWindowType(type: Int): Boolean =
        type in WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW..WindowManager.LayoutParams.LAST_APPLICATION_WINDOW
}
