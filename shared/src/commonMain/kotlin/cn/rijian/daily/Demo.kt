package cn.rijian.daily

import cn.rijian.daily.diary.DailyMood
import cn.rijian.daily.diary.journalRow
import cn.rijian.daily.diary.noteRow
import cn.rijian.daily.finance.*
import cn.rijian.daily.planner.MINUTE
import cn.rijian.daily.planner.Timer
import cn.rijian.daily.records.Records
import cn.rijian.daily.resources.Res
import kotlin.io.encoding.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.*
import kotlinx.serialization.json.*

// 与 Room、系统密钥和后台服务隔离。每次进入都按当天重新生成。
internal class DemoStore : DraftStore {
    override fun publish(book: String, data: String, drafts: String, remaining: String?) {
        values.update { current ->
            val result = current + (book to data)
            if (remaining == null) result - drafts else result + (drafts to remaining)
        }
    }

    private val values = MutableStateFlow<Map<String, String>>(emptyMap())
    override fun read(key: String) = values.value[key]
    override fun write(key: String, value: String?) {
        values.update { if (value == null) it - key else it + (key to value) }
    }
}

internal class DemoHost(source: Host) : Host by source {
    // 只在本次演示内保留文本，离开页面后不重放确认操作。
    internal var chatHistory: List<List<JsonObject>> = emptyList()

    override fun secret(key: String): String? = null
    override fun putSecret(key: String, value: String?) = Unit
    override fun importBackup(done: (String) -> Unit) = Unit
    override fun exportBackup(text: String) = Unit
}

internal suspend fun loadDemo(today: String): JsonObject {
    val photos = List(4) { index ->
        "data:image/jpeg;base64," + Base64.encode(Res.readBytes("files/journal$index.jpg"))
    }
    return demoBook(LocalDate.parse(today), photos)
}

internal fun demoBook(today: LocalDate, photos: List<String>): JsonObject {
    fun date(offset: Int) = today.shiftDay(offset).toString()
    var serial = 0
    val bills = buildJsonArray {
        fun bill(offset: Int, time: String, category: String, note: String, cents: Int) {
            addJsonObject {
                put("id", "bill" + serial++)
                put("date", date(offset))
                put("time", time)
                put("category", category)
                put("note", note)
                put("amount", cents)
                put("type", if (category in incomes) "in" else "out")
            }
        }
        bill(0, "08:10", "餐饮", "早餐 · 豆浆和生煎", 1200)
        bill(0, "08:42", "交通", "地铁一号线", 600)
        bill(0, "09:30", "兼职", "插画稿费", 50000)
        bill(0, "10:05", "学习", "书店 · 山茶文具店", 3800)
        bill(0, "12:25", "餐饮", "午餐 · 两人份定食", 7200)
        for (offset in -68..0) {
            if (date(offset).endsWith("-01")) {
                bill(offset, "08:00", "工资", "月薪", 850000)
            }
            if (today.shiftDay(offset).day in listOf(1, 8, 15, 22)) {
                bill(offset, "09:00", "住房", "工作室周租", 55000)
            }
            if (offset == 0) break
            val n = -offset
            bill(offset, "12:10", "餐饮", listOf("巷口面馆", "食堂午饭", "砂锅粥")[n % 3], 1800 + n * 791 % 4200)
            if (n % 3 == 0) bill(offset, "14:30", "饮品", "桂花拿铁", 2200)
            if (n % 7 == 2) bill(offset, "19:10", "购物", "超市采买", 6800 + n * 359 % 11000)
            if (n % 7 == 4) bill(offset, "20:20", "娱乐", "周末电影", 5800)
            if (n % 7 < 5) bill(offset, "08:40", "交通", "通勤", 600)
        }
    }
    val notes = listOf(
        0 to "窗边的十分钟\n早上把手冲壶搬到了窗边。水刚煮好，阳光也正好落在书页上。读了三页，咖啡还热着。",
        -1 to "湖边的晚霞\n骑到断桥时，最后一艘船正往岸边靠。等我把相机收好，云已经从橘色变成了粉色。",
        -4 to "绕远一点回家\n沿着白墙骑到路的尽头，竟然有一家旧书店。下次要早点来。",
        -6 to "今天修好了那台总是卡纸的打印机。试印的第一张，给小橘画了张肖像。",
        -10 to "周末做了一锅番茄牛腩，带了一小盒给楼下的邻居。晚上她送来一袋橘子。",
        -18 to "给阳台上的薄荷换了大一点的盆。剪下来的几枝泡在玻璃杯里，等它生根。"
    )
    return Records.validate(buildJsonObject {
        put("version", 1)
        put("hidden", false)
        put("bills", bills)
        putJsonArray("notes") {
            notes.forEachIndexed { index, (day, body) ->
                add(noteRow("note$index", date(day), if (day == 0) "08:15" else "19:45", body))
            }
        }
        putJsonArray("journal") {
            add(journalRow("nickname", text = "林禾"))
            add(journalRow("signature", text = "收集散步时遇见的光。"))
            add(journalRow("avatar", image = photos.last()))
            repeat(3) {
                add(journalRow("photo$it", "note$it", image = photos[it]))
                add(journalRow("pinnote$it", "note$it", text = "1"))
            }
            repeat(16) {
                val mood = listOf("calm", "happy", "okay", "happy", "low")[it % 5]
                add(requireNotNull(DailyMood(date(-it), mood, setOf(if (it % 2 == 0) "focused" else "relaxed")).row()))
            }
        }
        putJsonArray("tasks") {
            val tasks = listOf("整理插画终稿", "和编辑确认封面", "湖边慢跑三公里", "读完《山茶文具店》", "取冲洗好的胶卷", "给薄荷换盆")
            tasks.forEachIndexed { i, title ->
                addJsonObject {
                    put("id", "task$i")
                    put("title", title)
                    put("date", date(listOf(0, 0, 0, 0, 1, 3)[i]))
                    put("time", listOf("09:30", "11:00", "17:30", "21:00", "14:15", "08:00")[i])
                    put("lead", -1)
                    put("repeat", "none")
                    putJsonArray("done") { if (i < 2) add(date(0)) }
                }
            }
        }
        putJsonArray("habits") {
            listOf("阅读", "运动", "喝水", "早睡").forEachIndexed { i, title ->
                addJsonObject {
                    put("id", "habit$i")
                    put("title", title)
                    putJsonArray("done") {
                        for (day in -27..0) {
                            if ((day != 0 || i % 2 == 0) && (-day + i) % (5 + i) != 4) add(date(day))
                        }
                    }
                }
            }
        }
        putJsonArray("focus") {
            repeat(14) { day ->
                val start = today.shiftDay(-day).atTime(9, 0).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
                repeat(1 + (day + 2) % 4) { i ->
                    val time = start + i * 35 * MINUTE
                    val timer = Timer("session${day}x$i", false, if (i == 0) "阅读" else "插画", "", 25 * MINUTE, time)
                    add(requireNotNull(timer.record(time + 25 * MINUTE)))
                }
            }
        }
        putJsonArray("budgets") {
            val limits = mapOf("total" to "5200", "餐饮" to "1500", "交通" to "240", "住房" to "2200",
                "饮品" to "180", "购物" to "620", "娱乐" to "300", "学习" to "160")
            for (month in -2..0) add(requireNotNull(budgetRow(today.shiftMonth(month).toString().take(7), limits, true)))
        }
    })
}
