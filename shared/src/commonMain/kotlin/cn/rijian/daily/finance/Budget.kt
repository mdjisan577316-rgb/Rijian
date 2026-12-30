package cn.rijian.daily.finance

import cn.rijian.daily.diary.validDate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import cn.rijian.daily.JournalApp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.daysUntil
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToLong

@Composable
fun Budget(app: JournalApp) {
    val db = app.snapshot
    var month by remember(app.routeDate) { mutableStateOf((app.routeDate?.takeIf(::validDate) ?: app.today).take(7)) }
    val facts = remember(db, month, app.today) { MonthlyBudget(db, month, app.today) }
    var clear by remember(month) { mutableStateOf<JsonObject?>(null) }
    val hidden = db.masked
    // Hold the exact version the user opened, even when cloud sync updates this month.
    var editing by remember(month) { mutableStateOf<MonthlyBudget?>(null) }
    val large = LocalDensity.current.fontScale >= 1.25f
    val total = facts.total
    val first = month.monthStart()
    val days = first.daysUntil(first.shiftMonth(1))
    val elapsed = when {
        month < app.today.take(7) -> days
        month > app.today.take(7) -> 0
        else -> days - facts.remainingDays + 1
    }
    val monthNumber = month.takeLast(2).toInt()
    val categories = facts.categories.filterValues { it.used > 0 || it.limit > 0 }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column {
                Text("预算", color = Ink, fontSize = 28.sp, lineHeight = 36.sp)
                Text("BUDGET", color = Muted, fontSize = 11.sp, letterSpacing = 2.sp)
            }
            MonthPicker(month, app.today) { month = it }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Caption("本月总预算")
            Caption("${monthNumber}月1日 — ${monthNumber}月${days}日")
        }
        val amount = if (total.limit > 0) money(total.limit, hidden).removeSuffix(".00") else "未设置"
        MoneyLine(amount, Modifier.clickable(enabled = !hidden) { editing = facts }, size = when {
            total.limit == 0L -> 34.sp
            large && amount.length > 8 -> 21.sp
            large -> 31.sp
            amount.length > 11 -> 32.sp
            amount.length > 8 -> 41.sp
            else -> 61.sp
        })
        MoneyLine("已用 " + money(total.used, hidden))
        if (total.limit > 0) {
            val over = total.over && !hidden
            MoneyLine(if (over) "超支 " + money(-total.remaining, false) else "剩余 " + money(total.remaining, hidden),
                color = if (over) Seal else Muted)
        }
        if (!hidden && total.limit > 0) {
            Gauge(total.progress, if (total.over) Seal else Ink, true)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Caption("已用 " + percent(total.used, total.limit), color = Ink)
                Caption(when {
                    facts.remainingDays > 0 -> "还剩 ${facts.remainingDays} 天"
                    elapsed == 0 -> "尚未开始"
                    else -> "已结束"
                })
            }
        }
        if (facts.warn && facts.row != null && !hidden) {
            if (total.over) Caption("已超出总预算 " + money(-total.remaining, hidden), color = Seal)
            if (total.near) Caption("已达到总预算的 90%", color = Seal)
            val over = facts.categories.filterValues { it.over }.keys
            if (over.isNotEmpty()) Caption("超支分类 " + over.joinToString("、"), color = Seal)
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Rule)
        val allowance = facts.allowance?.let { money(it, hidden) } ?: "—"
        val average = if (elapsed > 0) money((total.used.toDouble() / elapsed).roundToLong(), hidden) else "—"
        if (large || maxOf(allowance.length, average.length) > 9) {
            BudgetMetric("今日可用", allowance, "按剩余天数平均，向下取整到分")
            BudgetMetric("本月日均支出", average, "已过 $elapsed 天")
        } else {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                BudgetMetric("今日可用", allowance, "按剩余天数平均，向下取整到分", Modifier.weight(1f))
                VerticalDivider(Modifier.padding(horizontal = 15.dp), color = Rule)
                BudgetMetric("本月日均支出", average, "已过 $elapsed 天", Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(14.dp))
        Heading("分类预算", "CATEGORIES") {
            Action(if (hidden) "编辑时显示金额" else "＋ 编辑") { editing = facts }
        }
        HorizontalDivider(color = Rule)
        if (total.used == 0L) Caption("本月还没有支出记录")
        categories.forEach { (name, item) ->
            key(name) { BudgetCategory(name, item, hidden) }
            HorizontalDivider(color = Rule)
        }
        if (facts.row != null && !hidden) Action("清除本月预算") { clear = facts.row }
    }
    editing?.let { original -> BudgetEditor(app, original) { editing = null } }
    clear?.let { original ->
        val write = rememberFinanceWrite(app)
        Confirm("清除 $month 的预算设置？", { clear = null }, write) {
            write.submit("budgets", original, null) { clear = null }
        }
    }
}

@Composable
private fun BudgetMetric(label: String, value: String, description: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Caption(label, color = Ink)
        MoneyLine(value, size = if (value.length > 12) 17.sp else 22.sp)
        Caption(description)
    }
}

@Composable
private fun BudgetEditor(app: JournalApp, facts: MonthlyBudget, close: () -> Unit) {
    val fields = remember(facts) {
        mutableStateMapOf<String, String>().apply {
            if (facts.total.limit > 0) put("total", decimal(facts.total.limit))
            facts.categories.forEach { (name, limit) ->
                if (limit.limit > 0) put(name, decimal(limit.limit))
            }
        }
    }
    var warn by remember(facts) { mutableStateOf(facts.warn) }
    var attempt by remember { mutableIntStateOf(0) }
    var focusField by remember { mutableStateOf<String?>(null) }
    val write = rememberFinanceWrite(app)
    val enabled = !write.busy
    val invalid = if (attempt == 0) emptyList() else invalidBudgetFields(fields)
    AlertDialog(onDismissRequest = { if (!write.busy) close() },
        title = {
            Column {
                Text("编辑预算")
                write.error?.let { Caption(it, color = Seal) }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("total") + expenses).forEach { name ->
                    val label = if (name == "total") "月度总预算（元）"
                        else name + " · 已用 " + money(facts.categories.getValue(name).used, false)
                    Field(label, fields[name].orEmpty(),
                        if (name in invalid) "请输入非负预算，最多 8 位整数、2 位小数" else null, enabled,
                        if (focusField == name) attempt else 0) {
                        fields[name] = it
                        write.clearError()
                    }
                    if (name == "total") Text("分类上限（元），留空不限")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(warn, { warn = it; write.clearError() }, enabled = enabled)
                    Text("显示超支和接近预算提醒")
                }
            }
        },
        dismissButton = { TextButton(close, enabled = enabled) { Text("关闭") } },
        confirmButton = {
            TextButton({
                val row = budgetRow(facts.month, fields, warn)
                if (row == null) {
                    focusField = invalidBudgetFields(fields).firstOrNull()
                    attempt++
                } else write.submit("budgets", facts.row, row) {
                    close()
                    app.message("预算已保存")
                }
            }, enabled = enabled) { Text(if (enabled) "保存预算" else "保存中…") }
        })
}

@Composable
private fun BudgetCategory(name: String, item: Limit, hidden: Boolean) {
    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Emblem(name)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(name, color = Ink, fontSize = 16.sp)
                if (!hidden && item.limit > 0) {
                    Text(percent(item.used, item.limit), color = if (item.over) Seal else Muted, fontSize = 16.sp)
                }
            }
            val ceiling = if (item.limit > 0) money(item.limit, hidden) else "不限"
            val spent = money(item.used, hidden)
            if (LocalDensity.current.fontScale >= 1.25f || spent.length + ceiling.length > 20) {
                MoneyLine("已用 $spent", color = Muted, size = 13.sp)
                MoneyLine("上限 $ceiling", color = Muted, size = 13.sp)
            } else Caption("$spent / $ceiling")
            if (!hidden && item.over) MoneyLine("△ 已超支 " + money(-item.remaining, false), color = Seal, size = 13.sp)
            if (!hidden && item.near) Caption("接近上限")
            if (!hidden && item.limit > 0) Gauge(item.progress, if (item.over) Seal else Ink)
        }
    }
}
