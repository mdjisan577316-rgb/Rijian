@file:OptIn(kotlin.time.ExperimentalTime::class)

package cn.rijian.daily.planner

import kotlinx.datetime.*
import kotlinx.serialization.json.*
import kotlin.time.Instant

internal fun JsonObject.rows(name: String) = (this[name] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
internal fun JsonObject.field(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.completed() = (this["done"] as? JsonArray).orEmpty()
    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()

internal fun JsonObject.toggleDay(day: String): JsonObject {
    val days = completed().toMutableSet()
    if (!days.add(day)) days.remove(day)
    return JsonObject(this + ("done" to JsonArray(days.sorted().map { JsonPrimitive(it) })))
}

internal fun LocalDate.shift(days: Int) = plus(days, DateTimeUnit.DAY)
internal fun LocalDate.week() = shift(1 - dayOfWeek.isoDayNumber)..shift(7 - dayOfWeek.isoDayNumber)
internal fun LocalDate.lastSeven() = (-6..0).map { shift(it) }

internal fun plannerDate(value: String): LocalDate? =
    runCatching { LocalDate.parse(value) }.getOrNull()?.takeIf { it.year in 1900..9999 && it.toString() == value }

internal val validTime = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
internal val repeatNames = mapOf("none" to "不重复", "daily" to "每天", "weekdays" to "工作日", "weekly" to "每周")
internal val reminders = mapOf(-1 to "不提醒", 0 to "准时提醒") +
    listOf(5, 10, 15, 30, 60).associateWith { "提前 $it 分钟" }

internal data class Schedule(val row: JsonObject, val start: LocalDate) {
    fun occurs(day: LocalDate): Boolean = day >= start && when (row.field("repeat")) {
        "daily" -> true
        "weekdays" -> day.dayOfWeek.isoDayNumber <= 5
        "weekly" -> day.dayOfWeek == start.dayOfWeek
        else -> day == start
    }
}

internal data class HabitStats(val streak: Int, val best: Int, val weekDone: Int)

internal fun habitStats(days: Set<String>, today: LocalDate): HabitStats {
    // 当天还没结束，昨天打卡也算连续。
    var cursor = if (today.toString() in days) today else today.shift(-1)
    var streak = 0
    while (cursor.toString() in days) {
        streak++
        cursor = cursor.shift(-1)
    }
    val week = today.week()
    var weekDone = 0
    var best = 0
    var run = 0
    var previous: LocalDate? = null
    for (date in days.sorted().mapNotNull(::plannerDate)) {
        if (date in week) weekDone++
        run = if (previous?.shift(1) == date) run + 1 else 1
        best = maxOf(best, run)
        previous = date
    }
    return HabitStats(streak, best, weekDone)
}

internal const val MINUTE = 60_000L
internal data class Timer(
    val id: String,
    val resting: Boolean,
    val subject: String,
    val taskId: String,
    val plannedMs: Long,
    val sessionStart: Long,
    val startedAt: Long? = sessionStart,
    val elapsedMs: Long = 0,
    val stoppedAt: Long? = null
) {
    fun elapsed(now: Long) = elapsedMs + (startedAt?.let { ((stoppedAt ?: now) - it).coerceAtLeast(0) } ?: 0)
    fun pause(now: Long) = copy(startedAt = null, elapsedMs = elapsed(now).coerceAtMost(plannedMs))
    fun resume(now: Long) = if (startedAt == null) copy(startedAt = now) else this

    fun record(now: Long): JsonObject? {
        val elapsed = elapsed(now)
        if (resting || elapsed < MINUTE) return null
        // 恢复时扣除超时部分，保留暂停跨度，统计时只计有效专注时间。
        return buildJsonObject {
            put("id", id)
            put("start", sessionStart)
            put("end", maxOf(sessionStart, (stoppedAt ?: now) - (elapsed - plannedMs).coerceAtLeast(0)))
            put("durationMs", minOf(plannedMs, elapsed))
            put("subject", subject)
            if (taskId.isNotEmpty()) put("taskId", taskId)
        }
    }

    fun encode() = buildJsonObject {
        put("id", id)
        put("mode", if (resting) "break" else "focus")
        put("status", if (startedAt == null) "paused" else "running")
        put("sessionStart", sessionStart)
        put("startedAt", startedAt)
        if (stoppedAt != null) put("stoppedAt", stoppedAt)
        put("elapsedMs", elapsedMs)
        put("plannedMs", plannedMs)
        put("subject", subject)
        put("taskId", taskId)
    }.toString()

    companion object {
        fun decode(value: String?): Timer? = runCatching {
            val row = Json.parseToJsonElement(value ?: return null).jsonObject
            val resting = when (row.field("mode")) {
                "break" -> true
                "focus" -> false
                else -> return null
            }
            val start = row.field("sessionStart").toLong()
            require(start in 1..4102444800000L)
            val planned = row.field("plannedMs").toLong()
            require(planned in MINUTE..(if (resting) 60 else 180) * MINUTE)
            val elapsed = row.field("elapsedMs").toLong()
            require(elapsed in 0..planned)
            val runningSince = when (row.field("status")) {
                "running" -> row.field("startedAt").toLong().also { require(it in 1..4102444800000L) }
                "paused" -> null
                else -> return null
            }
            val id = row.field("id").ifBlank { "focus$start" }
            val task = row.field("taskId")
            require(id.matches(Regex("[a-z0-9]{1,128}")) && task.matches(Regex("[a-z0-9]{0,128}")))
            Timer(id, resting, row.field("subject").take(60).ifBlank { if (resting) "休息" else "专注" },
                task, planned, start, runningSince, elapsed, row.field("stoppedAt").toLongOrNull())
        }.getOrNull()
    }
}

internal data class Session(val start: LocalDateTime, val duration: Long, val subject: String)
internal fun JsonObject.sessions(zone: TimeZone) = rows("focus").mapNotNull { row ->
    val start = row.field("start").toLongOrNull() ?: return@mapNotNull null
    val duration = row.field("durationMs").toLongOrNull() ?: return@mapNotNull null
    Session(Instant.fromEpochMilliseconds(start).toLocalDateTime(zone), duration, row.field("subject"))
}.sortedByDescending { it.start }
