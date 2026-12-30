@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package cn.rijian.daily.assistant

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.unit.dp
import cn.rijian.daily.JournalApp
import cn.rijian.daily.finance.masked
import io.ktor.client.HttpClient
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

@Composable
fun Assistant(app: JournalApp, reduceMotion: Boolean = false) {
    val masked = app.snapshot.masked
    var showConversation by remember(app.owner, app.generation, masked) { mutableStateOf(!masked) }
    if (!showConversation) {
        Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(app::back) { Text("‹  返回") }
            Text("已遮挡对话和操作卡片")
            Text("对话、备注或操作建议中可能含有金额。仅本次查看不会关闭账本的金额遮挡。")
            Button({ showConversation = true }) { Text("仅本次查看对话") }
        }
        return
    }
    if (app.isDemo) {
        key(app.owner, app.generation, app.mode, app.routeDate) {
            DemoChat(app, reduceMotion)
        }
        return
    }
    key(app.owner, app.generation) {
        val client = remember(app.client) {
            // The application owns the engine. Closing this screen must only close our client.
            HttpClient(app.client.engine) {
                followRedirects = false
                expectSuccess = false
            }
        }
        DisposableEffect(client) { onDispose { client.close() } }
        var base by remember { mutableStateOf(app.preference("ai.base")?.let(::endpoint)) }
        var settings by remember { mutableStateOf(false) }
        var revision by remember { mutableStateOf(0) }
        val selected = base ?: defaultEndpoint
        if (settings) {
            Settings(app, client, selected, onClose = { settings = false }) {
                base = it
                revision++
                settings = false
            }
        } else key(selected, revision, app.mode, app.routeDate) {
            val model = app.preference("ai.model.$selected").orEmpty()
            val service = remember(model) {
                runCatching { Service(selected, model, app.secret("ai.token.$selected").orEmpty()) }.getOrNull()
            }
            val scope = rememberCoroutineScope()
            val chat = remember { Conversation(app, selected, client, scope) }
            ChatScreen(app, selected, model, service, chat, reduceMotion) { settings = true }
        }
    }
}

@Composable
private fun Settings(
    app: JournalApp,
    client: HttpClient,
    current: String?,
    onClose: () -> Unit,
    onSaved: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(current ?: defaultEndpoint) }
    val base = endpoint(address)
    var model by remember(base) {
        mutableStateOf(base?.let { app.preference("ai.model.$it") } ?: if (base == defaultEndpoint) "deepseek-chat" else "")
    }
    var token by remember(address) { mutableStateOf("") }
    var saved by remember(base) { mutableStateOf(base != null && !app.secret("ai.token.$base").isNullOrBlank()) }
    var status by remember(address, token, model) { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    fun configure(test: Boolean) {
        if (base == null) {
            status = "请输入 HTTPS 接口根地址，不含查询参数或凭据"
            return
        }
        val key = token.trim().ifEmpty { app.secret("ai.token.$base").orEmpty() }
        val service = runCatching { Service(base, model.trim(), key) }.getOrNull()
        if (service == null) {
            status = "请检查模型和 API 密钥"
            return
        }
        if (test) {
            testing = true
            scope.launch {
                status = try {
                    service.test(client)
                    "连接成功"
                } catch (e: Exception) {
                    failureText(e)
                } finally {
                    testing = false
                }
            }
        } else {
            if (token.isNotBlank()) app.putSecret("ai.token.$base", key)
            app.putPreference("ai.model.$base", service.model)
            app.putPreference("ai.base", base)
            onSaved(base)
        }
    }

    if (current != null) BackHandler(true) { onClose() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(21.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsTitle("AI 服务设置", "选择服务，配置模型与密钥")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(base == defaultEndpoint, { address = defaultEndpoint; model = "deepseek-chat" },
                { Text("DeepSeek") }, enabled = !testing, shape = CircleShape)
            FilterChip(base != defaultEndpoint, { address = ""; model = "" },
                { Text("自定义兼容服务") }, enabled = !testing, shape = CircleShape)
        }
        SettingsField("HTTPS 接口根地址", address, !testing, "https://", change = { address = it })
        SettingsField("模型", model, !testing, "输入模型名称") { model = it.take(120) }
        SettingsField("API 密钥", token, !testing, if (saved) "已保存密钥，留空沿用" else "输入服务密钥",
            masked = true) { token = it }
        Text("密钥按账号和接口保存在本机。测试连接会访问当前接口的 /models。",
            color = Muted, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({ configure(true) }, enabled = !testing) { Text(if (testing) "测试中…" else "测试连接") }
            if (saved && base != null) TextButton({
                app.putSecret("ai.token.$base", null)
                token = ""
                saved = false
                app.message("已清除密钥")
            }, enabled = !testing) { Text("清除密钥") }
        }
        if (status.isNotEmpty()) Text(status, color = if (status == "连接成功") Ink else MaterialTheme.colorScheme.error)
        Row {
            Button({ configure(false) }, Modifier.weight(1f), enabled = !testing) { Text("保存") }
            if (current != null) TextButton(onClose) { Text("返回") }
        }
    }
}

@Composable
private fun ChatScreen(
    app: JournalApp,
    base: String,
    model: String,
    service: Service?,
    chat: Conversation,
    reduceMotion: Boolean,
    settings: () -> Unit
) {
    val mode = app.mode?.takeIf { it in setOf("day", "week", "month") }
    val account = remember(chat) { app.owner }
    val epoch = remember(chat) { app.generation }
    val date = runCatching { LocalDate.parse(app.routeDate ?: app.today) }.getOrElse { LocalDate.parse(app.today) }
    var review by remember(mode, date) { mutableStateOf(mode != null) }
    var concise by remember(chat) { mutableStateOf(app.preference("ai.concise") == "true") }
    var input by remember(chat.active.id, review, date) {
        mutableStateOf(if (review) app.preference("ai.prompt.$base").orEmpty() else "")
    }
    // An older saved choice is not permission to transmit anything on a new turn.
    val masked = app.snapshot.masked
    val excerptDate = if (review) date else LocalDate.parse(app.today)
    val excerptMode = mode.takeIf { review }
    var excerpts by remember(chat.active.id, excerptDate, excerptMode, masked) { mutableStateOf(emptySet<Excerpt>()) }
    var mood by remember(chat.active.id, review, date, masked) { mutableStateOf(false) }
    var tomorrow by remember(chat.active.id, review, date, masked) { mutableStateOf(false) }
    var selected by remember(chat.active.id, review, masked) { mutableStateOf(emptySet<String>()) }
    val selectedCount = selected.size + excerpts.size
    var includeHistory by remember(chat.active.id, review, masked) { mutableStateOf(false) }
    var tools by remember(chat.active.id, review) { mutableStateOf(false) }
    var authorize by remember { mutableStateOf(false) }
    var showChats by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }

    val focus = LocalFocusManager.current
    fun send(request: Request) {
        if (request !== chat.pending) return
        focus.clearFocus()
        if (request.review && input.isNotBlank()) runCatching {
            app.putSessionPreference(account, epoch, "ai.prompt.$base", input.trim())
        }.onFailure { app.message("分析偏好未保存") }
        input = ""
        selected = emptySet()
        includeHistory = false
        tools = false
        mood = false
        tomorrow = false
        excerpts = emptySet()
        chat.send(request)
    }
    fun prepare(text: String) {
        if (service == null || chat.busy) return
        val db = app.snapshot
        if (excerpts.isNotEmpty() && !excerptChoices(db, excerptDate, excerptMode).containsAll(excerpts)) {
            excerpts = emptySet()
            app.message("日记已变更，请重新选择摘录")
            return
        }
        val data = if (review && mode != null) reviewData(db, mode, date, mood,
            todayForSchedule = if (tomorrow) LocalDate.parse(app.today) else null)
            else authorizedData(db, selected, app.today)
        val prompt = text.trim().ifEmpty { "请分析 $date 所在周期的统计并给出建议" }
        chat.preview(prompt, data.withExcerpts(excerpts), service, review, tools, includeHistory, concise)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val messages = chat.active.messages
        AssistantHeader(app::back, if (service == null) "请设置 API 密钥" else "$model · $base", chat.busy, messages.isNotEmpty(),
            history = { showChats = true }, settings = settings,
            newChat = { chat.select(Chat(app.id())) }, delete = { delete = true })
        val list = rememberLazyListState()
        val outgoing = chat.outgoing
        val card = chat.confirmation
        LaunchedEffect(chat.active, outgoing, card, chat.error) {
            if (messages.isNotEmpty() || outgoing != null) list.scrollToItem(messages.size)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            itemsIndexed(messages) { index, row ->
                ChatMessage(row, messages.getOrNull(index - 1), app.today)
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (outgoing != null) ChatMessage(outgoing, messages.lastOrNull(), app.today)
                    when {
                        card != null -> ProposalCard(card, reduceMotion = reduceMotion)
                        chat.busy -> AssistantReply("正在生成…")
                        service == null -> {
                            AssistantReply("可以帮你整理收支、安排日程和回顾日记。开始前，请先选择服务并设置密钥。")
                            TextButton(settings) { Text("配置 AI 服务  ›") }
                        }
                        messages.isEmpty() && !review -> AssistantReply("想记一笔账、安排日程，还是写下今天的心情？")
                    }
                    if (chat.error.isNotBlank()) Text(chat.error, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (chat.busy) {
            TextButton({ chat.job?.cancel() }, Modifier.align(Alignment.CenterHorizontally),
                enabled = card?.saving != true) { Text("取消") }
        } else {
            if (review) {
                Text("复盘 · $date · ${when (mode) { "month" -> "月"; "week" -> "周"; else -> "日" }}")
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    OutlinedButton({ authorize = true }, border = BorderStroke(1.dp, Rule)) {
                        Text("复盘内容与语气", color = Ink, fontSize = 13.sp)
                    }
                    TextButton({ review = false; chat.reset() }) { Text("普通对话") }
                }
            } else {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedButton({ authorize = true }, border = BorderStroke(1.dp, Rule)) {
                        Text("数据与工具（$selectedCount）", color = Ink, fontSize = 13.sp)
                    }
                    if (input.isEmpty()) {
                        for (prompt in listOf("记一笔支出", "安排日程", "写日记")) {
                            OutlinedButton({ input = "请帮我$prompt："; tools = true }, border = BorderStroke(1.dp, Rule)) {
                                Text(prompt, color = Ink, fontSize = 13.sp)
                            }
                        }
                    }
                }
                val scope = buildList {
                    if (includeHistory) add("近期对话")
                    if (selectedCount > 0) add("本机记录")
                    if (tools) add("记录提议")
                }
                Text(if (scope.isEmpty()) "默认仅发当前问题，发送前可预览。" else "本次另选了" + scope.joinToString("、") + "，发送前可预览。",
                    color = Muted, fontSize = 12.sp)
            }
            chat.retry?.let { text -> TextButton({ prepare(text) }) { Text("重试") } }
            Composer(input, review, selectedCount, service != null && (review || input.isNotBlank()),
                update = { input = it.take(if (review) 600 else 4000) },
                authorize = { authorize = true }, send = { prepare(input) })
        }
    }

    if (showChats) AlertDialog(onDismissRequest = { showChats = false }, title = { Text("历史对话") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                chat.chats.asReversed().forEach { item ->
                    TextButton({ chat.select(item); showChats = false }) { Text(item.title) }
                }
            }
        }, confirmButton = { TextButton({ showChats = false }) { Text("关闭") } })
    if (delete) Confirm("删除当前对话？", chat.active.title, "删除", { delete = false }) {
        chat.select(null)
        delete = false
    }
    if (authorize) AlertDialog(onDismissRequest = { authorize = false },
        title = { Text(if (review) "复盘内容与语气" else "本机数据与工具") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Choice("简洁回复（记住偏好）", concise) { enabled ->
                    runCatching { app.putSessionPreference(account, epoch, "ai.concise", enabled.toString()) }
                        .onSuccess { concise = enabled }.onFailure { app.message("语气偏好未保存") }
                }
                if (masked) Text("金额遮挡已开启，不附加账本、日记摘录和历史消息。")
                if (review) {
                    Text("本次包含本期与上期的本机统计。可另选以下内容。")
                    Choice("心情和状态天数", mood) { mood = it }
                    if (mode == "day") Choice(
                        if (masked) "明日日程（仅总数和前 30 项时间）" else "明日日程（总数和前 30 项时间、标题）",
                        tomorrow
                    ) { tomorrow = it }
                } else {
                    if (!masked) Choice("近期对话（最多 35 条、合计 8000 字，不含本地回执）", includeHistory) {
                        includeHistory = it
                    }
                    sections.forEach { (key, label) ->
                        if (!masked || key != "bills") Choice(
                            if (key == "bills") "账本（本月合计、近 31 天最多 40 笔及备注）" else label,
                            key in selected
                        ) { enabled -> selected = if (enabled) selected + key else selected - key }
                    }
                    Choice("允许提议新增账单、日程和日记，逐条确认后写入", tools) { tools = it }
                }
                if (!masked) {
                    var picking by remember { mutableStateOf(excerpts.isNotEmpty()) }
                    TextButton({ picking = !picking }) {
                        Text(if (picking) "收起日记摘录（已选 ${excerpts.size}）" else "选择日记摘录（已选 ${excerpts.size}）")
                    }
                    if (picking) {
                        val options = remember(app.snapshot, excerptDate, excerptMode) {
                            excerptChoices(app.snapshot, excerptDate, excerptMode)
                        }
                        Text(if (options.isEmpty()) "暂无可选摘录" else
                            (if (review) "本期" else "近 15 天") + "最近 12 篇，每篇前 400 字。仅附加勾选内容。")
                        options.forEach { row ->
                            Choice("${row.date} ${row.time}\n${row.text}", row in excerpts) {
                                excerpts = if (it) excerpts + row else excerpts - row
                            }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton({ authorize = false }) { Text("完成") } })
    chat.pending?.let { request ->
        var showBody by remember(request) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = chat::dismissPreview, title = { Text("仅授权本次发送") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton({ showBody = !showBody }) {
                        Text(if (showBody) "查看说明" else "查看实际请求正文")
                    }
                    Text(if (showBody) request.body else request.detail)
                }
            },
            dismissButton = { TextButton(chat::dismissPreview) { Text("取消") } },
            confirmButton = { Button({ send(request) }) { Text("同意并发送") } })
    }
}

@Composable
private fun Choice(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(checked, change)
        Text(label)
    }
}

@Composable
internal fun Confirm(title: String, body: String, action: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
        text = { Text(body, Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = { TextButton(dismiss) { Text("取消") } },
        confirmButton = { Button(confirm) { Text(action) } })
}
