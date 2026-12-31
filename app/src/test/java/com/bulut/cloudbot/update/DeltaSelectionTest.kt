package com.bulut.cloudbot.update

import org.junit.Assert.*
import org.junit.Test

class DeltaSelectionTest {
    @Test fun exactBaseIsRequiredAndReported() {
        assertEquals(DeltaUnavailable.BASE_SIZE,deltaBaseIssue(10,20,{ error("no hash required") },"a"))
        assertEquals(DeltaUnavailable.BASE_HASH,deltaBaseIssue(20,20,{"b"},"a"))
        assertNull(deltaBaseIssue(20,20,{"a"},"a"))
    }
}
