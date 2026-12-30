package io.github.hakunm.deepseekharness.automation

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class CalendarScheduleTest {
    private fun task() = AutomationTask(title = "Daily", prompt = "Review", providerId = "p", model = "chat",
        schedule = TaskSchedule.Daily, wallTime = "09:00", timeZone = "Asia/Shanghai")
    private fun next(task: AutomationTask, after: String) = Instant.ofEpochMilli(
        nextCalendarOccurrence(task, Instant.parse(after).toEpochMilli())).toString()

    @Test fun dailyUsesSavedZoneAndRollsOverAtExactTimeAndYearEnd() {
        assertEquals("2025-12-31T01:00:00Z", next(task(), "2025-12-31T00:59:59Z"))
        assertEquals("2026-01-01T01:00:00Z", next(task(), "2025-12-31T01:00:00Z"))
        assertEquals("2026-01-02T01:00:00Z", next(task(), "2026-01-01T23:00:00Z"))
    }
    @Test fun weeklySelectsWeekdaysAndRollsAcrossSunday() {
        val weekly = task().copy(schedule = TaskSchedule.Weekly, timeZone = "UTC", weekdays = setOf(1, 5))
        assertEquals("2026-01-05T09:00:00Z", next(weekly, "2026-01-04T12:00:00Z"))
        assertEquals("2026-01-09T09:00:00Z", next(weekly, "2026-01-05T09:00:00Z"))
        assertEquals("2026-01-12T09:00:00Z", next(weekly, "2026-01-09T10:00:00Z"))
    }
    @Test fun daylightSavingGapShiftsAndOverlapOccursOnce() {
        val ny = task().copy(timeZone = "America/New_York", wallTime = "02:30")
        assertEquals("2026-03-08T07:30:00Z", next(ny, "2026-03-08T06:00:00Z"))
        assertEquals("2026-03-09T06:30:00Z", next(ny, "2026-03-08T07:30:00Z"))
        val overlap = ny.copy(wallTime = "01:30")
        assertEquals("2026-11-01T05:30:00Z", next(overlap, "2026-11-01T04:00:00Z"))
        assertEquals("2026-11-02T06:30:00Z", next(overlap, "2026-11-01T05:30:00Z"))
    }
    @Test fun calendarValidationRejectsMalformedConfiguration() {
        for (invalid in listOf(task().copy(wallTime = "25:00"), task().copy(wallTime = "9:00"),
            task().copy(timeZone = "Bad/Zone"), task().copy(schedule = TaskSchedule.Weekly, weekdays = emptySet()),
            task().copy(schedule = TaskSchedule.Weekly, weekdays = setOf(0, 8)))) {
            assertTrue(runCatching { validateTask(invalid) }.isFailure)
        }
    }
}
