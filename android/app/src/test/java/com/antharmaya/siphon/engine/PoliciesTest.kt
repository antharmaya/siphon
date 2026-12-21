package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.YtDlpUpdatePolicy.FORCE_AFTER_MS
import com.antharmaya.siphon.engine.YtDlpUpdatePolicy.INTERVAL_MS
import com.antharmaya.siphon.engine.YtDlpUpdatePolicy.shouldCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PoliciesTest {
    private val now = 10_000_000_000L

    @Test
    fun ytDlpUpdate_firstLaunchChecksOnAnyNetwork() {
        assertTrue(shouldCheck(now, 0, 0, false, metered = true, jobsRunning = false))
    }

    @Test
    fun ytDlpUpdate_weeklyOnlyWhenUnmetered() {
        val weekAgo = now - INTERVAL_MS
        assertTrue(shouldCheck(now, weekAgo, weekAgo, false, metered = false, jobsRunning = false))
        assertFalse(shouldCheck(now, weekAgo, weekAgo, false, metered = true, jobsRunning = false))
        assertFalse(shouldCheck(now, now - 1000, now - 1000, false, metered = false, jobsRunning = false))
        assertTrue(shouldCheck(now, now - FORCE_AFTER_MS, 0, false, metered = true, jobsRunning = false))
    }

    @Test
    fun ytDlpUpdate_neverDuringDownloadsAndBacksOffAfterFailure() {
        assertFalse(shouldCheck(now, 0, 0, false, metered = false, jobsRunning = true))
        assertFalse(shouldCheck(now, 0, now - 60_000, true, metered = false, jobsRunning = false))
        assertTrue(shouldCheck(now, 0, now - 2 * 60 * 60 * 1000, true, metered = false, jobsRunning = false))
    }

    @Test
    fun escalation_onlyWhenTurnedOnAndUseful() {
        assertFalse(EscalationRules.shouldEscalate(false, true, "boom"))
        assertFalse(EscalationRules.shouldEscalate(true, false, "boom"))
        assertTrue(EscalationRules.shouldEscalate(true, true, "ERROR: [twitter] Unable to extract"))
        assertFalse(EscalationRules.shouldEscalate(true, true, "HTTP 404 Not Found"))
        assertEquals("first line", EscalationRules.reasonFrom("first line\nsecond"))
    }
}
