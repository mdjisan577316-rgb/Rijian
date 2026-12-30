@file:OptIn(kotlin.time.ExperimentalTime::class)

package cn.rijian.daily.planner

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import kotlin.math.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.rijian.daily.JournalApp
import kotlinx.datetime.*
import kotlinx.serialization.json.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay
import kotlin.time.Clock

private const val TIMER_KEY = "rijian:focus:state"
private const val SETTINGS_KEY = "rijian:focus:settings"
private fun nowMs() = Clock.System.now().toEpochMilliseconds()
private fun minutes(ms: Long) = (ms + MINUTE / 2) / MINUTE
private fun clock(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0) + 999) / 1000
    return (seconds / 60).toString().padStart(2, '0') + ":" + (seconds % 60).toString().padStart(2, '0')
}

@Composable
fun Focus(app: JournalApp, reduceMotion: Boolean = false) {
    // JournalApp 将偏好限定在当前账号。倒计时只持久化状态变化，避免每秒写盘。
    val owner = app.owner
    var timer by remember(app, owner) { mutableStateOf(Timer.decode(app.preference(TIMER_KEY))) }
    var now by remember(app) { mutableStateOf(nowMs()) }
    var retry by remember(app) { mutableStateOf(false) }
    val settings = remember(app) {
        runCatching { Json.parseToJsonElement(app.preference(SETTINGS_KEY) ?: "{}").jsonObject }.getOrNull()
    }
    var focus by remember(app) { mutableStateOf(settings?.field("focusMin")?.toIntOrNull()?.coerceIn(1, 180) ?: 25) }
    var rest by remember(app) { mutableStateOf(settings?.field("breakMin")?.toIntOrNull()?.coerceIn(1, 60) ?: 5) }
    fun saveSettings() {
        val values = buildJsonObject {
            put("focusMin", focus)
            put("breakMin", rest)
        }
        app.tryWrite { app.putPreference(SETTINGS_KEY, values.toString()) }
    }
    fun persist(value: Timer?): Boolean {
        if (owner != app.owner || !app.tryWrite { app.putPreference(TIMER_KEY, value?.encode()) }) return false
        timer = value
        now = nowMs()
        return true
    }
    fun finish(current: Timer, end: Long) {
        if (timer != current || owner != app.owner) return
        val record = current.record(end)
        if (record != null) {
            // 先落库再清状态。若两步之间退出，用本次计时固定的 ID 防止重复结算。
            val saved = app.snapshot.rows("focus").any { it.field("id") == current.id }
            if (!saved && !app.tryWrite { app.edit("focus", record) }) {
                // 手动结束后若写入失败，重试时仍以点击结束的时间为准。
                val stopped = current.copy(stoppedAt = current.stoppedAt ?: end)
                if (!persist(stopped)) timer = stopped
                retry = true
                return
            }
        }
        retry = !persist(null)
        if (retry) return
        app.message(when {
            current.resting -> "休息结束"
            record == null -> "不足 1 分钟，本次未记录"
            else -> "专注已记录"
        })
    }
    val current = timer
    LaunchedEffect(current, retry, owner) {
        if (current == null || retry) return@LaunchedEffect
        if (current.stoppedAt != null) {
            finish(current, current.stoppedAt)
            return@LaunchedEffect
        }
        if (current.startedAt == null) return@LaunchedEffect
        while (timer == current && owner == app.owner) {
            now = nowMs()
            val left = current.plannedMs - current.elapsed(now)
            if (left <= 0) {
                finish(current, now)
                break
            }
            delay(minOf(1000L, left))
        }
    }
    val snapshot = app.snapshot
    val zone = TimeZone.currentSystemDefault()
    val sessions = remember(snapshot, zone) { snapshot.sessions(zone) }
    val today = LocalDate.parse(app.today)
    val habits = remember(snapshot) { snapshot.rows("habits") }
    val count = remember(sessions, today) { sessions.count { it.start.date == today } }
    LazyColumn(contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        item { PlannerTitle(today) }
        if (current == null) {
            item {
                StartControls(snapshot, focus, rest, count, reduceMotion,
                    changeFocus = {
                        focus = it
                        saveSettings()
                    },
                    changeRest = {
                        rest = it
                        saveSettings()
                    }
                ) { resting, subject, task ->
                    if (timer == null) {
                        val length = if (resting) rest else focus
                        persist(Timer(app.id(), resting, subject, task, length * MINUTE, nowMs()))
                    }
                }
            }
        } else {
            item {
                val paused = current.startedAt == null
                val state = when {
                    retry -> "待保存"
                    paused -> "已暂停"
                    current.resting -> "休息中"
                    else -> "专注中"
                }
                val elapsed = current.elapsed(now)
                FocusDial(current.subject, current.plannedMs, elapsed, state, count, reduceMotion) {
                    if (retry) {
                        InkAction("重新保存专注") { finish(current, now) }
                    } else {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            InkAction(if (paused) "继续" else "暂停") {
                                val time = nowMs()
                                if (current.elapsed(time) >= current.plannedMs) finish(current, time)
                                else persist(if (paused) current.resume(time) else current.pause(time))
                            }
                            TextButton({ finish(current, nowMs()) }, Modifier.align(Alignment.CenterEnd).border(.7.dp, hairline, CircleShape)) {
                                Text("结束", color = muted)
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(14.dp)) }
        habitsSection(app, today, habits, reduceMotion)
        item {
            Rule()
            FocusSummary(sessions, today, reduceMotion)
        }
        if (sessions.isNotEmpty()) item { Text("最近专注", Modifier.fillMaxWidth().padding(vertical = 10.dp), fontSize = 17.sp, color = ink) }
        items(sessions.take(6)) { session ->
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(session.subject, color = ink)
                    Text("${session.start.date}  ${session.start.time.toString().take(5)}", fontSize = 12.sp, color = muted)
                }
                Text("${minutes(session.duration)} 分钟", color = muted, fontSize = 14.sp)
            }
            Rule()
        }
    }
}

private fun DrawScope.point(degrees: Float, distance: Float): Offset {
    val angle = degrees * PI / 180
    return center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * distance
}

@Composable
private fun FocusDial(
    subject: String, plan: Long, elapsed: Long, state: String, count: Int, reduceMotion: Boolean,
    controls: @Composable () -> Unit
) {
    val progress by animateFloatAsState((elapsed.toFloat() / plan).coerceIn(0f, 1f),
        animationSpec = tween(if (reduceMotion) 0 else 900, easing = LinearEasing))
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 216.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Rule() }
            Text("今日专注", Modifier.padding(horizontal = 14.dp), fontSize = 12.sp, color = muted, letterSpacing = 2.sp)
            Box(Modifier.weight(1f)) { Rule() }
        }
        Text(subject, Modifier.padding(vertical = 4.dp), textAlign = TextAlign.Center, color = ink, fontSize = 14.sp)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((-6).dp)) {
            Box(Modifier.widthIn(max = 234.dp).fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val radius = size.minDimension * .47f
                    fun wash(r: Float, width: Float) {
                        drawArc(hairline, 119f, 302f, false, center - Offset(r, r),
                            Size(r * 2, r * 2), style = Stroke(width))
                    }
                    wash(radius - 5.dp.toPx(), .6.dp.toPx())
                    wash(radius, 2.dp.toPx())
                    // Short overlapping strokes taper at the bottom and leave a dry edge.
                    for (step in 0 until 150) {
                        val angle = 120f + step * 2f
                        val strength = sin(PI * step / 150).toFloat()
                        val weight = (.35f + strength * (1.2f + sin(step * .13f))).dp.toPx()
                        drawLine(ink.copy(alpha = .22f + strength * .35f), point(angle, radius),
                            point(angle + 2.1f, radius), weight)
                        drawLine(muted.copy(alpha = .23f), point(angle, radius + weight),
                            point(angle + 2f, radius + weight), weight * .7f)
                    }
                }
                Canvas(Modifier.fillMaxSize()) {
                    val radius = size.minDimension * .47f
                    drawArc(ink, -90f, 360f * progress, false, center - Offset(radius, radius),
                        Size(radius * 2, radius * 2), style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
                    val hand = point(-90f + 360f * progress, radius)
                    drawCircle(seal.copy(alpha = .08f), 8.dp.toPx(), hand)
                    drawCircle(seal.copy(alpha = .22f), 5.dp.toPx(), hand)
                    drawCircle(seal, 2.8.dp.toPx(), hand)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val time = clock(plan - elapsed)
                    Text(time, fontSize = if (time.length > 5) 45.sp else 55.sp, lineHeight = 68.sp,
                        color = ink, maxLines = 1)
                    Text(state, color = ink, fontSize = 14.sp, letterSpacing = 4.sp, lineHeight = 24.sp)
                    Text("今日完成 $count 次 · 已计时 ${elapsed / MINUTE} 分钟", color = muted, fontSize = 11.sp)
                }
            }
            controls()
        }
    }
}

@Composable
private fun StartControls(
    snapshot: JsonObject, focus: Int, rest: Int, count: Int, reduceMotion: Boolean,
    changeFocus: (Int) -> Unit, changeRest: (Int) -> Unit,
    start: (Boolean, String, String) -> Unit
) {
    val tasks = remember(snapshot) { snapshot.rows("tasks").sortedBy { it.field("date") + it.field("time") } }
    val labels = remember(tasks) {
        mapOf("" to "自由主题") + tasks.associate { it.field("id") to (it.field("title") + " · " + it.field("date")) }
    }
    var subject by remember { mutableStateOf("") }
    var taskId by remember { mutableStateOf("") }
    val task = tasks.find { it.field("id") == taskId }
    var focusInput by remember { mutableStateOf(focus.toString()) }
    var restInput by remember { mutableStateOf(rest.toString()) }
    val focusValid = (focusInput.toIntOrNull() ?: 0) in 1..180
    val restValid = (restInput.toIntOrNull() ?: 0) in 1..60
    var configuring by remember { mutableStateOf(false) }
    val name = subject.trim().ifBlank { task?.field("title") ?: "自由主题" }
    FocusDial(name, focus * MINUTE, 0L, "待开始", count, reduceMotion) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            InkAction("开始专注", focusValid) {
                start(false, subject.trim().ifBlank { task?.field("title") ?: "专注" }, task?.field("id").orEmpty())
            }
            TextButton({ configuring = true }, Modifier.align(Alignment.CenterEnd).border(.7.dp, hairline, CircleShape)) { Text("设置", color = muted) }
        }
    }
    TextButton({ start(true, "休息", "") }, enabled = restValid) { Text("开始休息 · $rest 分钟", color = muted) }
    if (configuring) AlertDialog(
        onDismissRequest = { configuring = false },
        title = { Text("专注设置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Choice("关联日程", task?.field("id").orEmpty(), labels) { taskId = it }
                OutlinedTextField(subject, { if (it.length <= 60) subject = it }, Modifier.fillMaxWidth(),
                    label = { Text("专注主题") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(focusInput, {
                        focusInput = it
                        it.toIntOrNull()?.takeIf { n -> n in 1..180 }?.let(changeFocus)
                    }, Modifier.weight(1f), label = { Text("专注（分钟）") }, isError = !focusValid,
                        supportingText = { Text("1–180") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(restInput, {
                        restInput = it
                        it.toIntOrNull()?.takeIf { n -> n in 1..60 }?.let(changeRest)
                    }, Modifier.weight(1f), label = { Text("休息（分钟）") }, isError = !restValid,
                        supportingText = { Text("1–60") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            }
        },
        confirmButton = {
            TextButton({ configuring = false }, enabled = focusValid && restValid) { Text("完成") }
        }
    )
}

@Composable
private fun FocusSummary(sessions: List<Session>, today: LocalDate, reduceMotion: Boolean) {
    val totals = remember(sessions) { sessions.groupBy { it.start.date }.mapValues { (_, rows) -> rows.sumOf { it.duration } } }
    val week = today.week()
    val weekSessions = remember(sessions, today) { sessions.filter { it.start.date in week } }
    val days = today.lastSeven()
    val max = days.maxOf { totals[it] ?: 0L }.coerceAtLeast(1L)
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("专注统计", color = ink, fontSize = 17.sp)
        Text("今天 ${minutes(totals[today] ?: 0L)} 分钟 · ${sessions.count { it.start.date == today }} 次")
        Text("本周 ${minutes(weekSessions.sumOf { it.duration })} 分钟 · ${weekSessions.size} 次")
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            days.forEach { day ->
                val duration = totals[day] ?: 0L
                val color = if (day == today) seal else muted
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${minutes(duration)} 分", fontSize = 10.sp, color = color)
                    val height by animateFloatAsState(duration.toFloat() / max, tween(if (reduceMotion) 0 else 320))
                    Box(Modifier.height(48.dp), contentAlignment = Alignment.BottomCenter) {
                        Spacer(Modifier.width(5.dp).fillMaxHeight(height).background(color, CircleShape))
                    }
                    Text(day.toString().takeLast(5), fontSize = 10.sp, color = muted)
                }
            }
        }
    }
}
