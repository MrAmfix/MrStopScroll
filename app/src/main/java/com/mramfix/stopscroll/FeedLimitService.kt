package com.mramfix.stopscroll

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

internal class FeedLimitService : AccessibilityService() {
    private lateinit var limits: Limits
    private val handler = Handler(Looper.getMainLooper())
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private var foreground: VideoApp? = null
    private var metering = false
    private var lastScan = 0L
    private var lastSample = 0L
    private var lastWallTime = 0L
    private var overlay: View? = null
    private var coveredFeed: Feed? = null
    private var triedPlayerPause = false
    private var exitAttempts = 0
    private var nextPlaybackCheck = 0L
    private var connected = false
    private val scan = Runnable { scanScreen() }

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        scheduleScan()
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                stopTracking()
            } else {
                scheduleScan()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (connected) return
        connected = true
        limits = Limits(this)
        limits.settings.registerOnSharedPreferenceChangeListener(settingsListener)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        // This filter contains only protected broadcasts from the Android system.
        registerReceiver(screenReceiver, filter)
        scheduleScan()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (!connected) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            VideoApp.fromPackage(event.packageName) != null
        ) {
            scheduleScan()
        }
    }

    override fun onInterrupt() {
        if (connected) stopTracking()
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (!connected) return
        stopTracking()
        connected = false
        unregisterReceiver(screenReceiver)
        limits.settings.unregisterOnSharedPreferenceChangeListener(settingsListener)
    }

    private fun scheduleScan() {
        if (!connected) return
        handler.removeCallbacks(scan)
        val delay = (lastScan + 250 - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        handler.postDelayed(scan, delay)
    }

    private fun scanScreen() {
        val now = SystemClock.elapsedRealtime()
        lastScan = now
        val wallTime = System.currentTimeMillis()
        val interactive = power.isInteractive && !keyguard.isKeyguardLocked
        val root = if (interactive && !limits.paused) foregroundRoot() else null
        foreground = VideoApp.fromPackage(root?.packageName)
        val feed = if (root != null && foreground != null) {
            val app = checkNotNull(foreground)
            val bounds = Rect().also(root::getBoundsInScreen)
            if (ShortFeedDetector.isShortFeed(root, app, bounds)) Feed(app, root.windowId, bounds) else null
        } else {
            null
        }

        recordPreviousSample(now, wallTime)
        val blocked = feed != null && limits.remaining(wallTime) == 0L
        metering = feed != null && !blocked

        if (blocked) {
            showOverlay(checkNotNull(feed))
            stopBlockedPlayback(checkNotNull(root), now)
        } else {
            hideOverlay()
        }

        // Also check idle viewers where no accessibility events are produced during playback.
        if (foreground != null) handler.postDelayed(scan, 750)
    }

    private fun recordPreviousSample(now: Long, wallTime: Long) {
        val elapsed = now - lastSample
        val wallElapsed = wallTime - lastWallTime
        if (metering && elapsed in 1..3_000 && wallElapsed in 0..3_500) {
            limits.record(wallTime, elapsed)
        }
        lastSample = now
        lastWallTime = wallTime
    }

    private fun foregroundRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow ?: return null
        val covered = coveredFeed ?: return active
        // Touching the blocker can make its window active even without keyboard focus.
        if (active.packageName?.toString() != packageName) return active
        val activeWindow = windows.firstOrNull { it.id == active.windowId }
        if (activeWindow?.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return active
        return windows.firstOrNull { it.id == covered.windowId && it.isFocused }?.root
    }

    private fun stopTracking() {
        handler.removeCallbacks(scan)
        recordPreviousSample(SystemClock.elapsedRealtime(), System.currentTimeMillis())
        metering = false
        foreground = null
        hideOverlay()
    }

    private fun stopBlockedPlayback(root: AccessibilityNodeInfo, now: Long) {
        if (now < nextPlaybackCheck || exitAttempts >= 3) return
        val player = ShortFeedDetector.playbackControl(root)
        if (player?.paused == true) return

        nextPlaybackCheck = now + 750
        if (!triedPlayerPause && player != null) {
            triedPlayerPause = true
            if (player.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
        }

        // Back and Home act on the focused window. Check it again before navigating.
        if (!windows.any { it.id == root.windowId && it.isFocused }) return
        if (exitAttempts == 0) {
            Toast.makeText(this, R.string.limit_reached, Toast.LENGTH_SHORT).show()
        }
        val action = if (exitAttempts < 2) GLOBAL_ACTION_BACK else GLOBAL_ACTION_HOME
        exitAttempts++
        performGlobalAction(action)
    }

    private fun showOverlay(feed: Feed) {
        if (coveredFeed == feed) return
        hideOverlay()

        val message = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val padding = (resources.displayMetrics.density * 24).toInt()
            setPadding(padding, padding, padding, padding)
            addView(TextView(context).apply {
                text = getString(R.string.limit_reached)
                textSize = 25f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
            })
            addView(TextView(context).apply {
                text = getString(R.string.blocked_feed, feed.app.label)
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
            })
            addView(Button(context).apply {
                setText(R.string.leave_feed)
                setOnClickListener {
                    // Validate the window again before sending Back to the foreground.
                    val root = foregroundRoot()
                    if (root != null && root.windowId == feed.windowId &&
                        VideoApp.fromPackage(root.packageName) == feed.app &&
                        ShortFeedDetector.isShortFeed(root, feed.app, feed.bounds)
                    ) {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                    scheduleScan()
                }
            })
        }

        val blocker = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(22, 21, 30))
            isFillViewport = true
            isClickable = true
            addView(message)
        }
        val params = WindowManager.LayoutParams(
            feed.bounds.width(),
            feed.bounds.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = feed.bounds.left
            y = feed.bounds.top
            title = getString(R.string.limit_reached)
        }
        try {
            windowManager.addView(blocker, params)
            overlay = blocker
            coveredFeed = feed
        } catch (_: WindowManager.BadTokenException) {
            // The system can unbind the service while the window is being added.
        }
    }

    private fun hideOverlay() {
        overlay?.let(windowManager::removeViewImmediate)
        overlay = null
        coveredFeed = null
        triedPlayerPause = false
        exitAttempts = 0
        nextPlaybackCheck = 0L
    }

    private data class Feed(val app: VideoApp, val windowId: Int, val bounds: Rect)
}
