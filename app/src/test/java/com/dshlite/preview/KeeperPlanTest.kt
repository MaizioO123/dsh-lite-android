package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeeperPlanTest {
    private val pkg = "com.dshlite.preview"
    private val cls = "com.dshlite.preview.DshAccessibilityService"
    private val full = "$pkg/$cls"
    private val short = "$pkg/.DshAccessibilityService"

    private fun plan() = KeeperPlan(pkg, cls)

    @Test
    fun addsWhenMissingAndEnabled() {
        val p = plan()
        assertEquals(KeeperPlan.Step.ADD, p.next(true, true, null, false, 0))
        assertEquals(KeeperPlan.Step.NONE, p.next(true, true, null, false, 1_000))
    }

    @Test
    fun doesNothingWhenOffOrUngranted() {
        val p = plan()
        assertEquals(KeeperPlan.Step.NONE, p.next(false, true, null, false, 0))
        assertEquals(KeeperPlan.Step.NONE, p.next(true, false, null, false, 0))
    }

    @Test
    fun listedButUnboundWaitsThenRebinds() {
        val p = plan()
        assertEquals(KeeperPlan.Step.NONE, p.next(true, true, full, false, 0))
        assertEquals(KeeperPlan.Step.NONE, p.next(true, true, full, false, 9_000))
        assertEquals(KeeperPlan.Step.REBIND, p.next(true, true, full, false, 10_000))
    }

    @Test
    fun connectedResetsAndClearsBackoffAfterStable() {
        val p = plan()
        assertEquals(KeeperPlan.Step.ADD, p.next(true, true, null, false, 0))
        // A connection held for 60 s clears the write backoff.
        assertEquals(KeeperPlan.Step.NONE, p.next(true, true, full, true, 1_000))
        assertEquals(KeeperPlan.Step.NONE, p.next(true, true, full, true, 61_000))
        assertEquals(KeeperPlan.Step.ADD, p.next(true, true, null, false, 61_000))
    }

    @Test
    fun backoffGrowsAndIsCapped() {
        val p = plan()
        assertEquals(KeeperPlan.Step.ADD, p.next(true, true, null, false, 0))
        // Within 5 s backoff nothing happens.
        assertEquals(KeeperPlan.Step.NONE, p.next(true, true, null, false, 4_999))
        assertEquals(KeeperPlan.Step.ADD, p.next(true, true, null, false, 5_000))
        assertEquals(5_000L, KeeperPlan.backoff(1))
        assertEquals(10_000L, KeeperPlan.backoff(2))
        assertEquals(10 * 60_000L, KeeperPlan.backoff(8))
        assertEquals(10 * 60_000L, KeeperPlan.backoff(20))
    }

    @Test
    fun listEditingKeepsOtherServicesAndHandlesShortForm() {
        val p = plan()
        assertTrue(p.listed(short))
        assertFalse(p.listed("com.other.app/com.other.app.Service"))
        assertEquals("com.a/.A", p.withoutMe("com.a/.A:$short"))
        assertEquals("com.a/.A:$short", p.withMe("com.a/.A:$short"))
        assertEquals("com.a/.A:$full", p.withMe("com.a/.A"))
        assertEquals(full, p.withMe(""))
        assertTrue(p.listed(p.withMe("com.a/.A")))
    }
}
