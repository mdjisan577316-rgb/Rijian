package cn.rijian.daily.finance

import cn.rijian.daily.assistant.reviewData
import cn.rijian.daily.demoBook
import cn.rijian.daily.diary.validDate
import cn.rijian.daily.records.Records
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.*
import kotlin.test.*

class FinanceTest {
    private val day = "2026-12-28"
    private val db = Json.parseToJsonElement("""
        {
          "bills":[
            {"id":"a","date":"2026-12-28","type":"out","amount":1230,"category":"餐饮"},
            {"id":"b","date":"2026-12-27","type":"in","amount":5000,"category":"工资","time":"09:00"},
            {"id":"c","date":"2026-11-30","type":"out","amount":100,"category":"交通"}
          ],
          "budgets":[{"id":"m202612","month":"2026-12","total":3000,"categories":{"餐饮":1200},"warn":false}],
          "tasks":[{"date":"2026-12-21","repeat":"weekly","done":["2026-12-28"]}],
          "notes":[{"id":"n1","date":"2026-12-28"}],
          "journal":[{"parent":"n1","image":"photos/example.jpg"},
                     {"id":"mood20261228","text":"{\"mood\":\"happy\",\"statuses\":[\"focused\"]}"}],
          "habits":[{"done":["2026-12-27","2026-12-28"]}],
          "focus":[{"start":0,"durationMs":1500000}]
        }
    """).jsonObject

    @Test
    fun moneyIsExactAndBounded() {
        assertEquals(1L, cents(".01"))
        assertEquals(9999999999L, cents("99999999，99"))
        assertEquals(0L, cents("", true))
        assertNull(cents(".01", true))
        listOf("", "0", "-1", "100000000", "1.001", "1e2").forEach { assertNull(cents(it)) }
        assertEquals("¥-1,234.05", money(-123405L, false))
        assertEquals("••••", money(500L, true))
    }

    @Test
    fun calendarPeriodsUseWholeWeeksAndCalendarMonths() {
        val week = period(day, Cycle.WEEK)
        assertEquals(Period(day, "2027-01-03"), week)
        assertEquals(Period("2026-12-21", "2026-12-27"), week.previous(Cycle.WEEK))
        assertEquals(Period("2024-02-01", "2024-02-29"), period("2024-03-31", Cycle.MONTH).previous(Cycle.MONTH))
        assertFalse(validDate("2026-02-29"))
        assertTrue(validDate("2024-02-29"))
    }

    @Test
    fun monthlyLedgerIncludesLegacyBillsWithoutTime() {
        val bills = Bills(db, period(day, Cycle.MONTH))
        assertEquals(3770L, bills.balance)
        assertEquals(listOf("a", "b"), bills.entries.map { it.str("id") })
        assertEquals("a", bills.filtered("out", "餐饮", day).single().str("id"))
        assertTrue(bills.filtered("in", null, day).isEmpty())
        assertEquals(1230L, bills.dailyExpenses("2026-12")[27])
        assertEquals(1230L, bills.dailyExpenses("2026-12").sum())
    }

    @Test
    fun dailySubtotalsFollowVisibleRowsAndMaskRemarks() {
        val day = "2026-12-29"
        val data = demoBook(LocalDate.parse(day), List(4) { "" })
        val bills = Bills(data, period(day, ledgerCycle("day")))
        assertEquals(4, bills.expenseCount)
        assertEquals(1, bills.incomeCount)
        assertEquals(listOf(BillSubtotal("out", 4, 12800L), BillSubtotal("in", 1, 50000L)),
            subtotals(bills.filtered("all", null, null)))
        val onlyIncome = subtotals(bills.filtered("in", null, null)).single()
        assertEquals("收入 ¥500.00", onlyIncome.label(false))
        assertEquals("收入 ••••", onlyIncome.label(true))
        val taxi = Json.parseToJsonElement("""{"category":"交通","note":"taxi 18.75","amount":1876}""").jsonObject
        assertEquals("taxi 18.75", taxi.billPreview(false))
        assertEquals("交通", taxi.billPreview(true))
        assertTrue(taxi.matchesBill("交通", true))
        for (privateQuery in listOf("taxi", "18.75", "18.76")) {
            assertTrue(taxi.matchesBill(privateQuery, false))
            assertFalse(taxi.matchesBill(privateQuery, true))
        }
    }

    @Test
    fun crossMonthWeekAndFullMonthlyTotalsAgreeWithReviewAndAssistant() {
        val date = LocalDate.parse("2026-12-29")
        val demo = demoBook(date, List(4) { "" })
        val monthly = Bills(demo, period(date.toString(), ledgerCycle("month")))
        assertEquals(75, monthly.entries.size)
        assertEquals(439896L, monthly.expense)
        assertEquals(900000L, monthly.income)
        val january = Json.parseToJsonElement("""
            {"id":"jan1","date":"2027-01-01","type":"in","amount":99,"category":"工资","note":""}
        """).jsonObject
        val data = Records.edit(demo, "bills", january)
        for (cycle in Cycle.entries) {
            val mode = cycle.name.lowercase()
            val ledger = Bills(data, period(date.toString(), ledgerCycle(mode)))
            val review = Report(data, period(date.toString(), cycle)).bills
            val assistant = reviewData(data, mode, date, false).getValue("current").jsonObject
            assertEquals(cycle == Cycle.WEEK, ledger.entries.any { it.str("id") == "jan1" })
            assertEquals(ledger.entries, review.entries)
            assertEquals(ledger.income, assistant.number("incomeCents"))
            assertEquals(ledger.expense, assistant.number("expenseCents"))
        }
    }

    @Test
    fun budgetErrorsClearOnCorrectionAndDivisionFloorsToCents() {
        val fields = mutableMapOf("total" to "-1", "餐饮" to "1.234")
        assertEquals(listOf("total", "餐饮"), invalidBudgetFields(fields))
        fields["total"] = "490.85"
        assertEquals(listOf("餐饮"), invalidBudgetFields(fields))
        fields["餐饮"] = ""
        assertTrue(invalidBudgetFields(fields).isEmpty())
        val row = assertNotNull(budgetRow("2026-12", fields, true))
        val snapshot = checkedChange(Records.empty(), "budgets", null, row)
        val budget = MonthlyBudget(snapshot, "2026-12", "2026-12-29")
        assertEquals(3, budget.remainingDays)
        assertEquals(16361L, budget.allowance)
        assertEquals(2L, budget.total.remaining - budget.remainingDays * assertNotNull(budget.allowance))
    }

    @Test
    fun budgetIncludesTodayAndFloorsRemainingCents() {
        val budget = MonthlyBudget(db, "2026-12", day)
        assertEquals(4, budget.remainingDays)
        assertEquals(442L, budget.allowance)
        assertTrue(budget.categories.getValue("餐饮").over)
        assertFalse(budget.warn)
        assertTrue(Limit(90, 100).near)
        assertTrue(Limit(100, 100).near)
        assertFalse(Limit(101, 100).near)
        assertNull(MonthlyBudget(db, "2026-12", "2027-01-01").allowance)
        val row = assertNotNull(budgetRow("2026-12", mapOf("餐饮" to "1.01"), true))
        assertEquals("m202612", row.str("id"))
        assertEquals(101L, row.getValue("categories").jsonObject.number("餐饮"))
        fun allowance(row: JsonObject) = MonthlyBudget(JsonObject(db + ("budgets" to JsonArray(listOf(row)))), "2026-12", day).allowance
        assertNull(allowance(row))
        assertEquals(0L, allowance(JsonObject(row + ("total" to JsonPrimitive(1000)))))
        assertNull(budgetRow("2026-12", mapOf("餐饮" to "1.234"), false))
    }

    @Test
    fun reviewAggregatesAcrossListsAndLocalTime() {
        val report = Report(db, period(day, Cycle.WEEK), TimeZone.UTC)
        assertEquals(1230L, report.bills.expense)
        assertEquals(0L, report.bills.income)
        assertEquals(1, report.tasksDone)
        assertEquals(1, report.habitDays)
        assertEquals(1, report.photos)
        assertEquals(mapOf("happy" to 1, "focused" to 1), report.moods)
        val task = db.rows("tasks").single()
        assertTrue(task.scheduled(day))
        assertFalse(task.scheduled("2026-12-14"))
        assertFalse(task.scheduled("2026-12-29"))
        val utc = Report(db, period("1970-01-01", Cycle.DAY), TimeZone.UTC)
        assertEquals(1500000L, utc.focusMs)
        assertEquals(0L, Report(db, period("1970-01-01", Cycle.DAY), TimeZone.of("-01:00")).focusMs)
        assertEquals("—", percent(100, 0, true))
        assertEquals("-33.3%", percent(-1, 3, true))
        assertEquals("+66.7%", percent(2, 3, true))
    }
}
