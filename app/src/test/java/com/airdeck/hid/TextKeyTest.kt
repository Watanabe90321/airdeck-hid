package com.airdeck.hid

import com.airdeck.hid.hid.submitTextKey
import org.junit.Assert.*
import org.junit.Test

class TextKeyTest {
    @Test fun staleSessionDoesNotSubmit() {
        assertFalse(submitTextKey(Any(), Any(), 0, 4) { error("unexpected report") })
    }

    @Test fun pressAndReleaseAreOrdered() {
        val session = Any()
        val reports = mutableListOf<ByteArray>()
        assertTrue(submitTextKey(session, session, 2, 4) { reports.add(it) })
        assertEquals(2, reports.size)
        assertArrayEquals(byteArrayOf(2, 0, 4, 0, 0, 0, 0, 0), reports.first())
        assertArrayEquals(ByteArray(8), reports.last())
    }

    @Test fun failureOfEitherReportStopsTextAndStillAttemptsRelease() {
        val session = Any()
        for (failure in 1..2) {
            var calls = 0
            assertFalse(submitTextKey(session, session, 0, 4) { ++calls != failure })
            assertEquals(2, calls)
        }
    }
}
