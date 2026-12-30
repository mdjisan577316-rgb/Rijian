package cn.rijian.daily.diary

import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.rijian.daily.Ink
import cn.rijian.daily.MoonLake
import cn.rijian.daily.Paper
import cn.rijian.daily.Photo
import cn.rijian.daily.Rule
import kotlinx.datetime.*
import kotlinx.serialization.json.JsonObject

internal val Sepia = Color(0xFF86796B)
internal val Seal = Color(0xFFAC341D)
private val Frame = RoundedCornerShape(6.dp)
private val LakeEdge = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    moveTo(0f, 0f)
    lineTo(w, 0f)
    lineTo(w, h * .89f)
    cubicTo(w * .72f, h * .96f, w * .36f, h, w * .1f, h * .995f)
    cubicTo(w * .04f, h * .995f, w * .01f, h * .96f, 0f, h * .91f)
    close()
}

@Composable
internal fun DiaryHeader(
    journal: Map<String, JsonObject>, day: String, searching: Boolean,
    editProfile: () -> Unit, mood: () -> Unit, review: () -> Unit,
    search: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val cover = journal["cover"]?.field("image").orEmpty()
    val avatar = journal["avatar"]?.field("image").orEmpty()
    val name = journal["nickname"]?.field("text").orEmpty().ifBlank { "我的私人日记" }
    val signature = journal["signature"]?.field("text").orEmpty().ifBlank { "编辑个人资料" }
    Box(Modifier.fillMaxWidth().aspectRatio(1.63f)) {
        val photo = Modifier.matchParentSize().clip(LakeEdge)
        if (cover.isEmpty()) MoonLake(photo) else Photo(cover, photo)
        Box(Modifier.fillMaxWidth().height(72.dp).background(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = .32f), Color.Transparent))
        ))
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "日记菜单" }) {
                Canvas(Modifier.size(18.dp)) {
                    drawCircle(Color.White, style = Stroke(1.dp.toPx()))
                    for (i in -1..1) drawCircle(Color.White, 1.dp.toPx(), center + Offset(i * 4.dp.toPx(), 0f))
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("编辑资料") }, onClick = { menu = false; editProfile() })
                DropdownMenuItem(text = { Text("心情与状态") }, onClick = { menu = false; mood() })
                DropdownMenuItem(text = { Text("每日回顾") }, onClick = { menu = false; review() })
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 4.dp)
            .size(54.dp).clip(CircleShape).background(Paper).clickable(onClickLabel = "编辑资料", onClick = editProfile)
            .padding(1.dp).clip(CircleShape).background(Ink), contentAlignment = Alignment.Center) {
            if (avatar.isEmpty()) Text("笺", color = Paper, fontSize = 23.sp)
            else Photo(avatar, Modifier.fillMaxSize())
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.padding(bottom = 9.dp)) {
            Text("日记", fontSize = 22.sp, lineHeight = 30.sp, letterSpacing = 3.sp, color = Ink)
            Text("DIARY", fontFamily = FontFamily.Serif, letterSpacing = 2.sp, fontSize = 9.sp, lineHeight = 16.sp, color = Sepia)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Column(Modifier.clickable(onClick = editProfile), horizontalAlignment = Alignment.End) {
                Text(name, fontSize = 14.sp, lineHeight = 20.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(signature, fontSize = 10.sp, lineHeight = 16.sp, letterSpacing = 1.sp, color = Sepia,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val season = when (day.substring(5, 7).toInt()) {
                    in 3..5 -> "春"
                    in 6..8 -> "夏"
                    in 9..11 -> "秋"
                    else -> "冬"
                }
                Text(day.take(4) + " · " + season, fontSize = 11.sp, color = Sepia)
                VerticalDivider(Modifier.padding(start = 12.dp).height(12.dp), color = Rule)
                Box(Modifier.size(36.dp).clickable(onClickLabel = "搜索日记", onClick = search),
                    contentAlignment = Alignment.CenterEnd) {
                    Canvas(Modifier.size(15.dp)) {
                        val tint = if (searching) Seal else Ink
                        drawCircle(tint, size.width * .39f, Offset(size.width * .4f, size.height * .4f),
                            style = Stroke(1.2.dp.toPx()))
                        drawLine(tint, center * 1.36f, center * 2f, 1.2.dp.toPx())
                    }
                }
            }
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = Rule)
}

@Composable
internal fun PinnedStrip(pins: List<Entry>, onlyPins: Boolean, reduceMotion: Boolean, toggle: () -> Unit, open: (Entry) -> Unit) {
    val scroll = rememberLazyListState()
    Column(Modifier.padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Bookmark(if (onlyPins) Seal else Sepia, filled = onlyPins)
            Text("置顶", Modifier.padding(horizontal = 8.dp), color = Ink, fontSize = 14.sp)
            Text("PINNED", fontFamily = FontFamily.Serif, fontSize = 9.sp, letterSpacing = 1.6.sp, color = Sepia)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = toggle, contentPadding = PaddingValues(0.dp)) {
                Text(if (onlyPins) "返回全部" else "全部 ${pins.size}  →", fontSize = 12.sp, color = if (onlyPins) Seal else Sepia)
            }
        }
        LazyRow(state = scroll, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(pins, key = { it.note.rowId }) { entry ->
                val motion = if (reduceMotion) Modifier else Modifier.animateItem(placementSpec = tween(220))
                Box(motion.fillParentMaxWidth(.32f).aspectRatio(1.6f).clip(Frame)
                    .background(Color(0xFFECE2D3)).clickable { open(entry) }, contentAlignment = Alignment.BottomStart) {
                    val photo = entry.photos.firstOrNull()
                    if (photo != null) {
                        Photo(photo.field("image"), Modifier.matchParentSize())
                        Box(Modifier.matchParentSize().background(
                            Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .56f)))
                        ))
                    }
                    Text(entry.note.field("text").substringBefore('\n'), Modifier.padding(7.dp),
                        color = if (photo == null) Ink else Color.White, fontSize = 12.sp, lineHeight = 17.sp,
                        maxLines = if (photo == null) 3 else 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.Center) {
            if (pins.size > 3) Canvas(Modifier.size(36.dp, 2.dp)) {
                val first = scroll.layoutInfo.visibleItemsInfo.firstOrNull() ?: return@Canvas
                val stride = first.size + 6.dp.toPx()
                val position = first.index - first.offset / stride
                val progress = (position / (pins.size - 3)).coerceIn(0f, 1f)
                val width = (size.width * 3 / pins.size).coerceAtLeast(4.dp.toPx())
                drawRect(Rule)
                drawRect(Sepia, Offset((size.width - width) * progress, 0f), size.copy(width = width))
            }
        }
        HorizontalDivider(color = Rule)
    }
}

@Composable
private fun Bookmark(color: Color, filled: Boolean = false) {
    Canvas(Modifier.size(14.dp, 16.dp)) {
        val w = size.width
        val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(1f, 1f)
            lineTo(w - 1f, 1f)
            lineTo(w - 1f, h - 1f)
            lineTo(w / 2, h * .72f)
            lineTo(1f, h - 1f)
            close()
        }
        if (filled) drawPath(path, color)
        else drawPath(path, color, style = Stroke(1.dp.toPx()))
    }
}

@Composable
internal fun TimelineEntry(
    entry: Entry, mood: DailyMood?, year: String, edit: () -> Unit, append: () -> Unit, pin: () -> Unit,
    openMood: () -> Unit, viewPhoto: (String) -> Unit, modifier: Modifier = Modifier
) {
    val note = entry.note
    val date = note.field("date")
    val weekday = LocalDate.parse(date).dayOfWeek.isoDayNumber - 1
    val pinned = entry.pins.isNotEmpty()
    Column(modifier.padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp).drawBehind {
            val x = 18.dp.toPx()
            val top = 51.dp.toPx()
            if (size.height > top) {
                drawCircle(Sepia, 1.4.dp.toPx(), Offset(x, top))
                drawLine(Sepia.copy(alpha = .38f), Offset(x, top), Offset(x, size.height),
                    strokeWidth = .7.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 2.dp.toPx())))
            }
        }) {
            Row(Modifier.width(86.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(date.takeLast(2), fontFamily = FontFamily.Serif, fontSize = 35.sp, lineHeight = 42.sp, color = Ink,
                    letterSpacing = (-1).sp)
                Column(Modifier.padding(start = 7.dp)) {
                    Text(listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")[weekday],
                        fontSize = 9.sp, letterSpacing = 1.sp, lineHeight = 12.sp, color = Sepia)
                    Text("${date.substring(5, 7).toInt()}月", fontSize = 12.sp, lineHeight = 15.sp, color = Ink)
                    Text("星期" + "一二三四五六日"[weekday], fontSize = 10.sp, lineHeight = 13.sp, color = Sepia)
                }
            }
            Column(Modifier.weight(1f)) {
                val text = note.field("text")
                val first = text.substringBefore('\n')
                val title = first.length <= 22
                Column(Modifier.fillMaxWidth().clickable(onClickLabel = "编辑日记", onClick = edit)) {
                    if (title) Text(first, color = Ink, fontSize = 18.sp, lineHeight = 26.sp, letterSpacing = 1.sp)
                    val body = if (title) text.substringAfter('\n', "") else text
                    if (body.isNotBlank()) Text(body, Modifier.padding(top = 4.dp), color = Ink,
                        fontSize = 14.sp, lineHeight = 23.sp)
                    val stamp = if (date.take(4) == year) note.field("time") else date.take(4) + "年 · " + note.field("time")
                    Text(listOfNotNull(stamp, mood?.description).joinToString("  ·  "),
                        Modifier.padding(vertical = 6.dp), fontSize = 11.sp, lineHeight = 16.sp, color = Sepia)
                }
                entry.photos.forEach { photo ->
                    Photo(photo.field("image"), Modifier.fillMaxWidth().padding(bottom = 4.dp)
                        .aspectRatio(3.05f).clip(Frame).clickable(onClickLabel = "查看大图") { viewPhoto(photo.rowId) })
                }
                entry.additions.forEach {
                    val extra = it.field("text")
                    HorizontalDivider(Modifier.padding(vertical = 7.dp), color = Rule)
                    if ('\n' in extra) Text(extra.substringBefore('\n'), fontSize = 11.sp, color = Sepia)
                    Text(extra.substringAfter('\n'), color = Ink, fontSize = 14.sp, lineHeight = 22.sp)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    EntryAction("编辑", onClick = edit)
                    EntryAction("追加", onClick = append)
                    if (validMoodDate(date)) {
                        EntryAction("心情", active = mood != null, onClick = openMood)
                    }
                    val action = if (pinned) "取消置顶" else "置顶"
                    IconButton(onClick = pin, modifier = Modifier.semantics { contentDescription = action }) {
                        Bookmark(if (pinned) Seal else Sepia, filled = pinned)
                    }
                }
            }
        }
        HorizontalDivider(color = Rule)
    }
}

@Composable
private fun RowScope.EntryAction(label: String, active: Boolean = false, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.weight(1f)
    ) {
        Text(label, fontSize = 12.sp, color = if (active) Seal else Sepia)
    }
}
