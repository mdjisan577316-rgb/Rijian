package cn.rijian.daily.weather

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.rijian.daily.Cinnabar
import cn.rijian.daily.JournalApp
import cn.rijian.daily.Rule
import cn.rijian.daily.Secondary
import kotlin.time.Clock
import kotlinx.coroutines.*

private const val WEATHER_KEY = "weather.city.v1"
private const val PROVIDER = "https://open-meteo.com/"

@Composable
private fun rememberWeather(app: JournalApp): WeatherSession {
    val account = app.owner
    val epoch = app.generation
    return remember(app, account, epoch) {
        WeatherSession(
            OpenMeteo(app.client),
            currentAccount = { app.weatherTestBuild && account == app.owner && epoch == app.generation },
            read = { withContext(Dispatchers.Default) { app.preference(WEATHER_KEY) } },
            save = { value ->
                withContext(Dispatchers.Default) {
                    app.putSessionPreference(account, epoch, WEATHER_KEY, value)
                }
            }
        )
    }
}

@Composable
private fun Reading(report: CityWeather, compact: Boolean) {
    var now by remember(report) { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(report) {
        // Also recheck the clock if the user changes it while the page is open.
        while (report.fresh(now)) {
            delay(report.remainingMillis(now).coerceIn(1L, 60_000L))
            now = Clock.System.now()
        }
    }
    if (!report.fresh(now)) return
    Text(buildAnnotatedString {
        if (compact) append("${report.city.name} ")
        else append("当地 ${report.time} · ")
        append(report.summary)
        if (report.cooler) append("  明日风凉，出门添衣。")
        append("  ")
        withLink(LinkAnnotation.Url(PROVIDER)) { append("Open-Meteo") }
    }, color = Secondary, fontSize = 12.sp, lineHeight = 18.sp)
}

@Composable
internal fun HomeWeather(app: JournalApp) {
    if (!app.weatherTestBuild || app.route != "home") return
    val session = rememberWeather(app)
    // A home visit never sends a query, even when the user has enabled weather.
    key(session) {
        var report by remember { mutableStateOf<CityWeather?>(null) }
        LaunchedEffect(session) {
            report = try {
                session.load()?.report
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        report?.let { Reading(it, compact = true) }
    }
}

@Composable
internal fun WeatherSettings(app: JournalApp) {
    if (!app.weatherTestBuild || app.route != "more") return
    val session = rememberWeather(app)
    key(session) { WeatherControls(session) }
}

@Composable
private fun WeatherControls(session: WeatherSession) {
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf<WeatherChoice?>(null) }
    var query by remember { mutableStateOf("") }
    var cities by remember { mutableStateOf(emptyList<WeatherCity>()) }
    var notice by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(session) {
        try {
            choice = session.load()
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notice = "天气设置读取失败，请重新打开此页。"
        }
    }

    fun submit(writing: Boolean, failure: String, block: suspend () -> Unit) {
        if (saving) return
        request?.cancel()
        notice = ""
        saving = writing
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ensureActive()
                notice = failure
            } finally {
                if (request == coroutineContext[Job]) {
                    saving = false
                    request = null
                }
            }
        }
        request = job
        job.start()
    }

    fun select(next: WeatherChoice?) {
        submit(true, "天气设置未保存，请重试。") {
            session.select(next)
            currentCoroutineContext().ensureActive()
            choice = next
            cities = emptyList()
            query = ""
        }
    }

    val enabled = choice != null
    val idle = request == null
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
        .toggleable(enabled, enabled = loaded && !saving, role = Role.Switch) {
            select(if (it) WeatherChoice() else null)
        }, verticalAlignment = Alignment.CenterVertically) {
        Text("首页天气", Modifier.weight(1f), fontSize = 16.sp)
        Switch(enabled, onCheckedChange = null, enabled = loaded && !saving)
    }
    if (enabled) {
        Text("手动选择城市，无需定位。搜索时向 Open-Meteo 发送城市名，刷新时发送城市坐标和时区。关闭后清除本账号的城市和天气缓存。",
            color = Secondary, style = MaterialTheme.typography.bodySmall)
        choice?.city?.let { city ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(city.name)
                    Text(city.region.ifBlank { city.zone.id }, color = Secondary,
                        style = MaterialTheme.typography.bodySmall)
                }
                TextButton(enabled = idle, onClick = {
                    submit(false, "天气暂时无法更新，请检查网络后重试。") {
                        val result = session.refresh()
                        currentCoroutineContext().ensureActive()
                        if (result != null) choice = result
                    }
                }) { Text("刷新天气", color = Cinnabar) }
            }
            choice?.report?.let { Reading(it, compact = false) }
            Text("手动刷新后，首页最多显示一小时，当地零点失效。", color = Secondary,
                style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, onValueChange = {
                query = it.take(60)
                cities = emptyList()
                notice = ""
            }, modifier = Modifier.weight(1f), singleLine = true, enabled = idle,
                label = { Text(if (choice?.city == null) "城市名（至少两字）" else "切换城市") })
            TextButton(enabled = idle && query.trim().length >= 2, onClick = {
                val term = query
                cities = emptyList()
                submit(false, "城市搜索失败，请检查网络后重试。") {
                    val result = session.search(term)
                    currentCoroutineContext().ensureActive()
                    cities = result
                    if (result.isEmpty()) notice = "未找到匹配城市，请换个名称。"
                }
            }) { Text("搜索") }
        }
        cities.forEach { city ->
            Column(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                .clickable(enabled = !saving) { select(WeatherChoice(city)) }.padding(vertical = 6.dp)) {
                Text(listOf(city.name, city.region).filter { it.isNotBlank() }.joinToString(" · "))
                Text("${city.zone.id}  ${city.latitude}, ${city.longitude}", color = Secondary,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (!idle) Text(if (saving) "保存中…" else "查询中…", color = Secondary, fontSize = 12.sp)
        Text(buildAnnotatedString {
            append("天气由 ")
            withLink(LinkAnnotation.Url(PROVIDER)) { append("Open-Meteo") }
            append(" 提供，地名来自 ")
            withLink(LinkAnnotation.Url("https://www.geonames.org/")) { append("GeoNames") }
            append(" · ")
            withLink(LinkAnnotation.Url("https://creativecommons.org/licenses/by/4.0/")) { append("CC BY 4.0") }
            append("。天气已转为中文，气温取整，降温提示按两日最低温计算。仅限非商业测试。")
        }, color = Secondary, style = MaterialTheme.typography.bodySmall)
    }
    if (notice.isNotBlank()) Text(notice, color = Cinnabar, style = MaterialTheme.typography.bodySmall)
    HorizontalDivider(Modifier.padding(top = if (enabled) 10.dp else 0.dp), color = Rule, thickness = .5.dp)
}
