package cn.rijian.daily.planner

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

internal inline fun JournalApp.tryWrite(write: () -> Unit): Boolean = try {
    write()
    true
} catch (_: Exception) {
    message("保存失败，请重试")
    false
}

@Composable
internal fun ConfirmRemoval(description: String, dismiss: () -> Unit, remove: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("确认删除") },
        text = { Text(description) },
        confirmButton = {
            TextButton(onClick = remove) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } }
    )
}

@Composable
fun Habits(app: JournalApp, reduceMotion: Boolean = false) {
    val today = LocalDate.parse(app.today)
    LazyColumn(contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp)) {
        item { PlannerTitle(today) }
        item { TextButton({ app.open("focus") }) { Text("今日专注  ›", color = ink) } }
        habitsSection(app, today, app.snapshot.rows("habits"), reduceMotion)
    }
}

internal fun LazyListScope.habitsSection(app: JournalApp, today: LocalDate, habits: List<JsonObject>, reduceMotion: Boolean) {
    item {
        val count = habits.count { today.toString() in it.completed() }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("今日习惯", fontSize = 17.sp, color = ink, letterSpacing = 1.sp)
            Text("   HABITS", Modifier.weight(1f), fontSize = 10.sp, color = muted, letterSpacing = 1.sp)
            Text("已完成 $count / ${habits.size}", color = muted, fontSize = 13.sp)
        }
        Rule()
    }
    items(habits, key = { "habit-" + it.field("id") }) { habit -> HabitCard(app, habit, today, reduceMotion) }
    item { AddHabit(app) }
}

@Composable
private fun AddHabit(app: JournalApp) {
    val submit = rememberEditorWrite(app)
    var title by remember(app) { mutableStateOf("") }
    var adding by remember(app) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton({ adding = true }) {
            Box(Modifier.size(22.dp).border(.7.dp, hairline, CircleShape), contentAlignment = Alignment.Center) {
                Text("＋", color = muted, fontSize = 14.sp, lineHeight = 16.sp)
            }
            Text("添加新习惯", Modifier.padding(start = 8.dp), color = muted, letterSpacing = 1.sp)
        }
    }
    if (adding) AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("添加习惯") },
        text = {
            OutlinedTextField(title, { if (it.length <= 60) title = it },
                singleLine = true, label = { Text("习惯名称") })
        },
        confirmButton = {
            TextButton({
                val row = buildJsonObject {
                    put("id", app.id())
                    put("title", title.trim())
                    put("done", JsonArray(emptyList()))
                }
                submit.update("habits", null, row, inline = false) {
                    title = ""
                    adding = false
                }
            }, enabled = title.isNotBlank()) { Text("添加习惯") }
        },
        dismissButton = { TextButton({ adding = false }) { Text("取消") } }
    )
}

@Composable
private fun HabitCard(app: JournalApp, habit: JsonObject, today: LocalDate, reduceMotion: Boolean) {
    val title = habit.field("title")
    val submit = rememberEditorWrite(app, habit.field("id"))
    val done = remember(habit) { habit.completed() }
    val stats = remember(done, today) { habitStats(done, today) }
    val checked = today.toString() in done
    var history by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<String?>(null) }

    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (history) "收起历史" else "完成历史") { history = !history }
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        InkCheck(checked, if (checked) "取消今日打卡" else "今日打卡", solid = true, reduceMotion = reduceMotion) {
            if (!checked && done.size >= 3660) app.message("已达到 3660 天的记录上限")
            else submit.update("habits", habit, habit.toggleDay(today.toString()), inline = false)
        }
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = ink, fontSize = 16.sp)
            Text("本周 ${stats.weekDone}/7 · 累计 ${done.size} 次", color = muted, fontSize = 11.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${stats.streak} 天", color = ink, fontSize = 15.sp)
                Text("连续打卡", Modifier.padding(start = 6.dp), color = muted, fontSize = 10.sp)
            }
            Row {
                today.lastSeven().forEach { date ->
                    val marked = date.toString() in done
                    val current = date == today
                    Column(Modifier.width(16.dp).semantics {
                        contentDescription = "$date " + if (marked) "已打卡" else "未打卡"
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                        val fill by animateFloatAsState(if (marked) 1f else 0f, tween(if (reduceMotion) 0 else 220))
                        Canvas(Modifier.size(14.dp)) {
                            val color = if (current) seal else ink
                            drawCircle(color, fill * (if (current) 2.4.dp.toPx() else 3.2.dp.toPx()))
                            if (!marked || current) drawCircle(if (current) seal else hairline,
                                3.7.dp.toPx(), style = Stroke(.8.dp.toPx()))
                        }
                        Text(date.weekLabel().toString(), fontSize = 9.sp, lineHeight = 13.sp,
                            color = if (current) seal else muted)
                    }
                }
            }
        }
    }
    AnimatedVisibility(
        visible = history,
        enter = expandVertically(tween(if (reduceMotion) 0 else 240), expandFrom = Alignment.Top) + fadeIn(tween(if (reduceMotion) 0 else 180)),
        exit = shrinkVertically(tween(if (reduceMotion) 0 else 180), shrinkTowards = Alignment.Top) + fadeOut(tween(if (reduceMotion) 0 else 120))
    ) {
        Column(Modifier.padding(start = 40.dp, bottom = 6.dp)) {
            Text("完成历史 · 最长 ${stats.best} 天", color = muted, fontSize = 13.sp)
            Text(done.sorted().joinToString("、").ifEmpty { "暂无记录" }, fontSize = 12.sp)
            Row {
                TextButton({ history = false }) { Text("收起历史") }
                TextButton({ rename = title }) { Text("改名") }
                TextButton({ deleting = true }) { Text("删除", color = seal) }
            }
        }
    }
    Rule()
    if (deleting) ConfirmRemoval("删除“$title”及其完成历史？此操作会同步到其他设备。", { deleting = false }) {
        deleting = false
        submit.update("habits", habit, null, inline = false)
    }
    rename?.let { name ->
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text("修改习惯") },
            text = {
                OutlinedTextField(name, { if (it.length <= 60) rename = it },
                    label = { Text("习惯名称") }, singleLine = true)
            },
            confirmButton = {
                TextButton({
                    val updated = JsonObject(habit + ("title" to JsonPrimitive(name.trim())))
                    submit.update("habits", habit, updated, inline = false) { rename = null }
                }, enabled = name.isNotBlank()) { Text("保存") }
            },
            dismissButton = { TextButton({ rename = null }) { Text("取消") } }
        )
    }
}

@Composable
internal fun <T> Choice(label: String, value: T, options: Map<T, String>, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = true }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = muted, fontSize = 14.sp)
            Spacer(Modifier.width(16.dp))
            Text(options[value].orEmpty(), Modifier.weight(1f), color = ink, fontSize = 15.sp)
            Text("▾", color = muted, modifier = Modifier.padding(start = 8.dp))
        }
        Rule()
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = {
                    select(id)
                    expanded = false
                })
            }
        }
    }
}
