package cn.rijian.daily.assistant

import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.rijian.daily.DemoHost
import cn.rijian.daily.JournalApp
import cn.rijian.daily.daySummary
import cn.rijian.daily.diary.validDate
import cn.rijian.daily.finance.Cycle
import cn.rijian.daily.finance.Report
import cn.rijian.daily.finance.cents
import cn.rijian.daily.finance.masked
import cn.rijian.daily.finance.money
import cn.rijian.daily.finance.nowTime
import cn.rijian.daily.finance.period
import cn.rijian.daily.tasksOn
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.*
import kotlin.math.roundToLong

private const val sample = "午餐吃了沙县小吃，和同事平摊，我付了 32 元。"

private fun summary(app: JournalApp, cycle: Cycle, date: String): String {
    val range = period(date, cycle)
    val db = app.snapshot
    val report = Report(db, range)
    val bills = report.bills
    val dates = if (range.from == range.to) range.from else "${range.from} 至 ${range.to}"
    return buildString {
        appendLine("$dates · 本地回顾")
        when {
            db.masked -> appendLine("收支已遮挡。")
            bills.entries.isEmpty() -> appendLine("暂无收支记录。")
            else -> {
                appendLine("支出 ${money(bills.expense, false)}，收入 ${money(bills.income, false)}。")
                bills.groups("out").firstOrNull()?.let { (category, amount) ->
                    appendLine("支出最多的是${category}，共 ${money(amount, false)}。")
                }
            }
        }
        if (cycle == Cycle.DAY) {
            val day = daySummary(db, date, report)
            appendLine(if (day.tasks.isEmpty()) "当日未记录日程。" else "日程共 ${day.tasks.size} 项，已勾选 ${day.doneCount} 项。")
            val tomorrow = LocalDate.parse(app.today).plus(1, DateTimeUnit.DAY).toString()
            val count = tasksOn(db, tomorrow).size
            appendLine(if (count == 0) "明日（$tomorrow）暂无日程记录。" else "明日（$tomorrow）已有 $count 项安排。")
        } else {
            appendLine("已勾选 ${report.tasksDone} 项日程。")
        }
        append("习惯打卡 ${report.habitDays} 次，日记 ${report.notes.size} 篇。")
        append(if (report.focusCount == 0) "暂无专注记录。" else "专注 ${(report.focusMs / 60000.0).roundToLong()} 分钟。")
    }
}

internal fun demoExpense(text: String, date: String): Proposal? {
    if (listOf("-", "收入", "编号", "订单号", "不要记", "别记", "不记").any { it in text }) return null
    val number = Regex("""[0-9.]+""").findAll(text).singleOrNull() ?: return null
    // Never interpret embedded identifiers such as qa77xyz as amounts.
    val before = text.getOrNull(number.range.first - 1)
    val after = text.getOrNull(number.range.last + 1)
    if (listOf(before, after).any { it != null && (it in 'a'..'z' || it in 'A'..'Z' || it == '_') }) return null
    val amount = cents(number.value) ?: return null
    if (text.trim() == number.value) return null
    val category = when {
        listOf("午餐", "晚餐", "早餐", "饭", "吃", "餐饮").any { it in text } -> "餐饮"
        listOf("地铁", "公交", "打车", "交通", "taxi").any { text.contains(it, ignoreCase = true) } -> "交通"
        listOf("咖啡", "奶茶", "饮品").any { it in text } -> "饮品"
        else -> "其他"
    }
    val args = buildJsonObject {
        put("type", "out")
        put("category", category)
        put("amountCents", amount)
        val note = text.removeRange(number.range).trim().removeSuffix("元").trimEnd('¥', '￥', ' ')
        put("note", if (text == sample) "沙县小吃 · 与同事午餐 AA" else note)
    }
    return proposal("create_expense", args.toString(), date, nowTime())
}

internal fun Proposal.demoPrompt() = "建议记为" + fields.string("category") +
    "支出 " + money(fields.getValue("amount").jsonPrimitive.long, false) + "，请核对后确认。"

private class DemoThread {
    var messages by mutableStateOf(emptyList<JsonObject>())
    var pending by mutableStateOf<Confirmation?>(null)
    var proposalIndex by mutableIntStateOf(-1)
    val title get() = messages.firstOrNull()?.string("content")?.take(24) ?: "新对话"

    fun reply(app: JournalApp, text: String, date: String = app.today, cycle: Cycle? = null) {
        val review = cycle ?: when {
            "本月" in text -> Cycle.MONTH
            "本周" in text -> Cycle.WEEK
            "回顾" in text || "摘要" in text -> Cycle.DAY
            else -> null
        }
        val previous = pending
        val answer = when {
            review != null -> summary(app, review, date)
            pending != null -> "请先确认或忽略这笔支出，再记下一笔。"
            else -> {
                pending = demoExpense(text, app.today)?.let { Confirmation(app, it) }
                pending?.draft?.demoPrompt() ?: "请说明用途和金额，如「地铁 12.34 元」，也可以查看本地回顾。"
            }
        }
        val appended = messages + stamped("user", text) + stamped("assistant", answer)
        messages = appended.takeLast(80)
        proposalIndex = if (previous == null && pending != null) messages.lastIndex
            else proposalIndex - (appended.size - messages.size)
    }

    suspend fun finish(card: Confirmation) {
        if (pending !== card) return
        val approved = try {
            card.awaitCommit()
        } catch (_: ProviderError) {
            pending = null
            messages = messages + stamped("local", "记录已变更，请在演示账本中核对")
            return
        }
        val result = if (approved == null) "已忽略这笔支出" else "已记入演示账本\n${approved.receipt()}"
        val rows = messages.toMutableList()
        if (proposalIndex in rows.indices) {
            val details = approved?.let { "建议记录  " + it.receipt() } ?: "这笔建议已忽略。"
            rows[proposalIndex] = JsonObject(rows[proposalIndex] + ("content" to JsonPrimitive(details)))
        }
        messages = (rows + stamped("local", result)).takeLast(80)
        pending = null
        proposalIndex = -1
    }
}

@Composable
internal fun DemoChat(app: JournalApp, reduceMotion: Boolean) {
    val session = app.host as DemoHost
    var threads by remember(session, app.generation) {
        val previous = session.chatHistory.map { rows -> DemoThread().apply { messages = rows } }
        val cycle = Cycle.entries.find { it.name.lowercase() == app.mode }
        val date = app.routeDate?.takeIf(::validDate) ?: app.today
        val initial = DemoThread()
        if (cycle != null) initial.reply(app, "查看 $date 的${cycle.label}回顾", date, cycle)
        mutableStateOf(when {
            cycle != null -> previous.takeLast(19) + initial
            previous.isEmpty() -> listOf(initial)
            else -> previous
        })
    }
    val epoch = app.generation
    DisposableEffect(session, epoch) {
        onDispose {
            if (epoch == app.generation) session.chatHistory = threads.map { thread ->
                if (thread.pending == null) thread.messages
                else (thread.messages + stamped("local", "确认已中断，请先核对演示账本。")).takeLast(80)
            }
        }
    }
    val chat = threads.last()
    val messages = chat.messages
    val card = chat.pending
    LaunchedEffect(chat, card) { if (card != null) chat.finish(card) }
    var history by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var input by remember(chat) { mutableStateOf("") }
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        AssistantHeader(app::back, "离线演示", card?.saving == true, messages.isNotEmpty(),
            history = { history = true }, settings = null,
            newChat = { threads = threads.takeLast(19) + DemoThread() }, delete = { delete = true })
        val list = rememberLazyListState()
        LaunchedEffect(chat, messages) {
            if (messages.isNotEmpty()) {
                val last = if (card != null) messages.size else messages.lastIndex
                if (reduceMotion || messages.size <= 2) list.scrollToItem(last)
                else list.animateScrollToItem(last)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (messages.isEmpty()) item { AssistantReply("想记一笔支出，还是回顾今天的记录？") }
            itemsIndexed(messages) { index, row ->
                Column(if (reduceMotion) Modifier else Modifier.animateItem(fadeInSpec = tween(160))) {
                    if (card != null && index == chat.proposalIndex) AssistantReply(card.draft.demoPrompt())
                    else ChatMessage(row, messages.getOrNull(index - 1), app.today)
                }
            }
            if (card != null) item {
                ProposalCard(card, reduceMotion)
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val prompts = listOf("本月支出", "今日回顾", "本周回顾")
            for (prompt in prompts) {
                OutlinedButton({ focus.clearFocus(); chat.reply(app, prompt) }, border = BorderStroke(1.dp, Rule)) {
                    Text(prompt, color = Ink, fontSize = 13.sp)
                }
            }
            if (card == null) OutlinedButton({ chat.reply(app, sample) }, border = BorderStroke(1.dp, Rule)) {
                Text("示例记账", color = Ink, fontSize = 13.sp)
            }
        }
        Composer(input, false, 0, input.isNotBlank(), update = { input = it.take(80) }, authorize = null) {
            focus.clearFocus()
            chat.reply(app, input.trim())
            input = ""
        }
    }
    if (history) AlertDialog(onDismissRequest = { history = false }, title = { Text("本次演示对话") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (thread in threads.asReversed()) {
                    TextButton({ threads = threads - thread + thread; history = false }) { Text(thread.title) }
                }
            }
        }, confirmButton = { TextButton({ history = false }) { Text("关闭") } })
    if (delete) Confirm("删除当前对话？", chat.title, "删除", { delete = false }) {
        threads = threads.dropLast(1).ifEmpty { listOf(DemoThread()) }
        delete = false
    }
}
