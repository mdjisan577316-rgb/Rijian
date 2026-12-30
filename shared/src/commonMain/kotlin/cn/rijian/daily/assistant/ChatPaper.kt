package cn.rijian.daily.assistant

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import cn.rijian.daily.Glyph
import cn.rijian.daily.Cinnabar
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject

internal val Ink = Color(0xFF2B2721)
internal val Muted = Color(0xFF776D61)
internal val Rule = Color(0x266F5133)
internal val Wash = Color(0x70EFE3D2)

@Composable
internal fun AssistantHeader(back: () -> Unit, model: String, busy: Boolean, hasMessages: Boolean, history: () -> Unit,
                             settings: (() -> Unit)?, newChat: () -> Unit, delete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
        IconButton(back, Modifier.align(Alignment.CenterStart).offset(x = (-10).dp)) {
            Canvas(Modifier.size(20.dp).semantics { contentDescription = "返回" }) {
                val pen = 1.6.dp.toPx()
                drawLine(Ink, Offset(size.width * .68f, size.height * .10f), Offset(size.width * .28f, center.y), pen)
                drawLine(Ink, Offset(size.width * .28f, center.y), Offset(size.width * .68f, size.height * .90f), pen)
            }
        }
        Column(Modifier.align(Alignment.Center).padding(horizontal = 84.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("AI 助手", color = Ink, fontSize = 21.sp, lineHeight = 29.sp, letterSpacing = 1.sp)
            Text(model, color = Muted, fontFamily = FontFamily.SansSerif,
                fontSize = 11.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.align(Alignment.CenterEnd).offset(x = 10.dp)) {
            IconButton(history, enabled = !busy) {
                Canvas(Modifier.size(19.dp).semantics { contentDescription = "历史对话" }) {
                    val pen = 1.2.dp.toPx()
                    drawArc(Ink, 200f, 325f, false, style = Stroke(pen))
                    drawLine(Ink, center, Offset(center.x, size.height * .18f), pen)
                    drawLine(Ink, center, Offset(size.width * .76f, size.height * .64f), pen)
                }
            }
            Box {
                IconButton({ menu = true }, enabled = !busy) {
                    Canvas(Modifier.size(20.dp).semantics { contentDescription = "更多操作" }) {
                        for (x in 1..3) drawCircle(Ink, 1.3.dp.toPx(), Offset(size.width * x / 4, center.y))
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (settings != null) DropdownMenuItem({ Text("服务设置") }, { menu = false; settings() })
                    DropdownMenuItem({ Text("新对话") }, { menu = false; newChat() })
                    DropdownMenuItem({ Text("删除对话") }, { menu = false; delete() }, enabled = hasMessages)
                }
            }
        }
    }
    HorizontalDivider(color = Rule)
}

@Composable
internal fun ChatMessage(row: JsonObject, previous: JsonObject?, today: String) {
    val stamp = row.string("sentAt")
    val day = stamp.substringBefore('T')
    val time = stamp.substringAfter('T', "").take(5)
    val firstOfDay = day.isNotBlank() && day != previous?.string("sentAt")?.substringBefore('T')
    Column(Modifier.fillMaxWidth()) {
        if (firstOfDay) {
            Text(if (day == today) "今天  $time" else day.replace('-', '.') + "  " + time,
                Modifier.align(Alignment.CenterHorizontally).padding(top = 2.dp, bottom = 18.dp),
                fontFamily = FontFamily.SansSerif, fontSize = 12.sp, color = Muted)
        }
        val body = row.string("content")
        when (row.string("role")) {
            "user" -> Text(body, Modifier.align(Alignment.End).widthIn(max = 296.dp)
                .background(Color(0xFFEFE4D3), RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
                color = Ink, fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 25.sp)
            "local" -> Column(Modifier.padding(start = 40.dp)) {
                Text(body.substringBefore('\n'), color = Cinnabar, fontSize = 14.sp)
                if ('\n' in body) Text(body.substringAfter('\n'), color = Ink, lineHeight = 23.sp)
            }
            else -> AssistantReply(body)
        }
    }
}

@Composable
internal fun AssistantReply(body: String) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(30.dp).background(Ink, CircleShape), contentAlignment = Alignment.Center) {
            Glyph("ai", Modifier.size(17.dp), Color(0xFFFFE7BB))
        }
        Text(body, Modifier.weight(1f).padding(top = 2.dp), color = Ink,
            fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 26.sp)
    }
}

@Composable
internal fun Composer(input: String, review: Boolean, selectedCount: Int, enabled: Boolean,
                      update: (String) -> Unit, authorize: (() -> Unit)?, send: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp)
        .background(Color(0xFFFFFCF7), RoundedCornerShape(28.dp))
        .border(1.dp, Rule, RoundedCornerShape(28.dp))
        .padding(end = 3.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!review && authorize != null) {
            IconButton(authorize, Modifier.semantics { contentDescription = "数据与工具（$selectedCount）" }) {
                Text(if (selectedCount == 0) "＋" else "+$selectedCount", fontSize = 20.sp, color = Ink)
            }
        } else Spacer(Modifier.width(16.dp))
        BasicTextField(input, update, Modifier.weight(1f).padding(vertical = 10.dp, horizontal = 3.dp),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink, fontFamily = FontFamily.SansSerif, lineHeight = 23.sp),
            maxLines = 4, decorationBox = { editor ->
                Box {
                    if (input.isEmpty()) Text(if (review) "分析要求（选填）" else "记一笔，或问问日笺…",
                        color = Muted, fontFamily = FontFamily.SansSerif, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    editor()
                }
            })
        IconButton(send, enabled = enabled, modifier = Modifier.semantics {
            contentDescription = if (review) "生成建议" else "发送"
        }) {
            Box(Modifier.size(35.dp).background(if (enabled) Ink else Muted, CircleShape),
                contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(17.dp)) {
                    val pen = 1.5.dp.toPx()
                    val tip = Offset(center.x, 0f)
                    drawLine(Color.White, tip, Offset(center.x, size.height), pen)
                    drawLine(Color.White, tip, Offset(0f, center.y), pen)
                    drawLine(Color.White, tip, Offset(size.width, center.y), pen)
                }
            }
        }
    }
}
