package cn.rijian.daily.finance

import cn.rijian.daily.LocalReduceMotion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.serialization.json.JsonObject
import kotlin.math.*

private data class Point(val label: String, val amount: Long)

private fun series(db: JsonObject, date: String, span: String, type: String): List<Point> {
    val annual = span == "year"
    val range = when (span) {
        "year" -> Period(date.take(4) + "-01-01", date.take(4) + "-12-31")
        "week" -> period(date, Cycle.WEEK)
        else -> period(date, Cycle.MONTH)
    }
    val totals = db.rows("bills").filter { it.str("date") in range && it.str("type") == type }
        .groupBy { if (annual) it.str("date").take(7) else it.str("date") }
        .mapValues { (_, rows) -> rows.sumOf { it.number("amount") } }
    val first = LocalDate.parse(range.from)
    val count = if (annual) 12 else first.daysUntil(LocalDate.parse(range.to)) + 1
    return List(count) { index ->
        val key = if (annual) first.shiftMonth(index).toString().take(7) else first.shiftDay(index).toString()
        val label = if (annual) key.takeLast(2) + "月" else key.takeLast(5).replace('-', '/')
        Point(label, totals[key] ?: 0L)
    }
}

@Composable
internal fun Trend(db: JsonObject, date: String, type: String) {
    var span by remember { mutableStateOf("month") }
    val points = remember(db, date, span, type) { series(db, date, span, type) }
    var index by remember(date, span, type) {
        mutableStateOf(when (span) {
            "year" -> date.substring(5, 7).toInt() - 1
            "week" -> LocalDate.parse(date).dayOfWeek.ordinal
            else -> date.takeLast(2).toInt() - 1
        })
    }
    val reveal = remember(points, type) { Animatable(0f) }
    val duration = if (LocalReduceMotion.current) 0 else 640
    LaunchedEffect(reveal) { reveal.animateTo(1f, tween(duration)) }
    Heading(directions.getValue(type) + "趋势", "TREND") {
        Choice(mapOf("week" to "本周", "month" to "本月", "year" to "全年"), span) { span = it }
    }
    val peak = points.maxOf { it.amount }.coerceAtLeast(400)
    val unit = 10.0.pow(floor(log10(peak / 4.0))).toLong()
    val step = ceil(peak / (4.0 * unit)).toLong() * unit
    val last = points.lastIndex
    Box(Modifier.fillMaxWidth().padding(start = 26.dp),
        contentAlignment = BiasAlignment(index * 2f / last - 1f, 0f)) {
        Caption(points[index].label + "   " + money(points[index].amount, false),
            Modifier.background(Color(0xFFF8F2E8), RoundedCornerShape(4.dp)).border(1.dp, Rule, RoundedCornerShape(4.dp))
                .padding(8.dp, 3.dp), Ink)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.height(132.dp).padding(end = 7.dp), Arrangement.SpaceBetween, Alignment.End) {
            for (i in 4 downTo 0) {
                val value = step * i
                val label = if (value >= 1000000) (value / 1000000.0).toString().removeSuffix(".0") + "万"
                    else decimal(value).removeSuffix(".00")
                Text(label, color = Muted, fontSize = 10.sp, lineHeight = 12.sp)
            }
        }
        Canvas(Modifier.weight(1f).height(118.dp).padding(end = 4.dp)
            .pointerInput(date, span, type) {
                detectTapGestures { index = (it.x / size.width * last).roundToInt().coerceIn(0, last) }
            }.pointerInput(date, span, type) {
                detectHorizontalDragGestures { change, _ ->
                    index = (change.position.x / size.width * last).roundToInt().coerceIn(0, last)
                }
            }) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))
            for (i in 0..4) {
                val y = size.height * i / 4
                drawLine(Rule, Offset(0f, y), Offset(size.width, y), .6.dp.toPx(), pathEffect = if (i == 4) null else dash)
            }
            val nodes = points.mapIndexed { i, point ->
                Offset(size.width * i / last, size.height * (1f - reveal.value * point.amount.toFloat() / (4 * step)))
            }
            val path = Path().apply {
                moveTo(0f, nodes.first().y)
                nodes.zipWithNext { a, b ->
                    val middle = (a.x + b.x) / 2
                    cubicTo(middle, a.y, middle, b.y, b.x, b.y)
                }
            }
            val area = Path().apply {
                addPath(path)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(Color(0x3DC3A16D), Color(0x00C3A16D))))
            val lineColor = if (type == "in") Jade else Ink
            drawPath(path, lineColor, style = Stroke(1.25.dp.toPx()))
            nodes.forEachIndexed { i, node ->
                if (i == index) drawLine(Muted, Offset(node.x, 0f), Offset(node.x, size.height), .7.dp.toPx(), pathEffect = dash)
                if (i == index || points[i].amount > 0) {
                    val radius = if (i == index) 3.dp.toPx() else 1.7.dp.toPx()
                    if (i == index) drawCircle(lineColor.copy(alpha = .1f), 7.dp.toPx(), node)
                    drawCircle(lineColor, radius, node)
                    drawCircle(Color(0xFFFFF9EF), radius * .6f, node)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 26.dp), Arrangement.SpaceBetween) {
        for (i in 0..4) Caption(points[(i * last / 4f).roundToInt()].label)
    }
}

private val tones = listOf(Ink, Color(0xFF9B8064), Color(0xFF758373), Color(0xFFD0B18A), Seal,
    Color(0xFF65727C), Color(0xFFB98575), Color(0xFF81757D), Color(0xFFA4A57A), Color(0xFFBEB4A9))

@Composable
internal fun Categories(bills: Bills, type: String, hidden: Boolean, selected: String? = null,
                        choose: ((String) -> Unit)? = null) {
    val groups = remember(bills, type) { bills.groups(type) }
    val total = if (type == "out") bills.expense else bills.income
    if (groups.isEmpty()) {
        Caption("本期暂无" + directions[type], Modifier.padding(vertical = 12.dp))
        return
    }
    if (choose != null) {
        val scroll = key(type) { rememberScrollState() }
        Row(Modifier.fillMaxWidth().horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            groups.forEach { (name, amount) ->
                key(name) {
                    val active = name == selected
                    val color = if (active) Seal else Ink
                    Column(Modifier.widthIn(min = 66.dp).background(if (active) Wash else Color.Transparent,
                        RoundedCornerShape(8.dp)).clickable { choose(name) }.padding(5.dp, 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Emblem(name)
                        Text(name, color = color, fontSize = 14.sp)
                        Text(money(amount, hidden).removeSuffix(".00"), color = color, fontSize = 13.sp)
                        if (!hidden && total > 0) {
                            Caption(percent(amount, total))
                            Box(Modifier.width(42.dp)) { Gauge(amount.toFloat() / total, color) }
                        }
                    }
                }
            }
        }
        return
    }
    val stacked = LocalDensity.current.fontScale >= 1.25f || money(total, hidden).length >= 10
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!hidden && total > 0) {
            Box(Modifier.fillMaxWidth(.34f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                val reveal = remember(groups) { Animatable(0f) }
                val duration = if (LocalReduceMotion.current) 0 else 680
                LaunchedEffect(reveal) { reveal.animateTo(1f, tween(duration)) }
                Canvas(Modifier.fillMaxSize().padding(9.dp)) {
                    var angle = -90f
                    groups.forEachIndexed { i, (_, amount) ->
                        val sweep = amount.toFloat() / total * 360 * reveal.value
                        val gap = if (groups.size == 1) 0f else min(2f, sweep * .15f)
                        drawArc(tones[i % tones.size], angle, sweep - gap, false,
                            style = Stroke(10.dp.toPx()))
                        angle += sweep
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Caption(directions.getValue(type))
                    Caption("${groups.size} 类", color = Ink)
                }
            }
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            groups.forEachIndexed { i, (name, amount) ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).background(tones[i % tones.size], RoundedCornerShape(2.dp)))
                        Text(name, Modifier.padding(horizontal = 6.dp), Ink, fontSize = 14.sp)
                        if (!hidden) Caption(percent(amount, total))
                        Spacer(Modifier.weight(1f))
                        if (!stacked) Text(money(amount, hidden), color = Ink, fontSize = 14.sp)
                    }
                    if (stacked) MoneyLine(money(amount, hidden), size = 13.sp)
                }
            }
        }
    }
}
