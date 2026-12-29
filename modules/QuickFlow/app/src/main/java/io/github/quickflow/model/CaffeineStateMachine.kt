package io.github.quickflow.model

/**
 * Pure JVM state machine for Pillar 6: Caffeine Quick Settings Tile.
 * Cycles: OFF -> 5m -> 15m -> 30m -> INFINITE -> OFF.
 */
enum class CaffeineMode(
    val durationMinutes: Int,
    val label: String,
    val subtitle: String
) {
    OFF(0, "咖啡因", "已关闭"),
    MIN_5(5, "常亮 5 分钟", "5 分钟后自动熄屏"),
    MIN_15(15, "常亮 15 分钟", "15 分钟后自动熄屏"),
    MIN_30(30, "常亮 30 分钟", "30 分钟后自动熄屏"),
    INFINITE(-1, "永久常亮", "锁屏后自动关闭");

    val isActive: Boolean
        get() = this != OFF

    val durationMillis: Long
        get() = if (durationMinutes > 0) durationMinutes * 60_000L else -1L
}

object CaffeineStateMachine {

    fun next(current: CaffeineMode): CaffeineMode = when (current) {
        CaffeineMode.OFF -> CaffeineMode.MIN_5
        CaffeineMode.MIN_5 -> CaffeineMode.MIN_15
        CaffeineMode.MIN_15 -> CaffeineMode.MIN_30
        CaffeineMode.MIN_30 -> CaffeineMode.INFINITE
        CaffeineMode.INFINITE -> CaffeineMode.OFF
    }

    /**
     * Returns remaining milliseconds for timed modes, -1L for INFINITE, and 0L for OFF or expired.
     */
    fun remainingMillis(mode: CaffeineMode, activatedAtMs: Long, nowMs: Long): Long {
        if (mode == CaffeineMode.OFF) return 0L
        if (mode == CaffeineMode.INFINITE) return -1L
        val elapsed = (nowMs - activatedAtMs).coerceAtLeast(0L)
        return (mode.durationMillis - elapsed).coerceAtLeast(0L)
    }

    fun isExpired(mode: CaffeineMode, activatedAtMs: Long, nowMs: Long): Boolean {
        if (mode == CaffeineMode.OFF || mode == CaffeineMode.INFINITE) return false
        return remainingMillis(mode, activatedAtMs, nowMs) <= 0L
    }

    fun formatRemaining(mode: CaffeineMode, remainingMs: Long): String {
        if (mode == CaffeineMode.OFF) return "已关闭"
        if (mode == CaffeineMode.INFINITE) return "永久常亮"
        val totalSec = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return if (mins > 0L) {
            String.format("%d:%02d", mins, secs)
        } else {
            "${secs}秒"
        }
    }
}
