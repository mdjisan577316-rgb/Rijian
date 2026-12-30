package cn.rijian.daily.finance

import cn.rijian.daily.LocalReduceMotion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*

internal val Ink = Color(0xFF2B2721)
internal val Muted = Color(0xFF86796B)
internal val Seal = Color(0xFFAC341D)
internal val Rule = Color(0x246A553B)
internal val Wash = Color(0x0C92764F)
internal val Jade = Color(0xFF49775B)

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier, color: Color = Muted) {
    Text(text, modifier, color, fontSize = 12.sp, lineHeight = 17.sp)
}

@Composable
internal fun Action(label: String, enabled: Boolean = true, click: () -> Unit) {
    Text(label, Modifier.clickable(enabled = enabled, onClick = click).padding(7.dp, 9.dp),
        color = if (enabled) Ink else Rule, fontSize = 14.sp)
}

@Composable
internal fun Heading(title: String, english: String, actions: @Composable RowScope.() -> Unit = {}) {
    if (LocalDensity.current.fontScale >= 1.25f) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, color = Ink, fontSize = 17.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = actions)
        }
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Ink, fontSize = 17.sp)
        Spacer(Modifier.width(7.dp))
        Text(english, Modifier.weight(1f), color = Muted, fontSize = 10.sp, letterSpacing = 1.sp, maxLines = 1)
        actions()
    }
}

@Composable
internal fun Choice(
    options: Map<String, String>, value: String, enabled: Boolean = true, select: (String) -> Unit
) {
    // The same selection drives the indicator and accessibility state across every row.
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.entries.chunked(3).forEach { row ->
            Row(Modifier.background(Wash, CircleShape).padding(horizontal = 3.dp)) {
                row.forEach { (key, title) ->
                    val selected = value == key
                    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .selectable(selected, enabled, Role.RadioButton) { select(key) }
                        .drawBehind {
                            if (selected) {
                                val y = size.height - 4.dp.toPx()
                                drawLine(Ink, Offset(center.x - 10.dp.toPx(), y), Offset(center.x + 10.dp.toPx(), y),
                                    1.5.dp.toPx(), StrokeCap.Round)
                            }
                        }, contentAlignment = Alignment.Center) {
                        Text(title, Modifier.padding(3.dp, 8.dp), color = if (selected) Ink else Muted,
                            fontSize = 13.sp, lineHeight = 17.sp)
                    }
                }
            }
        }
    }
}

// Keep sign, integer and fractional part together. Very narrow windows can pan the line.
@Composable
internal fun MoneyLine(
    text: String, modifier: Modifier = Modifier, color: Color = Ink, size: TextUnit = 16.sp
) {
    Text(text, modifier.horizontalScroll(rememberScrollState()), color = color, fontSize = size,
        softWrap = false, maxLines = 1)
}

internal fun monthLabel(month: String) = month.take(4) + "年 " + month.takeLast(2).toInt() + "月"

@Composable
internal fun MonthPicker(month: String, today: String, select: (String) -> Unit) {
    Row(Modifier.border(1.dp, Rule, CircleShape).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Action("‹", month > "1900-01") { select(month.monthStart().shiftMonth(-1).toString().take(7)) }
        Text(monthLabel(month), Modifier.padding(4.dp), Ink, fontSize = 14.sp)
        Action("›", month < "9999-12") { select(month.monthStart().shiftMonth(1).toString().take(7)) }
        if (month != today.take(7)) Action("本月") { select(today.take(7)) }
    }
}

@Composable
internal fun Gauge(progress: Float, color: Color = Ink, dot: Boolean = false) {
    val fill = remember { Animatable(0f) }
    val duration = if (LocalReduceMotion.current) 0 else 580
    LaunchedEffect(progress) { fill.animateTo(progress.coerceIn(0f, 1f), tween(duration)) }
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val end = Offset(size.width * fill.value, center.y)
        val start = Offset(0f, center.y)
        drawLine(Rule, start, Offset(size.width, center.y), 2.dp.toPx(), StrokeCap.Round)
        if (fill.value > 0) {
            drawLine(color, start, end, 2.dp.toPx(), StrokeCap.Round)
            if (dot) drawCircle(color, 3.dp.toPx(), end)
        }
    }
}

@Composable
internal fun Emblem(name: String) {
    val symbol = when (name) {
        "医疗" -> "＋"
        "娱乐" -> "☆"
        "工资", "奖金", "兼职", "红包" -> "¥"
        "其他" -> "⋯"
        else -> name.take(1)
    }
    Box(Modifier.size(36.dp).background(Wash, CircleShape), contentAlignment = Alignment.Center) {
        if (name in listOf("餐饮", "完成任务", "专注时长", "消费", "住房", "购物", "交通", "饮品", "习惯", "账本", "日记")) {
            Canvas(Modifier.size(24.dp)) {
                val u = size.width / 24
                val stroke = Stroke(1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val path = Path()
                fun move(x: Int, y: Int) = path.moveTo(x*u, y*u)
                fun line(x: Int, y: Int) = path.lineTo(x*u, y*u)
                when (name) {
                    "消费" -> {
                        drawCircle(Ink, 10*u, style = stroke)
                        move(8, 7); line(12, 12); line(16, 7)
                        move(9, 12); line(15, 12); move(9, 15); line(15, 15)
                        move(12, 12); line(12, 18)
                    }
                    "完成任务" -> {
                        move(19, 12); line(19, 20); line(4, 20); line(4, 5); line(15, 5)
                        move(8, 11); line(12, 15); line(21, 4)
                    }
                    "专注时长" -> {
                        move(5, 2); line(19, 2); move(5, 22); line(19, 22)
                        move(7, 2); line(7, 7); line(17, 17); line(17, 22)
                        move(17, 2); line(17, 7); line(7, 17); line(7, 22)
                        move(9, 7); line(15, 7); move(10, 19); line(14, 19)
                    }
                    "餐饮" -> {
                        move(2, 11); line(20, 11)
                        path.cubicTo(19*u, 23*u, 3*u, 23*u, 2*u, 11*u)
                        move(8, 21); line(14, 21)
                        move(10, 11); line(21, 3); move(13, 11); line(22, 6)
                    }
                    "住房" -> {
                        move(2, 11); line(12, 3); line(22, 11)
                        move(5, 9); line(5, 21); line(10, 21); line(10, 14)
                        line(14, 14); line(14, 21); line(19, 21); line(19, 9)
                    }
                    "购物" -> {
                        move(5, 8); line(19, 8); line(21, 21); line(3, 21); path.close()
                        move(9, 11); path.cubicTo(8*u, 0f, 16*u, 0f, 15*u, 11*u)
                    }
                    "交通" -> {
                        move(5, 4); line(19, 4); line(19, 19); line(5, 19); path.close()
                        move(5, 13); line(19, 13)
                        for (x in listOf(8, 16)) {
                            move(x, 19); line(x, 21)
                            drawCircle(Ink, u, Offset(x*u, 16*u))
                        }
                    }
                    "饮品" -> {
                        move(4, 7); line(16, 7); line(15, 20); line(5, 20); path.close()
                        move(16, 9); path.cubicTo(23*u, 8*u, 23*u, 16*u, 16*u, 16*u)
                    }
                    "日记" -> {
                        move(4, 3); line(19, 3); line(19, 21); line(4, 21); path.close()
                        move(8, 3); line(8, 21); move(11, 8); line(16, 8)
                    }
                    else -> {
                        move(12, 22); line(12, 13)
                        path.cubicTo(5*u, 13*u, 3*u, 7*u, 3*u, 3*u)
                        path.cubicTo(9*u, 4*u, 12*u, 8*u, 12*u, 15*u)
                        path.cubicTo(14*u, 10*u, 17*u, 9*u, 22*u, 9*u)
                        path.cubicTo(20*u, 15*u, 17*u, 17*u, 12*u, 17*u)
                    }
                }
                drawPath(path, Ink, style = stroke)
            }
        } else Text(symbol, color = Ink, fontSize = 17.sp)
    }
}
