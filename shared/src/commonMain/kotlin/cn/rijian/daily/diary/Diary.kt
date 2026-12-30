@file:OptIn(kotlin.time.ExperimentalTime::class)

package cn.rijian.daily.diary

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import cn.rijian.daily.DiaryDraft
import cn.rijian.daily.DraftSession
import cn.rijian.daily.Ink
import kotlinx.coroutines.*
import cn.rijian.daily.JournalApp
import cn.rijian.daily.ChangedEntry
import cn.rijian.daily.EditorWrite
import cn.rijian.daily.rememberEditorWrite
import cn.rijian.daily.Paper
import cn.rijian.daily.Photo
import cn.rijian.daily.records.Records
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject

private fun currentMinute() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    .time.toString().take(5)

@Composable
fun Diary(app: JournalApp, reduceMotion: Boolean = false) {
    val requestedMode = app.mode.takeIf { app.route == "notes" }
    val requestedRecordId = app.recordId.takeIf { app.route == "notes" }
    val requestedRouteDate = app.routeDate.takeIf { app.route == "notes" }
    val snapshot = app.snapshot
    val pinWrite = rememberEditorWrite(app)
    val entries = remember(snapshot) {
        // Pinned items already have their own strip. Keep the feed chronological.
        snapshot.entriesForDiary().sortedWith(compareByDescending<Entry> { it.note.field("date") }
            .thenByDescending { it.note.field("time") }.thenByDescending { it.note.rowId })
    }
    val journal = remember(snapshot) { snapshot.rows("journal").associateBy { it.rowId } }
    var date by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var profile by remember { mutableStateOf<Map<String, JsonObject>?>(null) }
    var session by remember { mutableStateOf<DraftSession?>(null) }
    var appendTo by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf(emptyList<DiaryDraft>()) }
    var loadFailed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val active = app.route == "notes"
    LaunchedEffect(active, app.drafts.version, retry) {
        if (!active) return@LaunchedEffect
        try {
            drafts = app.drafts.list()
            loadFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        }
    }
    val filtered = remember(entries, date, query) { entries.matching(date, query) }
    fun write(entry: Entry? = null, day: String = app.today) {
        session = app.drafts.create(day, currentMinute(), entry)
    }
    LaunchedEffect(active, requestedMode, requestedRecordId, requestedRouteDate) {
        if (!active) return@LaunchedEffect
        val chosen = requestedRouteDate?.takeIf(::validDate)
        when {
            requestedMode == "new" -> write(day = chosen ?: app.today)
            requestedRecordId != null -> entries.find { it.note.rowId == requestedRecordId }?.let { write(it) }
            chosen != null -> {
                date = chosen
                searching = true
            }
        }
    }
    var onlyPins by remember { mutableStateOf(false) }
    val pins = remember(filtered) { filtered.filter { it.pins.isNotEmpty() } }
    val visible = if (onlyPins && pins.isNotEmpty()) pins else filtered
    var selectedPhoto by remember { mutableStateOf<String?>(null) }
    val day = date.takeIf(::validDate) ?: app.today
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            DiaryHeader(
                journal, day, searching,
                editProfile = { profile = journal },
                mood = { app.open("mood", date.takeIf(::validMoodDate)) },
                review = { app.open("review", date.takeIf(::validDate)) },
                search = {
                    searching = !searching
                    if (!searching) {
                        query = ""
                        date = ""
                    }
                }
            )
            val duration = if (reduceMotion) 0 else 200
            AnimatedVisibility(
                visible = searching,
                enter = expandVertically(tween(duration)) + fadeIn(tween(duration)),
                exit = shrinkVertically(tween(duration)) + fadeOut(tween(duration))
            ) {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                    OutlinedTextField(query, { if (it.length <= 160) query = it }, Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text("搜索日记和追加内容") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(date, { date = it }, Modifier.weight(1f), singleLine = true,
                            isError = date.isNotEmpty() && !validDate(date), label = { Text("筛选日期 YYYY-MM-DD") })
                        TextButton(onClick = { date = ""; query = ""; onlyPins = false }) { Text("清除筛选") }
                    }
                }
            }
        }
        if (loadFailed) item {
            TextButton(onClick = { retry++ }) { Text("草稿读取失败，点此重试", color = Seal) }
        }
        if (drafts.isNotEmpty()) item {
            var expanded by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text((if (app.isDemo) "体验草稿" else "本机草稿") + " · " + drafts.size +
                        if (expanded) "  收起" else "  继续写", color = Seal)
                }
                if (expanded) drafts.forEach { draft ->
                    Text(draft.date + "  " + draft.text.ifBlank { "未完成的日记" }.take(32),
                        Modifier.fillMaxWidth().clickable { session = app.drafts.resume(draft) }
                            .padding(vertical = 14.dp), maxLines = 2, color = Ink)
                }
            }
        }
        if (pins.isNotEmpty()) item {
            PinnedStrip(pins, onlyPins, reduceMotion, toggle = { onlyPins = !onlyPins }, open = { write(it) })
        }
        if (visible.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (query.isBlank() && date.isEmpty()) "写下你的第一篇日记" else "这次筛选没有日记",
                    color = Sepia, style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { write() }) { Text("写日记", color = Seal) }
            }
        }
        items(visible, key = { it.note.rowId }) { entry ->
            val id = entry.note.rowId
            val entryDay = entry.note.field("date")
            val moodRow = journal[DailyMood(entryDay).id]
            TimelineEntry(
                entry, remember(moodRow) { moodRow?.let(::decodeMood) }, day.take(4),
                edit = { write(entry) }, append = { appendTo = id },
                pin = {
                    pinWrite.run(inline = false, success = {
                        if (entry.pins.isNotEmpty() && pins.size == 1) onlyPins = false
                    }) {
                        app.writeChange { latest ->
                            val current = latest.entriesForDiary().find { it.note.rowId == id }
                            if (current?.pins != entry.pins) throw ChangedEntry()
                            if (entry.pins.isEmpty()) Records.edit(latest, "journal",
                                journalRow(childId("pin", id, app::id), id))
                            else entry.pins.fold(latest) { value, pin -> Records.delete(value, "journal", pin.rowId) }
                        }
                    }
                },
                openMood = { app.open("mood", entryDay) },
                viewPhoto = { selectedPhoto = it },
                modifier = if (reduceMotion) Modifier else Modifier.animateItem(
                    fadeInSpec = tween(180), placementSpec = tween(260), fadeOutSpec = tween(120)
                )
            )
        }
    }
    selectedPhoto?.let { id ->
        val photos = remember(visible) {
            visible.flatMap { entry ->
                entry.photos.map { photo ->
                    DiaryPhoto(photo.rowId, photo.field("image"), entry.note.field("date"),
                        entry.note.field("text").substringBefore('\n'))
                }
            }
        }
        PhotoViewer(photos, id, reduceMotion) { selectedPhoto = null }
    }
    profile?.let { ProfileEditor(app, it) { profile = null } }
    appendTo?.let { id ->
        var text by remember(id) { mutableStateOf("") }
        val action = rememberEditorWrite(app, id)
        Editor("追加记录", { appendTo = null }, action, {
            if (text.isBlank()) action.error = "请输入追加内容"
            else {
                val stamp = app.today + " " + currentMinute()
                val addition = journalRow("add" + app.id(), id, stamp + "\n" + text.trim())
                action.run(success = { appendTo = null }) {
                    app.writeChange { latest ->
                        if (latest.rows("notes").none { it.rowId == id }) throw ChangedEntry()
                        Records.edit(latest, "journal", addition)
                    }
                }
            }
        }) { BodyField(text, 4800) { action.clear(); text = it } }
    }
    if (active && session == null) DiaryMenu(write = { write() }, assistant = { app.open("ai") })
    session?.let { opened ->
        key(opened) {
            NoteEditor(app, opened) {
                session = null
                if (requestedMode == "new" || requestedRecordId != null) app.back()
            }
        }
    }
}

@Composable
private fun DiaryMenu(write: () -> Unit, assistant: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.BottomEnd) {
        FloatingActionButton(
            onClick = { expanded = true }, containerColor = Seal, contentColor = Paper,
            shape = androidx.compose.foundation.shape.CircleShape,
            modifier = Modifier.size(56.dp).semantics { contentDescription = "打开记录菜单" }
        ) { Text(if (expanded) " " else "＋", fontSize = 26.sp) }
        if (expanded) Popup(
            alignment = Alignment.BottomEnd, onDismissRequest = { expanded = false },
            properties = PopupProperties(focusable = true)
        ) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton({ expanded = false; assistant() }, Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Ink, contentColor = Paper)) {
                    Text("问问 AI 助手")
                }
                Button({ expanded = false; write() }, Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Seal, contentColor = Paper)) {
                    Text("写日记")
                }
                IconButton({ expanded = false }, Modifier.size(56.dp)) {
                    Text("×", color = Paper, fontSize = 26.sp, modifier = Modifier.semantics { contentDescription = "收起记录菜单" })
                }
            }
        }
    }
}

@Composable
private fun NoteEditor(app: JournalApp, session: DraftSession, close: () -> Unit) {
    val action = rememberEditorWrite(app, session)
    val focus = remember { FocusRequester() }
    var value by remember { mutableStateOf(session.start) }
    var acknowledged by remember { mutableLongStateOf(session.start.revision) }
    var failed by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    val editing = session.start.original != null
    fun update(next: DiaryDraft) {
        if (action.busy || value == next) return
        value = next.copy(revision = value.revision + 1)
        failed = false
        action.clear()
    }
    val scope = rememberCoroutineScope()
    suspend fun flush(draft: DiaryDraft) {
        try {
            app.drafts.save(session, draft)
            if (draft == value) {
                acknowledged = draft.revision
                failed = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (draft == value) failed = true
        }
    }
    LaunchedEffect(value.revision) {
        val pending = value
        if (pending.revision > acknowledged) {
            delay(600)
            flush(pending)
        }
    }
    DisposableEffect(session) {
        val remove = app.host.onBackground {
            val pending = value
            if (pending.revision > acknowledged) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) { flush(pending) }
            }
        }
        onDispose { remove() }
    }
    fun leave() {
        val current = value
        if (current.revision == acknowledged) close()
        else action.run(success = close) { app.drafts.save(session, current) }
    }
    fun submit(copy: Boolean) {
        val draft = value
        if (draft.text.isBlank()) {
            action.error = "请写下日记内容"
            return
        }
        if (runCatching { noteRow(draft.id, draft.date, draft.time, draft.text) }.isFailure) {
            action.error = "请选择有效的日期和时间"
            return
        }
        action.run(success = close) {
            try {
                app.drafts.submit(session, draft, copy)
            } catch (e: ChangedEntry) {
                conflict = true
                throw e
            }
        }
    }
    Editor(if (editing) "编辑日记" else "写日记", ::leave, action, { submit(false) },
        cancelLabel = if (value.revision > 0) "留作草稿" else "取消") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value.date, { if (it.length <= 10) update(value.copy(date = it)) },
                Modifier.weight(1.8f), label = { Text("日期") }, singleLine = true)
            OutlinedTextField(value.time, { if (it.length <= 5) update(value.copy(time = it)) },
                Modifier.weight(1f), label = { Text("时间") }, singleLine = true)
        }
        BodyField(value.text, 5000, Modifier.focusRequester(focus)) { update(value.copy(text = it)) }
        LaunchedEffect(focus) { focus.requestFocus() }
        if (value.revision > 0) {
            val state = when {
                failed -> "草稿未保存，请保留输入并重试"
                acknowledged != value.revision -> "正在暂存…"
                app.isDemo -> "演示草稿 · 仅本次体验"
                else -> "草稿已存至本机"
            }
            Text(state, color = if (failed) Seal else Sepia, fontSize = 13.sp)
        }
        if (conflict) TextButton(onClick = { submit(true) }) { Text("保留原文，另存为新日记") }
        Picture(app, "日记配图", value.image) { update(value.copy(image = it)) }
        if (value.revision > 0) TextButton(onClick = { discarding = true }) { Text("舍弃草稿") }
        if (editing) TextButton(onClick = { deleting = true }) { Text("删除日记", color = MaterialTheme.colorScheme.error) }
    }
    if (deleting) ConfirmDelete("删除这篇日记、配图和所有追加记录？", { deleting = false }) {
        deleting = false
        action.run(success = close) { app.drafts.delete(session) }
    }
    if (discarding) ConfirmDelete("舍弃这份草稿？已保存的日记不受影响。", { discarding = false }) {
        discarding = false
        action.run(success = close) { app.drafts.discard(session) }
    }
}

@Composable
private fun BodyField(text: String, limit: Int, modifier: Modifier = Modifier, change: (String) -> Unit) {
    OutlinedTextField(text, { if (it.length <= limit) change(it) }, modifier.fillMaxWidth(),
        minLines = 4, maxLines = 10, placeholder = { Text("写下此刻的想法…") },
        supportingText = { Text("${text.length} / $limit") })
}

@Composable
private fun ProfileEditor(app: JournalApp, original: Map<String, JsonObject>, close: () -> Unit) {
    var nickname by remember { mutableStateOf(original["nickname"]?.field("text").orEmpty()) }
    var signature by remember { mutableStateOf(original["signature"]?.field("text").orEmpty()) }
    var avatar by remember { mutableStateOf(original["avatar"]?.field("image").orEmpty()) }
    var cover by remember { mutableStateOf(original["cover"]?.field("image").orEmpty()) }
    val action = rememberEditorWrite(app)
    LaunchedEffect(nickname, signature, avatar, cover) { action.clear() }
    Editor("日记资料", close, action, {
        val changes = profileChanges(original, nickname, signature, avatar, cover)
        action.run(success = close) {
            app.writeChange { snapshot ->
                val latest = snapshot.rows("journal").associateBy { it.rowId }
                if (changes.any { latest[it.rowId] != original[it.rowId] }) throw ChangedEntry()
                changes.fold(snapshot) { data, row -> Records.edit(data, "journal", row) }
            }
        }
    }) {
        OutlinedTextField(nickname, { if (it.length <= 40) nickname = it }, label = { Text("昵称") }, singleLine = true)
        OutlinedTextField(signature, { if (it.length <= 120) signature = it }, label = { Text("个性签名") })
        Picture(app, "头像", avatar) { avatar = it }
        Picture(app, "封面", cover) { cover = it }
    }
}

@Composable
private fun Picture(app: JournalApp, title: String, image: String, change: (String) -> Unit) {
    if (image.isNotEmpty()) {
        var preview by remember(image) { mutableStateOf(false) }
        Photo(image, Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "查看$title") { preview = true })
        if (preview) PhotoViewer(listOf(DiaryPhoto(title, image, "", title)), title, true) { preview = false }
    }
    Row {
        TextButton(onClick = {
            app.pickImage {
                if (it.length <= 220000 && it.startsWith("data:image/jpeg;base64,/9j/")) change(it)
                else app.message("图片无效或过大，请裁剪后重试")
            }
        }) { Text("选择$title") }
        if (image.isNotEmpty()) TextButton(onClick = { change("") }) { Text("移除图片") }
    }
}

@Composable
private fun Editor(title: String, close: () -> Unit, action: EditorWrite, save: () -> Unit,
    cancelLabel: String = "取消", content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = { if (!action.busy) close() }) {
        Surface(shape = RoundedCornerShape(18.dp), color = Paper) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                // Keep Save by the title even on devices where the IME overlays dialog footers.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), color = Ink, fontSize = 20.sp)
                    Button(enabled = !action.busy, onClick = save, modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Seal)) {
                        Text(if (action.busy) "保存中…" else "保存")
                    }
                }
                if (action.error.isNotEmpty()) Text(action.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp),
                    Arrangement.spacedBy(10.dp), content = content)
                TextButton(enabled = !action.busy, onClick = close, modifier = Modifier.align(Alignment.End)) {
                    Text(cancelLabel)
                }
            }
        }
    }
}

@Composable
internal fun ConfirmDelete(title: String, close: () -> Unit, delete: () -> Unit) {
    AlertDialog(
        onDismissRequest = close, containerColor = Paper, shape = RoundedCornerShape(18.dp),
        title = { Text(title, color = Ink, style = MaterialTheme.typography.headlineSmall) },
        confirmButton = { TextButton(onClick = delete) { Text("确认删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    )
}
