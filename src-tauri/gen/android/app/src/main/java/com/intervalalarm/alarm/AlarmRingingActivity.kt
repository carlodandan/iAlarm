package com.intervalalarm.alarm

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class AlarmRingingActivity : AppCompatActivity() {

    companion object {
        @Volatile
        private var activeInstance: WeakReference<AlarmRingingActivity>? = null

        /**
         * Safely closes the full-screen ringing activity when the alarm is dismissed,
         * snoozed from the notification shade, canceled, or auto-silenced after timeout.
         */
        fun closeIfShowing(targetAlarmId: String? = null) {
            val activity = activeInstance?.get() ?: return
            if (targetAlarmId != null && activity.alarmId != null && activity.alarmId != targetAlarmId) {
                return
            }
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    activity.actionHandled = true
                    activity.finishAndRemoveTask()
                }
            }
        }
    }

    private var alarmId: String? = null
    private var notificationId: Int = 0
    private var snoozeMinutes: Int = 10
    private var snoozeCount: Int = 0
    private var snoozeMaxCount: Int = 3
    private var actionHandled: Boolean = false

    private lateinit var contentContainer: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var occurrenceView: TextView
    private lateinit var clockView: TextView
    private lateinit var dateView: TextView
    private lateinit var snoozeBtn: Button
    private lateinit var chevronGroup: LinearLayout
    private lateinit var chevronTop: TextView
    private lateinit var chevronBottom: TextView
    private lateinit var swipeHintLabel: TextView
    private lateinit var progressTrack: FrameLayout
    private lateinit var progressFill: View
    private lateinit var progressFillDrawable: GradientDrawable

    private var chevronAnimator: ObjectAnimator? = null
    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTicker = object : Runnable {
        override fun run() {
            updateClockDisplay()
            clockHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        activeInstance = WeakReference(this)

        // Show directly over lock screen and wake display without forcing PIN/keyguard unlock
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Ensure light system-bar icons on dark obsidian canvas
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        // Prevent accidental Back presses from silently killing the alarm
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                pulseSwipeHint()
            }
        })

        val rootLayout = SwipeDismissLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121316"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val baseHorizontalPadding = dp(24)
        val baseTopPadding = dp(36)
        val baseBottomPadding = dp(32)
        contentContainer.setPadding(
            baseHorizontalPadding,
            baseTopPadding,
            baseHorizontalPadding,
            baseBottomPadding
        )

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            contentContainer.setPadding(
                baseHorizontalPadding + sysBars.left,
                baseTopPadding + sysBars.top,
                baseHorizontalPadding + sysBars.right,
                baseBottomPadding + sysBars.bottom
            )
            insets
        }

        // Subtitle badge
        val subtitleView = TextView(this).apply {
            text = "IALARM · INTERVAL ALARM"
            setTextColor(Color.parseColor("#C8BFFF"))
            textSize = 12f
            letterSpacing = 0.14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(10))
        }
        contentContainer.addView(subtitleView)

        // Alarm Title
        titleView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        contentContainer.addView(titleView)

        // Occurrence pill
        occurrenceView = TextView(this).apply {
            setTextColor(Color.parseColor("#40E17E"))
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            background = createPillDrawable(
                fillColor = Color.parseColor("#1B1B1F"),
                strokeColor = Color.parseColor("#2E2E36"),
                strokeWidthPx = dp(1)
            )
            setPadding(dp(16), dp(6), dp(16), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        contentContainer.addView(occurrenceView)

        // Center clock section (flex spacer)
        val clockSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.0f
            )
        }

        clockView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 58f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
        }
        clockSection.addView(clockView)

        dateView = TextView(this).apply {
            setTextColor(Color.parseColor("#928F9D"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        clockSection.addView(dateView)

        contentContainer.addView(clockSection)

        // Dedicated Snooze Pill Button (tappable without triggering swipe)
        snoozeBtn = Button(this).apply {
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            minHeight = dp(54)
            minWidth = dp(200)
            setPadding(dp(28), dp(12), dp(28), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 0, dp(36))
            }
            setOnClickListener {
                snoozeAlarm()
            }
        }
        contentContainer.addView(snoozeBtn)

        // Bottom Swipe-Up Dismiss Cue Area
        val swipeCueContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        chevronGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        chevronTop = TextView(this).apply {
            text = "⌃"
            setTextColor(Color.parseColor("#C8BFFF"))
            textSize = 24f
            includeFontPadding = false
            gravity = Gravity.CENTER
        }
        chevronBottom = TextView(this).apply {
            text = "⌃"
            setTextColor(Color.parseColor("#88C8BFFF"))
            textSize = 24f
            includeFontPadding = false
            gravity = Gravity.CENTER
            translationY = -dp(12).toFloat()
        }
        chevronGroup.addView(chevronTop)
        chevronGroup.addView(chevronBottom)
        swipeCueContainer.addView(chevronGroup)

        swipeHintLabel = TextView(this).apply {
            text = "Swipe up to dismiss"
            setTextColor(Color.parseColor("#E3E2E6"))
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(10))
        }
        swipeCueContainer.addView(swipeHintLabel)

        val trackWidthPx = dp(112)
        val trackHeightPx = dp(4)
        progressTrack = FrameLayout(this).apply {
            background = createPillDrawable(
                fillColor = Color.parseColor("#2A2B30"),
                strokeColor = Color.TRANSPARENT,
                strokeWidthPx = 0
            )
            layoutParams = LinearLayout.LayoutParams(trackWidthPx, trackHeightPx)
        }

        progressFillDrawable = createPillDrawable(
            fillColor = Color.parseColor("#C8BFFF"),
            strokeColor = Color.TRANSPARENT,
            strokeWidthPx = 0
        )
        progressFill = View(this).apply {
            background = progressFillDrawable
            layoutParams = FrameLayout.LayoutParams(dp(18), trackHeightPx, Gravity.START)
        }
        progressTrack.addView(progressFill)
        swipeCueContainer.addView(progressTrack)

        contentContainer.addView(swipeCueContainer)
        rootLayout.addView(contentContainer)
        setContentView(rootLayout)

        startChevronAnimation()
        renderAlarm(intent)
        clockHandler.post(clockTicker)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        actionHandled = false
        contentContainer.animate().cancel()
        contentContainer.translationY = 0f
        contentContainer.alpha = 1f
        updateSwipeFeedback(0f)
        startChevronAnimation()
        renderAlarm(intent)
    }

    private fun renderAlarm(intent: Intent?) {
        if (intent == null) return
        alarmId = intent.getStringExtra(AlarmReceiver.EXTRA_ALARM_ID)
        val storedSeq = alarmId?.let { NativeStorage.getAlarmById(this, it) }

        val alarmName = intent.getStringExtra(AlarmReceiver.EXTRA_ALARM_NAME)
            ?: storedSeq?.name
            ?: "Interval Alarm"
        val occurrenceIndex = intent.getIntExtra(
            AlarmReceiver.EXTRA_OCCURRENCE_INDEX,
            storedSeq?.currentOccurrenceIndex ?: 0
        )
        val totalOccurrences = intent.getIntExtra(
            AlarmReceiver.EXTRA_TOTAL_OCCURRENCES,
            storedSeq?.totalOccurrences ?: 1
        )
        snoozeMinutes = intent.getIntExtra(
            AlarmReceiver.EXTRA_SNOOZE_MINUTES,
            storedSeq?.snoozeMinutes ?: 10
        )
        snoozeCount = storedSeq?.snoozeCount ?: 0
        snoozeMaxCount = storedSeq?.snoozeMaxCount ?: 3
        notificationId = intent.getIntExtra("notification_id", 0)

        titleView.text = alarmName
        occurrenceView.text = "Occurrence ${occurrenceIndex + 1} of $totalOccurrences"

        updateClockDisplay()
        updateSnoozeButton()
    }

    private fun updateClockDisplay() {
        val now = Date()
        val pattern = if (DateFormat.is24HourFormat(this)) "HH:mm" else "hh:mm a"
        clockView.text = SimpleDateFormat(pattern, Locale.getDefault()).format(now)
        dateView.text = SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(now)
    }

    private fun updateSnoozeButton() {
        val allowed = AlarmDismissLogic.canSnooze(snoozeCount, snoozeMaxCount)
        val remaining = AlarmDismissLogic.remainingSnoozes(snoozeCount, snoozeMaxCount)
        snoozeBtn.isEnabled = allowed

        if (allowed) {
            snoozeBtn.text = if (snoozeCount > 0) {
                "Snooze (${snoozeMinutes}m · $remaining left)"
            } else {
                "Snooze (${snoozeMinutes}m)"
            }
            snoozeBtn.setTextColor(Color.parseColor("#E3E2E6"))
            snoozeBtn.background = createPillDrawable(
                fillColor = Color.parseColor("#1F1F24"),
                strokeColor = Color.parseColor("#383844"),
                strokeWidthPx = dp(1)
            )
            snoozeBtn.alpha = 1.0f
        } else {
            snoozeBtn.text = "Snooze limit reached"
            snoozeBtn.setTextColor(Color.parseColor("#928F9D"))
            snoozeBtn.background = createPillDrawable(
                fillColor = Color.parseColor("#18181C"),
                strokeColor = Color.parseColor("#26262E"),
                strokeWidthPx = dp(1)
            )
            snoozeBtn.alpha = 0.65f
        }
    }

    private fun updateSwipeFeedback(progress: Float) {
        val ready = progress >= 1f
        val accentColor = if (ready) Color.parseColor("#40E17E") else Color.parseColor("#C8BFFF")
        val subAccentColor = if (ready) Color.parseColor("#9940E17E") else Color.parseColor("#88C8BFFF")

        chevronTop.setTextColor(accentColor)
        chevronBottom.setTextColor(subAccentColor)
        swipeHintLabel.text = if (ready) "Release to dismiss" else "Swipe up to dismiss"
        swipeHintLabel.setTextColor(if (ready) accentColor else Color.parseColor("#E3E2E6"))

        progressFillDrawable.setColor(accentColor)
        val trackWidth = progressTrack.layoutParams.width
        val minWidth = dp(18)
        val fillWidth = (minWidth + ((trackWidth - minWidth) * progress)).roundToInt()
        val lp = progressFill.layoutParams
        if (lp.width != fillWidth) {
            lp.width = fillWidth
            progressFill.layoutParams = lp
        }
    }

    private fun startChevronAnimation() {
        chevronAnimator?.cancel()
        chevronAnimator = ObjectAnimator.ofFloat(chevronGroup, View.TRANSLATION_Y, dp(4).toFloat(), -dp(6).toFloat()).apply {
            duration = 850L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopChevronAnimation() {
        chevronAnimator?.cancel()
        chevronAnimator = null
        chevronGroup.translationY = 0f
    }

    private fun pulseSwipeHint() {
        stopChevronAnimation()
        chevronGroup.animate().cancel()
        chevronGroup.animate()
            .translationY(-dp(14).toFloat())
            .setDuration(160L)
            .withEndAction {
                chevronGroup.animate()
                    .translationY(0f)
                    .setDuration(200L)
                    .withEndAction {
                        if (!actionHandled) {
                            startChevronAnimation()
                        }
                    }
                    .start()
            }
            .start()
    }

    private fun commitSwipeDismiss(containerHeight: Float) {
        if (actionHandled) return
        actionHandled = true
        stopChevronAnimation()

        val hapticConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        contentContainer.performHapticFeedback(hapticConstant)

        contentContainer.animate().cancel()
        contentContainer.animate()
            .translationY(-containerHeight)
            .alpha(0f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .setListener(null)
            .withEndAction {
                executeDismiss()
            }
            .start()
    }

    private fun executeDismiss() {
        AlarmPlaybackService.stop(this)
        RingtonePlayer.stop()
        clearNotification()

        alarmId?.let { id ->
            val seq = NativeStorage.getAlarmById(this, id)
            if (seq != null) {
                val nextIdx = seq.currentOccurrenceIndex + 1
                val updated = seq.copy(
                    currentOccurrenceIndex = nextIdx,
                    snoozedUntil = null,
                    snoozeCount = 0
                )
                NativeStorage.updateAlarm(this, updated)
                AlarmScheduler.scheduleSequence(this, updated)
                AlarmLogger.log(this, "ALARM_SWIPE_DISMISSED", id, "Next occurrence index: $nextIdx")
            }
        }

        finishAndRemoveTask()
    }

    private fun snoozeAlarm() {
        if (actionHandled) return
        if (!AlarmDismissLogic.canSnooze(snoozeCount, snoozeMaxCount)) return
        actionHandled = true

        AlarmPlaybackService.stop(this)
        RingtonePlayer.stop()
        clearNotification()

        alarmId?.let { id ->
            val seq = NativeStorage.getAlarmById(this, id)
            if (seq != null && AlarmDismissLogic.canSnooze(seq.snoozeCount, seq.snoozeMaxCount)) {
                val snoozeTime = System.currentTimeMillis() + (snoozeMinutes * 60 * 1000L)
                val updated = seq.copy(
                    snoozedUntil = snoozeTime,
                    snoozeCount = seq.snoozeCount + 1,
                    state = "snoozed"
                )
                NativeStorage.updateAlarm(this, updated)
                AlarmScheduler.scheduleSequence(this, updated)
                AlarmLogger.log(this, "ALARM_SNOOZED", id, "Snoozed for ${snoozeMinutes}m until $snoozeTime")
            }
        }

        finishAndRemoveTask()
    }

    private fun clearNotification() {
        if (notificationId != 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notificationId)
        }
    }

    private fun isTouchInsideSnoozeButton(rawX: Float, rawY: Float): Boolean {
        val rect = Rect()
        snoozeBtn.getGlobalVisibleRect(rect)
        return rect.contains(rawX.roundToInt(), rawY.roundToInt())
    }

    private fun createPillDrawable(fillColor: Int, strokeColor: Int, strokeWidthPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(fillColor)
            if (strokeWidthPx > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).roundToInt()
    }

    override fun onDestroy() {
        clockHandler.removeCallbacks(clockTicker)
        stopChevronAnimation()
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    /**
     * Full-screen touch container that recognizes upward swipes starting from the middle
     * or bottom of the screen while keeping taps on the Snooze button unobstructed.
     */
    private inner class SwipeDismissLayout(context: Context) : FrameLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val minFlingVelocityPx = max(
            ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat(),
            dp(500).toFloat()
        )
        private val minFlingDistancePx = dp(64).toFloat()

        private var downX = 0f
        private var downY = 0f
        private var swipeEligible = false
        private var isDragging = false
        private var thresholdHapticPlayed = false
        private var velocityTracker: VelocityTracker? = null

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (actionHandled) return false

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resetTracking()
                    if (isTouchInsideSnoozeButton(ev.rawX, ev.rawY)) {
                        swipeEligible = false
                        return false
                    }
                    swipeEligible = AlarmDismissLogic.isSwipeStartEligible(ev.y, height.toFloat())
                    if (swipeEligible) {
                        downX = ev.x
                        downY = ev.y
                        velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                    }
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!swipeEligible) return false
                    velocityTracker?.addMovement(ev)
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (-dy > touchSlop && abs(dy) > abs(dx)) {
                        isDragging = true
                        contentContainer.animate().cancel()
                        stopChevronAnimation()
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isDragging) {
                        resetTracking()
                    }
                    return false
                }
            }
            return false
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (actionHandled) return false

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Handles touches on non-clickable areas (empty space, clock, swipe cue)
                    if (!swipeEligible) return false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!swipeEligible) return false
                    velocityTracker?.addMovement(ev)
                    val dy = ev.y - downY
                    if (!isDragging) {
                        if (-dy > touchSlop && abs(dy) > abs(ev.x - downX)) {
                            isDragging = true
                            contentContainer.animate().cancel()
                            stopChevronAnimation()
                        } else {
                            return true
                        }
                    }

                    val clampedDeltaY = dy.coerceAtMost(0f)
                    val progress = AlarmDismissLogic.calculateSwipeProgress(clampedDeltaY, height.toFloat())
                    contentContainer.translationY = clampedDeltaY
                    contentContainer.alpha = (1f - progress * 0.45f).coerceAtLeast(0.45f)
                    updateSwipeFeedback(progress)

                    if (progress >= 1f && !thresholdHapticPlayed) {
                        thresholdHapticPlayed = true
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } else if (progress < 0.9f) {
                        thresholdHapticPlayed = false
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!swipeEligible) return false
                    if (!isDragging) {
                        // Gentle nudge if user taps the bottom swipe region instead of swiping
                        pulseSwipeHint()
                        resetTracking()
                        return true
                    }

                    velocityTracker?.addMovement(ev)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val velocityY = velocityTracker?.yVelocity ?: 0f
                    val clampedDeltaY = (ev.y - downY).coerceAtMost(0f)

                    val shouldDismiss = AlarmDismissLogic.shouldTriggerDismiss(
                        dragDeltaY = clampedDeltaY,
                        velocityY = velocityY,
                        containerHeight = height.toFloat(),
                        minFlingVelocityPxPerSec = minFlingVelocityPx,
                        minFlingDistancePx = minFlingDistancePx
                    )
                    resetTracking()

                    if (shouldDismiss) {
                        commitSwipeDismiss(height.toFloat())
                    } else {
                        snapBack()
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = isDragging
                    resetTracking()
                    if (wasDragging) {
                        snapBack()
                    }
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        private fun snapBack() {
            contentContainer.animate().cancel()
            contentContainer.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .setListener(null)
                .withEndAction {
                    updateSwipeFeedback(0f)
                    startChevronAnimation()
                }
                .start()
        }

        private fun resetTracking() {
            swipeEligible = false
            isDragging = false
            thresholdHapticPlayed = false
            velocityTracker?.recycle()
            velocityTracker = null
        }
    }
}
