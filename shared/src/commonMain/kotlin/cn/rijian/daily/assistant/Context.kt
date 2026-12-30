package cn.rijian.daily.assistant

import cn.rijian.daily.daySummary
import cn.rijian.daily.finance.Cycle
import cn.rijian.daily.finance.Period
import cn.rijian.daily.finance.Report
import cn.rijian.daily.finance.masked
import cn.rijian.daily.finance.period
import cn.rijian.daily.finance.previous
import cn.rijian.daily.tasksOn
import kotlinx.datetime.*
import kotlinx.serialization.json.*
import kotlin.math.roundToLong
import kotlin.time.Instant

internal val sections = linkedMapOf("bills" to "账本", "tasks" to "日程", "habits" to "习惯", "focus" to "专注")

internal fun JsonObject.string(key: String) =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

internal fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.longOrNull ?: 0L
private fun JsonObject.dates() = (get("done") as? JsonArray).orEmpty().mapNotNull {
    (it as? JsonPrimitive)?.contentOrNull
}

private fun JsonObject.focusDate(): String? {
    val start = (get("start") as? JsonPrimitive)?.longOrNull ?: return null
    return Instant.fromEpochMilliseconds(start).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
}

private fun Long.minutes() = (this / 60000.0).roundToLong()

// Only saved notes are eligible. Pin the exact excerpt, not just an id that can later refer to edited text.
internal data class Excerpt(val id: String, val date: String, val time: String, val text: String)

internal fun excerptChoices(db: JsonObject, date: LocalDate, mode: String?): List<Excerpt> {
    if (db.masked) return emptyList()
    val range = if (mode == null) Period(date.minus(14, DateTimeUnit.DAY).toString(), date.toString())
        else period(date.toString(), Cycle.valueOf(mode.uppercase()))
    return db.rows("notes").asSequence()
        .filter { it.string("date") in range && it.string("text").isNotBlank() }
        .sortedByDescending { it.string("date") + it.string("time") }
        .take(12).map {
            Excerpt(it.string("id"), it.string("date"), it.string("time"),
                it.string("text").take(400).dropLastWhile { c -> c.isHighSurrogate() })
        }.toList()
}

internal fun JsonObject.withExcerpts(selected: Set<Excerpt>): JsonObject {
    if (selected.isEmpty()) return this
    return JsonObject(this + ("diary" to JsonArray(selected.map { row ->
        buildJsonObject {
            put("date", row.date)
            put("time", row.time)
            put("text", row.text)
        }
    })))
}

internal fun authorizedData(db: JsonObject, selected: Set<String>, today: String): JsonObject {
    val date = LocalDate.parse(today)
    fun offset(days: Int) = date.plus(days, DateTimeUnit.DAY).toString()
    val month = offset(-30)..today
    val fortnight = offset(-14)..today
    fun recent(list: String, range: ClosedRange<String>) = db.rows(list)
        .filter { it.string("date") in range }
        .sortedBy { it.string("date") + it.string("time") }

    return buildJsonObject {
        if ("bills" in selected && !db.masked) {
            // A page of recent items must never be mistaken for a calendar-month total.
            val monthly = db.rows("bills").filter { it.string("date").take(7) == today.take(7) }
            putJsonObject("monthTotals") {
                put("month", today.take(7))
                put("entries", monthly.size)
                put("expenseCents", monthly.filter { it.string("type") == "out" }.sumOf { it.number("amount") })
                put("incomeCents", monthly.filter { it.string("type") == "in" }.sumOf { it.number("amount") })
            }
            put("bills", JsonArray(recent("bills", month).asReversed().take(40).map { bill ->
                buildJsonObject {
                    for (field in listOf("date", "time", "type", "category", "note")) put(field, bill.string(field))
                    put("amountCents", bill.number("amount"))
                }
            }))
        }
        if ("tasks" in selected) put("tasks", JsonArray(recent("tasks", offset(-7)..offset(14)).take(30).map { task ->
            buildJsonObject {
                for (field in listOf("date", "time", "title", "repeat")) put(field, task.string(field))
                put("lead", task.number("lead"))
                putJsonArray("done") { task.dates().filter { it in month }.takeLast(30).forEach { add(it) } }
            }
        }))
        if ("habits" in selected) put("habits", JsonArray(db.rows("habits").take(30).map { habit ->
            val done = habit.dates().toSet()
            var streak = 0
            val start = if (today in done) 0 else -1
            while (offset(start - streak) in done) streak++
            buildJsonObject {
                put("title", habit.string("title"))
                put("completions30", done.count { it in month })
                put("streak", streak)
            }
        }))
        if ("focus" in selected) {
            val days = mutableMapOf<String, Long>()
            val subjects = mutableMapOf<String, Long>()
            for (session in db.rows("focus")) {
                val day = session.focusDate() ?: continue
                if (day !in fortnight) continue
                val duration = session.number("durationMs")
                days[day] = (days[day] ?: 0L) + duration
                val subject = session.string("subject")
                if (subject.isNotBlank()) subjects[subject] = (subjects[subject] ?: 0L) + duration
            }
            putJsonObject("focus") {
                put("totalMinutes", days.values.sum().minutes())
                putJsonObject("days") { days.forEach { (day, ms) -> put(day, ms.minutes()) } }
                putJsonObject("subjects") {
                    subjects.entries.sortedByDescending { it.value }.take(5).forEach { put(it.key, it.value.minutes()) }
                }
            }
        }
    }
}

internal fun reviewData(
    db: JsonObject, mode: String, date: LocalDate, includeMood: Boolean, todayForSchedule: LocalDate? = null
): JsonObject {
    val cycle = Cycle.valueOf(mode.uppercase())
    val range = period(date.toString(), cycle)
    fun stats(span: Period, current: Boolean): JsonObject {
        val report = Report(db, span)
        val day = if (cycle == Cycle.DAY) daySummary(db, span.from, report) else null
        val bills = report.bills
        return buildJsonObject {
            put("from", span.from)
            put("to", span.to)
            put("billingStatus", when {
                db.masked -> "未授权"
                bills.entries.isEmpty() -> "无记录"
                else -> "有记录"
            })
            if (!db.masked && bills.entries.isNotEmpty()) {
                put("incomeCents", bills.income)
                put("expenseCents", bills.expense)
                if (current) putJsonObject("categoryCents") {
                    bills.groups("out").forEach { (name, amount) -> put(name, amount) }
                }
            }
            if (day != null) put("taskCount", day.tasks.size)
            put("taskDone", day?.doneCount ?: report.tasksDone)
            put("habitCount", db.rows("habits").size)
            put("habitCompletions", report.habitDays)
            put("diaryCount", report.notes.size)
            put("focusSessions", report.focusCount)
            put("focusMinutes", report.focusMs.minutes())
            if (current && includeMood) put("statusDays", moodCounts(db, span.from..span.to))
        }
    }
    return buildJsonObject {
        put("current", stats(range, true))
        put("previous", stats(range.previous(cycle), false))
        if (todayForSchedule != null && cycle == Cycle.DAY) putJsonObject("tomorrow") {
            val tomorrow = todayForSchedule.plus(1, DateTimeUnit.DAY).toString()
            val appointments = tasksOn(db, tomorrow)
            put("date", tomorrow)
            put("count", appointments.size)
            put("appointments", JsonArray(appointments.take(30).map { task ->
                buildJsonObject {
                    put("time", task.string("time"))
                    if (!db.masked) put("title", task.string("title"))
                }
            }))
        }
    }
}

private fun moodCounts(db: JsonObject, range: ClosedRange<String>): JsonObject {
    val labels = setOf("happy", "calm", "okay", "low", "sad", "focused", "fulfilled", "relaxed", "tired", "anxious", "stressed", "uncertain")
    val days = mutableMapOf<String, MutableSet<String>>()
    for (row in db.rows("journal")) {
        val id = row.string("id")
        if (!Regex("mood[0-9]{8}").matches(id)) continue
        val day = id.substring(4, 8) + "-" + id.substring(8, 10) + "-" + id.takeLast(2)
        if (day !in range) continue
        val mood = runCatching { Json.parseToJsonElement(row.string("text")).jsonObject }.getOrNull() ?: continue
        val statuses = (mood["statuses"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        for (label in statuses + mood.string("mood")) {
            if (label in labels) days.getOrPut(label) { mutableSetOf() }.add(day)
        }
    }
    return buildJsonObject { days.forEach { (label, dates) -> put(label, dates.size) } }
}
