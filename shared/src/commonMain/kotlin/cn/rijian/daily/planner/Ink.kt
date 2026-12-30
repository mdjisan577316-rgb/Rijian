package cn.rijian.daily.planner

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import cn.rijian.daily.Seal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.datetime.*

internal val ink = Color(0xFF2B2721)
internal val muted = Color(0xFF86796B)
internal val seal = Color(0xFFAC341D)
internal val hairline = muted.copy(alpha = .2f)
internal fun LocalDate.weekLabel() = "一二三四五六日"[dayOfWeek.isoDayNumber - 1]
internal fun LocalDate.caption() = "${month.ordinal + 1}月${day}日  星期${weekLabel()}"

@Composable
internal fun PlannerTitle(today: LocalDate) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Column(Modifier.weight(1f)) {
            Text("FOCUS & HABITS", color = muted, fontSize = 10.sp, letterSpacing = 2.sp)
            Text("专注 · 习惯", color = ink, fontSize = 28.sp, lineHeight = 40.sp, letterSpacing = 2.sp)
            Text(today.caption(), color = muted, fontSize = 13.sp, letterSpacing = 1.sp)
        }
        Seal("自\n律", Modifier.padding(top = 4.dp))
    }
}

@Composable
internal fun InkAction(label: String, enabled: Boolean = true, click: () -> Unit) {
    Box(Modifier.clip(CircleShape).background(if (enabled) ink else muted)
        .clickable(enabled = enabled, role = Role.Button, onClick = click)
        .padding(horizontal = 22.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = 15.sp, letterSpacing = 1.sp)
    }
}

@Composable
internal fun InkCheck(checked: Boolean, label: String, solid: Boolean, reduceMotion: Boolean, toggle: () -> Unit) {
    val progress by animateFloatAsState(if (checked) 1f else 0f, tween(if (reduceMotion) 0 else 210))
    Box(Modifier.size(40.dp).semantics { contentDescription = label }
        .toggleable(checked, role = Role.Checkbox) { toggle() }, contentAlignment = Alignment.CenterStart) {
        Canvas(Modifier.size(if (solid) 21.dp else 17.dp)) {
            val radius = size.width / 2
            drawCircle(muted.copy(alpha = .45f + .45f * progress), style = Stroke(.8.dp.toPx()))
            if (solid) drawCircle(ink, radius * progress)
            val color = if (solid) Color.White else ink
            val start = Offset(radius * .48f, radius)
            val joint = Offset(radius * .86f, radius * 1.36f)
            val end = Offset(radius * 1.54f, radius * .58f)
            if (progress > 0f) {
                val first = (progress * 3f).coerceAtMost(1f)
                drawLine(color, start, start + (joint - start) * first, 1.2.dp.toPx(), StrokeCap.Round)
            }
            if (progress > 1f / 3f) {
                val second = (progress * 3f - 1f) / 2f
                drawLine(color, joint, joint + (end - joint) * second, 1.2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun Rule() = HorizontalDivider(thickness = .6.dp, color = hairline)
