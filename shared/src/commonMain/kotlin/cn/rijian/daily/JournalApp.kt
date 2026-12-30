package cn.rijian.daily

import androidx.compose.runtime.*
import cn.rijian.daily.records.Records
import io.ktor.client.HttpClient
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.serialization.json.*

private data class Page(val route: String, val date: String?, val recordId: String?, val mode: String?)
private val start = Page("home", null, null, null)
private val empty = JsonObject(emptyMap())

internal fun currentDate() = Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()

class JournalApp(val host: Host, private val store: Store, val client: HttpClient, internal val weatherTestBuild: Boolean = false) {
    internal var buildLabel: String? = null
    val isDemo = host is DemoHost
    internal var switchDemo: ((Boolean) -> Unit)? = null
    var owner by mutableStateOf(store.read("active") ?: "local")
        private set
    private val writer = Mutex()
    private var book by mutableStateOf(load(owner), referentialEqualityPolicy())
    private fun maskKey(account: String) = "pref:" + account.length + ":" + account + ":display.mask"
    private fun withMask(data: JsonObject, flag: Boolean) =
        JsonObject(data + ("hidden" to JsonPrimitive(flag)))
    private fun maskedFor(account: String, data: JsonObject): JsonObject {
        val saved = store.read(maskKey(account))?.toBooleanStrictOrNull()
        return if (saved == null) data else withMask(data, saved)
    }
    val snapshot get() = book.getValue("snapshot").jsonObject
    val records get() = book.getValue("records").jsonObject
    var today by mutableStateOf(currentDate())
        internal set
    private var pages by mutableStateOf(listOf(start))
    val route get() = pages.last().route
    val routeDate get() = pages.last().date
    val recordId get() = pages.last().recordId
    val mode get() = pages.last().mode
    internal var notice by mutableStateOf<String?>(null)
    internal var pending by mutableStateOf<JsonObject?>(null)
    internal var generation by mutableIntStateOf(0)
    private var preferenceVersion by mutableIntStateOf(0)

    fun id(): String = Uuid.random().toHexString()
    fun message(text: String) { notice = text }
    fun open(route: String, date: String? = null, recordId: String? = null, mode: String? = null) {
        val page = Page(route, date, recordId, mode)
        pages = when {
            page == start -> listOf(start)
            page == pages.last() -> pages
            else -> pages.takeLast(15) + page
        }
    }
    internal fun tab(route: String) {
        pages = listOf(start)
        if (route != "home") open(route)
    }
    internal fun back() {
        pages = if (pages.size > 1) pages.dropLast(1) else listOf(start)
    }

    private fun load(account: String): JsonObject {
        val text = store.read("book:$account") ?: return envelope(maskedFor(account, Records.empty()), empty)
        val data = Json.parseToJsonElement(text).jsonObject
        return envelope(maskedFor(account, Records.validate(data.getValue("snapshot").jsonObject)),
            Records.merge(empty, data.getValue("records").jsonObject))
    }
    private fun envelope(snapshot: JsonObject, records: JsonObject) = buildJsonObject {
        put("snapshot", snapshot)
        put("records", records)
    }
    fun localSnapshot(): JsonObject = load("local").getValue("snapshot").jsonObject

    // FIFO acquisition happens in the caller. Unlock on the worker before resuming
    // the caller so that legacy synchronous callers can never deadlock the UI loop.
    internal suspend fun <T> ordered(action: () -> T): T {
        val account = owner
        val epoch = generation
        val job = currentCoroutineContext()[Job]
        writer.lock()
        return withContext(NonCancellable + Dispatchers.Default) {
            try {
                job?.ensureActive()
                check(account == owner && epoch == generation) { "账本已切换，请重试" }
                action()
            } finally {
                writer.unlock()
            }
        }
    }

    internal suspend fun selectOwner(account: String) = ordered {
        if (account == owner) return@ordered
        val next = load(account)
        store.write("active", account)
        Snapshot.withMutableSnapshot {
            owner = account
            book = next
            pending = null
            notice = null
            pages = listOf(start)
            (host as? DemoHost)?.chatHistory = emptyList()
            generation++
        }
    }
    fun switchOwner(owner: String) = runBlocking { selectOwner(owner) }

    private fun key(key: String) = "${owner.length}:$owner:$key"
    fun preference(key: String): String? {
        preferenceVersion
        return store.read("pref:" + key(key))
    }
    fun putPreference(key: String, value: String?) = putSessionPreference(owner, generation, key, value)
    internal fun putSessionPreference(account: String, epoch: Int, name: String, value: String?) {
        check(account == owner && epoch == generation) { "账本已切换" }
        store.write("pref:" + account.length + ":" + account + ":" + name, value)
        if (account == owner && epoch == generation) preferenceVersion++
    }
    fun secret(key: String): String? = host.secret(key(key))
    fun putSecret(key: String, value: String?) = host.putSecret(key(key), value)

    // 队列回执及云端提交依赖持久化成功，事务提交前不发布界面状态。
    internal val drafts = DiaryDrafts(this, store)

    internal fun publishDiary(next: JsonObject, slot: String, remaining: String?) {
        commit(next, draftsSlot = slot, remaining = remaining)
    }

    private fun commit(
        next: JsonObject, versions: JsonObject = Records.diff(records, snapshot, next),
        draftsSlot: String? = null, remaining: String? = null
    ) {
        val updated = envelope(next, versions)
        if (draftsSlot == null) store.write("book:$owner", updated.toString())
        else (store as DraftStore).publish("book:$owner", updated.toString(), draftsSlot, remaining)
        book = updated
    }
    internal suspend fun writeChange(transform: (JsonObject) -> JsonObject) {
        ordered {
            val latest = snapshot
            val proposed = transform(latest)
            if (latest != proposed) commit(proposed)
        }
    }
    internal suspend fun writeEdit(list: String, row: JsonObject) {
        writeChange { Records.edit(it, list, row) }
    }
    internal suspend fun writeDelete(list: String, id: String) {
        writeChange { Records.delete(it, list, id) }
    }

    // Legacy payment and timer acknowledgements still depend on synchronous success.
    fun edit(list: String, row: JsonObject) = runBlocking { writeEdit(list, row) }
    internal fun change(transform: (JsonObject) -> JsonObject): Boolean = try {
        runBlocking { writeChange(transform) }
        true
    } catch (error: Exception) {
        message("保存失败，请检查内容和存储空间")
        false
    }
    fun delete(list: String, id: String) = runBlocking { writeDelete(list, id) }

    internal suspend fun writeHidden(value: Boolean) {
        ordered {
            store.write(maskKey(owner), value.toString())
            book = envelope(withMask(snapshot, value), records)
        }
    }
    fun setHidden(value: Boolean) {
        try { runBlocking { writeHidden(value) } }
        catch (_: Exception) { message("金额显示设置保存失败，请重试") }
    }

    internal suspend fun acceptSync(
        next: JsonObject, versions: JsonObject, expected: JsonObject, previous: JsonObject
    ): Boolean = ordered {
        if (snapshot !== expected || records !== previous) return@ordered false
        val validated = maskedFor(owner, Records.validate(next))
        commit(validated, Records.merge(empty, versions))
        true
    }
    fun applySync(snapshot: JsonObject, records: JsonObject) {
        val expected = this.snapshot
        val previous = this.records
        check(runBlocking { acceptSync(snapshot, records, expected, previous) })
    }

    internal suspend fun migrate(retry: Boolean = false, read: suspend (String) -> String?) {
        val account = owner
        val epoch = generation
        val slot = "book:$account"
        val marker = "migration:$account"
        val needed = ordered {
            if (store.read(slot) != null) return@ordered false
            check(retry || store.read(marker) == null) { "上次迁移未完成" }
            store.write(marker, "reading")
            true
        }
        if (!needed) return
        val raw = read(account)
        ordered {
            if (epoch != generation || account != owner || store.read(slot) != null) return@ordered
            if (raw == null) {
                // The reader only returns null after checking both legacy stores.
                commit(snapshot, records)
            } else {
                val (original, versions) = validatedImport(raw, account)
                commit(maskedFor(account, original), versions)
                message("已迁移旧版数据")
            }
            // A durable book takes precedence over a leftover interrupted marker.
            runCatching { store.write(marker, null) }
        }
    }
    fun pickImage(onImage: (String) -> Unit) {
        val token = generation
        host.pickImage { if (token == generation && it.isNotEmpty()) onImage(it) }
    }
    internal fun importFile() {
        val token = generation
        host.importBackup { raw ->
            if (token == generation) {
                runCatching { pending = Records.restore(raw) }
                    .onFailure { message("备份格式或图片无效，已保留现有记录") }
            }
        }
    }
    internal suspend fun restore() {
        val source = pending ?: return
        ordered {
            check(pending === source)
            commit(maskedFor(owner, source))
            pending = null
            (host as? DemoHost)?.chatHistory = emptyList()
            generation++
            message("已恢复备份")
        }
    }
}
