package cn.rijian.daily

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.unit.dp
import cn.rijian.daily.assistant.Assistant
import cn.rijian.daily.cloud.*
import cn.rijian.daily.diary.Mood
import cn.rijian.daily.finance.*
import cn.rijian.daily.planner.Focus
import cn.rijian.daily.planner.Habits
import cn.rijian.daily.records.Records
import io.ktor.client.HttpClient
import kotlinx.coroutines.*

internal val LocalReduceMotion = staticCompositionLocalOf { false }

interface UpgradeSource {
    suspend fun legacy(owner: String): String?
}

@Composable
fun Rijian(host: Host, device: DeviceFeatures? = null, launchDay: String? = null, review: Boolean = false, reduceMotion: Boolean = false, demoEnabled: Boolean = false, buildLabel: String? = null) {
    val db = remember(host) { database(host) }
    val client = remember { HttpClient { followRedirects = false } }
    DisposableEffect(db) { onDispose { db.close(); client.close() } }
    var app by remember { mutableStateOf<JournalApp?>(null) }
    var failure by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    // 恢复演示只用内存，不切换持久账号，也不修改迁移标记。
    var recoveryDemo by remember { mutableStateOf(false) }
    val store = remember(db) { RoomStore(db) }
    LaunchedEffect(attempt, launchDay) {
        if (app != null && (launchDay == null || app?.isDemo == false)) return@LaunchedEffect
        try {
            val next = withContext(Dispatchers.Default) {
                if (demoEnabled && launchDay == null && (recoveryDemo ||
                    (store.read("preview") != "off" && store.read("active").let { it == null || it == "local" }))) {
                    val sample = JournalApp(DemoHost(host), DemoStore(), client, weatherTestBuild = demoEnabled)
                    val data = loadDemo(sample.today)
                    sample.applySync(data, Records.addMissing(sample.records, data))
                    sample
                } else JournalApp(host, store, client, weatherTestBuild = demoEnabled)
            }
            if (demoEnabled && launchDay == null) next.switchDemo = { enable ->
                if (recoveryDemo) {
                    if (!enable) {
                        recoveryDemo = false
                        failure = false
                        app = null
                        attempt++
                    }
                } else {
                    runCatching { store.write("preview", if (enable) "on" else "off") }
                        .onSuccess { app = null; attempt++ }
                        .onFailure { next.message("切换失败，请检查存储空间") }
                }
            }
            next.buildLabel = buildLabel
            app = next
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            failure = true
        }
    }
    var intro by remember { mutableStateOf(firstLaunch && !reduceMotion) }
    LaunchedEffect(Unit) { firstLaunch = false }
    PaperTheme {
        Box(Modifier.fillMaxSize()) {
            val current = app
            var ready by remember(current, current?.owner) { mutableStateOf(false) }
            LaunchedEffect(current, current?.owner, attempt) {
                if (current == null) return@LaunchedEffect
                try {
                    if (!current.isDemo && host is UpgradeSource) current.migrate(retry = attempt > 0, read = host::legacy)
                    ready = true
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    failure = true
                }
            }
            LaunchedEffect(current, launchDay, review) {
                if (launchDay != null && cn.rijian.daily.diary.validDate(launchDay)) {
                    current?.open(if (review) "review" else "plan", launchDay)
                }
            }
            if (failure || !ready || current == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (failure) Column(Modifier.verticalScroll(rememberScrollState()).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        buildLabel?.let { Text(it) }
                        Text("账本读取中断，原有记录已保留。请重试，暂时不要清除应用数据。")
                        Button({ failure = false; recoveryDemo = false; app = null; attempt++ }) { Text("重新读取") }
                        if (demoEnabled && launchDay == null && !recoveryDemo) {
                            TextButton({ recoveryDemo = true; failure = false; app = null; attempt++ }) {
                                Text("返回临时演示（不修改原账本）")
                            }
                            Text("演示记录只在本次会话有效，不能替代个人账本。")
                        }
                    }
                    else CircularProgressIndicator()
                }
            } else key(current, current.generation) {
                if (!current.isDemo) {
                    AutoSync(current)
                    device?.Observe(current)
                }
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                    MainScreen(current, device.takeUnless { current.isDemo }, reduceMotion)
                }
            }
            if (intro) MoonIntro { intro = false }
        }
    }
}

private var firstLaunch = true

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun MainScreen(app: JournalApp, device: DeviceFeatures?, reduceMotion: Boolean) {
    val snackbar = remember { SnackbarHostState() }
    val restoreScope = rememberCoroutineScope()
    LaunchedEffect(app.notice) {
        app.notice?.let {
            snackbar.showSnackbar(it)
            app.notice = null
        }
    }
    LaunchedEffect(app) {
        while (isActive) {
            app.today = currentDate()
            delay(15000)
        }
    }
    BackHandler(app.route != "home") { app.back() }
    val pager = rememberPagerState(initialPage = tabs.keys.indexOf(app.route).coerceAtLeast(0)) { tabs.size }
    Scaffold(
        containerColor = Color.Transparent,
        modifier = Modifier.imePadding(),
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { if (app.route in tabs) TabStrip(app, pager) }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            Sheets(app, pager, device != null, reduceMotion)
            if (app.route !in tabs) key(app.route, app.routeDate, app.recordId, app.mode) {
                val enter = remember { Animatable(if (reduceMotion) 1f else 0f) }
                LaunchedEffect(enter) { enter.animateTo(1f, tween(260)) }
                Surface(Modifier.fillMaxSize().graphicsLayer {
                    translationX = (1f - enter.value) * 36.dp.toPx()
                    alpha = enter.value
                }, color = Paper) {
                    Column {
                        if (app.route != "ai") TextButton(app::back) { Text("‹  返回", color = Secondary) }
                        when (app.route) {
                            "mood" -> Mood(app)
                            "review" -> Review(app)
                            "budget" -> Budget(app)
                            "focus" -> Focus(app, reduceMotion)
                            "habits" -> Habits(app, reduceMotion)
                            "ai" -> Assistant(app, reduceMotion)
                            "account" -> Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { Account(app) }
                            else -> device?.Panel(app, app.route)
                        }
                    }
                }
            }
        }
    }
    app.pending?.let { source ->
        AlertDialog(
            onDismissRequest = { app.pending = null },
            title = { Text("恢复备份") },
            text = { Text("备份共 ${Records.flat(source).size} 条记录，将替换当前账本。" +
                if (app.owner != "local") "变更会同步到云端。" else "") },
            confirmButton = { TextButton({ restoreScope.launch { runCatching { app.restore() }.onFailure { if (isActive) app.message("恢复失败") } } }) { Text("替换") } },
            dismissButton = { TextButton({ app.pending = null }) { Text("取消") } }
        )
    }
}

