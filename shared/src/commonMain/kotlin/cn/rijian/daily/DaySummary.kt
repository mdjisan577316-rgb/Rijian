package cn.rijian.daily

import cn.rijian.daily.diary.DailyMood
import cn.rijian.daily.diary.Entry
import cn.rijian.daily.finance.*
import cn.rijian.daily.planner.completed
import kotlinx.serialization.json.JsonObject

// Keep the original row for edits. The requested date, not the repeat start, identifies the instance.
internal fun tasksOn(db: JsonObject, date: String): List<JsonObject> =
    db.rows("tasks").filter { it.scheduled(date) }.sortedBy { it.str("time") }

internal fun daySummary(db: JsonObject, date: String, report: Report? = null) =
    DaySummary(db, date, report)

internal class DaySummary(db: JsonObject, val date: String, report: Report?) {
    val tasks = tasksOn(db, date)
    val doneCount = tasks.count { date in it.completed() }
    val bills by lazy { report?.bills ?: Bills(db, period(date, Cycle.DAY)) }
    val expenseCount get() = bills.expenseCount
    val incomeCount get() = bills.incomeCount
    val expenseCents get() = bills.expense
    val incomeCents get() = bills.income
    private val notes by lazy { report?.notes ?: db.rows("notes").filter { it.str("date") == date } }
    val diaryCount get() = notes.size
    // Keep full entries local and lazy. A task or bill count should never cause diary text to be loaded.
    val entries by lazy {
        val ids = notes.mapTo(mutableSetOf()) { it.str("id") }
        val children = db.rows("journal").filter { it.str("parent") in ids }.groupBy { it.str("parent") }
        notes.sortedBy { it.str("time") }.map { Entry(it, children[it.str("id")].orEmpty()) }
    }
    val additionCount get() = entries.sumOf { it.additions.size }

    fun nextArrangement(now: String): JsonObject? {
        val unchecked = tasks.filterNot { date in it.completed() }
        return unchecked.firstOrNull { it.str("time") >= now }
            ?: unchecked.firstOrNull { it.str("time").isBlank() }
            ?: unchecked.lastOrNull()
    }

    fun greeting(hour: Int, mood: DailyMood?): String {
        if (mood != null && (mood.mood in setOf("low", "sad") ||
                mood.statuses.any { it in setOf("tired", "anxious", "stressed") })) {
            return "且容今日有些阴云。"
        }
        // Only fixed Gregorian dates. Never guess lunar dates or holiday schedules.
        when (date.takeLast(5)) {
            "01-01" -> return "元旦安好，愿新岁有晴光。"
            "05-01" -> return "劳动节安好，也留些闲暇给自己。"
            "10-01" -> return "国庆安好，愿山河长晴。"
        }
        if (tasks.isNotEmpty() && doneCount == tasks.size) return "今日事毕，余下光阴归你。"
        return when (hour) {
            in 5..10 -> "早安，愿今日心有晴光。"
            in 11..13 -> "午安，且歇片刻。"
            in 14..17 -> "午后好，愿心绪舒展。"
            in 0..4, 23 -> "夜已深，余事且付明朝。"
            else -> "晚上好，愿今日清澈有度。"
        }
    }
}
