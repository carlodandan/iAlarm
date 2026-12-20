package com.intervalalarm.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmDismissLogicTest {

    @Test
    fun testSwipeStartEligibleOnlyFromMiddleOrBottom() {
        val screenHeight = 1000f
        // Top 30% should not start a swipe-up dismiss
        assertFalse(AlarmDismissLogic.isSwipeStartEligible(100f, screenHeight))
        assertFalse(AlarmDismissLogic.isSwipeStartEligible(299f, screenHeight))
        // Mid and bottom (30%..100%) should be eligible
        assertTrue(AlarmDismissLogic.isSwipeStartEligible(300f, screenHeight))
        assertTrue(AlarmDismissLogic.isSwipeStartEligible(550f, screenHeight))
        assertTrue(AlarmDismissLogic.isSwipeStartEligible(920f, screenHeight))
        // Guard invalid container height
        assertFalse(AlarmDismissLogic.isSwipeStartEligible(500f, 0f))
    }

    @Test
    fun testCalculateSwipeProgressClampsBetweenZeroAndOne() {
        val screenHeight = 1000f
        // Downward or zero drag yields 0
        assertEquals(0f, AlarmDismissLogic.calculateSwipeProgress(0f, screenHeight), 0.001f)
        assertEquals(0f, AlarmDismissLogic.calculateSwipeProgress(120f, screenHeight), 0.001f)
        // Halfway to 28% threshold (140px out of 280px) yields 0.5
        assertEquals(0.5f, AlarmDismissLogic.calculateSwipeProgress(-140f, screenHeight), 0.001f)
        // At or past threshold clamps to 1.0
        assertEquals(1f, AlarmDismissLogic.calculateSwipeProgress(-280f, screenHeight), 0.001f)
        assertEquals(1f, AlarmDismissLogic.calculateSwipeProgress(-600f, screenHeight), 0.001f)
    }

    @Test
    fun testShouldTriggerDismissByDistance() {
        val screenHeight = 1000f
        // Below 28% distance with slow speed should NOT dismiss
        assertFalse(
            AlarmDismissLogic.shouldTriggerDismiss(
                dragDeltaY = -200f,
                velocityY = -100f,
                containerHeight = screenHeight,
                minFlingVelocityPxPerSec = 1200f,
                minFlingDistancePx = 120f
            )
        )
        // At or past 28% distance (280px) should dismiss even if released slowly
        assertTrue(
            AlarmDismissLogic.shouldTriggerDismiss(
                dragDeltaY = -280f,
                velocityY = 0f,
                containerHeight = screenHeight,
                minFlingVelocityPxPerSec = 1200f,
                minFlingDistancePx = 120f
            )
        )
    }

    @Test
    fun testShouldTriggerDismissByUpwardFlingRequiresMinimumTravel() {
        val screenHeight = 1000f
        // Fast upward flick with sufficient travel should dismiss
        assertTrue(
            AlarmDismissLogic.shouldTriggerDismiss(
                dragDeltaY = -150f,
                velocityY = -1600f,
                containerHeight = screenHeight,
                minFlingVelocityPxPerSec = 1200f,
                minFlingDistancePx = 120f
            )
        )
        // Fast upward micro-jitter below minFlingDistancePx should NOT dismiss
        assertFalse(
            AlarmDismissLogic.shouldTriggerDismiss(
                dragDeltaY = -40f,
                velocityY = -2500f,
                containerHeight = screenHeight,
                minFlingVelocityPxPerSec = 1200f,
                minFlingDistancePx = 120f
            )
        )
        // Downward flick should never dismiss
        assertFalse(
            AlarmDismissLogic.shouldTriggerDismiss(
                dragDeltaY = 300f,
                velocityY = 2000f,
                containerHeight = screenHeight,
                minFlingVelocityPxPerSec = 1200f,
                minFlingDistancePx = 120f
            )
        )
    }

    @Test
    fun testSnoozeEligibilityAndRemainingCount() {
        assertTrue(AlarmDismissLogic.canSnooze(snoozeCount = 0, snoozeMaxCount = 3))
        assertTrue(AlarmDismissLogic.canSnooze(snoozeCount = 2, snoozeMaxCount = 3))
        assertFalse(AlarmDismissLogic.canSnooze(snoozeCount = 3, snoozeMaxCount = 3))
        assertFalse(AlarmDismissLogic.canSnooze(snoozeCount = 4, snoozeMaxCount = 3))
        assertFalse(AlarmDismissLogic.canSnooze(snoozeCount = 0, snoozeMaxCount = 0))

        assertEquals(3, AlarmDismissLogic.remainingSnoozes(0, 3))
        assertEquals(1, AlarmDismissLogic.remainingSnoozes(2, 3))
        assertEquals(0, AlarmDismissLogic.remainingSnoozes(3, 3))
        assertEquals(0, AlarmDismissLogic.remainingSnoozes(5, 3))
    }
}
