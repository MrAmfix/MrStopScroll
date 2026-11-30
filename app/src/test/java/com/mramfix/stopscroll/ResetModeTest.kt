package com.mramfix.stopscroll

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

class ResetModeTest {
    @Test
    fun hourlyResetUsesPhoneTimeEvenInHalfHourOffset() {
        val zone = TimeZone.getTimeZone("Asia/Kolkata")
        assertEquals(
            at("2026-11-30T08:30:00Z"),
            ResetMode.HOURLY.periodStart(at("2026-11-30T09:29:59Z"), zone),
        )
        assertEquals(
            at("2026-11-30T09:30:00Z"),
            ResetMode.HOURLY.periodStart(at("2026-11-30T09:30:00Z"), zone),
        )
    }

    @Test
    fun dailyResetUsesMidnightInPhoneTimezone() {
        val zone = TimeZone.getTimeZone("Europe/Moscow")
        assertEquals(
            at("2026-11-29T21:00:00Z"),
            ResetMode.DAILY.periodStart(at("2026-11-30T20:59:59Z"), zone),
        )
        assertEquals(
            at("2026-11-30T21:00:00Z"),
            ResetMode.DAILY.periodStart(at("2026-11-30T21:00:00Z"), zone),
        )
    }

    @Test
    fun repeatedLocalHoursHaveSeparateBudgets() {
        val zone = TimeZone.getTimeZone("Europe/Berlin")
        assertEquals(
            at("2026-10-25T00:00:00Z"),
            ResetMode.HOURLY.periodStart(at("2026-10-25T00:40:00Z"), zone),
        )
        assertEquals(
            at("2026-10-25T01:00:00Z"),
            ResetMode.HOURLY.periodStart(at("2026-10-25T01:20:00Z"), zone),
        )
        assertEquals(
            at("2026-10-24T22:00:00Z"),
            ResetMode.DAILY.periodStart(at("2026-10-25T01:20:00Z"), zone),
        )
    }

    private fun at(value: String) = Instant.parse(value).toEpochMilli()
}
