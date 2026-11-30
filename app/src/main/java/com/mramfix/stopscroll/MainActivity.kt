package com.mramfix.stopscroll

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.slider.Slider

class MainActivity : AppCompatActivity() {
    private lateinit var limits: Limits
    private lateinit var content: LinearLayout
    private lateinit var permissionCard: MaterialCardView
    private lateinit var hourly: MaterialButton
    private lateinit var daily: MaterialButton
    private lateinit var modes: MaterialButtonToggleGroup
    private lateinit var resetInfo: TextView
    private lateinit var minuteLabel: TextView
    private lateinit var slider: Slider
    private lateinit var remaining: TextView
    private lateinit var pauseButton: AppCompatImageButton
    private var buttonColor = 0
    private var rendering = false

    private val updateRemaining = object : Runnable {
        override fun run() {
            renderRemaining()
            content.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        limits = Limits(this)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        val lightTheme = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK !=
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = lightTheme
            isAppearanceLightNavigationBars = lightTheme
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(scroll)

        content.addView(label(R.string.app_name, 32f, heading = true))
        content.addView(label(R.string.intro, 16f))
        addPermissionCard()
        pauseButton = AppCompatImageButton(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(44), dp(44), dp(44), dp(44))
            setOnClickListener {
                if (limits.paused) {
                    limits.paused = false
                    renderRemaining()
                } else if (supportFragmentManager.findFragmentByTag(PauseChallengeDialog.TAG) == null) {
                    PauseChallengeDialog().show(supportFragmentManager, PauseChallengeDialog.TAG)
                }
            }
        }
        content.addView(pauseButton, LinearLayout.LayoutParams(dp(152), dp(152)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(28)
        })
        remaining = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 24f
        }
        content.addView(remaining, spacedParams())
        addLimitCard()
        supportFragmentManager.setFragmentResultListener(PauseChallengeDialog.TAG, this) { _, _ ->
            limits.paused = true
            renderRemaining()
        }

        renderMode()
    }

    override fun onResume() {
        super.onResume()
        renderPermission()
        content.removeCallbacks(updateRemaining)
        updateRemaining.run()
    }

    override fun onPause() {
        content.removeCallbacks(updateRemaining)
        super.onPause()
    }

    private fun addPermissionCard() {
        val section = section(R.string.permission_title)
        permissionCard = section.first
        permissionCard.strokeWidth = dp(2)
        permissionCard.strokeColor = ContextCompat.getColor(this, R.color.limit_paused)
        section.second.addView(label(R.string.permission_missing, 15f))
        val permissionButton = MaterialButton(this).apply {
            setText(R.string.permission_button)
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, R.string.permission_unavailable, Toast.LENGTH_LONG).show()
                }
            }
        }
        section.second.addView(permissionButton)
    }

    private fun addLimitCard() {
        val (_, body) = section(R.string.limit_settings)
        hourly = toggleButton(R.string.hourly)
        daily = toggleButton(R.string.daily)
        modes = MaterialButtonToggleGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            val buttonWidth = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(hourly, buttonWidth)
            addView(daily, LinearLayout.LayoutParams(buttonWidth))
            addOnButtonCheckedListener { _, checkedId, isChecked ->
                if (isChecked && !rendering) {
                    limits.mode = if (checkedId == daily.id) ResetMode.DAILY else ResetMode.HOURLY
                    renderMode()
                }
            }
        }
        body.addView(modes)
        resetInfo = TextView(this).apply { textSize = 14f }
        body.addView(resetInfo)
        minuteLabel = TextView(this).apply {
            textSize = 17f
            setPadding(0, dp(12), 0, 0)
        }
        body.addView(minuteLabel)
        slider = Slider(this).apply {
            valueFrom = 5f
            valueTo = 30f
            stepSize = 1f
            contentDescription = getString(R.string.limit_settings)
            addOnChangeListener { _, value, fromUser ->
                if (fromUser && !rendering) {
                    limits.setMinutes(limits.mode, value.toInt())
                    minuteLabel.text = getString(R.string.minutes, value.toInt())
                    renderRemaining()
                }
            }
        }
        body.addView(slider)
    }

    private fun renderMode() {
        rendering = true
        val mode = limits.mode
        val isDaily = mode == ResetMode.DAILY
        modes.check(if (isDaily) daily.id else hourly.id)
        resetInfo.setText(if (isDaily) R.string.daily_reset else R.string.hourly_reset)
        slider.valueTo = mode.maximum.toFloat()
        slider.value = limits.minutes(mode).toFloat()
        minuteLabel.text = getString(R.string.minutes, limits.minutes(mode))
        rendering = false
        renderRemaining()
    }

    private fun renderRemaining() {
        val paused = limits.paused
        val seconds = (limits.remaining() + 999) / 1_000
        val message = getString(R.string.remaining, seconds / 60, seconds % 60)
        if (remaining.text != message) remaining.text = message
        val action = getString(if (paused) R.string.resume else R.string.pause)
        val color = ContextCompat.getColor(this, when {
            paused -> R.color.limit_paused
            seconds == 0L -> R.color.limit_exhausted
            else -> R.color.limit_active
        })
        if (buttonColor != color) {
            buttonColor = color
            pauseButton.contentDescription = action
            ViewCompat.setStateDescription(pauseButton, getString(when {
                paused -> R.string.paused
                seconds == 0L -> R.string.limit_reached
                else -> R.string.limit_active
            }))
            pauseButton.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            pauseButton.background = RippleDrawable(
                ColorStateList.valueOf(Color.argb(64, 255, 255, 255)), circle, null,
            )
        }
    }

    private fun renderPermission() {
        val manager = getSystemService(AccessibilityManager::class.java)
        val component = ComponentName(this, FeedLimitService::class.java)
        val enabled = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { ComponentName.unflattenFromString(it.id) == component }
        permissionCard.visibility = if (enabled) View.GONE else View.VISIBLE
    }

    private fun section(title: Int): Pair<MaterialCardView, LinearLayout> {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(label(title, 20f, heading = true))
        }
        val card = MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            addView(body)
        }
        content.addView(card, spacedParams())
        return card to body
    }

    private fun toggleButton(title: Int) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(title)
            isAllCaps = false
            id = View.generateViewId()
        }

    private fun label(title: Int, size: Float, heading: Boolean = false) = TextView(this).apply {
        setText(title)
        textSize = size
        if (heading) {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            ViewCompat.setAccessibilityHeading(this, true)
        }
    }

    private fun spacedParams() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(16) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
