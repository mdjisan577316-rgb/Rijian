package cn.rijian.daily

import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.*
import cn.rijian.daily.diary.Diary
import cn.rijian.daily.finance.Ledger
import cn.rijian.daily.planner.Calendar

internal val tabs = linkedMapOf("home" to "今日", "ledger" to "账本", "plan" to "日历", "notes" to "日记", "more" to "更多")

@Composable
internal fun Glyph(name: String, modifier: Modifier = Modifier.size(22.dp), tint: Color = Ink) {
    Canvas(modifier) {
        val pen = Stroke(1.25f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            fun line(x: Int, y: Int, x2: Int, y2: Int) =
                drawLine(tint, Offset(x.toFloat(), y.toFloat()), Offset(x2.toFloat(), y2.toFloat()), pen.width, StrokeCap.Round)
            fun box(x: Float, y: Float, w: Float, h: Float) =
                drawRoundRect(tint, Offset(x,y), Size(w,h), CornerRadius(2f), pen)
            fun circle(x: Float, y: Float, r: Float) = drawCircle(tint, r, Offset(x,y), style = pen)
            when (name) {
                "home" -> {
                    val roof = Path().apply {
                        moveTo(3f,10f); lineTo(12f,2.5f); lineTo(21f,10f); lineTo(21f,21f)
                        lineTo(15f,21f); lineTo(15f,14f); lineTo(9f,14f); lineTo(9f,21f); lineTo(3f,21f); close()
                    }
                    drawPath(roof, tint, style = pen)
                }
                "ledger", "notes" -> {
                    box(4f,3f,16f,18f)
                    if (name == "ledger") {
                        line(8,3,8,21); line(11,8,17,8); line(11,12,15,12)
                    } else {
                        for (y in 7..17 step 5) line(2,y,6,y)
                        line(10,15,16,9); line(10,16,12,15)
                    }
                }
                "plan", "reminders" -> {
                    box(3f,5f,18f,16f); line(3,10,21,10); line(8,3,8,7); line(16,3,16,7)
                    line(12,13,12,18); line(9,15,15,15)
                }
                "more", "account" -> {
                    circle(12f,7f,4.8f)
                    drawArc(tint, 180f, 180f, false, Offset(3f,14f), Size(18f,16f), style = pen)
                }
                "focus", "updates" -> {
                    circle(12f,12f,9f); line(12,6,12,12); line(12,12,16,14)
                }
                "budget", "review" -> {
                    circle(12f,12f,9f); line(12,3,12,12); line(12,12,21,12); line(12,12,6,19)
                }
                "ai" -> {
                    val star = Path().apply {
                        moveTo(12f,1f); quadraticTo(12f,12f,1f,12f); quadraticTo(12f,12f,12f,23f)
                        quadraticTo(12f,12f,23f,12f); quadraticTo(12f,12f,12f,1f)
                    }
                    drawPath(star, tint, style = pen)
                }
                "habits", "check" -> { circle(12f,12f,9f); line(7,12,11,16); line(11,16,17,8) }
                "add" -> { circle(12f,12f,10f); line(7,12,17,12); line(12,7,12,17) }
                "backup", "restore" -> {
                    box(3f,4f,18f,16f); line(12,8,12,16)
                    val y = if (name == "backup") 8 else 16
                    line(8,12,12,y); line(16,12,12,y)
                }
                else -> { box(3f,5f,18f,15f); line(3,10,21,10); line(7,15,10,15) }
            }
        }
    }
}

@Composable
internal fun TabStrip(app: JournalApp, pager: PagerState) {
    Column(Modifier.fillMaxWidth().background(Paper).navigationBarsPadding()) {
        HorizontalDivider(thickness = .6.dp, color = Rule)
        Row {
            tabs.entries.forEachIndexed { index, (route, label) ->
                val active = pager.currentPage == index
                val tint = if (active) Ink else Secondary
                Column(Modifier.weight(1f).clickable { app.tab(route) }.padding(top = 10.dp, bottom = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Glyph(route, tint = tint)
                    Text(label, color = tint, fontSize = 11.sp, lineHeight = 19.sp)
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val x = size.width * (pager.currentPage + pager.currentPageOffsetFraction + .5f) / tabs.size
            drawCircle(Cinnabar, 1.8.dp.toPx(), Offset(x, 0f))
        }
    }
}

@Composable
internal fun Sheets(app: JournalApp, pager: PagerState, android: Boolean, reduceMotion: Boolean) {
    val routes = tabs.keys.toList()
    val target = routes.indexOf(app.route)
    LaunchedEffect(pager, target) {
        if (target < 0) return@LaunchedEffect
        // Do not let a stale settled page overwrite a new route before the pager moves.
        if (target != pager.settledPage) {
            if (reduceMotion || app.mode != null) pager.scrollToPage(target)
            else pager.animateScrollToPage(target, animationSpec = tween(280))
        }
        snapshotFlow { pager.settledPage to pager.isScrollInProgress }.collect { (index, scrolling) ->
            if (app.route == routes[target] && target != index && !scrolling) app.tab(routes[index])
        }
    }
    // 首帧只创建当前页，滑到过的页面继续保留筛选和滚动位置。
    var retained by remember { mutableIntStateOf(0) }
    LaunchedEffect(pager.settledPage) {
        retained = maxOf(retained, pager.settledPage)
    }
    HorizontalPager(
        state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = retained,
        flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(if (reduceMotion) 0 else 280))
    ) { page ->
        val route = routes[page]
        Box(Modifier.fillMaxSize()) {
            when (route) {
                "home" -> Home(app, reduceMotion)
                "ledger" -> Ledger(app)
                "plan" -> Calendar(app, reduceMotion)
                "notes" -> Diary(app, reduceMotion)
                "more" -> More(app, android)
            }
        }
    }
}
