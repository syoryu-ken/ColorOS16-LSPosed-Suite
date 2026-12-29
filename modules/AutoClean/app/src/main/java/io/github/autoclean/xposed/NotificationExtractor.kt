package io.github.autoclean.xposed

import android.app.Notification
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import io.github.autoclean.model.NotificationPayload

/**
 * Safely extracts text, channel, category, and messaging extras from android.app.Notification
 * without crashing on third-party custom Parcelables.
 */
internal object NotificationExtractor {

    fun fromNotification(
        packageName: String,
        opPkg: String,
        tag: String?,
        id: Int,
        notification: Notification,
        nowMs: Long = System.currentTimeMillis()
    ): NotificationPayload {
        val extras = runCatching { notification.extras }.getOrNull()

        var title = readCharSeq(extras, Notification.EXTRA_TITLE)
        if (title.isEmpty()) {
            title = readCharSeq(extras, Notification.EXTRA_TITLE_BIG)
        }
        if (title.isEmpty()) {
            title = readCharSeq(extras, Notification.EXTRA_CONVERSATION_TITLE)
        }

        var text = readCharSeq(extras, Notification.EXTRA_TEXT)
        val bigText = readCharSeq(extras, Notification.EXTRA_BIG_TEXT)
        val subText = readCharSeq(extras, Notification.EXTRA_SUB_TEXT)
        val tickerText = runCatching { notification.tickerText?.toString().orEmpty() }.getOrDefault("")

        // Support MessagingStyle (WeChat, Telegram, QQ, etc.) & InboxStyle when EXTRA_TEXT is blank
        if (text.isEmpty() && bigText.isEmpty() && extras != null) {
            text = extractMessagingStyleText(extras)
        }
        if (text.isEmpty() && bigText.isEmpty() && extras != null) {
            text = extractInboxLinesText(extras)
        }

        val channelId = runCatching { notification.channelId.orEmpty() }.getOrDefault("")
        val category = runCatching { notification.category.orEmpty() }.getOrDefault("")
        val isOngoing = (notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE)) != 0

        return NotificationPayload(
            packageName = packageName,
            opPkg = opPkg,
            tag = tag,
            id = id,
            channelId = channelId,
            category = category,
            title = title,
            text = text,
            subText = subText,
            bigText = bigText,
            tickerText = tickerText,
            isOngoing = isOngoing,
            timestamp = nowMs
        )
    }

    fun fromStatusBarNotification(sbn: StatusBarNotification): NotificationPayload? {
        val notif = runCatching { sbn.notification }.getOrNull() ?: return null
        val pkg = runCatching { sbn.packageName.orEmpty() }.getOrDefault("")
        if (pkg.isEmpty()) return null
        val opPkg = runCatching { sbn.opPkg.orEmpty() }.getOrDefault("")
        val tag = runCatching { sbn.tag }.getOrNull()
        val id = runCatching { sbn.id }.getOrDefault(0)
        val postTime = runCatching { sbn.postTime }.getOrDefault(System.currentTimeMillis())
        return fromNotification(pkg, opPkg, tag, id, notif, if (postTime > 0L) postTime else System.currentTimeMillis())
    }

    private fun readCharSeq(bundle: Bundle?, key: String): String {
        if (bundle == null) return ""
        return runCatching {
            bundle.getCharSequence(key)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
    }

    @Suppress("DEPRECATION")
    private fun extractMessagingStyleText(extras: Bundle): String {
        return runCatching {
            val rawMessages: Array<out Parcelable>? = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (rawMessages == null || rawMessages.isEmpty()) return ""
            val lastBundle = rawMessages.lastOrNull() as? Bundle ?: return ""
            val sender = lastBundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
            val msgText = lastBundle.getCharSequence("text")?.toString()?.trim().orEmpty()
            when {
                sender.isNotEmpty() && msgText.isNotEmpty() -> "$sender: $msgText"
                msgText.isNotEmpty() -> msgText
                else -> ""
            }
        }.getOrDefault("")
    }

    private fun extractInboxLinesText(extras: Bundle): String {
        return runCatching {
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            if (lines == null || lines.isEmpty()) return ""
            lines.takeLast(3)
                .mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                .joinToString("\n")
        }.getOrDefault("")
    }
}
