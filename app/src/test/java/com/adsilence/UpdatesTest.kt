package com.adsilence

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test fun comparesVersionsNumberByNumber() {
        assertTrue(Updates.newer("1.4.4", "1.4.3"))
        assertTrue(Updates.newer("1.10", "1.9.9"))
        assertTrue(Updates.newer("2", "1.9"))
        assertFalse(Updates.newer("1.4.3", "1.4.3"))
        assertFalse(Updates.newer("1.4", "1.4.0"))
        assertFalse(Updates.newer("1.4.2", "1.4.3"))
        assertFalse(Updates.newer("odd", "1.0"))
    }
}
