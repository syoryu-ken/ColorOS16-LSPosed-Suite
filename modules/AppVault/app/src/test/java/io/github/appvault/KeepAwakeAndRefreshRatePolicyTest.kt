package io.github.appvault

import io.github.appvault.model.AppRule
import io.github.appvault.model.AppVaultConfig
import io.github.appvault.model.PolicyResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAwakeAndRefreshRatePolicyTest {

    private val baseConfig = AppVaultConfig(
        globalEnabled = true,
        keepAwakeEnabled = true,
        refreshRateEnabled = true,
        global120HzAllApps = false,
        defaultTargetHz = 120,
        rules = mapOf(
            "com.tencent.weread" to AppRule("com.tencent.weread", keepAwake = true),
            "com.zhihu.android" to AppRule("com.zhihu.android", keepAwake = true, highRefreshRate = true),
            "com.miHoYo.Yuanshen" to AppRule("com.miHoYo.Yuanshen", highRefreshRate = true, preferredHz = 144),
            "com.oplus.camera" to AppRule("com.oplus.camera", highRefreshRate = true, preferredHz = 90)
        )
    )

    @Test
    fun `shouldKeepScreenOn activates only for enabled apps when switches are on`() {
        assertTrue(PolicyResolver.shouldKeepScreenOn(baseConfig, "com.tencent.weread"))
        assertTrue(PolicyResolver.shouldKeepScreenOn(baseConfig, "com.zhihu.android"))
        assertFalse(PolicyResolver.shouldKeepScreenOn(baseConfig, "com.miHoYo.Yuanshen"))
        assertFalse(PolicyResolver.shouldKeepScreenOn(baseConfig, "com.other.app"))
        assertFalse(PolicyResolver.shouldKeepScreenOn(baseConfig, null))
        assertFalse(PolicyResolver.shouldKeepScreenOn(baseConfig, ""))

        assertFalse(PolicyResolver.shouldKeepScreenOn(baseConfig.copy(globalEnabled = false), "com.tencent.weread"))
        assertFalse(PolicyResolver.shouldKeepScreenOn(baseConfig.copy(keepAwakeEnabled = false), "com.tencent.weread"))
    }

    @Test
    fun `resolveTargetRefreshRate uses per-app Hz override or inherits defaultTargetHz`() {
        // Explicit rule inheriting global defaultTargetHz (120)
        assertEquals(120f, PolicyResolver.resolveTargetRefreshRate(baseConfig, "com.zhihu.android"), 0.001f)
        assertEquals(
            90f,
            PolicyResolver.resolveTargetRefreshRate(baseConfig.copy(defaultTargetHz = 90), "com.zhihu.android"),
            0.001f
        )

        // Explicit custom per-app preferredHz overrides global default
        assertEquals(144f, PolicyResolver.resolveTargetRefreshRate(baseConfig, "com.miHoYo.Yuanshen"), 0.001f)

        // Unconfigured app returns 0f when global120HzAllApps is false
        assertEquals(0f, PolicyResolver.resolveTargetRefreshRate(baseConfig, "com.unconfigured.app"), 0.001f)

        // Disabled master or feature toggle returns 0f
        assertEquals(0f, PolicyResolver.resolveTargetRefreshRate(baseConfig.copy(globalEnabled = false), "com.zhihu.android"), 0.001f)
        assertEquals(0f, PolicyResolver.resolveTargetRefreshRate(baseConfig.copy(refreshRateEnabled = false), "com.zhihu.android"), 0.001f)
    }

    @Test
    fun `global 120Hz mode covers regular apps while excluding camera, IME, and system packages`() {
        val global120 = baseConfig.copy(global120HzAllApps = true, defaultTargetHz = 120)

        // Regular unconfigured app gets global target Hz
        assertEquals(120f, PolicyResolver.resolveTargetRefreshRate(global120, "com.ss.android.ugc.aweme"), 0.001f)

        // Camera & IME & System packages excluded from blanket global mode
        assertTrue(PolicyResolver.isGlobal120HzExcluded("com.oneplus.camera"))
        assertTrue(PolicyResolver.isGlobal120HzExcluded("com.google.android.GoogleCamera"))
        assertTrue(PolicyResolver.isGlobal120HzExcluded("com.vendor.custom.camera"))
        assertTrue(PolicyResolver.isGlobal120HzExcluded("com.google.android.inputmethod.latin"))
        assertTrue(PolicyResolver.isGlobal120HzExcluded("com.android.systemui"))
        assertEquals(0f, PolicyResolver.resolveTargetRefreshRate(global120, "com.oneplus.camera"), 0.001f)
        assertEquals(0f, PolicyResolver.resolveTargetRefreshRate(global120, "com.google.android.inputmethod.latin"), 0.001f)

        // Explicit per-app rule still works even on an excluded camera package if user explicitly configured it
        assertEquals(90f, PolicyResolver.resolveTargetRefreshRate(global120, "com.oplus.camera"), 0.001f)
    }

    @Test
    fun `resolveElevatedRefreshRate elevates capped rates without downgrading higher rates`() {
        assertEquals(60f, PolicyResolver.resolveElevatedRefreshRate(originalHz = 60f, targetHz = 0f), 0.001f)
        assertEquals(120f, PolicyResolver.resolveElevatedRefreshRate(originalHz = 0f, targetHz = 120f), 0.001f)
        assertEquals(120f, PolicyResolver.resolveElevatedRefreshRate(originalHz = 60f, targetHz = 120f), 0.001f)
        assertEquals(120f, PolicyResolver.resolveElevatedRefreshRate(originalHz = 90f, targetHz = 120f), 0.001f)
        assertEquals(144f, PolicyResolver.resolveElevatedRefreshRate(originalHz = 144f, targetHz = 120f), 0.001f)
    }
}
