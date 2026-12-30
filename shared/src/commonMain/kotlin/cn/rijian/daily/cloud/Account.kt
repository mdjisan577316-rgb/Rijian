package cn.rijian.daily.cloud

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import cn.rijian.daily.MoonLake
import cn.rijian.daily.Rule
import cn.rijian.daily.Secondary
import cn.rijian.daily.assistant.SettingsField
import cn.rijian.daily.assistant.SettingsSection
import cn.rijian.daily.assistant.SettingsTitle
import androidx.compose.ui.unit.dp
import cn.rijian.daily.JournalApp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlin.time.Clock
import kotlin.time.Instant

private fun Exception.userMessage(): String = when (this) {
    is CancellationException -> throw this
    is CloudError -> reason
    is IllegalArgumentException -> "记录或响应格式不兼容，请检查数据"
    else -> "操作失败，请检查网络和本机存储"
}

private var syncStatus by mutableStateOf<Pair<String, String>?>(null)

@Composable
fun AutoSync(app: JournalApp) {
    val owner = app.owner
    LaunchedEffect(app, owner) {
        if (owner == "local") return@LaunchedEffect
        var retry = 5000L
        var revision: Long? = null
        var synced: JsonObject? = null
        while (isActive && owner == app.owner) {
            syncStatus = owner to "同步中…"
            try {
                revision = app.connected { sync(knownRevision = revision.takeIf { synced == app.records }) }
                syncStatus = owner to "已同步"
                retry = 5000L
                synced = app.records
                withTimeoutOrNull(60_000) {
                    snapshotFlow { app.records }.first { it != synced }
                    delay(900)
                }
            } catch (e: Exception) {
                syncStatus = owner to e.userMessage()
                delay(retry)
                retry = (retry * 2).coerceAtMost(60_000)
            }
        }
    }
}

@Composable
fun Account(app: JournalApp) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: Exception) {
                app.message(e.userMessage())
            } finally {
                busy = false
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val local = app.owner == "local"
        SettingsTitle("账号与同步", if (local) "登录后可选择合并本机记录" else "管理云端数据与外部访问")
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            MoonLake(Modifier.size(68.dp).border(1.dp, Rule, CircleShape).padding(3.dp).clip(CircleShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (local) "仅本机" else app.preference(EMAIL).orEmpty(), style = MaterialTheme.typography.titleMedium)
                Text(if (local) "记录保存在此设备" else app.preference(PROJECT).orEmpty(),
                    color = Secondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (local) {
            var url by remember { mutableStateOf(app.preference(PROJECT).orEmpty()) }
            var key by remember { mutableStateOf(app.preference(PUBLIC_KEY).orEmpty()) }
            var email by remember { mutableStateOf(app.preference(EMAIL).orEmpty()) }
            var password by remember { mutableStateOf("") }
            SettingsSection("云端服务")
            SettingsField("Supabase 项目根地址", url, !busy, "https://") { url = it }
            SettingsField("Publishable / anon 公钥", key, !busy, "输入项目公钥") { key = it }
            SettingsSection("账号信息")
            SettingsField("邮箱", email, !busy, "输入登录邮箱") { email = it }
            SettingsField("密码", password, !busy, "输入密码", masked = true) { password = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ run { app.login(Project(url, key), email, password, false) } }, Modifier.weight(1f), enabled = !busy) {
                    Text("登录")
                }
                OutlinedButton({ run { app.login(Project(url, key), email, password, true) } }, Modifier.weight(1f), enabled = !busy) {
                    Text("注册")
                }
            }
        } else {
            SettingsSection("数据与同步")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("云端同步", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(syncStatus?.takeIf { it.first == app.owner }?.second ?: "等待同步",
                    Modifier.weight(1.5f, fill = false), color = Secondary, fontSize = 13.sp)
            }
            HorizontalDivider(color = Rule)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    run {
                        app.connected { sync() }
                        syncStatus = app.owner to "已同步"
                        app.message("同步完成")
                    }
                }, enabled = !busy) { Text("立即同步") }
                OutlinedButton({ run { app.logout() } }, enabled = !busy) { Text("退出登录") }
            }
            var confirm by remember { mutableStateOf(false) }
            TextButton({ confirm = true }, enabled = !busy) { Text("合并本机记录") }
            if (confirm) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text("将本机记录上传到此账户？") },
                text = { Text("仅添加当前账户中从未出现的记录。本机原件会保留。") },
                confirmButton = {
                    TextButton({
                        confirm = false
                        run {
                            app.connected {
                                sync(app.localSnapshot())
                                app.message("本机记录已合并")
                            }
                        }
                    }) { Text("合并") }
                },
                dismissButton = { TextButton({ confirm = false }) { Text("取消") } }
            )
            HorizontalDivider()
            key(app.owner) { Tokens(app, busy, ::run) }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

internal val permissions = mapOf(
    "read" to "读取账本、预算、日程、日记正文、习惯和专注",
    "write:expenses" to "记支出",
    "write:tasks" to "加日程",
    "write:journal" to "写日记"
)

internal fun tokenArgs(name: String, scopes: Set<String>, days: Int?): JsonObject {
    ensureCloud(name.trim().length in 1..60, "请输入 1 至 60 字的令牌名称")
    ensureCloud(scopes.isNotEmpty() && permissions.keys.containsAll(scopes), "请选择有效权限")
    ensureCloud(days != null && days in 1..365, "有效期为 1 至 365 天")
    return buildJsonObject {
        put("p_name", name.trim())
        put("p_scopes", JsonArray(scopes.map { JsonPrimitive(it) }))
        put("p_ttl_days", days)
    }
}

@Composable
private fun Tokens(app: JournalApp, busy: Boolean, submit: (suspend () -> Unit) -> Unit) {
    var name by remember { mutableStateOf("") }
    var days by remember { mutableStateOf("30") }
    var scopes by remember { mutableStateOf(setOf("read")) }
    var tokens by remember { mutableStateOf<JsonArray?>(null) }
    var secret by remember { mutableStateOf("") }
    var armed by remember { mutableStateOf("") }
    suspend fun reload() {
        tokens = app.connected { rpc("api_token_list").jsonArray }
    }
    Text("外部 AI 接入", style = MaterialTheme.typography.titleLarge)
    SettingsField("令牌名称", name, !busy, "输入接入应用名称") { name = it }
    SettingsField("有效天数（1–365）", days, !busy, "输入天数") { days = it }
    SettingsSection("访问权限")
    for ((scope, label) in permissions) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(scope in scopes, { scopes = if (it) scopes + scope else scopes - scope }, enabled = !busy)
            Text(label)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({
            submit {
                val args = tokenArgs(name, scopes, days.toIntOrNull())
                secret = app.connected { rpc("api_token_create", args).jsonObject.field("token") }
                ensureCloud(secret.isNotBlank(), "未收到令牌，请检查现有令牌列表")
                name = ""
                reload()
            }
        }, enabled = !busy && secret.isBlank()) { Text("生成令牌") }
        OutlinedButton({ submit { reload() } }, enabled = !busy) { Text("刷新列表") }
    }
    if (secret.isNotEmpty()) {
        Text("请长按复制，关闭后无法再次查看。")
        SelectionContainer { Text(secret) }
        TextButton({ secret = "" }) { Text("关闭令牌") }
    }
    if (tokens?.isEmpty() == true) Text("还没有令牌")
    tokens?.forEach { element ->
        val token = element.jsonObject
        val id = token.field("id")
        val expires = token.field("expires_at")
        val revoked = token.field("revoked_at").isNotEmpty()
        val expired = runCatching { Instant.parse(expires) <= Clock.System.now() }.getOrDefault(false)
        HorizontalDivider()
        Text(token.field("name"), style = MaterialTheme.typography.titleSmall)
        Text(token["scopes"]?.jsonArray?.joinToString("、") {
            val scope = it.jsonPrimitive.content
            if (scope == "read") "读取" else permissions[scope] ?: scope
        }.orEmpty())
        Text("到期 " + expires.take(10) + when {
            revoked -> " · 已撤销"
            expired -> " · 已过期"
            else -> ""
        })
        if (!revoked) TextButton({
            if (armed == id) {
                armed = ""
                submit {
                    app.connected { rpc("api_token_revoke", buildJsonObject { put("p_id", id) }) }
                    reload()
                }
            } else armed = id
        }, enabled = !busy) { Text(if (armed == id) "再次点击撤销" else "撤销") }
    }
}
