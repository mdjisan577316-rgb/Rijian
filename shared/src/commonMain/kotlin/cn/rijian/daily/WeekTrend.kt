package cn.rijian.daily

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp

@Composable
internal fun WeekTrend(values: List<Long>, reduceMotion: Boolean) {
    val progress = remember(values) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(680)) }
    Canvas(Modifier.padding(start = 10.dp).size(86.dp, 24.dp)) {
        val peak = values.max().coerceAtLeast(1)
        val step = size.width / values.lastIndex
        fun y(i: Int) = size.height * (.88f - .76f * values[i] / peak)
        val curve = Path().apply {
            moveTo(0f, y(0))
            for (i in 1..values.lastIndex) {
                val middle = (i - .5f) * step
                cubicTo(middle, y(i - 1), middle, y(i), i * step, y(i))
            }
        }
        clipRect(right = size.width * progress.value) {
            drawPath(curve, Secondary, style = Stroke(.85.dp.toPx()))
        }
        drawCircle(Cinnabar, 1.6.dp.toPx(), Offset(size.width, y(values.lastIndex)), alpha = progress.value)
    }
}
