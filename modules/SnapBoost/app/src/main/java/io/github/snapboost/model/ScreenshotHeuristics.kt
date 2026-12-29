package io.github.snapboost.model

import java.util.LinkedHashMap
import java.util.Locale

/**
 * Pure JVM heuristics for validating MediaStore screenshot entries, matching shutter sounds,
 * and deduplicating screenshot URIs across hooks and ContentObserver callbacks.
 */
data class ScreenshotCandidate(
    val uriString: String,
    val displayName: String? = null,
    val relativePath: String? = null,
    val dataPath: String? = null,
    val dateAddedSec: Long? = null,
    val dateModifiedSec: Long? = null,
    val dateTakenMs: Long? = null,
    val isPending: Int = 0,
    val sizeBytes: Long = 1L
)

enum class DetectionRejectReason {
    NONE,
    INVALID_URI,
    PENDING_WRITE,
    EMPTY_FILE,
    TRASHED_OR_TEMP,
    NOT_SCREENSHOT_PATH,
    MISSING_TIMESTAMP,
    TOO_OLD,
    FUTURE_TIMESTAMP
}

data class DetectionResult(
    val accepted: Boolean,
    val reason: DetectionRejectReason,
    val ageMs: Long? = null
)

object ScreenshotHeuristics {

    // Mirrors android.media.MediaActionSound.SHUTTER_CLICK = 0
    const val MEDIA_ACTION_SHUTTER_CLICK = 0

    // Small tolerance for second-level truncation or monotonic/wall clock drift
    const val MAX_FUTURE_SKEW_MS = 1500L

    // Max allowed mismatch for DATE_TAKEN vs nowMs when rejecting old restored backups
    private const val MAX_DATE_TAKEN_AGE_FLOOR_MS = 15_000L

    fun isShutterSound(soundName: Int): Boolean = soundName == MEDIA_ACTION_SHUTTER_CLICK

    /**
     * Determines whether the candidate resides in a Screenshots directory (e.g. Pictures/Screenshots/,
     * DCIM/Screenshots/) or—only when path metadata is completely absent—has a screenshot filename prefix.
     */
    fun isScreenshotPath(
        relativePath: String?,
        dataPath: String?,
        displayName: String?
    ): Boolean {
        val nameLower = displayName?.trim()?.lowercase(Locale.US).orEmpty()
        if (isTrashedOrTempFileName(nameLower)) {
            return false
        }

        val normRel = normalizePath(relativePath)
        val normData = normalizePath(dataPath)

        if (normRel.isNotEmpty() || normData.isNotEmpty()) {
            val dataBase = normData.substringAfterLast('/')
            if (isTrashedOrTempFileName(dataBase)) {
                return false
            }
            return containsScreenshotsSegment(normRel) || containsScreenshotsSegment(normData)
        }

        // Fallback only when both path fields are absent (e.g. raw direct exporter callback)
        return nameLower.startsWith("screenshot") || nameLower.startsWith("截屏")
    }

    fun isTrashedOrTempFileName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val lower = name.trim().lowercase(Locale.US)
        return lower.startsWith(".trashed-") ||
            lower.startsWith(".pending-") ||
            lower.endsWith(".tmp") ||
            lower.endsWith(".part")
    }

    private fun normalizePath(path: String?): String {
        if (path.isNullOrBlank()) return ""
        return path.trim()
            .replace('\\', '/')
            .lowercase(Locale.US)
    }

    private fun containsScreenshotsSegment(normalizedPath: String): Boolean {
        if (normalizedPath.isEmpty()) return false
        val segments = normalizedPath.split('/')
        return segments.any { it == "screenshots" }
    }

    /**
     * Evaluates whether a MediaStore candidate is a newly saved screenshot created within [windowMs].
     */
    fun evaluateCandidate(
        candidate: ScreenshotCandidate,
        nowMs: Long,
        windowMs: Long = PrefKeys.DEFAULT_RECENCY_MS
    ): DetectionResult {
        if (candidate.uriString.isBlank()) {
            return DetectionResult(false, DetectionRejectReason.INVALID_URI)
        }
        if (candidate.isPending != 0) {
            return DetectionResult(false, DetectionRejectReason.PENDING_WRITE)
        }
        if (candidate.sizeBytes <= 0L) {
            return DetectionResult(false, DetectionRejectReason.EMPTY_FILE)
        }
        val fileName = candidate.displayName ?: candidate.dataPath?.replace('\\', '/')?.substringAfterLast('/')
        if (isTrashedOrTempFileName(fileName)) {
            return DetectionResult(false, DetectionRejectReason.TRASHED_OR_TEMP)
        }
        if (!isScreenshotPath(candidate.relativePath, candidate.dataPath, candidate.displayName)) {
            return DetectionResult(false, DetectionRejectReason.NOT_SCREENSHOT_PATH)
        }

        val effectiveWindowMs = windowMs.coerceAtLeast(500L)
        val primaryTsMs = resolvePrimaryTimestampMs(candidate)
            ?: return DetectionResult(false, DetectionRejectReason.MISSING_TIMESTAMP)

        val ageMs = nowMs - primaryTsMs
        if (ageMs < -MAX_FUTURE_SKEW_MS) {
            return DetectionResult(false, DetectionRejectReason.FUTURE_TIMESTAMP, ageMs)
        }
        if (ageMs > effectiveWindowMs) {
            return DetectionResult(false, DetectionRejectReason.TOO_OLD, ageMs)
        }

        // Guard against restored/copied old screenshots whose DATE_ADDED is fresh but DATE_TAKEN is old
        val taken = candidate.dateTakenMs
        if (taken != null && taken > 0L) {
            val takenAgeMs = nowMs - taken
            val maxTakenAge = maxOf(effectiveWindowMs, MAX_DATE_TAKEN_AGE_FLOOR_MS)
            if (takenAgeMs > maxTakenAge) {
                return DetectionResult(false, DetectionRejectReason.TOO_OLD, takenAgeMs)
            }
        }

        return DetectionResult(true, DetectionRejectReason.NONE, ageMs.coerceAtLeast(0L))
    }

    private fun resolvePrimaryTimestampMs(candidate: ScreenshotCandidate): Long? {
        val addedMs = candidate.dateAddedSec?.takeIf { it > 0L }?.times(1000L)
        val modifiedMs = candidate.dateModifiedSec?.takeIf { it > 0L }?.times(1000L)
        val takenMs = candidate.dateTakenMs?.takeIf { it > 0L }

        // Prefer precise DATE_TAKEN if present alongside DATE_ADDED within a few seconds,
        // otherwise use DATE_ADDED (or DATE_MODIFIED as last resort).
        return when {
            addedMs != null && takenMs != null -> {
                if (kotlin.math.abs(addedMs - takenMs) <= 5_000L) takenMs else addedMs
            }
            addedMs != null -> addedMs
            takenMs != null -> takenMs
            modifiedMs != null -> modifiedMs
            else -> null
        }
    }
}

/**
 * Bounded, TTL-based thread-safe deduplicator preventing duplicate clipboard writes and haptics
 * when both direct SystemUI hooks and MediaStore ContentObserver observe the same screenshot URI.
 */
class RecentUriDeduplicator(
    private val maxEntries: Int = 32,
    private val ttlMs: Long = 12_000L
) {
    private val seen = LinkedHashMap<String, Long>(maxEntries, 0.75f, true)

    @Synchronized
    fun tryAcquire(uriString: String, nowMs: Long): Boolean {
        val key = uriString.trim()
        if (key.isEmpty()) return false

        pruneExpiredLocked(nowMs)

        val prev = seen[key]
        if (prev != null && (nowMs - prev) in 0L..ttlMs) {
            return false
        }

        seen[key] = nowMs
        while (seen.size > maxEntries) {
            val oldestKey = seen.entries.firstOrNull()?.key ?: break
            seen.remove(oldestKey)
        }
        return true
    }

    @Synchronized
    fun hasSeenRecently(uriString: String, nowMs: Long): Boolean {
        val key = uriString.trim()
        if (key.isEmpty()) return false
        pruneExpiredLocked(nowMs)
        val prev = seen[key] ?: return false
        return (nowMs - prev) in 0L..ttlMs
    }

    @Synchronized
    fun clear() {
        seen.clear()
    }

    private fun pruneExpiredLocked(nowMs: Long) {
        val it = seen.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value > ttlMs || nowMs < entry.value) {
                it.remove()
            }
        }
    }
}
