package cn.rijian.daily.assistant

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontFamily
import cn.rijian.daily.finance.Emblem
import cn.rijian.daily.Cinnabar
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.rijian.daily.finance.cents
import cn.rijian.daily.finance.decimal
import cn.rijian.daily.finance.money
import kotlinx.serialization.json.*

@Composable
internal fun ProposalCard(
    pending: Confirmation,
    reduceMotion: Boolean
) {
    val draft = pending.draft
    var editing by remember(pending) { mutableStateOf(false) }
    val fields = draft.fields
    val kind = when (draft.list) {
        "bills" -> "记账"
        "tasks" -> "日程"
        else -> "日记"
    }
    val entrance = remember(pending, reduceMotion) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(entrance) {
        if (!reduceMotion) entrance.animateTo(1f, tween(210))
    }
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().padding(start = 40.dp).graphicsLayer {
        alpha = entrance.value
        translationY = (1f - entrance.value) * 9.dp.toPx()
    }.background(Color(0xFFFFFCF6), shape).border(1.dp, Rule, shape).padding(18.dp)) {
        val bill = draft.list == "bills"
        val category = if (bill) fields.string("category") else kind
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Emblem(category)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val type = if (fields.string("type") == "in") "收入" else "支出"
                Text(if (bill) "$category · $type" else "${kind}建议",
                    color = Ink, fontSize = 16.sp, lineHeight = 23.sp)
                Text(fields.string("date").replace('-', '.') + "  " + fields.string("time"),
                    color = Muted, fontSize = 12.sp, fontFamily = FontFamily.SansSerif)
            }
            Text(if (draft == pending.proposal) "待确认" else "已修改",
                color = Cinnabar, fontSize = 12.sp, fontFamily = FontFamily.SansSerif)
        }
        Spacer(Modifier.height(16.dp))
        if (bill) {
            val amount = money(fields.getValue("amount").jsonPrimitive.long, false)
            Text(amount, color = Ink, fontSize = when {
                amount.length > 11 -> 23.sp
                amount.length > 8 -> 31.sp
                else -> 40.sp
            }, lineHeight = 50.sp)
            val note = fields.string("note")
            if (note.isNotBlank()) Text(note, Modifier.padding(top = 4.dp), color = Muted,
                fontFamily = FontFamily.SansSerif, fontSize = 14.sp, lineHeight = 22.sp)
        } else {
            val task = draft.list == "tasks"
            Text(fields.string(if (task) "title" else "text"), color = Ink, fontSize = 17.sp, lineHeight = 26.sp)
            if (task) Text(draft.summary.lineSequence().elementAt(1).removePrefix("日程 · "),
                color = Muted, fontSize = 13.sp)
        }
        Canvas(Modifier.padding(top = 20.dp, bottom = 12.dp).fillMaxWidth().height(1.dp)) {
            drawLine(Color(0xFFD8CCBA), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        }
        if (pending.error.isNotEmpty()) Text(pending.error, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button({ pending.decide(draft) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !pending.saving,
                contentPadding = PaddingValues(horizontal = 8.dp),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = Color.White)) {
                Text(if (pending.saving) "处理中…" else if (bill) "确认记账" else "确认写入", fontSize = 15.sp)
            }
            TextButton({ editing = true }, enabled = !pending.saving, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("修改", color = Ink)
            }
            TextButton({ pending.decide(null) }, enabled = !pending.saving, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("忽略", color = Muted)
            }
        }
    }
    if (editing) EditProposal(draft, { editing = false }) {
        pending.update(it)
        editing = false
    }
}

@Composable
private fun EditProposal(draft: Proposal, close: () -> Unit, apply: (Proposal) -> Unit) {
    val fields = draft.fields
    val bill = draft.list == "bills"
    val task = draft.list == "tasks"
    val bodyKey = when {
        bill -> "note"
        task -> "title"
        else -> "text"
    }
    var body by remember { mutableStateOf(fields.string(bodyKey)) }
    var amount by remember { mutableStateOf(if (bill) decimal(fields.getValue("amount").jsonPrimitive.long) else "") }
    var category by remember { mutableStateOf(fields.string("category")) }
    var date by remember { mutableStateOf(fields.string("date")) }
    var time by remember { mutableStateOf(fields.string("time")) }
    var invalid by remember(amount, category, body, date, time) { mutableStateOf(false) }
    fun update() {
        val args = buildJsonObject {
            put("date", date)
            put("time", time)
            put(bodyKey, body)
            if (bill) {
                put("type", fields.string("type"))
                put("amountCents", cents(amount) ?: 0L)
                put("category", category)
            }
            if (task) {
                put("lead", fields.getValue("lead"))
                put("repeat", fields.getValue("repeat"))
            }
        }
        val name = when {
            bill -> "create_expense"
            task -> "create_task"
            else -> "create_diary"
        }
        val updated = proposal(name, args.toString(), date, time)
        if (updated == null) invalid = true else apply(updated)
    }
    AlertDialog(onDismissRequest = close, title = { Text("修改建议") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (bill) {
                OutlinedTextField(amount, { amount = it }, label = { Text("金额（元）") }, singleLine = true)
                OutlinedTextField(category, { category = it }, label = { Text("分类") }, singleLine = true)
            }
            OutlinedTextField(body, { body = it }, label = { Text(when {
                bill -> "备注"
                task -> "标题"
                else -> "日记正文"
            }) }, maxLines = 6)
            OutlinedTextField(date, { date = it }, label = { Text("日期 YYYY-MM-DD") }, singleLine = true)
            OutlinedTextField(time, { time = it }, label = { Text("时间 HH:mm") }, singleLine = true)
            if (invalid) Text("请检查内容、日期和时间格式" + if (bill) "，以及金额和分类" else "",
                color = MaterialTheme.colorScheme.error)
        }
    }, dismissButton = { TextButton(close) { Text("取消") } },
        confirmButton = { Button(::update) { Text("更新建议") } })
}
