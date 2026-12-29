package io.github.colorosnova

import io.github.colorosnova.core.FeatureGuard
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.core.NovaScopes
import io.github.colorosnova.core.NovaSubsystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreSubsystemTest {

    private interface MarkerParent
    private open class ReflectionBase : MarkerParent {
        private val baseSecret: Int = 77
        protected val flagTrue: Boolean = true
    }

    private class ReflectionChild : ReflectionBase() {
        fun echo(x: Int): Int = x * 2
    }

    @Test
    fun scopes_and_pref_groups_are_unique_and_isolated() {
        assertEquals(3, NovaScopes.ALL_SCOPES.size)
        assertEquals(NovaScopes.ALL_SCOPES.toSet().size, NovaScopes.ALL_SCOPES.size)
        assertTrue(NovaScopes.ALL_SCOPES.containsAll(listOf("system", "com.android.systemui", "com.android.launcher")))

        assertEquals(6, NovaScopes.ALL_PREF_GROUPS.size)
        assertEquals(6, NovaSubsystem.entries.size)
        assertEquals(NovaScopes.ALL_PREF_GROUPS.toSet(), NovaSubsystem.entries.map { it.prefGroup }.toSet())
    }

    @Test
    fun isTargetProcess_matches_only_system_systemui_and_launcher() {
        assertTrue(NovaScopes.isTargetProcess(true, "android"))
        assertTrue(NovaScopes.isTargetProcess(false, "com.android.systemui"))
        assertTrue(NovaScopes.isTargetProcess(false, "com.android.launcher"))
        assertFalse(NovaScopes.isTargetProcess(false, "com.android.settings"))
        assertFalse(NovaScopes.isTargetProcess(false, "com.android.systemui:screenshot"))
        assertFalse(NovaScopes.isTargetProcess(false, null))
    }

    @Test
    fun featureGuard_isolates_failure_without_propagating_exception() {
        var errorLogged = false
        val guard = FeatureGuard(
            featureName = "TestFeature",
            onInfo = {},
            onError = { _, _ -> errorLogged = true }
        )

        val outcome = guard.execute<Int> {
            throw IllegalStateException("Simulated OEM class rename")
        }

        assertTrue(outcome is FeatureGuard.Outcome.Failure)
        val failure = outcome as FeatureGuard.Outcome.Failure
        assertEquals("TestFeature", failure.feature)
        assertTrue(failure.error is IllegalStateException)
        assertTrue(errorLogged)
    }

    @Test
    fun featureGuard_returns_success_value_and_invokes_info_callback() {
        var infoMsg = ""
        val guard = FeatureGuard(
            featureName = "PulseBar",
            onInfo = { infoMsg = it },
            onError = { _, _ -> throw AssertionError("Should not log error") }
        )

        val outcome = guard.execute { 42 }

        assertTrue(outcome is FeatureGuard.Outcome.Success)
        assertEquals(42, (outcome as FeatureGuard.Outcome.Success).value)
        assertTrue(infoMsg.isNotBlank())
    }

    @Test
    fun novaReflectionUtil_caches_fields_and_methods_and_checks_isInstanceOf() {
        val child = ReflectionChild()

        // Positive + cached lookup across superclass
        val f1 = NovaReflectionUtil.findField(ReflectionChild::class.java, "baseSecret")
        val f2 = NovaReflectionUtil.findField(ReflectionChild::class.java, "baseSecret")
        assertNotNull(f1)
        assertSame(f1, f2)
        assertEquals(77, NovaReflectionUtil.getIntField(child, "baseSecret"))
        assertEquals(true, NovaReflectionUtil.getBooleanField(child, "flagTrue"))

        // Negative cache returns null cleanly without throwing
        assertNull(NovaReflectionUtil.findField(ReflectionChild::class.java, "nonExistentOemField"))
        assertNull(NovaReflectionUtil.findField(ReflectionChild::class.java, "nonExistentOemField"))
        assertNull(NovaReflectionUtil.getBooleanField(child, "nonExistentOemField"))

        // Exact method cache (positive + negative)
        val m1 = NovaReflectionUtil.findMethodExact(ReflectionChild::class.java, "echo", Int::class.javaPrimitiveType!!)
        val m2 = NovaReflectionUtil.findMethodExact(ReflectionChild::class.java, "echo", Int::class.javaPrimitiveType!!)
        assertNotNull(m1)
        assertSame(m1, m2)
        assertNull(NovaReflectionUtil.findMethodExact(ReflectionChild::class.java, "missingMethod"))

        // Hierarchy + interface check
        assertTrue(NovaReflectionUtil.isInstanceOf(child, ReflectionChild::class.java.name))
        assertTrue(NovaReflectionUtil.isInstanceOf(child, ReflectionBase::class.java.name))
        assertTrue(NovaReflectionUtil.isInstanceOf(child, MarkerParent::class.java.name))
        assertFalse(NovaReflectionUtil.isInstanceOf(child, "androidx.constraintlayout.widget.ConstraintLayout"))
        assertFalse(NovaReflectionUtil.isInstanceOf(null, ReflectionChild::class.java.name))
    }

    @Test
    fun resolveUniqueViewId_replaces_noId_zero_and_colliding_sibling_ids() {
        var next = 100
        val gen = { next++ }

        // View.NO_ID (-1) must always become a positive ID
        val fromNoId = NovaReflectionUtil.resolveUniqueViewId(-1, emptySet(), gen)
        assertEquals(100, fromNoId)
        assertTrue(fromNoId > 0)

        // Zero / negative IDs must be replaced
        val fromZero = NovaReflectionUtil.resolveUniqueViewId(0, emptySet(), gen)
        assertEquals(101, fromZero)

        // Sibling collision must advance generator until unique
        val siblings = setOf(102, 103, 500)
        val fromCollision = NovaReflectionUtil.resolveUniqueViewId(500, siblings, gen)
        assertEquals(104, fromCollision)
        assertFalse(fromCollision in siblings)

        // Valid, non-colliding positive ID is preserved
        val kept = NovaReflectionUtil.resolveUniqueViewId(777, siblings, gen)
        assertEquals(777, kept)
    }
}
