package cn.rijian.daily.finance

import kotlinx.datetime.*
import kotlinx.serialization.json.*
import kotlin.math.roundToLong
import kotlin.time.Clock
import cn.rijian.daily.diary.decodeMood
import cn.rijian.daily.diary.moods
import cn.rijian.daily.diary.tags
import cn.rijian.daily.planner.Schedule
import cn.rijian.daily.planner.sessions

internal val expenses = listOf("餐饮", "交通", "购物", "饮品", "住房", "娱乐", "医疗", "学习", "人情", "其他")
internal val incomes = listOf("工资", "奖金", "兼职", "红包", "其他")
internal val directions = mapOf("out" to "支出", "in" to "收入")

internal fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.number(key: String) = str(key).toLongOrNull() ?: 0L
internal fun JsonObject.rows(key: String) = (get(key) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
internal fun JsonObject.valuesOf(key: String) =
    (get(key) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
internal val JsonObject.masked get() = str("hidden") == "true"

internal fun JsonObject.billPreview(hidden: Boolean): String =
    if (hidden) str("category") else str("note").ifBlank { str("category") }

internal fun JsonObject.matchesBill(query: String, hidden: Boolean): Boolean =
    str("category").contains(query, ignoreCase = true) ||
        (!hidden && (str("note").contains(query, ignoreCase = true) || decimal(number("amount")).contains(query)))

private val amountPattern = Regex("[0-9]{1,8}([.][0-9]{0,2})?")
internal fun cents(input: String, budget: Boolean = false): Long? {
    val raw = input.trim().replace(Regex("[，,。．]"), ".")
    if (budget && raw.isEmpty()) return 0L
    val value = if (!budget && raw.startsWith('.')) "0$raw" else raw
    if (!amountPattern.matches(value)) return null
    val amount = value.substringBefore('.').toLong() * 100 +
        value.substringAfter('.', "").padEnd(2, '0').toLong()
    return amount.takeIf { budget || it > 0 }
}

internal fun decimal(value: Long): String {
    val digits = value.toString().removePrefix("-").padStart(3, '0')
    val sign = if (value < 0) "-" else ""
    return sign + digits.dropLast(2) + "." + digits.takeLast(2)
}

internal fun money(value: Long, hidden: Boolean): String {
    if (hidden) return "••••"
    val digits = decimal(value).removePrefix("-")
    val whole = digits.dropLast(3).reversed().chunked(3).joinToString(",").reversed()
    return (if (value < 0) "¥-" else "¥") + whole + digits.takeLast(3)
}

internal fun nowTime() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).time.toString().take(5)
internal fun String.monthStart() = LocalDate.parse(take(7) + "-01")
internal fun LocalDate.shiftMonth(step: Int) = plus(step, DateTimeUnit.MONTH)
internal fun LocalDate.shiftDay(step: Int) = plus(step, DateTimeUnit.DAY)

internal enum class Cycle(val label: String) { DAY("日"), WEEK("周"), MONTH("月") }

internal data class Period(val from: String, val to: String) {
    operator fun contains(date: String) = date in from..to
}

internal fun period(date: String, cycle: Cycle): Period {
    val day = LocalDate.parse(date)
    return when (cycle) {
        Cycle.DAY -> Period(date, date)
        Cycle.WEEK -> {
            val monday = day.shiftDay(-day.dayOfWeek.ordinal)
            Period(monday.toString(), monday.shiftDay(6).toString())
        }
        Cycle.MONTH -> {
            val start = date.monthStart()
            Period(start.toString(), start.shiftMonth(1).shiftDay(-1).toString())
        }
    }
}

internal fun Period.previous(cycle: Cycle) = period(LocalDate.parse(from).shiftDay(-1).toString(), cycle)

// Only review routes carry a period. Other links keep the ledger's existing month and day filter.
internal fun ledgerCycle(mode: String?) = Cycle.entries.firstOrNull { it.name.lowercase() == mode } ?: Cycle.MONTH

internal data class BillSubtotal(val type: String, val count: Int, val cents: Long) {
    fun label(hidden: Boolean) = directions.getValue(type) + " " + money(cents, hidden)
}

internal fun subtotals(rows: List<JsonObject>): List<BillSubtotal> =
    directions.keys.mapNotNull { type ->
        val selected = rows.filter { it.str("type") == type }
        if (selected.isEmpty()) null else BillSubtotal(type, selected.size, selected.sumOf { it.number("amount") })
    }

internal class Bills(db: JsonObject, range: Period) {
    val entries = db.rows("bills").filter { it.str("date") in range }
        .sortedWith(compareByDescending<JsonObject> { it.str("date") }.thenByDescending { it.str("time") })
    private val totals = entries.groupBy { it.str("type") }.mapValues { (_, rows) ->
        rows.groupBy { it.str("category") }.mapValues { (_, group) -> group.sumOf { it.number("amount") } }
    }
    fun groups(type: String) = totals[type].orEmpty().toList().sortedByDescending { it.second }
    val income = totals["in"].orEmpty().values.sum()
    val expense = totals["out"].orEmpty().values.sum()
    val balance = income - expense
    val expenseCount = entries.count { it.str("type") == "out" }
    val incomeCount = entries.count { it.str("type") == "in" }
    fun filtered(type: String, category: String?, date: String?) = entries.filter {
        (type == "all" || type == it.str("type")) && (category == null || category == it.str("category")) &&
            (date == null || date == it.str("date"))
    }
    fun dailyExpenses(month: String): List<Long> {
        val byDate = entries.filter { it.str("type") == "out" }.groupBy { it.str("date") }
        val first = month.monthStart()
        return List(first.daysUntil(first.shiftMonth(1))) { index ->
            byDate[first.shiftDay(index).toString()].orEmpty().sumOf { it.number("amount") }
        }
    }
}

internal data class Limit(val used: Long, val limit: Long) {
    val remaining = limit - used
    val over = limit > 0 && used > limit
    val near = limit > 0 && !over && used * 10 >= limit * 9
    val progress = if (limit > 0) (used.toFloat() / limit).coerceIn(0f, 1f) else 0f
}

internal class MonthlyBudget(db: JsonObject, val month: String, today: String) {
    val row = db.rows("budgets").firstOrNull { it.str("month") == month }
    private val bills = Bills(db, period("$month-01", Cycle.MONTH))
    val total = Limit(bills.expense, row?.number("total") ?: 0L)
    val warn = row?.str("warn") != "false"
    private val limits = row?.get("categories") as? JsonObject
    private val spent = bills.groups("out").toMap()
    val categories = expenses.associateWith { Limit(spent[it] ?: 0L, limits?.number(it) ?: 0L) }
    val remainingDays = if (today.startsWith(month)) LocalDate.parse(today).daysUntil(today.monthStart().shiftMonth(1)) else 0
    val allowance = if (total.limit > 0 && remainingDays > 0) total.remaining.coerceAtLeast(0L) / remainingDays else null
}

internal fun invalidBudgetFields(fields: Map<String, String>): List<String> =
    (listOf("total") + expenses).filter { cents(fields[it].orEmpty(), true) == null }

internal fun budgetRow(month: String, fields: Map<String, String>, warn: Boolean): JsonObject? {
    val total = cents(fields["total"].orEmpty(), true) ?: return null
    val limits = mutableMapOf<String, JsonElement>()
    for (name in expenses) {
        val amount = cents(fields[name].orEmpty(), true) ?: return null
        if (amount > 0) limits[name] = JsonPrimitive(amount)
    }
    return buildJsonObject {
        put("id", "m" + month.replace("-", ""))
        put("month", month)
        put("total", total)
        put("categories", JsonObject(limits))
        put("warn", warn)
    }
}

internal fun percent(value: Long, base: Long, signed: Boolean = false): String {
    if (base == 0L) return "—"
    val tenths = (value * 1000.0 / base).roundToLong()
    return (if (signed && tenths > 0) "+" else "") + (tenths / 10.0).toString().removeSuffix(".0") + "%"
}

internal fun JsonObject.scheduled(date: String) =
    Schedule(this, LocalDate.parse(str("date"))).occurs(LocalDate.parse(date))

internal val moodLabels = moods + tags

internal class Report(db: JsonObject, range: Period, zone: TimeZone = TimeZone.currentSystemDefault()) {
    val bills = Bills(db, range)
    val notes = db.rows("notes").filter { it.str("date") in range }
    private val noteIds = notes.map { it.str("id") }.toSet()
    private val journal = db.rows("journal")
    val photos = journal.count { it.str("parent") in noteIds && it.str("image").isNotEmpty() }
    val tasksDone = db.rows("tasks").sumOf { it.valuesOf("done").count { day -> day in range } }
    private val habits = db.rows("habits").map { it.valuesOf("done").count { day -> day in range } }
    val habitDays = habits.sum()
    val activeHabits = habits.count { it > 0 }
    private val sessions = db.sessions(zone).filter { it.start.date.toString() in range }
    val focusCount = sessions.size
    val focusByDay = sessions.groupBy { it.start.date.toString() }
        .mapValues { (_, rows) -> rows.sumOf { it.duration } }
    val focusMs = focusByDay.values.sum()
    val moods = journal.mapNotNull(::decodeMood).filter { it.date in range }
        .flatMap { it.statuses + it.mood }.filter { it in moodLabels }.groupingBy { it }.eachCount()
}
