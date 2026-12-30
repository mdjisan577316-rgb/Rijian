package cn.rijian.daily.finance

import cn.rijian.daily.diary.validDate
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import cn.rijian.daily.JournalApp
import cn.rijian.daily.DaySummary
import cn.rijian.daily.daySummary
import cn.rijian.daily.tasksOn
import kotlinx.datetime.LocalDate
import cn.rijian.daily.diary.journalRow
import cn.rijian.daily.diary.noteRow
import kotlin.math.roundToLong
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import cn.rijian.daily.Seal as JournalSeal
import cn.rijian.daily.Waves

@Composable
fun Review(app: JournalApp) {
    val db = app.snapshot
    var date by remember(app.routeDate) { mutableStateOf(app.routeDate?.takeIf(::validDate) ?: app.today) }
    var input by remember(date) { mutableStateOf(date) }
    var cycle by remember(app.mode) {
        mutableStateOf(Cycle.entries.find { it.name.lowercase() == app.mode } ?: Cycle.DAY)
    }
    val range = period(date, cycle)
    val prior = range.previous(cycle)
    val current = remember(db, range) { Report(db, range) }
    val previous = remember(db, prior) { Report(db, prior) }
    val hidden = db.masked
    var picking by remember { mutableStateOf(false) }
    val daily = cycle == Cycle.DAY
    val day = LocalDate.parse(date)
    val back = LocalDate.parse(range.from).shiftDay(-1).toString()
    val next = LocalDate.parse(range.to).shiftDay(1).toString()
    val title = if (daily) "每日回顾" else "每${cycle.label}回顾"
    val english = when (cycle) {
        Cycle.DAY -> "DAILY REVIEW"
        Cycle.WEEK -> "WEEKLY REVIEW"
        Cycle.MONTH -> "MONTHLY REVIEW"
    }
    val comparison = if (daily) "较昨日" else "较上${cycle.label}"
    fun trend(now: Long, before: Long) = percent(now - before, before, true)
    val bills = current.bills
    val minutes = (current.focusMs / 60000.0).roundToLong()
    val summary = remember(db, date, daily) { if (daily) daySummary(db, date, current) else null }
    val tasks = summary?.tasks.orEmpty()
    val completed = summary?.doneCount ?: 0
    val noBills = bills.entries.isEmpty()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(english, Modifier.weight(1f), color = Muted, fontSize = 11.sp, letterSpacing = 2.sp)
            Choice(Cycle.entries.associate { it.name to it.label }, cycle.name) { cycle = Cycle.valueOf(it) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Ink, fontSize = 37.sp, lineHeight = 52.sp, letterSpacing = 2.sp)
                val label = if (daily) monthLabel(date.take(7)) + date.takeLast(2).toInt() +
                    "日  ·  星期" + "一二三四五六日"[day.dayOfWeek.ordinal] else range.from + " — " + range.to
                Text("$label  ⌄", Modifier.clickable { input = date; picking = true }.padding(vertical = 5.dp),
                    Muted, fontSize = 14.sp)
            }
            JournalSeal("拾\n光", Modifier.size(27.dp, 47.dp))
        }
        Waves(Modifier.width(116.dp).height(9.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Action("‹ 上一" + cycle.label, validDate(back)) { date = back }
            Action("今天") { date = app.today }
            Action("下一" + cycle.label + " ›", validDate(next)) { date = next }
        }
        HorizontalDivider(color = Rule)
        val change = if (hidden || noBills) "" else "$comparison " + trend(bills.expense, previous.bills.expense) + "  ·  "
        Metric("消费", if (daily && date == app.today) "今日消费" else "本期消费",
            if (noBills) "还没有账单" else change + "支出 ${bills.expenseCount} 笔",
            if (noBills) "—" else money(bills.expense, hidden)) {
            app.open("ledger", date, mode = cycle.name.lowercase())
        }
        if (!noBills) {
            val incomeChange = if (hidden) "" else "  (" + trend(bills.income, previous.bills.income) + ")"
            MoneyLine("收入 ${bills.incomeCount} 笔  " + money(bills.income, hidden) + incomeChange, color = Muted, size = 12.sp)
            MoneyLine("结余 " + money(bills.balance, hidden), color = Muted, size = 12.sp)
        }
        HorizontalDivider(color = Rule)
        Metric("完成任务", "完成任务", if (!daily) "本期已勾选" else if (tasks.isEmpty()) "当天暂无安排" else "已勾选 / 全部日程",
            if (!daily) "${current.tasksDone} 项" else if (tasks.isEmpty()) "—" else "$completed / ${tasks.size}",
            if (tasks.isEmpty()) null else completed.toFloat() / tasks.size) { app.open("plan", date) }
        HorizontalDivider(color = Rule)
        Metric("专注时长", "专注时长", "${current.focusCount} 次  ·  $comparison " + trend(current.focusMs, previous.focusMs),
            "${minutes / 60} h ${minutes % 60} m") { app.open("focus", date) }
        HorizontalDivider(color = Rule)
        Metric("习惯", "习惯", "${current.activeHabits} 项  ·  $comparison " +
            trend(current.habitDays.toLong(), previous.habitDays.toLong()), "${current.habitDays} 次") { app.open("habits", date) }
        HorizontalDivider(color = Rule)
        Metric("日记", "日记", "${current.notes.size} 篇  ·  ${current.photos} 张照片",
            "${current.notes.sumOf { it.str("text").length }} 字") { app.open("notes", date) }
        HorizontalDivider(color = Rule)
        Column(Modifier.fillMaxWidth().background(Wash, RoundedCornerShape(8.dp))
            .clickable { app.open("ai", date, mode = cycle.name.lowercase()) }.padding(14.dp, 12.dp)) {
            Heading("AI 总结", "REVIEW") {
                Text("生成建议  ›", color = Ink, fontSize = 14.sp)
            }
            Caption("模型生成的建议仅供参考。", Modifier.padding(top = 4.dp))
        }
        if (current.moods.isNotEmpty() || previous.moods.isNotEmpty()) {
            HorizontalDivider(color = Rule)
            Heading("心情与状态", "MOOD")
            moodLabels.forEach { (key, label) ->
                val now = current.moods[key] ?: 0
                val before = previous.moods[key] ?: 0
                if (now + before > 0) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text(label, color = Ink)
                    Caption("$now 天   /   上期 $before 天")
                }
            }
        }
        if (bills.expense > 0) {
            HorizontalDivider(color = Rule)
            Heading("支出分类", "CATEGORIES")
            Categories(bills, "out", hidden)
        }
        if (summary != null) key(date) { DailyReview(app, summary) }
    }
    if (picking) AlertDialog(onDismissRequest = { picking = false }, title = { Text("选择日期") },
        text = {
            Column {
                Field("回顾日期 yyyy-MM-dd", input) { input = it }
                if (!validDate(input)) Text("请输入有效日期", color = Seal)
            }
        },
        dismissButton = { TextButton({ picking = false }) { Text("取消") } },
        confirmButton = { TextButton({ date = input; picking = false }, enabled = validDate(input)) { Text("确定") } })
}

@Composable
private fun Metric(icon: String, label: String, detail: String, value: String,
                   progress: Float? = null, open: () -> Unit) {
    val stacked = value.length > 10 || LocalDensity.current.fontScale >= 1.25f
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Emblem(icon)
        Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
            Text(label, color = Ink, fontSize = 17.sp)
            Caption(detail)
            if (stacked) {
                MoneyLine(value, size = if (value.length > 10) 15.sp else 19.sp)
                if (progress != null) Gauge(progress)
            }
        }
        if (!stacked) Column(Modifier.widthIn(max = 150.dp), horizontalAlignment = Alignment.End) {
            Text(value, color = Ink, fontSize = 22.sp)
            if (progress != null) Box(Modifier.width(86.dp)) { Gauge(progress) }
        }
        Text("  ›", color = Muted)
    }
}

@Composable
private fun DailyReview(app: JournalApp, summary: DaySummary) {
    val db = app.snapshot
    val date = summary.date
    val (done, unchecked) = summary.tasks.partition { date in it.valuesOf("done") }
    val tomorrow = LocalDate.parse(date).shiftDay(1).toString()
    val journal = db.rows("journal")
    val id = "day" + date.replace("-", "")
    val reflectionRow = journal.firstOrNull { it.str("id") == id }
    val reflection = reflectionRow?.str("text").orEmpty()
    val evening = journal.firstOrNull { it.str("id") == "evening" }
    val remind = evening?.str("text") == "21:00"
    var draft by remember { mutableStateOf<String?>(null) }
    var publishing by remember { mutableStateOf(false) }
    val reminderWrite = rememberFinanceWrite(app)
    HorizontalDivider(color = Rule)
    Heading("当日任务", "TASKS") { Action("查看日程  ›") { app.open("plan", date) } }
    if (summary.tasks.isEmpty()) Caption("当天暂无安排")
    listOf("已勾选" to done, "未勾选" to unchecked).filter { it.second.isNotEmpty() }.forEach { (title, rows) ->
        Caption("$title  ${rows.size} 项", color = if (title == "已勾选") Jade else Muted)
        rows.forEach { task ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Caption(task.str("time"), Modifier.width(54.dp).padding(top = 2.dp))
                Text(task.str("title"), color = Ink, fontSize = 15.sp, lineHeight = 22.sp)
            }
        }
    }
    if (validDate(tomorrow)) {
        val scheduled = remember(db, tomorrow) { tasksOn(db, tomorrow) }
        HorizontalDivider(color = Rule)
        Heading(if (date == app.today) "明日安排" else "次日安排", "SCHEDULE") {
            Action("$tomorrow  ›") { app.open("plan", tomorrow) }
        }
        if (scheduled.isEmpty()) Caption("暂无安排")
        scheduled.forEach { task ->
            val time = task.str("time").ifBlank { "全天" }
            Text(time + "   " + task.str("title"), color = Ink, fontSize = 15.sp, lineHeight = 22.sp)
        }
    }
    HorizontalDivider(color = Rule)
    Heading("当日日记", "DIARY") { Action("${summary.diaryCount} 篇  ›") { app.open("notes", date) } }
    if (summary.entries.isEmpty()) Caption("当天还没有日记")
    summary.entries.forEach { entry ->
        Caption(entry.note.str("time"))
        Text(entry.note.str("text"), color = Ink, fontSize = 15.sp, lineHeight = 25.sp)
        entry.additions.forEach { row ->
            val text = row.str("text")
            Caption(if ('\n' in text) "追加  " + text.substringBefore('\n') else "追加")
            Text(text.substringAfter('\n'), color = Ink, fontSize = 14.sp, lineHeight = 22.sp)
        }
    }
    if (summary.bills.entries.isNotEmpty()) {
        HorizontalDivider(color = Rule)
        Heading("当日账单", "LEDGER") {
            Action("全部  ›") { app.open("ledger", date, mode = "day") }
        }
        summary.bills.entries.take(8).forEach { bill ->
            val direction = if (bill.str("type") == "in") "＋ " else "− "
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Caption(bill.str("time"), Modifier.width(54.dp))
                Text(bill.billPreview(db.masked), Modifier.weight(1f), color = Ink, fontSize = 14.sp)
                MoneyLine(direction + money(bill.number("amount"), db.masked), size = 14.sp)
            }
        }
    }
    HorizontalDivider(color = Rule)
    Heading("我的感想", "REFLECTION") {
        Action(if (reflection.isEmpty()) "写下感想  ›" else "编辑感想  ›") {
            publishing = false
            draft = reflection
        }
    }
    if (reflection.isNotEmpty()) Text(reflection, color = Ink, fontSize = 15.sp, lineHeight = 25.sp)
    Button(onClick = {
        publishing = true
        draft = listOf(
            "$date 每日总结",
            if (summary.bills.entries.isEmpty()) "当天暂无账单"
            else "收入 " + money(summary.incomeCents, db.masked) + "，支出 " + money(summary.expenseCents, db.masked),
            if (summary.tasks.isEmpty()) "当天暂无安排" else "日程已勾选 ${done.size} 项，未勾选 ${unchecked.size} 项",
            reflection
        ).filter { it.isNotEmpty() }.joinToString("\n")
    }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(9.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Ink)) { Text("写一篇总结") }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("每日 21:00 提醒回顾", modifier = Modifier.weight(1f), color = Ink, fontSize = 15.sp)
        Switch(checked = remind, enabled = !reminderWrite.busy, onCheckedChange = { enabled ->
            val row = journalRow("evening", text = if (enabled) "21:00" else "")
            reminderWrite.submit("journal", evening, row) {}
        })
    }
    reminderWrite.error?.let { Caption(it, color = Seal) }
    draft?.let { text ->
        val write = rememberFinanceWrite(app)
        val original = remember { reflectionRow }
        val recordId = remember { if (publishing) app.id() else id }
        val enabled = !write.busy
        val invalid = text.length > 5000 || (publishing && text.isBlank())
        AlertDialog(onDismissRequest = { if (!write.busy) draft = null },
            title = {
                Column {
                    Text(if (publishing) "每日总结" else "回顾感想")
                    write.error?.let { Caption(it, color = Seal) }
                }
            },
            text = {
                OutlinedTextField(text, { draft = it; write.clearError() }, Modifier.fillMaxWidth(),
                    enabled = enabled, minLines = 4, maxLines = 10, isError = invalid,
                    supportingText = { Text(if (publishing && text.isBlank()) "请填写总结" else "${text.length}/5000") })
            },
            dismissButton = { TextButton({ draft = null }, enabled = enabled) { Text("取消") } },
            confirmButton = {
                TextButton({
                    if (publishing) {
                        write.submit("notes", null, noteRow(recordId, date, nowTime(), text)) {
                            draft = null
                            app.message("总结已保存到日记")
                        }
                    } else write.submit("journal", original, journalRow(recordId, text = text.trim())) { draft = null }
                }, enabled = enabled && !invalid) {
                    Text(if (!enabled) "保存中…" else if (publishing) "保存到日记" else "保存")
                }
            })
    }
}
