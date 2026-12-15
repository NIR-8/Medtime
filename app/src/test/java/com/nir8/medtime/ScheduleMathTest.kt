package com.nir8.medtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleMathTest {
    @Test
    fun firstDoseStartsImmediatelyThenUsesSharedGap() {
        val now = 1_000_000L
        val due = ScheduleMath.sequentialDueTimes(
            nowMillis = now,
            lastRecordedDoseMillis = 0L,
            pendingCount = 3,
            gapMinutes = 30,
            gapEnabled = true,
            firstDoseNow = true
        )

        assertEquals(listOf(now + 1_000L, now + 1_801_000L, now + 3_601_000L), due)
    }

    @Test
    fun nextDoseIsThirtyMinutesAfterDoseTakenNow() {
        val now = 5_000_000L
        val due = ScheduleMath.sequentialDueTimes(
            nowMillis = now,
            lastRecordedDoseMillis = now,
            pendingCount = 2,
            gapMinutes = 30,
            gapEnabled = true,
            firstDoseNow = false
        )

        assertEquals(now + 30L * 60_000L, due.first())
        assertEquals(now + 60L * 60_000L, due.last())
    }

    @Test
    fun undoDoesNotScheduleRestoredDoseImmediately() {
        val now = 8_000_000L
        val previousDose = 4_000_000L
        val due = ScheduleMath.sequentialDueTimes(
            nowMillis = now,
            lastRecordedDoseMillis = previousDose,
            pendingCount = 1,
            gapMinutes = 30,
            gapEnabled = true,
            firstDoseNow = false
        )

        assertEquals(now + 30L * 60_000L, due.single())
        assertTrue(due.single() > now)
    }

    @Test
    fun disabledGapDoesNotAddInterMedicineDelay() {
        val now = 2_000_000L
        val due = ScheduleMath.sequentialDueTimes(
            nowMillis = now,
            lastRecordedDoseMillis = 0L,
            pendingCount = 3,
            gapMinutes = 30,
            gapEnabled = false,
            firstDoseNow = false
        )

        assertEquals(listOf(now, now, now), due)
    }

    @Test
    fun configuredGapIsClampedToSupportedRange() {
        val now = 1_000_000L
        val minimum = ScheduleMath.sequentialDueTimes(now, now, 2, 0, true, false)
        val maximum = ScheduleMath.sequentialDueTimes(now, now, 2, 500, true, false)

        assertEquals(now + 60_000L, minimum[0])
        assertEquals(now + 120L * 60_000L, maximum[0])
    }

    @Test
    fun emptyQueueReturnsNoDueTimes() {
        assertTrue(ScheduleMath.sequentialDueTimes(0L, 0L, 0, 30, true, false).isEmpty())
    }
}
