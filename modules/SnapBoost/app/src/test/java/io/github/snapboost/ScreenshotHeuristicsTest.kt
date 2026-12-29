package io.github.snapboost

import io.github.snapboost.model.DetectionRejectReason
import io.github.snapboost.model.RecentUriDeduplicator
import io.github.snapboost.model.ScreenshotCandidate
import io.github.snapboost.model.ScreenshotHeuristics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotHeuristicsTest {

    @Test
    fun shutterSoundMatchesOnlyShutterClick() {
        assertTrue(ScreenshotHeuristics.isShutterSound(ScreenshotHeuristics.MEDIA_ACTION_SHUTTER_CLICK))
        assertFalse(ScreenshotHeuristics.isShutterSound(1)) // FOCUS_COMPLETE
        assertFalse(ScreenshotHeuristics.isShutterSound(2)) // START_VIDEO_RECORDING
        assertFalse(ScreenshotHeuristics.isShutterSound(3)) // STOP_VIDEO_RECORDING
        assertFalse(ScreenshotHeuristics.isShutterSound(-1))
    }

    @Test
    fun screenshotPathDetectionHandlesStandardOemAndFallbackCases() {
        assertTrue(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = "Pictures/Screenshots/",
                dataPath = null,
                displayName = "Screenshot_20261229_010000.png"
            )
        )
        assertTrue(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = "DCIM/Screenshots/",
                dataPath = null,
                displayName = "S2026.jpg"
            )
        )
        assertTrue(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = null,
                dataPath = "/storage/emulated/0/Pictures/Screenshots/capture.png",
                displayName = "capture.png"
            )
        )
        assertTrue(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = null,
                dataPath = null,
                displayName = "截屏_20261229.png"
            )
        )
        assertTrue(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = null,
                dataPath = null,
                displayName = "Screenshot_20261229.png"
            )
        )

        // Camera or messaging downloads must NOT match even with a deceptive display name when path is present
        assertFalse(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = "DCIM/Camera/",
                dataPath = "/storage/emulated/0/DCIM/Camera/Screenshot_fake.jpg",
                displayName = "Screenshot_fake.jpg"
            )
        )
        assertFalse(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = "Pictures/WeiXin/",
                dataPath = null,
                displayName = "mmexport12345.jpg"
            )
        )

        // Trashed or temporary files inside Screenshots must be rejected
        assertFalse(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = "Pictures/Screenshots/",
                dataPath = null,
                displayName = ".trashed-1700000000-Screenshot.png"
            )
        )
        assertFalse(
            ScreenshotHeuristics.isScreenshotPath(
                relativePath = "Pictures/Screenshots/",
                dataPath = "/storage/emulated/0/Pictures/Screenshots/.pending-123-Screenshot.png",
                displayName = null
            )
        )
    }

    @Test
    fun evaluateCandidateAcceptsFreshValidScreenshot() {
        val nowMs = 1_767_000_000_500L
        val candidate = ScreenshotCandidate(
            uriString = "content://media/external/images/media/4201",
            displayName = "Screenshot_20261229_090000.png",
            relativePath = "Pictures/Screenshots/",
            dateAddedSec = nowMs / 1000L,
            dateTakenMs = nowMs - 450L,
            isPending = 0,
            sizeBytes = 512_000L
        )

        val result = ScreenshotHeuristics.evaluateCandidate(candidate, nowMs = nowMs, windowMs = 3000L)
        assertTrue(result.accepted)
        assertEquals(DetectionRejectReason.NONE, result.reason)
        assertEquals(450L, result.ageMs)
    }

    @Test
    fun evaluateCandidateRejectsPendingEmptyOldRestoredAndFutureItems() {
        val nowMs = 1_767_000_000_000L
        val base = ScreenshotCandidate(
            uriString = "content://media/external/images/media/5000",
            displayName = "Screenshot_test.png",
            relativePath = "Pictures/Screenshots/",
            dateAddedSec = nowMs / 1000L,
            dateTakenMs = nowMs - 200L,
            isPending = 0,
            sizeBytes = 100_000L
        )

        assertEquals(
            DetectionRejectReason.INVALID_URI,
            ScreenshotHeuristics.evaluateCandidate(base.copy(uriString = "  "), nowMs).reason
        )
        assertEquals(
            DetectionRejectReason.PENDING_WRITE,
            ScreenshotHeuristics.evaluateCandidate(base.copy(isPending = 1), nowMs).reason
        )
        assertEquals(
            DetectionRejectReason.EMPTY_FILE,
            ScreenshotHeuristics.evaluateCandidate(base.copy(sizeBytes = 0L), nowMs).reason
        )
        assertEquals(
            DetectionRejectReason.TRASHED_OR_TEMP,
            ScreenshotHeuristics.evaluateCandidate(base.copy(displayName = "shot.tmp"), nowMs).reason
        )
        assertEquals(
            DetectionRejectReason.NOT_SCREENSHOT_PATH,
            ScreenshotHeuristics.evaluateCandidate(base.copy(relativePath = "DCIM/Camera/"), nowMs).reason
        )
        assertEquals(
            DetectionRejectReason.MISSING_TIMESTAMP,
            ScreenshotHeuristics.evaluateCandidate(
                base.copy(dateAddedSec = null, dateModifiedSec = null, dateTakenMs = null),
                nowMs
            ).reason
        )

        // Too old (beyond 3000ms window)
        assertEquals(
            DetectionRejectReason.TOO_OLD,
            ScreenshotHeuristics.evaluateCandidate(
                base.copy(dateAddedSec = (nowMs - 8_000L) / 1000L, dateTakenMs = nowMs - 8_000L),
                nowMs,
                windowMs = 3_000L
            ).reason
        )

        // Restored old backup: DATE_ADDED is fresh, but DATE_TAKEN is 1 hour old
        assertEquals(
            DetectionRejectReason.TOO_OLD,
            ScreenshotHeuristics.evaluateCandidate(
                base.copy(dateAddedSec = nowMs / 1000L, dateTakenMs = nowMs - 3_600_000L),
                nowMs,
                windowMs = 3_000L
            ).reason
        )

        // Far-future timestamp beyond MAX_FUTURE_SKEW_MS
        assertEquals(
            DetectionRejectReason.FUTURE_TIMESTAMP,
            ScreenshotHeuristics.evaluateCandidate(
                base.copy(dateAddedSec = (nowMs + 5_000L) / 1000L, dateTakenMs = nowMs + 5_000L),
                nowMs
            ).reason
        )

        // Small acceptable future clock skew (within MAX_FUTURE_SKEW_MS)
        assertTrue(
            ScreenshotHeuristics.evaluateCandidate(
                base.copy(dateAddedSec = (nowMs + 500L) / 1000L, dateTakenMs = nowMs + 500L),
                nowMs
            ).accepted
        )
    }

    @Test
    fun recentUriDeduplicatorSuppressesDuplicatesUntilTtlExpiresAndEvictsOldest() {
        val dedup = RecentUriDeduplicator(maxEntries = 2, ttlMs = 5_000L)
        val uriA = "content://media/external/images/media/1"
        val uriB = "content://media/external/images/media/2"
        val uriC = "content://media/external/images/media/3"

        assertFalse(dedup.tryAcquire("  ", 1_000L))
        assertTrue(dedup.tryAcquire(uriA, 1_000L))
        assertFalse(dedup.tryAcquire(uriA, 3_000L))
        assertTrue(dedup.hasSeenRecently(uriA, 4_000L))

        // After TTL expires, URI can be acquired again
        assertTrue(dedup.tryAcquire(uriA, 7_000L))

        // LRU eviction when exceeding maxEntries=2
        assertTrue(dedup.tryAcquire(uriB, 7_500L))
        assertTrue(dedup.tryAcquire(uriC, 8_000L))
        assertFalse(dedup.hasSeenRecently(uriA, 8_100L))
        assertTrue(dedup.hasSeenRecently(uriB, 8_100L))
        assertTrue(dedup.hasSeenRecently(uriC, 8_100L))

        dedup.clear()
        assertFalse(dedup.hasSeenRecently(uriC, 8_200L))
    }
}
