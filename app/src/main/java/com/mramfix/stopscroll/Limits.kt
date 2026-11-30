package com.mramfix.stopscroll

import android.content.Context
import java.util.Calendar
import java.util.TimeZone

internal const val MINUTE_MS = 60_000L

internal enum class ResetMode(val maximum: Int, val defaultMinutes: Int) {
    HOURLY(30, 15),
    DAILY(60, 30);

    fun periodStart(time: Long, zone: TimeZone): Long {
        val local = Calendar.getInstance(zone).apply { timeInMillis = time }
        return when (this) {
            HOURLY -> time - local.get(Calendar.MINUTE) * MINUTE_MS -
                local.get(Calendar.SECOND) * 1_000L - local.get(Calendar.MILLISECOND)
            DAILY -> local.apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }
}

internal class Limits(context: Context) {
    val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val usage = context.getSharedPreferences("usage", Context.MODE_PRIVATE)

    var mode: ResetMode
        get() = if (settings.getString("mode", null) == ResetMode.DAILY.name) {
            ResetMode.DAILY
        } else {
            ResetMode.HOURLY
        }
        set(value) { settings.edit().putString("mode", value.name).apply() }

    var paused: Boolean
        get() = settings.getBoolean("paused", false)
        set(value) { settings.edit().putBoolean("paused", value).apply() }

    fun minutes(mode: ResetMode): Int =
        settings.getInt(mode.name, mode.defaultMinutes).coerceIn(5, mode.maximum)

    fun setMinutes(mode: ResetMode, minutes: Int) {
        settings.edit().putInt(mode.name, minutes.coerceIn(5, mode.maximum)).apply()
    }

    fun remaining(time: Long = System.currentTimeMillis(), mode: ResetMode = this.mode): Long {
        val period = mode.periodStart(time, TimeZone.getDefault())
        return (minutes(mode) * MINUTE_MS - spent(mode, period)).coerceAtLeast(0L)
    }

    fun record(now: Long, elapsed: Long) {
        if (elapsed <= 0) return
        val zone = TimeZone.getDefault()
        val edit = usage.edit()
        for (mode in ResetMode.entries) {
            val period = mode.periodStart(now, zone)
            val inCurrentPeriod = minOf(elapsed, (now - period).coerceAtLeast(0))
            // Both windows share the same viewing history when the user switches modes.
            val total = (spent(mode, period) + inCurrentPeriod).coerceAtMost(mode.maximum * MINUTE_MS)
            edit.putLong("${mode.name}_period", period)
            edit.putLong("${mode.name}_spent", total)
        }
        edit.apply()
    }

    private fun spent(mode: ResetMode, period: Long): Long =
        if (usage.getLong("${mode.name}_period", Long.MIN_VALUE) == period) {
            usage.getLong("${mode.name}_spent", 0L)
        } else {
            0L
        }
}
