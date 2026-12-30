package cn.rijian.daily.diary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.rijian.daily.Ink
import cn.rijian.daily.JournalApp
import cn.rijian.daily.rememberEditorWrite
import cn.rijian.daily.Paper
import cn.rijian.daily.Rule
import kotlinx.coroutines.launch

@Composable
fun Mood(app: JournalApp) {
    val snapshot = app.snapshot
    val history = remember(snapshot) {
        snapshot.rows("journal").mapNotNull(::decodeMood).sortedByDescending { it.date }
    }
    var date by remember(app.routeDate) { mutableStateOf(app.routeDate ?: app.today) }
    val saved = history.find { it.date == date }
    val action = rememberEditorWrite(app, date)
    var draft by remember(date) { mutableStateOf(saved ?: DailyMood(date)) }
    var confirmClear by remember(date) { mutableStateOf(false) }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var expected by remember(date) {
        mutableStateOf(saved?.let { mood -> snapshot.rows("journal").find { it.rowId == mood.id } })
    }
    LaunchedEffect(draft) { action.clear() }
    fun clear() {
        confirmClear = false
        if (expected == null) draft = DailyMood(date)
        else action.update("journal", expected, null) {
            expected = null
            draft = DailyMood(date)
        }
    }
    LazyColumn(
        state = scroll, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("心情与状态", color = Ink, letterSpacing = 2.sp, style = MaterialTheme.typography.headlineSmall)
            Text("MOOD", color = Sepia, fontSize = 10.sp, letterSpacing = 2.sp)
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Rule)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    date, { date = it }, Modifier.weight(1f), singleLine = true,
                    label = { Text("日期 YYYY-MM-DD") }, isError = !validMoodDate(date)
                )
                TextButton(onClick = { date = app.today }) { Text("今天") }
            }
            if (!validMoodDate(date)) Text("请输入 1900-01-01 至 2100-12-31 之间的日期")
        }
        item {
            Choices("心情（选填）", moods, setOf(draft.mood)) { key ->
                draft = draft.copy(mood = if (draft.mood == key) "" else key)
            }
            Choices("状态（可多选）", tags, draft.statuses) { key ->
                val selected = draft.statuses
                draft = draft.copy(statuses = if (key in selected) selected - key else selected + key)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (action.error.isNotEmpty()) Text(action.error, color = MaterialTheme.colorScheme.error)
                Button(colors = ButtonDefaults.buttonColors(containerColor = Seal),
                    enabled = !action.busy && validMoodDate(date) && (saved != null || draft.description.isNotEmpty()), onClick = {
                    val row = draft.row()
                    if (row != null) {
                        action.update("journal", expected, row) {
                            expected = row
                            app.message("心情与状态已保存")
                        }
                    } else if (saved != null) confirmClear = true
                }) { Text("保存") }
                TextButton(enabled = validMoodDate(date), onClick = {
                    if (saved == null) clear() else confirmClear = true
                }) { Text("清除当天记录") }
            }
        }
        item { Text("历史记录", style = MaterialTheme.typography.titleMedium) }
        items(history, key = { it.id }) { record ->
            Column(Modifier.fillMaxWidth().clickable {
                date = record.date
                scope.launch { scroll.scrollToItem(0) }
            }) {
                HorizontalDivider(color = Rule)
                Text(record.date, Modifier.padding(top = 12.dp), color = if (record.date == date) Seal else Sepia,
                    style = MaterialTheme.typography.labelLarge)
                Text(record.description, Modifier.padding(top = 4.dp), color = Ink, lineHeight = 24.sp)
            }
        }
    }
    if (confirmClear) {
        ConfirmDelete("清除 $date 的心情与状态？", { confirmClear = false }, ::clear)
    }
}

@Composable
private fun Choices(title: String, options: Map<String, String>, selected: Set<String>, toggle: (String) -> Unit) {
    Text(title, Modifier.padding(top = 8.dp), color = Ink, style = MaterialTheme.typography.titleMedium)
    options.entries.chunked(3).forEach { group ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            group.forEach { (key, label) ->
                FilterChip(
                    selected = key in selected, onClick = { toggle(key) }, label = { Text(label) },
                    shape = RoundedCornerShape(24.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = Paper, labelColor = Sepia,
                        selectedContainerColor = Seal, selectedLabelColor = Paper
                    )
                )
            }
        }
    }
}
