@file:OptIn(kotlin.time.ExperimentalTime::class)

package cn.rijian.daily.planner

import cn.rijian.daily.records.Records
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlin.time.Instant

class PlannerTest {
    private val monday = LocalDate.parse("2026-12-28")
    private val start = Instant.parse("2026-12-27T16:05:00Z").toEpochMilliseconds()
    private val timer = Timer("f1", false, "复习", "t1", 25 * MINUTE, start)

    private fun task(repeat: String) = buildJsonObject {
        put("id", "t1")
        put("title", "复习")
        put("date", "2026-12-26")
        put("time", "12:00")
        put("lead", 5)
        put("repeat", repeat)
        put("done", JsonArray(emptyList()))
    }

    @Test
    fun schedulesRespectStartDateWeekendsAndYearBoundary() {
        val saturday = monday.shift(-2)
        fun scheduled(repeat: String) = Schedule(task(repeat), saturday)
        for (repeat in repeatNames.keys) assertFalse(scheduled(repeat).occurs(saturday.shift(-7)))
        assertTrue(scheduled("none").occurs(saturday))
        assertFalse(scheduled("none").occurs(monday))
        assertTrue(scheduled("daily").occurs(saturday.shift(1)))
        assertFalse(scheduled("weekdays").occurs(saturday))
        assertFalse(scheduled("weekdays").occurs(saturday.shift(1)))
        assertTrue(scheduled("weekdays").occurs(monday))
        assertTrue(scheduled("weekly").occurs(saturday.shift(7)))
        assertFalse(scheduled("weekly").occurs(monday))
        assertEquals("2027-01-03", monday.week().endInclusive.toString())
    }

    @Test
    fun taskValidationMatchesBackupBounds() {
        assertNotNull(plannerDate("2024-02-29"))
        assertNull(plannerDate("2026-02-29"))
        assertNull(plannerDate("1899-12-31"))
        assertNotNull(plannerDate("9999-12-31"))
        assertTrue(validTime.matches("00:00"))
        assertTrue(validTime.matches("23:59"))
        assertFalse(validTime.matches("24:00"))
        assertFalse(validTime.matches("9:00"))
        assertEquals(setOf(-1, 0, 5, 10, 15, 30, 60), reminders.keys)
    }

    @Test
    fun toggleIsPerOccurrenceAndPreservesFields() {
        val row = task("daily")
        val sun = "2026-12-27"
        val mon = monday.toString()
        val both = row.toggleDay(mon).toggleDay(sun)
        assertEquals(listOf(sun, mon), both.completed().toList())
        assertEquals(row.toggleDay(mon), both.toggleDay(sun))
        assertEquals(row, both.toggleDay(mon).toggleDay(sun))
        assertEquals(both, Records.edit(Records.empty(), "tasks", both).rows("tasks").single())
    }

    @Test
    fun streakAllowsAnUnfinishedTodayAndResetsAfterGap() {
        val days = (-3..-1).map { monday.shift(it).toString() }.toSet()
        assertEquals(HabitStats(3, 3, 0), habitStats(days, monday))
        assertEquals(HabitStats(4, 4, 1), habitStats(days + monday.toString(), monday))
        assertEquals(HabitStats(0, 3, 0), habitStats(days, monday.shift(1)))
        assertEquals(HabitStats(1, 3, 1), habitStats(days + monday.shift(2).toString(), monday.shift(2)))
        assertEquals(HabitStats(0, 0, 0), habitStats(emptySet(), monday))
        assertEquals(monday.shift(-6), monday.lastSeven().first())
    }

    @Test
    fun recoveryExcludesPauseAndCapsLateCompletion() {
        val paused = timer.pause(start + 3 * MINUTE)
        val restored = assertNotNull(Timer.decode(paused.encode()))
        assertEquals(paused, restored)
        assertEquals(3 * MINUTE, restored.elapsed(start + 20 * MINUTE))
        val resumed = restored.resume(start + 10 * MINUTE)
        val running = assertNotNull(Timer.decode(resumed.encode()))
        assertEquals(5 * MINUTE, running.elapsed(start + 12 * MINUTE))
        val row = assertNotNull(running.record(start + 100 * MINUTE))
        assertEquals((start + 32 * MINUTE).toString(), row.field("end"))
        assertEquals((25 * MINUTE).toString(), row.field("durationMs"))
        assertEquals("t1", row.field("taskId"))
        val first = Records.edit(Records.empty(), "focus", row)
        val retry = Records.edit(first, "focus", assertNotNull(running.record(start + 101 * MINUTE)))
        assertEquals(first, retry)
        assertEquals(monday, retry.sessions(TimeZone.of("UTC+08:00")).single().start.date)
        assertEquals(monday.shift(-1), retry.sessions(TimeZone.UTC).single().start.date)
    }

    @Test
    fun retryAfterAWriteFailureDoesNotExtendTheSession() {
        val end = start + 3 * MINUTE
        val pending = assertNotNull(Timer.decode(timer.copy(stoppedAt = end).encode()))
        assertEquals(timer.record(end), pending.record(start + 100 * MINUTE))
    }

    @Test
    fun stopThresholdBreakAndClockRollback() {
        assertNull(timer.record(start + MINUTE - 1))
        val row = assertNotNull(timer.copy(taskId = "").record(start + MINUTE))
        assertEquals(MINUTE.toString(), row.field("durationMs"))
        assertFalse("taskId" in row)
        assertNull(timer.copy(resting = true).record(start + 25 * MINUTE))
        assertEquals(0L, timer.elapsed(start - MINUTE))
        assertEquals(2 * MINUTE, timer.pause(start + 2 * MINUTE).resume(start + 5 * MINUTE).elapsed(start))
    }

    @Test
    fun recoveryRejectsCorruptStateAndKeepsStableIdForLegacyTimers() {
        assertNull(Timer.decode(null))
        assertNull(Timer.decode("{"))
        assertNull(Timer.decode(timer.copy(plannedMs = 0).encode()))
        assertNull(Timer.decode(timer.copy(elapsedMs = -1).encode()))
        val old = Json.parseToJsonElement(timer.encode()).jsonObject
        assertNull(Timer.decode(JsonObject(old - "startedAt").toString()))
        val noId = JsonObject(old - "id").toString()
        assertEquals("focus$start", assertNotNull(Timer.decode(noId)).id)
    }
}
