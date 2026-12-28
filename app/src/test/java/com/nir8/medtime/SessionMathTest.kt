package com.nir8.medtime

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class SessionMathTest {
    private val afternoon = LocalTime.of(13, 0)
    private val evening = LocalTime.of(19, 0)

    @Test fun beforeAfternoonKeepsMorningOpen() {
        assertEquals(emptyList<Int>(), SessionMath.expiredSlots(LocalTime.of(12, 59), afternoon, evening))
    }

    @Test fun afternoonStartClosesMorning() {
        assertEquals(listOf(0), SessionMath.expiredSlots(afternoon, afternoon, evening))
    }

    @Test fun afterAfternoonBeforeEveningClosesOnlyMorning() {
        assertEquals(listOf(0), SessionMath.expiredSlots(LocalTime.of(18, 59), afternoon, evening))
    }

    @Test fun eveningStartClosesMorningAndAfternoon() {
        assertEquals(listOf(0, 1), SessionMath.expiredSlots(evening, afternoon, evening))
    }
}

    @Test fun sessionTimesMustBeStrictlyChronological() {
        assertEquals(true, SessionMath.isChronological(
            LocalTime.of(8, 0), LocalTime.of(13, 0), LocalTime.of(19, 0)
        ))
        assertEquals(false, SessionMath.isChronological(
            LocalTime.of(8, 0), LocalTime.of(19, 0), LocalTime.of(13, 0)
        ))
        assertEquals(false, SessionMath.isChronological(
            LocalTime.of(8, 0), LocalTime.of(8, 0), LocalTime.of(19, 0)
        ))
    }
