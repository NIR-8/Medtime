package com.nir8.medtime

import java.time.LocalTime

/** Pure session-boundary rules so the morning/afternoon/evening cutoff is testable. */
object SessionMath {
    /**
     * Returns session slots that have expired by [now].
     * Slot 0 (Morning) closes at the Afternoon start; slot 1 (Afternoon)
     * closes at the Evening start. Equality means the new session has begun.
     */
    fun expiredSlots(now: LocalTime, afternoonStart: LocalTime, eveningStart: LocalTime): List<Int> =
        buildList {
            if (!now.isBefore(afternoonStart)) add(0)
            if (!now.isBefore(eveningStart)) add(1)
        }
}
