package cn.rijian.daily.finance

import cn.rijian.daily.diary.validDate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import cn.rijian.daily.JournalApp
import cn.rijian.daily.rememberEditorWrite
import cn.rijian.daily.planner.validTime
import kotlinx.serialization.json.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import cn.rijian.daily.UpgradeSource

@Composable
internal fun Field(
    label: String, value: String, error: String? = null, enabled: Boolean = true,
    focusOnError: Int = 0, change: (String) -> Unit
) {
    val focus = remember { FocusRequester() }
    OutlinedTextField(value, change, Modifier.fillMaxWidth().focusRequester(focus), enabled = enabled,
        label = { Text(label) }, singleLine = true, isError = error != null,
        supportingText = if (error == null) null else ({ Text(error) }))
    LaunchedEffect(focusOnError) {
        if (focusOnError > 0 && enabled && error != null) focus.requestFocus()
    }
}

@Composable
internal fun Confirm(title: String, cancel: () -> Unit, write: FinanceWrite? = null, accept: () -> Unit) {
    val enabled = write?.busy != true
    AlertDialog(onDismissRequest = { if (enabled) cancel() }, title = {
        Column {
            Text(title)
            write?.error?.let { Caption(it, color = Seal) }
        }
    },
        dismissButton = { TextButton(cancel, enabled = enabled) { Text("取消") } },
        confirmButton = { TextButton(accept, enabled = enabled) { Text("确认") } })
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0x80FFFCF6), RoundedCornerShape(9.dp)).padding(horizontal = 13.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
}

@Composable
private fun Amount(
    label: String, value: Long, previous: Long, cycle: Cycle, hidden: Boolean, modifier: Modifier = Modifier,
    footer: @Composable () -> Unit = {}
) {
    val text = money(value, hidden)
    Column(modifier) {
        Text(label, color = Muted, fontSize = 14.sp)
        MoneyLine(text, size = when {
            text.length > 12 -> 16.sp
            text.length > 9 -> 21.sp
            else -> 29.sp
        })
        if (!hidden) {
            val delta = value - previous
            val arrow = when {
                previous == 0L || delta == 0L -> ""
                delta > 0 -> "↑ "
                else -> "↓ "
            }
            Caption((if (cycle == Cycle.DAY) "较昨日" else "较上" + cycle.label) + "  " +
                arrow + percent(kotlin.math.abs(delta), previous))
        }
        footer()
    }
}

@Composable
fun Ledger(app: JournalApp) {
    val requestedMode = app.mode.takeIf { app.route == "ledger" }
    val requestedRecordId = app.recordId.takeIf { app.route == "ledger" }
    val requestedRouteDate = app.routeDate.takeIf { app.route == "ledger" }
    val db = app.snapshot
    val requested = requestedRouteDate?.takeIf(::validDate)
    val target = db.rows("bills").firstOrNull { it.str("id") == requestedRecordId }
    val initial = remember(requestedRecordId, requested) { target?.str("date") ?: requested ?: app.today }
    var month by remember(initial, requestedMode) { mutableStateOf(initial.take(7)) }
    var cycle by remember(initial, requestedMode) { mutableStateOf(ledgerCycle(requestedMode)) }
    val monthly = cycle == Cycle.MONTH
    val range = period(if (monthly) "$month-01" else initial, cycle)
    var day by remember(requested, requestedMode) {
        mutableStateOf(requested?.takeIf { monthly && requestedMode != "month" && it.startsWith(month) })
    }
    var editing by remember(requestedRecordId, requestedMode, requested) { mutableStateOf(target != null || requestedMode == "new") }
    var selected by remember(requestedRecordId, requestedMode, requested) { mutableStateOf(target) }
    val bills = remember(db, range) { Bills(db, range) }
    var filter by remember(requested, requestedMode) { mutableStateOf("all") }
    var direction by remember(requested, requestedMode) { mutableStateOf("out") }
    var category by remember(range, requestedMode) { mutableStateOf<String?>(null) }
    val hidden = db.masked
    val privacy = rememberEditorWrite(app)
    var search by remember(range, requestedMode, hidden) { mutableStateOf("") }
    val visible = remember(bills, filter, category, day, search, hidden) {
        val query = search.trim()
        bills.filtered(filter, category, day).filter { it.matchesBill(query, hidden) }.groupBy { it.str("date") }
    }
    val defaultDate = if (!monthly) initial else day ?: app.today.takeIf { it.startsWith(month) } ?: "$month-01"
    val previous = remember(db, range) { Bills(db, range.previous(cycle)) }
    val budget = remember(db, month, monthly, app.today) { if (monthly) MonthlyBudget(db, month, app.today) else null }
    val large = LocalDensity.current.fontScale >= 1.25f
    val stacked = large || listOf(bills.expense, bills.income, bills.balance).any { money(it, hidden).length >= 9 }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            val actions: @Composable RowScope.() -> Unit = {
                Action("回顾") { app.open("review", defaultDate, mode = if (monthly) null else cycle.name.lowercase()) }
                if (app.host is UpgradeSource) Action("支付") { app.open("payments") }
                Action("＋记一笔") {
                    selected = null
                    editing = true
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Emblem("账本")
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("账本", color = Ink, fontSize = 26.sp)
                    if (monthly && !large) Caption(monthLabel(month) + "  ·  共 " +
                        month.monthStart().shiftMonth(1).shiftDay(-1).toString().takeLast(2) + " 天")
                }
                if (!large) actions()
            }
            if (large) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = actions)
        }
        item {
            Panel {
                if (!monthly) {
                    Caption(if (cycle == Cycle.DAY) range.from else "${range.from} — ${range.to}", color = Ink)
                }
                if (large && monthly) {
                    Action(if (hidden) "显示金额" else "隐藏金额") { privacy.run(inline = false) { app.writeHidden(!hidden) } }
                    MonthPicker(month, app.today) { month = it; day = null }
                } else Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Action(if (hidden) "显示金额" else "隐藏金额") { privacy.run(inline = false) { app.writeHidden(!hidden) } }
                    if (!monthly) Action("查看整月") { cycle = Cycle.MONTH }
                    else MonthPicker(month, app.today) {
                        month = it
                        day = null
                    }
                }
                if (hidden) Caption("首页和账本已隐藏金额与备注，仅按分类搜索。编辑时单独显示。")
                HorizontalDivider(color = Rule)
                val balanceColor = if (hidden) Muted else if (bills.balance >= 0) Jade else Seal
                if (stacked) {
                    Amount("支出", bills.expense, previous.expense, cycle, hidden)
                    HorizontalDivider(color = Rule)
                    Amount("收入", bills.income, previous.income, cycle, hidden)
                    MoneyLine("结余   " + money(bills.balance, hidden), color = balanceColor, size = 14.sp)
                } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Amount("支出", bills.expense, previous.expense, cycle, hidden, Modifier.weight(1f))
                    VerticalDivider(Modifier.padding(horizontal = 9.dp), color = Rule)
                    Amount("收入", bills.income, previous.income, cycle, hidden, Modifier.weight(1f)) {
                        Caption("结余   " + money(bills.balance, hidden), color = balanceColor)
                    }
                }
            }
        }
        if (monthly && !hidden) item { Panel { Trend(db, defaultDate, direction) } }
        if (budget != null) item {
            val total = budget.total
            Box(Modifier.clickable { app.open("budget", defaultDate) }) {
                Panel {
                    val longBudget = !hidden && total.limit > 0 && (stacked || money(total.limit, false).length >= 10)
                    Heading("本月预算", "BUDGET") {
                        if (longBudget) Caption("查看预算  ›", color = Ink)
                        else
                        Caption(if (total.limit > 0) money(total.used, hidden) + " / " + money(total.limit, hidden) + "  ›"
                            else "设置预算  ›", color = Ink)
                    }
                    if (total.limit > 0 && !hidden) {
                        if (longBudget) {
                            MoneyLine("已用 " + money(total.used, false))
                            MoneyLine("上限 " + money(total.limit, false))
                        }
                        Gauge(total.progress, if (total.over) Seal else Ink, true)
                        val remaining = if (total.over) "超支 " + money(-total.remaining, false)
                            else "剩余 " + money(total.remaining, false)
                        val color = if (total.over) Seal else Muted
                        if (longBudget) MoneyLine(remaining, color = color, size = 13.sp)
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            if (!longBudget) Caption(remaining, color = color)
                            Caption("已用 " + percent(total.used, total.limit))
                            if (budget.remainingDays > 0) Caption("还剩 ${budget.remainingDays} 天")
                        }
                    }
                }
            }
        }
        item {
            Panel {
                Heading("分类统计", "CATEGORIES") {
                    Choice(directions, direction) {
                        direction = it
                        if (filter != "all") filter = it
                        category = null
                    }
                }
                Categories(bills, direction, hidden, category) {
                    category = if (category == it) null else it
                    filter = direction
                }
            }
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth().background(Wash, RoundedCornerShape(5.dp)).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.padding(end = 9.dp).size(16.dp)) {
                        val radius = size.width * .34f
                        val lens = Offset(radius + 1.dp.toPx(), radius + 1.dp.toPx())
                        drawCircle(Muted, radius, lens, style = Stroke(1.2.dp.toPx()))
                        drawLine(Muted, lens + Offset(radius * .71f, radius * .71f),
                            Offset(size.width, size.height), 1.2.dp.toPx())
                    }
                    BasicTextField(search, { search = it }, Modifier.weight(1f), singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Ink),
                        decorationBox = { inner ->
                            Box {
                                if (search.isEmpty()) Caption(if (hidden) "搜索分类" else "搜索备注、分类或金额")
                                inner()
                            }
                        })
                    if (search.isNotEmpty()) Text("清空", Modifier.clickable { search = "" }, Muted, fontSize = 13.sp)
                }
                Heading("账单流水", "RECENT") {
                    Choice(mapOf("all" to "全部") + directions, filter) {
                        filter = it
                        if (it != "all") direction = it
                        category = null
                    }
                }
                val counts = remember(visible) { subtotals(visible.values.flatten()) }
                Caption(counts.joinToString(" · ") { directions.getValue(it.type) + " ${it.count} 笔" }.ifEmpty { "共 0 笔" })
                if (category != null || day != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    if (category != null) Action("$category ×") { category = null }
                    if (day != null) Action("$day ×") { day = null }
                }
                if (visible.isEmpty()) Caption(if (bills.entries.isEmpty()) "还没有账单" else "没有符合条件的账单")
            }
        }
        visible.forEach { (date, rows) ->
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
                    Caption(if (date == app.today) "今天   $date" else date, color = Ink)
                    val sums = remember(rows) { subtotals(rows) }
                    sums.forEach { sum ->
                        MoneyLine(sum.label(hidden), Modifier.align(Alignment.End), color = Muted, size = 13.sp)
                    }
                }
            }
            items(rows, key = { it.str("id") }) { bill ->
                Row(Modifier.fillMaxWidth().background(Color(0x66FFFCF6)).clickable {
                    selected = bill
                    editing = true
                }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val name = bill.str("category")
                    val income = bill.str("type") == "in"
                    Emblem(name)
                    Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                        Text(bill.billPreview(hidden), color = Ink, fontSize = 15.sp)
                        Caption(bill.str("time") + "    " + name)
                        if (stacked) MoneyLine((if (income) "＋ " else "− ") + money(bill.number("amount"), hidden),
                            color = if (income) Jade else Ink, size = 15.sp)
                    }
                    if (!stacked) Text((if (income) "＋ " else "− ") + money(bill.number("amount"), hidden),
                        color = if (income) Jade else Ink, fontSize = 16.sp)
                }
            }
        }
    }
    var reveal by remember(editing, hidden, selected) { mutableStateOf(false) }
    if (editing && hidden && selected != null && !reveal) {
        Confirm("仅在编辑时显示这笔账单的金额和备注？", { editing = false }) { reveal = true }
    } else if (editing) BillEditor(app, selected, defaultDate, { editing = false }) { date ->
        if (date !in range) cycle = Cycle.MONTH
        month = date.take(7)
        day = null
        filter = "all"
        category = null
        search = ""
        editing = false
    }
}

@Composable
private fun BillEditor(app: JournalApp, old: JsonObject?, initial: String, close: () -> Unit, saved: (String) -> Unit) {
    var type by remember { mutableStateOf(old?.str("type") ?: "out") }
    val choices = remember {
        mutableStateMapOf("out" to "餐饮", "in" to "工资").apply {
            if (old != null) this[type] = old.str("category")
        }
    }
    var date by remember { mutableStateOf(old?.str("date") ?: initial) }
    var time by remember { mutableStateOf(old?.str("time").orEmpty().ifBlank { nowTime() }) }
    var amount by remember { mutableStateOf(old?.let { decimal(it.number("amount")) }.orEmpty()) }
    var note by remember { mutableStateOf(old?.str("note").orEmpty()) }
    val id = remember { old?.str("id") ?: app.id() }
    val write = rememberFinanceWrite(app)
    val enabled = !write.busy
    var attempt by remember { mutableIntStateOf(0) }
    var focusField by remember { mutableStateOf("") }
    val amountError = if (attempt > 0 && cents(amount) == null) "请输入正金额，最多 8 位整数、2 位小数" else null
    val dateError = if (attempt > 0 && !validDate(date)) "请输入有效日期" else null
    val timeError = if (attempt > 0 && !validTime.matches(time)) "请输入有效时间" else null
    var removing by remember { mutableStateOf(false) }
    AlertDialog(modifier = Modifier.imePadding(), onDismissRequest = { if (!write.busy) close() }, title = {
        Column {
            Text(if (old == null) "记一笔" else "编辑账单")
            write.error?.let { Caption(it, color = Seal) }
        }
    },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Choice(directions, type, enabled) { type = it; write.clearError() }
                Field("金额（元）", amount, amountError, enabled, if (focusField == "amount") attempt else 0) {
                    amount = it
                    write.clearError()
                }
                val options = if (type == "out") expenses else incomes
                Choice(options.associateWith { it }, choices.getValue(type), enabled) {
                    choices[type] = it
                    write.clearError()
                }
                Field("日期 yyyy-MM-dd", date, dateError, enabled, if (focusField == "date") attempt else 0) {
                    date = it
                    write.clearError()
                }
                Field("时间 HH:mm", time, timeError, enabled, if (focusField == "time") attempt else 0) {
                    time = it
                    write.clearError()
                }
                Field("备注（选填）", note, enabled = enabled) {
                    if (it.length <= 80) note = it
                    write.clearError()
                }
                if (old != null) TextButton({ write.clearError(); removing = true }, enabled = enabled) { Text("删除账单") }
            }
        },
        dismissButton = { TextButton(close, enabled = enabled) { Text("取消") } },
        confirmButton = {
            TextButton({
                val value = cents(amount)
                if (value == null || !validDate(date) || !validTime.matches(time)) {
                    focusField = when {
                        value == null -> "amount"
                        !validDate(date) -> "date"
                        else -> "time"
                    }
                    attempt++
                } else {
                    val row = buildJsonObject {
                        put("id", id)
                        put("date", date)
                        put("time", time)
                        put("type", type)
                        put("category", choices.getValue(type))
                        put("amount", value)
                        put("note", note.trim())
                    }
                    write.submit("bills", old, row) { saved(row.str("date")) }
                }
            }, enabled = enabled) { Text(if (enabled) "保存" else "保存中…") }
        })
    if (removing && old != null) Confirm("删除这笔账单？", { removing = false; write.clearError() }, write) {
        write.submit("bills", old, null, close)
    }
}
