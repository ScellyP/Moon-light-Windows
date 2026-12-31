package com.scell.moonlight.sync

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Aligns periodic LAN sync checks to GMT/UTC 15-minute clock boundaries (:00, :15, :30, :45 GMT).
 */
object GmtSyncSchedule {
    const val INTERVAL_MS: Long = 15L * 60L * 1000L // 900_000 ms
    const val MIN_DELAY_MS: Long = 2_000L

    /**
     * Returns the next GMT/UTC 15-minute boundary strictly after [nowMs] by at least [minDelayMs].
     * Because Unix epoch time is UTC/GMT, this is unaffected by local timezones or DST.
     */
    fun nextBoundaryMs(nowMs: Long, minDelayMs: Long = MIN_DELAY_MS): Long {
        val rem = ((nowMs % INTERVAL_MS) + INTERVAL_MS) % INTERVAL_MS
        var next = nowMs - rem + INTERVAL_MS
        if (next - nowMs < minDelayMs) {
            next += INTERVAL_MS
        }
        return next
    }

    fun delayUntilNextBoundaryMs(nowMs: Long, minDelayMs: Long = MIN_DELAY_MS): Long =
        nextBoundaryMs(nowMs, minDelayMs) - nowMs

    fun formatGmtTime(epochMs: Long): String {
        val fmt = SimpleDateFormat("HH:mm 'GMT'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("GMT")
        return fmt.format(Date(epochMs))
    }
}
