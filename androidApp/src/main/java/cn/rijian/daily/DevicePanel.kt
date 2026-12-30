package cn.rijian.daily

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import cn.rijian.daily.device.PaymentEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

class DevicePanel(private val services: AndroidServices) : DeviceFeatures {
    private var resumed by mutableStateOf(false)
    private var activeOwner by mutableStateOf("")
    private var rows by mutableStateOf<List<PaymentEntry>?>(null)
    private var refresh by mutableIntStateOf(0)
    private var queueError by mutableStateOf("")

    @Composable
    override fun Observe(app: JournalApp) {
        val lifecycle = (LocalActivity.current as ComponentActivity).lifecycle
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                resumed = event.targetState == Lifecycle.State.RESUMED
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                resumed = false
            }
        }

        val owner = app.owner
        DisposableEffect(owner) {
            rows = null
            queueError = ""
            activeOwner = if (services.paymentOwner(owner)) owner else ""
            onDispose { activeOwner = "" }
        }

        // Both local and signed-in diaries use the shared store. Only project alarm fields.
        val tasks = app.snapshot["tasks"]
        val evening = (app.snapshot["journal"] as? JsonArray)?.firstOrNull {
            it.jsonObject["id"] == JsonPrimitive("evening")
        }
        LaunchedEffect(owner, tasks, evening, resumed) {
            if (!resumed || tasks == null) return@LaunchedEffect
            val schedule = buildJsonObject {
                put("tasks", tasks)
                put("journal", JsonArray(listOfNotNull(evening)))
            }
            if (!services.activate(schedule.toString())) app.message("提醒排程保存失败，请检查存储空间")
        }

        LaunchedEffect(resumed) {
            if (resumed) services.onResume()
        }
        LaunchedEffect(app, owner, resumed, refresh) {
            if (!resumed || owner.isBlank()) return@LaunchedEffect
            while (app.owner == owner) {
                if (activeOwner != owner && services.paymentOwner(owner)) activeOwner = owner
                if (activeOwner == owner) drain(app, owner) else report(app, "暂时无法切换支付账本")
                delay(5000)
            }
        }
        if (!BuildConfig.DEBUG) StartupUpdate(app)
    }

    @Composable
    private fun StartupUpdate(app: JournalApp) {
        var checked by remember { mutableStateOf(false) }
        var available by remember { mutableStateOf<JsonObject?>(null) }
        LaunchedEffect(resumed) {
            if (!resumed || checked) return@LaunchedEffect
            if (services.updateState().obj().text("phase") == "idle") services.checkUpdate()
            var state = services.updateState().obj()
            while (state.text("phase") == "checking") {
                delay(500)
                state = services.updateState().obj()
            }
            checked = true
            if (state.text("phase") == "available" && app.route != "updates") {
                available = state["release"] as? JsonObject
            }
        }
        available?.let { release ->
            AlertDialog(
                onDismissRequest = { available = null },
                title = { Text("发现新版本 ${release.text("versionName")}") },
                text = { Text(release.text("changelog"), Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    Button({
                        available = null
                        app.open("updates")
                    }) { Text("查看更新") }
                },
                dismissButton = { TextButton({ available = null }) { Text("稍后") } }
            )
        }
    }

    private fun report(app: JournalApp, message: String) {
        if (message.isNotEmpty() && queueError != message) app.message(message)
        queueError = message
    }

    private suspend fun drain(app: JournalApp, owner: String) {
        val generation = refresh
        val pending = withContext(Dispatchers.IO) {
            runCatching {
                Json.parseToJsonElement(services.paymentRows(owner)).jsonArray.map { PaymentEntry(it.jsonObject) }
            }.getOrNull()
        }
        if (generation != refresh || app.owner != owner || !resumed || owner != activeOwner) return
        if (pending == null) {
            rows = null
            report(app, "暂时无法读取本机支付队列")
            return
        }
        val remaining = mutableListOf<PaymentEntry>()
        var failed = false
        for (row in pending) {
            if (row.reason.isNotEmpty() || failed) {
                remaining.add(row)
            } else if (!finish(app, owner, row, requireNotNull(row.bill()))) {
                failed = true
                remaining.add(row)
            }
        }
        rows = remaining
        report(app, if (failed) "自动入账暂未完成，将在本机重试" else "")
    }

    // A null bill is an explicit skip. Retrying a lost acknowledgement must preserve edits and deletions.
    private fun finish(app: JournalApp, owner: String, row: PaymentEntry, bill: JsonObject?): Boolean {
        if (owner != app.owner || owner != activeOwner) return false
        val success = runCatching {
            if (bill != null && !row.accountedFor(app.snapshot, app.records)) app.edit("bills", bill)
            services.finishPayment(owner, row.id)
        }.getOrDefault(false)
        if (bill != null) services.paymentImportResult(success)
        return success
    }

    @Composable
    override fun Panel(app: JournalApp, route: String) {
        key(route, app.owner) {
            when (route) {
                "payments" -> Payments(app)
                "reminders" -> RemindersPage(app)
                "updates" -> Updates()
            }
        }
    }

    @Composable
    private fun Payments(app: JournalApp) {
        val owner = app.owner
        var state by remember(resumed) { mutableStateOf(services.paymentState().obj()) }
        val granted = state.flag("granted")
        val enabled = state.flag("enabled")
        var diagnostics by remember { mutableStateOf(false) }
        var selected by remember { mutableStateOf<String?>(null) }
        val queue = rows.takeIf { owner == activeOwner }
        val pending = queue.orEmpty().filter { it.reason.isNotEmpty() }
        val hidden = app.snapshot.flag("hidden")
        fun grant() {
            if (!services.paymentGrant()) app.message("无法打开通知访问设置")
        }
        fun change(option: String, value: Boolean) {
            if (!services.paymentOption(option, value)) app.message("无法保存自动记账设置")
            else if (option == "enabled" && value && !granted) grant()
            state = services.paymentState().obj()
        }
        LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Toggle("自动记账", enabled) { change("enabled", it) }
                Text("仅解析所选应用的支付通知。隐藏金额、关闭通知或限制后台运行都可能漏记。")
                TextButton(::grant) { Text("系统通知访问 · " + if (granted) "已授权" else "去授权") }
                Payment.LABELS.forEachIndexed { index, name ->
                    Toggle(name, state.getValue("sources").jsonArray[index].jsonPrimitive.boolean) {
                        change("s$index", it)
                    }
                }
                TextButton({ diagnostics = !diagnostics }) {
                    Text(if (diagnostics) "收起本机诊断" else "本机诊断与合成测试")
                }
                if (diagnostics) Diagnostics(enabled, granted, queue)
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("待确认 · ${pending.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton({ app.open("ledger", app.today, mode = "new") }) { Text("手动补记") }
                }
                if (queueError.isNotEmpty()) {
                    Text(queueError, color = MaterialTheme.colorScheme.error)
                    TextButton({ refresh++ }) { Text("重试") }
                } else if (queue == null) Text("正在读取支付队列…")
                else if (pending.isEmpty()) Text("暂无待确认交易")
            }
            items(pending, key = { it.id }) { row ->
                Card(onClick = { selected = row.id }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(row.displayAmount(hidden), style = MaterialTheme.typography.titleLarge)
                        Text(row.description)
                        Text("${row.date} ${row.time} · ${row.reason}")
                    }
                }
            }
        }
        pending.firstOrNull { it.id == selected }?.let { row ->
            Review(row, { selected = null }) { bill ->
                if (finish(app, owner, row, bill)) {
                    selected = null
                    rows = rows?.filterNot { it.id == row.id }
                    refresh++
                    app.message(if (bill == null) "已跳过" else "已确认")
                } else app.message("保存或回执失败，请重新确认")
            }
        }
    }

    @Composable
    private fun Diagnostics(enabled: Boolean, granted: Boolean, queue: List<PaymentEntry>?) {
        var counts by remember(resumed) { mutableStateOf(services.paymentDiagnostics().obj()) }
        var result by remember { mutableStateOf("") }
        val connected = counts.flag("connected")
        Text("监听服务 · " + if (connected) "已连接" else "未连接")
        if (queue != null) Text("等待导入 ${queue.count { it.reason.isEmpty() }} 笔，待确认 ${queue.count { it.reason.isNotEmpty() }} 笔")
        Text("最近 24 个小时段", style = MaterialTheme.typography.titleMedium)
        Text("本机仅保留分类计数，回调次数包含重复和跳过的通知。")
        Payment.LABELS.forEachIndexed { index, source ->
            var expanded by remember { mutableStateOf(false) }
            TextButton({ expanded = !expanded }) {
                Text("$source · ${counts.getValue("sources").jsonArray[index]} 次　" + if (expanded) "收起" else "详情")
            }
            if (expanded) Counts(counts.getValue("bySource").jsonArray[index].jsonObject)
        }
        Text("处理结果合计", style = MaterialTheme.typography.titleMedium)
        Counts(counts.getValue("reasons").jsonObject)
        TextButton({ counts = services.paymentDiagnostics().obj(); refresh++ }) { Text("刷新诊断") }
        if (enabled && granted && !connected) {
            TextButton({
                services.reconnectPayments()
                result = "已请求系统连接，请稍后刷新诊断"
            }) { Text("重新连接监听服务") }
        }
        OutlinedButton({
            result = if (services.paymentSelfTest()) "解析、去重、待确认和队列隔离测试通过" else "合成测试失败"
        }) { Text("运行合成测试") }
        Text("测试使用独立内存队列，系统通知投递需另行核对。")
        if (result.isNotBlank()) Text(result)
    }

    @Composable
    private fun RemindersPage(app: JournalApp) {
        val status = remember(resumed) { services.status().obj() }
        val notifications = status.flag("notifications")
        val exact = status.flag("exact")
        fun allow() {
            if (!services.requestNotifications()) app.message("无法打开通知设置")
        }
        PageColumn {
            Text("系统通知 · " + if (notifications) "已开启" else "未开启", style = MaterialTheme.typography.titleMedium)
            if (notifications) TextButton(::allow) { Text("管理通知设置") }
            else Text("允许系统通知后才能收到日程提醒。")
            Text("准时提醒 · " + if (exact) "已开启" else "未开启", style = MaterialTheme.typography.titleMedium)
            if (!exact) {
                Text("在系统设置中允许日笺使用「闹钟和提醒」，可减少提醒延迟。")
                OutlinedButton({
                    if (!services.requestExact()) app.message("无法打开准时提醒设置")
                }) { Text("开启准时提醒") }
            }
            Text("测试提醒将在 10 秒后发送。锁屏后未收到提醒时，请检查锁屏通知和省电设置。")
            Button({
                if (!notifications) allow()
                else if (!services.test()) app.message("测试提醒设置失败，请检查通知权限")
                else app.message(if (exact) "已安排 10 秒后的测试提醒" else "已安排测试，未开启准时提醒可能延迟")
            }) { Text(if (notifications) "测试提醒" else "允许通知") }
        }
    }

    @Composable
    private fun Updates() {
        var state by remember { mutableStateOf(services.updateState().obj()) }
        val phase = state.text("phase")
        val release = state["release"] as? JsonObject
        val progress = state["progress"]?.jsonPrimitive?.intOrNull?.coerceIn(0, 100) ?: 0
        LaunchedEffect(resumed, phase) {
            if (!resumed) return@LaunchedEffect
            do {
                state = services.updateState().obj()
                delay(500)
            } while (state.text("phase") in listOf("checking", "downloading"))
        }
        fun runAction(action: () -> Unit) {
            action()
            state = services.updateState().obj()
        }
        PageColumn {
            Text("当前版本 ${state.text("current")}", style = MaterialTheme.typography.titleMedium)
            val label = when (phase) {
                "checking" -> "正在检查更新…"
                "available" -> "发现新版本"
                "current" -> "已是最新版本"
                "downloading" -> "正在下载 $progress%"
                "ready" -> "校验通过，可以安装"
                "error" -> state.text("error")
                else -> "检查是否有可用更新"
            }
            Text(label, style = MaterialTheme.typography.titleLarge)
            if (release != null) {
                Text("最新版本 ${release.text("versionName")}")
                Text(release.text("changelog"))
            }
            when (phase) {
                "checking" -> LinearProgressIndicator(Modifier.fillMaxWidth())
                "downloading" -> {
                    LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton({ runAction(services::cancelUpdate) }) { Text("取消下载") }
                }
                "ready" -> {
                    Button({ runAction(services::installUpdate) }) { Text("打开系统安装器") }
                    Text("如需允许此来源安装，请授权后返回，再次点击安装。")
                }
                else -> {
                    if (release != null && phase in listOf("available", "error")) {
                        Button({ runAction(services::downloadUpdate) }) {
                            Text(if (phase == "error") "重试下载" else "立即更新")
                        }
                    }
                    OutlinedButton({ runAction(services::checkUpdate) }) { Text("检查更新") }
                }
            }
        }
    }
}

private fun String.obj() = Json.parseToJsonElement(this).jsonObject
private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
private fun JsonObject.flag(key: String) = this[key]?.jsonPrimitive?.booleanOrNull == true

@Composable
private fun PageColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content
    )
}

@Composable
private fun Toggle(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(value, change)
    }
}

@Composable
private fun Review(row: PaymentEntry, dismiss: () -> Unit, confirm: (JsonObject?) -> Unit) {
    var amount by remember(row.id) { mutableStateOf(row.initialAmount) }
    var error by remember(row.id) { mutableStateOf(false) }
    fun save(direction: String) {
        val bill = row.bill(direction, amount)
        if (bill == null) error = true else confirm(bill)
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("核对交易") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(row.description)
                Text("${row.date} ${row.time} · ${row.reason}")
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it; error = false },
                    label = { Text("金额（元）") }, singleLine = true, isError = error,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                if (error) Text("请输入大于零的金额，最多 8 位整数、2 位小数", color = MaterialTheme.colorScheme.error)
                Button({ save("out") }, Modifier.fillMaxWidth()) { Text("作为支出入账") }
                OutlinedButton({ save("in") }, Modifier.fillMaxWidth()) { Text("作为收入入账") }
                TextButton({ confirm(null) }) { Text("已记过或无需入账，跳过") }
            }
        },
        confirmButton = { TextButton(dismiss) { Text("取消") } }
    )
}

private val eventLabels = mapOf(
    "DISABLED" to "自动记账已关闭", "SOURCE_OFF" to "来源未选", "NO_PERMISSION" to "未授权",
    "NO_OWNER" to "账本尚未就绪", "GROUP" to "分组摘要", "CHAT" to "普通会话或来源不明",
    "CHANNEL" to "未识别渠道", "TITLE" to "标题未知，待确认", "PRIVATE" to "敏感或非成功通知",
    "FORMAT" to "金额或格式不明，待确认", "REVIEW" to "仅有支付标题，待确认",
    "SAVED" to "已写入队列", "DUPLICATE" to "重复通知", "QUEUE_ERROR" to "队列写入失败",
    "READ_ERROR" to "队列读取失败", "RETRIED" to "写入重试成功", "RETRY_FAILED" to "写入重试已耗尽",
    "CALLBACK_ERROR" to "通知处理失败", "IMPORTED" to "已入账并确认", "IMPORT_ERROR" to "导入或回执失败"
)

@Composable
private fun Counts(counts: JsonObject) {
    if (counts.isEmpty()) Text("暂无处理记录")
    counts.forEach { (event, count) -> Text("${eventLabels[event] ?: event}　$count") }
}
