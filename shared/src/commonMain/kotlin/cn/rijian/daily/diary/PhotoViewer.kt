package cn.rijian.daily.diary

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.rijian.daily.Paper
import cn.rijian.daily.Photo

internal data class DiaryPhoto(val id: String, val source: String, val date: String, val caption: String)

@Composable
internal fun PhotoViewer(photos: List<DiaryPhoto>, selectedId: String, reduceMotion: Boolean, close: () -> Unit) {
    val initial = remember(photos, selectedId) { photos.indexOfFirst { it.id == selectedId } }
    if (initial < 0) {
        LaunchedEffect(Unit) { close() }
        return
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val pager = rememberPagerState(initialPage = initial) { photos.size }
        val current = photos[pager.currentPage.coerceIn(photos.indices)]
        Column(Modifier.fillMaxSize().background(Color(0xFF171614)).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(current.date, Modifier.weight(1f).padding(start = 8.dp), color = Paper, fontSize = 14.sp)
                if (photos.size > 1) {
                    Text("${pager.currentPage + 1} / ${photos.size}", color = Paper.copy(alpha = .75f), fontSize = 13.sp)
                }
                TextButton(onClick = close) { Text("关闭", color = Paper) }
            }
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().weight(1f),
                key = { photos[it].id },
                flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(if (reduceMotion) 0 else 240))
            ) { index ->
                Photo(photos[index].source, Modifier.fillMaxSize().clickable(onClickLabel = "关闭预览", onClick = close),
                    ContentScale.Fit)
            }
            Text(current.caption, Modifier.padding(20.dp), color = Paper, fontSize = 16.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
