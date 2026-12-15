package com.nir8.medtime

/**
 * Pure timing calculation shared by the Android alarm scheduler and unit tests.
 * Keeping this independent of Android makes the dose-gap rules regression-testable.
 */
object ScheduleMath {
    private const val MILLIS_PER_MINUTE = 60_000L
    private const val FIRST_DOSE_DELAY_MILLIS = 1_000L

    fun sequentialDueTimes(
        nowMillis: Long,
        lastRecordedDoseMillis: Long,
        pendingCount: Int,
        gapMinutes: Int,
        gapEnabled: Boolean,
        firstDoseNow: Boolean
    ): List<Long> {
        if (pendingCount <= 0) return emptyList()
        val interval = if (gapEnabled) gapMinutes.coerceIn(1, 120) * MILLIS_PER_MINUTE else 0L
        val firstAt = if (firstDoseNow) nowMillis + FIRST_DOSE_DELAY_MILLIS
            else maxOf(nowMillis, lastRecordedDoseMillis) + interval
        return List(pendingCount) { index -> firstAt + index * interval }
    }
}
