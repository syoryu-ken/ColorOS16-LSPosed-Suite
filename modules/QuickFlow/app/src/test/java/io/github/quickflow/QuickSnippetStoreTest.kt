package io.github.quickflow

import io.github.quickflow.model.QuickSnippet
import io.github.quickflow.model.QuickSnippetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickSnippetStoreTest {

    @Test
    fun jsonRoundTrip_preservesUnicodeMultilineAndSpecialChars() {
        val original = listOf(
            QuickSnippet(
                id = "s1",
                title = "收货地址",
                content = "台北市信义区松仁路 100 号\n备注：放门卫室 \"谢谢\"",
                category = "个人",
                updatedAt = 1700000000000L
            ),
            QuickSnippet(
                id = "s2",
                title = "ADB 抓取日志",
                content = "adb logcat -d -s QuickFlow:* | head -n 50",
                category = "命令",
                updatedAt = 1700000001000L
            )
        )

        val json = QuickSnippetStore.toJson(original)
        val restored = QuickSnippetStore.fromJson(json)

        assertEquals(original, restored)
    }

    @Test
    fun malformedOrEmptyJson_returnsEmptyListSafely() {
        assertTrue(QuickSnippetStore.fromJson(null).isEmpty())
        assertTrue(QuickSnippetStore.fromJson("").isEmpty())
        assertTrue(QuickSnippetStore.fromJson("{not-an-array").isEmpty())
    }

    @Test
    fun defaultSnippets_arePopulatedAndRoundTripCleanly() {
        val defaults = QuickSnippetStore.defaultSnippets()
        assertTrue(defaults.size >= 3)
        val json = QuickSnippetStore.toJson(defaults)
        assertEquals(defaults, QuickSnippetStore.fromJson(json))
    }
}
