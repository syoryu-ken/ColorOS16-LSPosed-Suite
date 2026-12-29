package io.github.autoclean

import io.github.autoclean.model.FilterAction
import io.github.autoclean.model.FilterDecision
import io.github.autoclean.model.NotificationHistoryJournal
import io.github.autoclean.model.NotificationHistoryRecord
import io.github.autoclean.model.NotificationPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NotificationHistoryJournalTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun circularRotation_strictlyCapsAt250EntriesAndPersistsAcrossReload() {
        val file = File(tempFolder.newFolder("blackbox"), "history.jsonl")
        val journal = NotificationHistoryJournal(file = file, maxEntries = 250)

        for (i in 0 until 320) {
            val rec = NotificationHistoryRecord(
                timestamp = 1_700_000_000_000L + i * 1000L,
                packageName = "com.example.app$i",
                title = "Title #$i",
                text = "Body text #$i",
                channelId = "ch_${i % 5}",
                filtered = i % 3 == 0,
                action = if (i % 3 == 0) NotificationHistoryRecord.ACTION_DROP else NotificationHistoryRecord.ACTION_ALLOW,
                reason = if (i % 3 == 0) "Rule #$i" else ""
            )
            assertTrue(journal.append(rec))
        }

        assertEquals(250, journal.count())
        val chrono = journal.snapshotChronological()
        assertEquals(250, chrono.size)
        assertEquals("Title #70", chrono.first().title)
        assertEquals("Title #319", chrono.last().title)

        val newestFirst = journal.snapshotNewestFirst()
        assertEquals("Title #319", newestFirst.first().title)
        assertEquals("Title #70", newestFirst.last().title)

        // Verify disk file has exactly 250 lines and reloads cleanly in a fresh journal instance
        val linesOnDisk = file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        assertEquals(250, linesOnDisk.size)

        val reloaded = NotificationHistoryJournal(file = file, maxEntries = 250)
        assertEquals(250, reloaded.count())
        assertEquals("Title #70", reloaded.snapshotChronological().first().title)
        assertEquals("Title #319", reloaded.snapshotNewestFirst().first().title)
        assertEquals("ch_4", reloaded.snapshotNewestFirst().first().channelId)
    }

    @Test
    fun parseJsonLines_skipsCorruptedAndBlankLinesAndCapsToMaxEntries() {
        val valid1 = NotificationHistoryRecord(1000L, "com.a", "T1", "B1", "c1", true, "drop", "Nag").toJsonLine()
        val valid2 = NotificationHistoryRecord(2000L, "com.b", "T2", "B2", "", false, "allow", "").toJsonLine()
        val valid3 = NotificationHistoryRecord(3000L, "com.c", "T3", "B3", "c3", true, "mute", "Promo").toJsonLine()

        val raw = listOf(
            "",
            "   ",
            "{not valid json",
            "{\"ts\": 500, \"title\": \"Missing pkg\"}",
            valid1,
            "truncated {\"pkg\":",
            valid2,
            valid3
        ).joinToString("\n")

        val allParsed = NotificationHistoryJournal.parseJsonLines(raw, maxEntries = 250)
        assertEquals(3, allParsed.size)
        assertEquals("com.a", allParsed[0].packageName)
        assertEquals("com.b", allParsed[1].packageName)
        assertEquals("com.c", allParsed[2].packageName)

        // Cap to most recent 2
        val capped = NotificationHistoryJournal.parseJsonLines(raw, maxEntries = 2)
        assertEquals(2, capped.size)
        assertEquals("com.b", capped[0].packageName)
        assertEquals("com.c", capped[1].packageName)
        assertTrue(capped[1].filtered)
        assertEquals("mute", capped[1].action)
        assertEquals("Promo", capped[1].reason)
    }

    @Test
    fun dedupWindow_suppressesImmediateDuplicateOnly() {
        val file = File(tempFolder.newFolder("dedup"), "history.jsonl")
        val journal = NotificationHistoryJournal(file = file, maxEntries = 250, dedupWindowMs = 1500L)

        val first = NotificationHistoryRecord(10_000L, "com.tencent.mm", "Alice", "Hello", action = "allow")
        val dupWithinWindow = first.copy(timestamp = 11_000L)
        val afterWindow = first.copy(timestamp = 12_000L)
        val diffText = first.copy(timestamp = 12_500L, text = "Hello again")

        assertTrue(journal.append(first))
        assertFalse(journal.append(dupWithinWindow))
        assertTrue(journal.append(afterWindow))
        assertTrue(journal.append(diffText))
        assertEquals(3, journal.count())
    }

    @Test
    fun clear_emptiesMemoryAndDiskFile() {
        val file = File(tempFolder.newFolder("clear"), "history.jsonl")
        val journal = NotificationHistoryJournal(file = file)
        journal.append(NotificationHistoryRecord(1000L, "com.test", "Hello", "World"))
        assertEquals(1, journal.count())

        journal.clear()
        assertEquals(0, journal.count())
        assertTrue(journal.snapshotNewestFirst().isEmpty())
        assertEquals("", file.readText(Charsets.UTF_8))
    }

    @Test
    fun fromPayload_prefersBigTextAndTruncatesLongFieldsSafely() {
        val longTitle = "T".repeat(400)
        val longBigText = "B".repeat(1500)
        val payload = NotificationPayload(
            packageName = "com.chat.app",
            channelId = "messages",
            title = longTitle,
            text = "short preview",
            bigText = longBigText,
            timestamp = 123456L
        )
        val decision = FilterDecision(
            action = FilterAction.MUTE,
            reason = "自定义规则「促销」"
        )

        val rec = NotificationHistoryRecord.fromPayload(payload, decision)
        assertEquals(NotificationHistoryRecord.MAX_TITLE_LEN, rec.title.length)
        assertEquals(NotificationHistoryRecord.MAX_TEXT_LEN, rec.text.length)
        assertTrue(rec.text.startsWith("BBBB"))
        assertTrue(rec.filtered)
        assertEquals(NotificationHistoryRecord.ACTION_MUTE, rec.action)
        assertEquals("自定义规则「促销」", rec.reason)

        val roundTripped = NotificationHistoryRecord.fromJsonLine(rec.toJsonLine())
        assertNotNull(roundTripped)
        assertEquals(rec, roundTripped)
        assertNull(NotificationHistoryRecord.fromJsonLine("not json"))
    }
}
