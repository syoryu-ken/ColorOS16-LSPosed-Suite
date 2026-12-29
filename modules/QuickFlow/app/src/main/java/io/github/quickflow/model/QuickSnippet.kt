package io.github.quickflow.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Reusable quick clipboard snippet for Pillar 4.
 */
data class QuickSnippet(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val content: String,
    val category: String = "常用",
    val updatedAt: Long = System.currentTimeMillis()
)

object QuickSnippetStore {

    fun defaultSnippets(): List<QuickSnippet> = listOf(
        QuickSnippet(
            id = "default_email",
            title = "常用邮箱",
            content = "example@gmail.com",
            category = "个人",
            updatedAt = 1L
        ),
        QuickSnippet(
            id = "default_reply",
            title = "快捷回复 · 稍后联系",
            content = "我现在不太方便接听，稍后回复您。",
            category = "回复",
            updatedAt = 2L
        ),
        QuickSnippet(
            id = "default_adb",
            title = "重启 SystemUI 命令",
            content = "su -c 'killall com.android.systemui'",
            category = "命令",
            updatedAt = 3L
        )
    )

    fun toJson(snippets: List<QuickSnippet>): String {
        val arr = JSONArray()
        for (s in snippets) {
            val obj = JSONObject()
                .put("id", s.id)
                .put("title", s.title)
                .put("content", s.content)
                .put("category", s.category)
                .put("updatedAt", s.updatedAt)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun fromJson(raw: String?): List<QuickSnippet> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<QuickSnippet>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title", "").trim()
                val content = obj.optString("content", "")
                if (title.isEmpty() && content.isEmpty()) continue
                list.add(
                    QuickSnippet(
                        id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                        title = title.ifBlank { "未命名短语" },
                        content = content,
                        category = obj.optString("category", "常用").ifBlank { "常用" },
                        updatedAt = obj.optLong("updatedAt", 0L)
                    )
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
