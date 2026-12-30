package cn.rijian.daily

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import cn.rijian.daily.resources.Res
import cn.rijian.daily.resources.ink_wash
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.text.style.TextDecoration
import cn.rijian.daily.planner.InkCheck
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import cn.rijian.daily.diary.decodeMood
import cn.rijian.daily.finance.*
import cn.rijian.daily.planner.completed
import cn.rijian.daily.planner.toggleDay
import cn.rijian.daily.records.Records
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate

@Composable
private fun Section(title: String, trailing: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = action),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 17.sp, letterSpacing = 1.sp)
        Spacer(Modifier.width(10.dp))
        HorizontalDivider(Modifier.width(22.dp), color = Rule)
        Spacer(Modifier.weight(1f))
        Text("$trailing   ›", fontSize = 12.sp, color = Secondary)
    }
}

@Composable
internal fun Home(app: JournalApp, reduceMotion: Boolean) {
    val privacy = rememberEditorWrite(app)
    val data = app.snapshot
    val today = app.today
    val date = LocalDate.parse(today)
    val summary = remember(data, today) { daySummary(data, today) }
    val day = summary.bills
    val month = remember(data, today) { Bills(data, period(today, Cycle.MONTH)) }
    val tasks = summary.tasks
    val bills = remember(data) {
        data.rows("bills").sortedByDescending { it.str("date") + it.str("time") }.take(2)
    }
    val mood = data.rows("journal").firstOrNull { it.str("id") == "mood" + today.replace("-", "") }?.let(::decodeMood)
    val clock by produceState(nowTime(), today) {
        while (true) {
            delay(60_000L)
            value = nowTime()
        }
    }
    val greeting = summary.greeting(clock.take(2).toInt(), mood)
    val upcoming = summary.nextArrangement(clock)
    val whenNext = if (upcoming != null) today else date.shiftDay(1).toString()
    val next = upcoming ?: remember(data, whenNext) {
        tasksOn(data, whenNext).firstOrNull { whenNext !in it.completed() }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(12.dp))
            val largeType = LocalDensity.current.fontScale >= 1.25f
            @Composable fun heading(modifier: Modifier) {
                Column(modifier) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("日 笺", fontSize = 39.sp, lineHeight = 54.sp, letterSpacing = 3.sp)
                        Spacer(Modifier.width(12.dp))
                        Seal("笺")
                        if (app.isDemo) Text("演示", Modifier.clickable { app.tab("more") }.padding(8.dp), color = Secondary, fontSize = 11.sp)
                    }
                    Text("记 · 日常收支与待办", fontSize = 11.sp, color = Secondary, letterSpacing = 2.sp)
                }
            }
            @Composable fun calendarLink() {
                Column(Modifier.heightIn(min = 48.dp).clickable { app.open("plan", today) },
                    horizontalAlignment = if (largeType) Alignment.Start else Alignment.End,
                    verticalArrangement = Arrangement.Center) {
                    Text("${date.year}年${date.month.ordinal + 1}月${date.day}日", fontSize = 13.sp)
                    Text("星期" + "一二三四五六日"[date.dayOfWeek.ordinal], fontSize = 12.sp, color = Secondary)
                }
            }
            if (largeType) {
                heading(Modifier.fillMaxWidth())
                calendarLink()
            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                heading(Modifier.weight(1f))
                calendarLink()
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { app.open("mood", today) },
                verticalAlignment = Alignment.CenterVertically) {
                Text(greeting,
                    color = Secondary, modifier = Modifier.weight(1f), fontSize = 13.sp)
                Text((mood?.description ?: "心情") + "  ›", Modifier.widthIn(max = 108.dp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = Secondary)
            }
            if (app.weatherTestBuild) cn.rijian.daily.weather.HomeWeather(app)
            Waves(Modifier.size(110.dp, 16.dp))
            Section("每日回顾", "查看") { app.open("review", today) }
            if (next != null) {
                val time = next.str("time")
                val label = when {
                    whenNext != today -> "明日安排"
                    time.isBlank() -> "今日安排"
                    time < clock -> "未勾选"
                    else -> "接下来"
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { app.open("plan", whenNext) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("$label  $time", color = Secondary, fontSize = 13.sp)
                    Text(next.str("title"), Modifier.weight(1f).padding(horizontal = 10.dp), fontSize = 15.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("›", color = Secondary)
                }
            }
            HorizontalDivider(color = Rule)
            val balance = money(month.income - month.expense, data.masked)
            val stacked = LocalDensity.current.fontScale >= 1.25f ||
                listOf(balance, money(day.expense, data.masked), money(day.income, data.masked)).any { it.length >= 9 }
            Section("今日收支", if (stacked) "账本" else "本月结余  $balance") { app.open("ledger") }
            val toggle = Modifier.fillMaxWidth().clickable(onClickLabel = if (data.masked) "显示金额" else "隐藏金额") {
                privacy.run(inline = false) { app.writeHidden(!data.masked) }
            }
            if (stacked) Column(toggle) {
                Text("支出", fontSize = 12.sp, color = Secondary)
                MoneyLine(money(day.expense, data.masked), size = 22.sp)
                Text("收入", fontSize = 12.sp, color = Secondary)
                MoneyLine(money(day.income, data.masked), size = 18.sp)
                MoneyLine("本月结余  $balance", color = Secondary, size = 13.sp)
            } else Row(toggle, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1.7f)) {
                    Text("支出", fontSize = 12.sp, color = Secondary)
                    val amount = money(day.expense, data.masked)
                    Text(amount, fontSize = when { amount.length > 10 -> 23.sp; amount.length > 7 -> 32.sp; else -> 43.sp },
                        lineHeight = 58.sp)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text("收入", fontSize = 12.sp, color = Secondary)
                    Text(money(day.income, data.masked), fontSize = 20.sp, lineHeight = 32.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("今日共 ${day.entries.size} 笔记录", color = Secondary, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                if (!data.masked && bills.isNotEmpty()) {
                    val values = remember(data, date) {
                        val week = Bills(data, Period(date.shiftDay(-6).toString(), today))
                        List(7) { i ->
                            week.filtered("out", null, date.shiftDay(i - 6).toString()).sumOf { it.number("amount") }
                        }
                    }
                    Text("近七日支出", color = Secondary, fontSize = 10.sp)
                    WeekTrend(values, reduceMotion)
                }
            }
            Spacer(Modifier.height(6.dp))
            Section("近期账单", "全部") { app.open("ledger") }
            if (bills.isEmpty()) EmptyLine("还没有账单", "记一笔") { app.open("ledger", today, mode = "new") }
            bills.forEach { row ->
                val income = row.str("type") == "in"
                Row(Modifier.fillMaxWidth().clickable { app.open("ledger", row.str("date"), row.str("id")) }
                    .padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Emblem(row.str("category"))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.billPreview(data.masked), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text((if (data.masked || row.str("note").isBlank()) "" else row.str("category") + "   ") + (if (today == row.str("date")) "" else row.str("date").takeLast(5) + " ") +
                            row.str("time"), color = Secondary, fontSize = 11.sp)
                    }
                    Text((if (income) "+ " else "− ") + money(row.number("amount"), data.masked),
                        color = if (income) Color(0xFF43604A) else Ink, fontSize = 16.sp)
                }
                HorizontalDivider(color = Rule, thickness = .5.dp)
            }
            Spacer(Modifier.height(4.dp))
            Section("今日待办", "${summary.doneCount} / ${tasks.size} 已勾选") { app.open("plan", today) }
            if (tasks.isEmpty()) EmptyLine("今天暂无安排", "添加安排") { app.open("plan", today, mode = "new") }
            tasks.forEach { task ->
                val done = today in task.completed()
                val action = rememberEditorWrite(app, task.str("id"))
                val toggle = { action.update("tasks", task, task.toggleDay(today), inline = false) }
                Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
                    InkCheck(done, task.str("title"), true, reduceMotion, toggle)
                    Text(task.str("title"), Modifier.weight(1f), color = if (done) Secondary else Ink,
                        textDecoration = if (done) TextDecoration.LineThrough else null)
                    Text(task.str("time"), fontSize = 12.sp, color = Secondary)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            val scale = LocalDensity.current.fontScale
            val icons = maxWidth >= 340.dp && scale <= 1.1f
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("写一句" to "notes", "快速记账" to "ledger", "添加安排" to "plan").forEach { (title, route) ->
                    val primary = route == "notes"
                    val shape = RoundedCornerShape(10.dp)
                    Row(Modifier.weight(1f).heightIn(min = 50.dp).clip(shape).background(if (primary) Ink else Color.Transparent)
                        .border(.7.dp, Secondary, shape).clickable { app.open(route, app.today, mode = "new") },
                        Arrangement.Center, Alignment.CenterVertically) {
                        val color = if (primary) Paper else Ink
                        if (icons) Glyph(route, Modifier.size(19.dp), color)
                        Text(title, Modifier.padding(start = if (icons) 6.dp else 0.dp), color,
                            fontSize = if (scale >= 1.25f) 14.sp else 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLine(title: String, action: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).clickable(onClick = click),
        Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, color = Secondary)
        Text("＋ $action")
    }
    HorizontalDivider(color = Rule)
}

@Composable
internal fun More(app: JournalApp, android: Boolean) {
    val profile = app.snapshot.rows("journal").associateBy { it.str("id") }
    Box(Modifier.fillMaxSize()) {
        Image(painterResource(Res.drawable.ink_wash), null,
            Modifier.align(Alignment.TopEnd).offset(54.dp, (-42).dp).size(190.dp).alpha(.075f))
        SettingsList(app, android, profile)
    }
}

@Composable
private fun SettingsList(app: JournalApp, android: Boolean, profile: Map<String, kotlinx.serialization.json.JsonObject>) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text("设置", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().clickable { app.open(if (app.isDemo) "notes" else "account") }.padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val avatar = profile["avatar"]?.str("image")
            val size = Modifier.size(60.dp).clip(CircleShape)
            if (avatar.isNullOrBlank()) MoonLake(size) else Photo(avatar, size)
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(profile["nickname"]?.str("text")?.takeIf { it.isNotBlank() } ?: "我的日笺", fontSize = 20.sp)
                Text(if (app.isDemo) "演示账本 · 仅本次体验" else if (app.owner == "local") "仅本机" else "云端账号", color = Secondary)
            }
            Text("›")
        }
        val entries = linkedMapOf("focus" to "专注", "habits" to "习惯", "budget" to "预算",
            "review" to "每日回顾", "ai" to "AI 助手", "account" to "云端同步与外部 API 令牌",
            "backup" to "导出完整备份", "restore" to "从备份恢复")
        if (app.isDemo) entries.keys.removeAll(setOf("account", "backup", "restore"))
        if (app.owner == "local") app.switchDemo?.let { switch ->
            Row(Modifier.fillMaxWidth().clickable { switch(!app.isDemo) }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (app.isDemo) "清除演示并返回我的账本" else "体验演示账本", Modifier.weight(1f), color = Cinnabar)
                Text("›", color = Cinnabar)
            }
            HorizontalDivider(color = Rule)
        }
        app.buildLabel?.let { Text(it, color = Secondary, fontSize = 12.sp) }
        if (android) entries.putAll(mapOf("payments" to "自动记账", "reminders" to "提醒与权限", "updates" to "检查更新"))
        entries.forEach { (route, label) ->
            if (route in listOf("focus", "account", "payments")) Text(
                when (route) { "focus" -> "日常"; "account" -> "数据与同步"; else -> "设备" },
                Modifier.padding(top = 22.dp, bottom = 6.dp), fontSize = 12.sp, color = Secondary)
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable {
                when (route) {
                    "backup" -> runCatching { app.host.exportBackup(Records.backup(app.snapshot)) }
                        .onFailure { app.message("导出失败，请检查图片是否已同步") }
                    "restore" -> app.importFile()
                    else -> app.open(route)
                }
            }, verticalAlignment = Alignment.CenterVertically) {
                Glyph(route, Modifier.size(21.dp), Secondary)
                Text(label, Modifier.weight(1f).padding(horizontal = 16.dp), fontSize = 16.sp)
                Text("›", color = Secondary)
            }
            HorizontalDivider(color = Rule, thickness = .5.dp)
        }
        if (app.weatherTestBuild) cn.rijian.daily.weather.WeatherSettings(app)
        Spacer(Modifier.height(32.dp))
        Column(Modifier.align(Alignment.CenterHorizontally), horizontalAlignment = Alignment.CenterHorizontally) {
            Waves(Modifier.size(98.dp, 14.dp))
            Spacer(Modifier.height(10.dp))
            Seal("日\n笺")
        }
    }
}
