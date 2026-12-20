package com.intervalalarm.alarm

/**
 * Pure gesture and snooze-eligibility calculations for the lock-screen alarm dismissal flow.
 * Kept free of Android framework dependencies so it can be thoroughly unit tested on the JVM.
 */
object AlarmDismissLogic {
    /** Swipes starting at or below 30% from the top (middle or bottom zone) are eligible. */
    const val SWIPE_START_TOP_CUTOFF_FRACTION = 0.30f

    /** Upward drag distance (fraction of screen height) required to trigger dismiss without a fast fling. */
    const val DISMISS_DISTANCE_FRACTION = 0.28f

    fun isSwipeStartEligible(startY: Float, containerHeight: Float): Boolean {
        if (containerHeight <= 0f) return false
        return startY >= containerHeight * SWIPE_START_TOP_CUTOFF_FRACTION
    }

    /**
     * Returns normalized upward swipe progress in [0f, 1f], where 1f means the distance threshold is met.
     * Negative [dragDeltaY] represents upward travel.
     */
    fun calculateSwipeProgress(dragDeltaY: Float, containerHeight: Float): Float {
        if (containerHeight <= 0f || dragDeltaY >= 0f) return 0f
        val threshold = (containerHeight * DISMISS_DISTANCE_FRACTION).coerceAtLeast(1f)
        return (-dragDeltaY / threshold).coerceIn(0f, 1f)
    }

    /**
     * Determines whether releasing the pointer should dismiss the alarm.
     * Triggers when dragged past [DISMISS_DISTANCE_FRACTION] of the screen height,
     * OR flung upward faster than [minFlingVelocityPxPerSec] after moving at least [minFlingDistancePx].
     */
    fun shouldTriggerDismiss(
        dragDeltaY: Float,
        velocityY: Float,
        containerHeight: Float,
        minFlingVelocityPxPerSec: Float,
        minFlingDistancePx: Float
    ): Boolean {
        if (containerHeight <= 0f || dragDeltaY >= 0f) return false
        val upwardDistance = -dragDeltaY
        val distanceThreshold = containerHeight * DISMISS_DISTANCE_FRACTION
        if (upwardDistance >= distanceThreshold) return true
        return velocityY <= -minFlingVelocityPxPerSec && upwardDistance >= minFlingDistancePx
    }

    fun canSnooze(snoozeCount: Int, snoozeMaxCount: Int): Boolean {
        return snoozeMaxCount > 0 && snoozeCount < snoozeMaxCount
    }

    fun remainingSnoozes(snoozeCount: Int, snoozeMaxCount: Int): Int {
        return (snoozeMaxCount - snoozeCount).coerceAtLeast(0)
    }
}
