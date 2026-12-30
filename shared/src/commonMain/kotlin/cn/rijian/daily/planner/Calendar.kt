@file:OptIn(kotlin.time.ExperimentalTime::class)

package cn.rijian.daily.planner

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.rijian.daily.JournalApp
import cn.rijian.daily.rememberEditorWrite
import kotlinx.datetime.*
import kotlinx.serialization.json.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import cn.rijian.daily.finance.money
import kotlin.time.Clock
import kotlin.time.Instant

private data class Entry(val list: String, val row: JsonObject)

@Composable
fun Calendar(app: JournalApp, reduceMotion: Boolean = false) {
    val requestedMode = app.mode.takeIf { app.route == "plan" }
    val requestedRecordId = app.recordId.takeIf { app.route == "plan" }
    val requestedRouteDate = app.routeDate.takeIf { app.route == "plan" }
    val today = LocalDate.parse(app.today)
    val snapshot = app.snapshot
    val schedules = remember(snapshot) {
        snapshot.rows("tasks").map { Schedule(it, LocalDate.parse(it.field("date"))) }
    }
    val entries = remember(snapshot) {
        listOf("bills", "notes").flatMap { list -> snapshot.rows(list).map { Entry(list, it) } }
            .groupBy { it.row.field("date") }
    }
    var day by remember(app, requestedRouteDate) { mutableStateOf(requestedRouteDate?.let(::plannerDate) ?: today) }
    var editing by remember(app, requestedRecordId, requestedMode) {
        mutableStateOf(requestedRecordId ?: if (requestedMode == "new") "" else null)
    }
    val date = day.toString()
    val tasks = schedules.filter { it.occurs(day) }.map { it.row }
    val timeline = (tasks.map { Entry("tasks", it) } + entries[date].orEmpty()).sortedBy { it.row.field("time") }
    LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        item {
            MonthGrid(today, day, schedules, entries.keys, reduceMotion) { day = it }
            BambooDivider()
            val done = tasks.count { date in it.completed() }
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(if (today == day) "今日待办" else "当日待办", color = ink, fontSize = 21.sp, letterSpacing = 1.sp)
                    Spacer(Modifier.padding(top = 4.dp).size(5.dp).background(seal))
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(day.caption(), color = muted, fontSize = 12.sp)
                    Text("共 ${tasks.size} 项 · 已完成 $done 项", color = muted, fontSize = 11.sp)
                }
                if (tasks.isNotEmpty()) Box(Modifier.size(39.dp), contentAlignment = Alignment.Center) {
                    val completion by animateFloatAsState(done.toFloat() / tasks.size, tween(if (reduceMotion) 0 else 320))
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round)
                        drawCircle(hairline, style = stroke)
                        drawArc(muted, -90f, 360f * completion, false, style = stroke)
                    }
                    Text("$done/${tasks.size}", color = muted, fontSize = 11.sp)
                }
            }
            Rule()
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton({ editing = "" }) { Text("加安排", color = seal) }
                TextButton({ app.open("ledger", date, mode = "new") }) { Text("记一笔", color = ink) }
                TextButton({ app.open("notes", date, mode = "new") }) { Text("写日记", color = ink) }
            }
        }
        if (timeline.isEmpty()) item {
            Text("这天还没有记录", Modifier.fillMaxWidth().padding(vertical = 20.dp),
                textAlign = TextAlign.Center, color = muted, fontSize = 14.sp)
        }
        items(timeline, key = { "$date-${it.list}-${it.row.field("id")}" }) { (list, row) ->
            val id = row.field("id")
            Row(Modifier.fillMaxWidth().clickable {
                if (list == "tasks") editing = id
                else app.open(if (list == "bills") "ledger" else "notes", date, id)
            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val action = rememberEditorWrite(app, id)
                val checked = list == "tasks" && date in row.completed()
                if (list == "tasks") {
                    InkCheck(checked, row.field("title"), solid = false, reduceMotion = reduceMotion) {
                        action.update("tasks", row, row.toggleDay(date), inline = false)
                    }
                } else {
                    Text(if (list == "notes") "记" else "账", Modifier.width(40.dp), color = muted, fontSize = 13.sp)
                }
                Text(row.field("time"), Modifier.widthIn(min = 54.dp), color = ink, fontSize = 14.sp)
                VerticalDivider(Modifier.height(32.dp), color = hairline)
                Spacer(Modifier.width(12.dp))
                when (list) {
                    "tasks" -> {
                        Column(Modifier.weight(1f)) {
                            Text(row.field("title"), color = if (checked) muted else ink, fontSize = 16.sp)
                            Text(reminders[row.field("lead").toInt()].orEmpty(), color = muted, fontSize = 12.sp)
                        }
                        Text(repeatNames[row.field("repeat")].orEmpty(),
                            Modifier.background(muted.copy(alpha = .07f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                            color = muted, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                    "notes" -> Text(row.field("text").take(80), color = ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    else -> {
                        val income = row.field("type") == "in"
                        val amount = row.field("amount").toLong()
                        val hidden = snapshot.field("hidden") == "true"
                        Column(Modifier.weight(1f)) {
                            Text(if (hidden) row.field("category") else row.field("note").ifBlank { row.field("category") }, color = ink, fontSize = 16.sp)
                            Text((if (income) "收入" else "支出") + " · " + row.field("category"), color = muted, fontSize = 12.sp)
                        }
                        Text(money(if (income) amount else -amount, hidden))
                    }
                }
            }
            Rule()
        }
    }
    editing?.let { id ->
        val old = schedules.find { it.row.field("id") == id }?.row
        if (id.isEmpty() || old != null) {
            TaskEditor(app, old, day) { saved ->
                editing = null
                if (saved != null) day = saved
            }
        } else LaunchedEffect(id) {
            editing = null
            app.message("安排已删除")
        }
    }
}

@Composable
private fun BambooDivider() {
    Box(Modifier.fillMaxWidth().height(30.dp)) {
        Box(Modifier.align(Alignment.BottomCenter)) { Rule() }
        Canvas(Modifier.align(Alignment.BottomEnd).size(104.dp, 30.dp)) {
            fun point(x: Float, y: Float) = Offset(size.width * x, size.height * y)
            val branch = Path().apply {
                moveTo(0f, size.height)
                quadraticTo(size.width * .56f, size.height * .84f, size.width, 0f)
            }
            drawPath(branch, muted.copy(alpha = .38f), style = Stroke(.7.dp.toPx()))
            fun leaf(x: Float, y: Float, dx: Float, dy: Float) {
                val base = point(x, y)
                val tip = point(x + dx, y + dy)
                val mid = (base + tip) * .5f
                val blade = Path().apply {
                    moveTo(base.x, base.y)
                    quadraticTo(mid.x - 2.dp.toPx(), mid.y - 4.dp.toPx(), tip.x, tip.y)
                    quadraticTo(mid.x + 2.dp.toPx(), mid.y, base.x, base.y)
                }
                drawPath(blade, muted.copy(alpha = .24f))
            }
            leaf(.49f, .70f, -.22f, -.18f)
            leaf(.53f, .66f, -.15f, .32f)
            leaf(.68f, .49f, -.15f, -.36f)
            leaf(.69f, .48f, -.04f, .48f)
            leaf(.81f, .30f, .13f, .45f)
            leaf(.85f, .24f, -.19f, -.19f)
        }
    }
}

@Composable
private fun MonthGrid(
    today: LocalDate, selected: LocalDate, schedules: List<Schedule>,
    records: Set<String>, reduceMotion: Boolean, select: (LocalDate) -> Unit
) {
    val first = selected.shift(1 - selected.day)
    val next = first.plus(1, DateTimeUnit.MONTH)
    val offset = first.dayOfWeek.isoDayNumber % 7
    val count = first.daysUntil(next)
    fun move(step: Int) {
        val target = first.plus(step, DateTimeUnit.MONTH)
        select(if (today in target..target.plus(1, DateTimeUnit.MONTH).shift(-1)) today else target)
    }
    val month = first.month.name.take(3)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(first.year.toString(), color = muted, fontSize = 14.sp, letterSpacing = 1.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${first.month.ordinal + 1}月", color = ink, fontSize = 36.sp, lineHeight = 44.sp)
                Text("  $month  ─", color = muted, fontSize = 11.sp, letterSpacing = 2.sp)
            }
        }
        TextButton({ move(-1) }, enabled = first > LocalDate(1900, 1, 1),
            contentPadding = PaddingValues(4.dp)) { Text("上月", fontSize = 13.sp) }
        TextButton({ select(today) }, contentPadding = PaddingValues(4.dp)) { Text("今天", color = seal, fontSize = 13.sp) }
        TextButton({ move(1) }, enabled = next.year <= 9999,
            contentPadding = PaddingValues(4.dp)) { Text("下月", fontSize = 13.sp) }
    }
    Text(selected.caption(), color = muted, fontSize = 12.sp)
    Row(Modifier.padding(top = 14.dp, bottom = 6.dp)) {
        "日一二三四五六".forEachIndexed { i, name ->
            Text(name.toString(), Modifier.weight(1f), textAlign = TextAlign.Center,
                color = if (i == 0 || i == 6) muted else ink, fontSize = 14.sp)
        }
    }
    repeat((offset + count + 6) / 7) { week ->
        Row {
            repeat(7) { index ->
                val date = first.shift(week * 7 + index - offset)
                val inMonth = date.month == first.month
                val marked = date.toString() in records || schedules.any { it.occurs(date) }
                val active = date == selected
                val selection by animateFloatAsState(if (active) 1f else 0f, tween(if (reduceMotion) 0 else 240))
                Box(Modifier.weight(1f).height(44.dp).semantics {
                    contentDescription = "$date" + (if (date == today) " 今天" else "") +
                        (if (marked) " 有记录" else "") + (if (active) " 已选" else "")
                }.clickable(enabled = date.year in 1900..9999) { select(date) },
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension * .44f
                        if (selection > 0f) {
                            drawArc(seal, -90f, 360f * selection, false,
                                center - Offset(r, r), Size(r * 2, r * 2),
                                style = Stroke(1.dp.toPx(), cap = StrokeCap.Round))
                            drawArc(seal.copy(alpha = .55f), 108f, 257f * selection, false,
                                Offset(center.x - r - 1.dp.toPx(), center.y - r),
                                Size(r * 2, r * 2 + 1.dp.toPx()),
                                style = Stroke(.7.dp.toPx()))
                        }
                        if (marked) drawCircle(if (active || date == today) seal else muted,
                            1.6.dp.toPx(), center + Offset(0f, r * .74f))
                    }
                    Text(date.day.toString(), fontSize = 17.sp, color = when {
                        !inMonth -> muted.copy(alpha = .4f)
                        date == today && !active -> seal
                        index == 0 || index == 6 -> muted
                        else -> ink
                    })
                }
            }
        }
    }
}

@Composable
private fun TaskEditor(app: JournalApp, old: JsonObject?, selected: LocalDate, close: (LocalDate?) -> Unit) {
    val zone = TimeZone.currentSystemDefault()
    // 今日新建至少预留二十分钟，并向上取整到一刻钟，允许跨午夜。
    val soon = remember {
        val step = 15 * MINUTE
        val now = Clock.System.now().toEpochMilliseconds()
        Instant.fromEpochMilliseconds((now + 20 * MINUTE + step - 1) / step * step).toLocalDateTime(zone)
    }
    val useSoon = selected.toString() == app.today
    var title by remember { mutableStateOf(old?.field("title").orEmpty()) }
    var date by remember { mutableStateOf(old?.field("date") ?: (if (useSoon) soon.date else selected).toString()) }
    var time by remember { mutableStateOf(old?.field("time") ?: if (useSoon) soon.time.toString().take(5) else "09:00") }
    var repeat by remember { mutableStateOf(old?.field("repeat") ?: "none") }
    var lead by remember { mutableStateOf(old?.field("lead")?.toIntOrNull() ?: 0) }
    var deleting by remember { mutableStateOf(false) }
    val submit = rememberEditorWrite(app)
    LaunchedEffect(title, date, time, repeat, lead) { submit.clear() }
    val day = plannerDate(date)
    val begin = if (day != null && validTime.matches(time)) day.atTime(LocalTime.parse(time)).toInstant(zone) else null
    val recurring = old != null && old.field("repeat") != "none"
    AlertDialog(
        onDismissRequest = { close(null) },
        title = { Text(if (old == null) "加安排" else "编辑安排") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (submit.error.isNotBlank()) Text(submit.error, color = MaterialTheme.colorScheme.error)
                if (recurring) Text("修改或删除会影响整组重复安排。")
                OutlinedTextField(title, { if (it.length <= 60) title = it }, label = { Text("安排内容") }, singleLine = true)
                OutlinedTextField(date, { date = it }, label = { Text("开始日期 YYYY-MM-DD") }, singleLine = true, isError = day == null)
                OutlinedTextField(time, { time = it }, label = { Text("时间 HH:mm") }, singleLine = true, isError = !validTime.matches(time))
                Choice("重复", repeat, repeatNames) { repeat = it }
                Choice("提醒", lead, reminders) { lead = it }
                if (begin != null && day != null) {
                    if (repeat == "weekdays" && day.dayOfWeek.isoDayNumber > 5) Text("所选日期是周末，将从下周一开始。")
                    else if (lead >= 0 && begin.toEpochMilliseconds() - lead * MINUTE <= Clock.System.now().toEpochMilliseconds()) {
                        Text(if (repeat == "none") "提醒时间已过，保存后不会补发。" else "本次提醒时间已过，将从下次开始提醒。")
                    }
                }
                if (old != null) TextButton({ deleting = true }) { Text("删除安排", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val row = buildJsonObject {
                    put("id", old?.field("id") ?: app.id())
                    put("title", title.trim())
                    put("date", date)
                    put("time", time)
                    put("repeat", repeat)
                    put("lead", lead)
                    put("done", old?.get("done") ?: JsonArray(emptyList()))
                }
                submit.update("tasks", old, row) { close(if (old?.field("date") == date) null else day) }
            }, enabled = !submit.busy && title.isNotBlank() && begin != null) { Text("保存") }
        },
        dismissButton = { TextButton({ close(null) }) { Text("取消") } }
    )
    if (deleting && old != null) ConfirmRemoval(
        if (recurring) "删除整组重复安排和所有完成记录？" else "删除这条安排？", { deleting = false }
    ) {
        deleting = false
        submit.update("tasks", old, null) { close(null) }
    }
}
