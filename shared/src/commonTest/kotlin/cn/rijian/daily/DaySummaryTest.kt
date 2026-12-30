package cn.rijian.daily

import cn.rijian.daily.diary.DailyMood
import cn.rijian.daily.diary.journalRow
import cn.rijian.daily.diary.noteRow
import cn.rijian.daily.finance.Cycle
import cn.rijian.daily.finance.Report
import cn.rijian.daily.finance.period
import cn.rijian.daily.finance.str
import kotlinx.serialization.json.*
import kotlin.test.*

class DaySummaryTest {
    private val date = "2026-12-29"
    private val empty = buildJsonObject {}
    private val schedule = Json.parseToJsonElement("""
        {"tasks":[
           {"id":"weekly","date":"2026-12-23","repeat":"weekly","time":"14:30","done":[]},
           {"id":"daily","date":"2026-12-10","repeat":"daily","time":"08:30","done":["2026-12-29"]},
           {"id":"work","date":"2026-12-01","repeat":"weekdays","time":"10:00","done":[]},
           {"id":"later","date":"2026-12-29","repeat":"none","time":"17:00","done":[]},
           {"id":"future","date":"2027-01-05","repeat":"daily","time":"11:00","done":[]}
        ]}
    """).jsonObject

    @Test
    fun tomorrowIncludesRepeatsButDoesNotCarryChecksAcrossDays() {
        val today = daySummary(schedule, date)
        assertEquals(3, today.tasks.size)
        assertEquals(1, today.doneCount)
        val tomorrow = daySummary(schedule, "2026-12-30")
        assertEquals(listOf("daily", "work", "weekly"), tomorrow.tasks.map { it.str("id") })
        assertEquals(0, tomorrow.doneCount)
        assertEquals(listOf("daily"), tasksOn(schedule, "2027-01-02").map { it.str("id") })
    }

    @Test
    fun nextArrangementSkipsCheckedAndPrefersUpcomingTime() {
        val today = daySummary(schedule, date)
        assertEquals("work", today.nextArrangement("08:00")?.str("id"))
        assertEquals("later", today.nextArrangement("10:01")?.str("id"))
        assertNull(daySummary(empty, date).nextArrangement("10:01"))
    }

    @Test
    fun greetingNeedsRealCheckedInstancesAndRespectsMoodAndCalendar() {
        val all = Json.parseToJsonElement("""
            {"tasks":[{"id":"a","date":"2026-12-01","repeat":"daily","done":["2026-12-29"]}]}
        """).jsonObject
        assertEquals("晚上好，愿今日清澈有度。", daySummary(empty, date).greeting(20, null))
        assertEquals("晚上好，愿今日清澈有度。", daySummary(schedule, date).greeting(20, null))
        val full = daySummary(all, date)
        assertEquals("今日事毕，余下光阴归你。", full.greeting(20, null))
        assertEquals("且容今日有些阴云。", full.greeting(20, DailyMood(date, "low")))
        assertTrue(daySummary(empty, "2027-01-01").greeting(8, null).contains("元旦"))
    }

    @Test
    fun localReviewIncludesSavedEntryItsAdditionAndTransitExpenseOnly() {
        val db = buildJsonObject {
            putJsonArray("notes") {
                add(noteRow("walk", date, "20:00", "今晚风很舒服"))
                add(noteRow("old", "2026-12-28", "20:00", "昨日"))
            }
            putJsonArray("journal") {
                add(journalRow("add1", "walk", "$date 20:30\n又多走了一圈"))
                add(journalRow("add2", "old", "$date 20:45\n另一天的补记"))
                add(journalRow("pin1", "walk"))
            }
            putJsonArray("bills") {
                addJsonObject {
                    put("type", "out")
                    put("category", "交通")
                    put("amount", 1234)
                    put("date", date)
                }
            }
        }
        val report = Report(db, period(date, Cycle.DAY))
        val day = daySummary(db, date, report)
        assertEquals(1, day.diaryCount)
        assertEquals(1, day.additionCount)
        val entry = day.entries.single()
        assertEquals("今晚风很舒服", entry.note.str("text"))
        assertEquals("又多走了一圈", entry.additions.single().str("text").substringAfter('\n'))
        assertEquals(1, day.expenseCount)
        assertEquals(1234L, day.expenseCents)
        assertEquals(0, day.incomeCount)
        assertEquals(0L, day.incomeCents)
        assertEquals("交通", day.bills.entries.single().str("category"))
    }

    @Test
    fun noRecordsDifferFromZeroBalance() {
        val db = Json.parseToJsonElement("""
            {"bills":[{"type":"out","date":"$date","amount":200},{"type":"in","date":"$date","amount":200}]}
        """).jsonObject
        val day = daySummary(db, date)
        assertEquals(0L, day.bills.balance)
        assertEquals(2, day.bills.entries.size)
        assertTrue(daySummary(empty, date).bills.entries.isEmpty())
    }
}
