@file:OptIn(kotlin.time.ExperimentalTime::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package cn.rijian.daily.records

import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.serialization.json.*
import okio.ByteString.Companion.toByteString

object Records {
    val lists = listOf("bills", "tasks", "notes", "journal", "habits", "focus", "budgets")
    private val tokenPattern = Regex("[0-9a-f]{24}")
    private const val maxStamp = 9_007_199_254_740_991L

    fun empty(): JsonObject = buildJsonObject {
        put("version", 1)
        for (list in lists) putJsonArray(list) {}
        put("hidden", false)
    }

    fun validate(snapshot: JsonObject): JsonObject = cleanSnapshot(snapshot)

    fun parse(text: String): JsonObject =
        validate(Json.parseToJsonElement(text.removePrefix("\uFEFF")).jsonObject)

    private fun JsonObject.rows(list: String) = getValue(list).jsonArray.map { it.jsonObject }

    fun edit(snapshot: JsonObject, list: String, row: JsonObject): JsonObject {
        require(list in lists)
        val clean = validate(snapshot)
        val value = row.cleanRow(list)
        val rows = clean.rows(list).toMutableList()
        val index = rows.indexOfFirst { it["id"] == value["id"] }
        if (index < 0) rows.add(value) else rows[index] = value
        return JsonObject(clean + (list to JsonArray(rows)))
    }

    fun delete(snapshot: JsonObject, list: String, id: String): JsonObject {
        require(list in lists && recordId.matches(id))
        val clean = validate(snapshot)
        val result = clean.toMutableMap()
        result[list] = JsonArray(clean.rows(list).filterNot { it.string("id") == id })
        if (list == "notes") {
            result["journal"] = JsonArray(clean.rows("journal").filterNot { it.string("parent") == id })
        }
        return JsonObject(result)
    }

    fun mergeLocal(snapshot: JsonObject, incoming: JsonObject): JsonObject {
        val current = validate(snapshot)
        val source = validate(incoming)
        val result = current.toMutableMap()
        for (list in lists) {
            val existing = current.rows(list)
            val ids = existing.mapTo(mutableSetOf()) { it["id"] }
            result[list] = JsonArray(existing + source.rows(list).filterNot { it["id"] in ids })
        }
        return JsonObject(result)
    }

    fun photoPath(bytes: ByteArray): String = "photos/" + bytes.toByteString().sha256().hex() + ".jpg"

    /** load 由调用方绑定当前账号，导出前按 SHA-256 路径校验缓存内容。 */
    fun backup(snapshot: JsonObject, load: (String) -> ByteArray = { error("备份缺少图片") }): String {
        val clean = validate(snapshot)
        val journal = clean.rows("journal").map { row ->
            val image = row.string("image")
            if (!photoRef.matches(image)) return@map row
            val bytes = load(image)
            require(bytes.size in 1..165000)
            require(photoPath(bytes) == image) { "图片完整性校验失败" }
            val embedded = JsonPrimitive(jpegPrefix + Base64.encode(bytes))
            JsonObject(row + ("image" to embedded)).cleanRow("journal")
        }
        return JsonObject(clean + ("journal" to JsonArray(journal))).toString()
    }

    /** 先校验整个备份，再用调用方提供的账号缓存保存图片。旧版内嵌图片也可直接保留。 */
    fun restore(text: String, stage: ((ByteArray) -> String)? = null): JsonObject {
        val clean = parse(text)
        val rows = clean.rows("journal")
        require(rows.none { photoRef.matches(it.string("image")) }) { "备份缺少内嵌图片" }
        val decoded = rows.map { row ->
            val image = row.string("image")
            if (image.isEmpty()) null else Base64.decode(image.substring(jpegPrefix.length).let {
                if ('=' in it) it else it.padEnd((it.length + 3) / 4 * 4, '=')
            })
        }
        if (stage == null) return clean
        val journal = rows.mapIndexed { index, row ->
            val bytes = decoded[index] ?: return@mapIndexed row
            val path = photoPath(bytes)
            require(stage(bytes) == path) { "图片完整性校验失败" }
            JsonObject(row + ("image" to JsonPrimitive(path)))
        }
        return JsonObject(clean + ("journal" to JsonArray(journal)))
    }

    fun flat(snapshot: JsonObject): JsonObject {
        val clean = validate(snapshot)
        return buildJsonObject {
            for (list in lists) for (row in clean.rows(list)) {
                put(list + ":" + row.string("id"), row)
            }
        }
    }

    private fun JsonObject.stamp() = getValue("t").integer(1, maxStamp)

    private fun checkItems(items: JsonObject) {
        for ((key, element) in items) {
            val list = key.substringBefore(':')
            val id = key.substringAfter(':', "")
            require(list in lists && recordId.matches(id))
            val entry = element.jsonObject
            entry.stamp()
            require(tokenPattern.matches(entry.string("k")))
            val value = entry.getValue("v")
            if (value != JsonNull) {
                require(value.jsonObject.string("id") == id)
                value.jsonObject.cleanRow(list)
            }
        }
    }

    fun view(items: JsonObject, hidden: Boolean = false): JsonObject {
        checkItems(items)
        val rows = lists.associateWith { mutableListOf<JsonElement>() }
        val ordered = items.entries.sortedWith(
            compareByDescending<Map.Entry<String, JsonElement>> { it.value.jsonObject.stamp() }
                .thenByDescending { it.key }
        )
        for ((key, entry) in ordered) {
            val value = entry.jsonObject.getValue("v")
            if (value != JsonNull) rows.getValue(key.substringBefore(':')).add(value)
        }
        return validate(buildJsonObject {
            put("version", 1)
            for ((name, values) in rows) put(name, JsonArray(values))
            put("hidden", hidden)
        })
    }

    // k 仅用于同一毫秒内并发写入的确定性排序。图片格式转换不应触发重新打戳。
    private fun entry(time: Long, value: JsonElement): JsonObject = buildJsonObject {
        require(time in 1..maxStamp)
        put("t", time)
        put("k", Random.nextBytes(12).toByteString().hex())
        put("v", value)
    }

    fun diff(
        items: JsonObject,
        before: JsonObject,
        after: JsonObject,
        now: Long = Clock.System.now().toEpochMilliseconds()
    ): JsonObject {
        checkItems(items)
        val old = flat(before)
        val latest = flat(after)
        val result = items.toMutableMap()
        for (key in old.keys + latest.keys) {
            if (old[key] == latest[key]) continue
            val prior = items[key]?.jsonObject?.stamp() ?: 0L
            result[key] = entry(maxOf(now, prior + 1), latest[key] ?: JsonNull)
        }
        return JsonObject(result)
    }

    fun addMissing(
        items: JsonObject,
        source: JsonObject,
        now: Long = Clock.System.now().toEpochMilliseconds()
    ): JsonObject {
        checkItems(items)
        val result = items.toMutableMap()
        // 删除标记永久占用同编号记录，旧备份不能把它重新导入。
        for ((key, row) in flat(source)) if (key !in items) result[key] = entry(now, row)
        return JsonObject(result)
    }

    fun merge(a: JsonObject, b: JsonObject): JsonObject {
        checkItems(a)
        checkItems(b)
        val result = a.toMutableMap()
        for ((key, value) in b) {
            val left = a[key]?.jsonObject
            val right = value.jsonObject
            if (left == null || left.stamp() < right.stamp() ||
                left.stamp() == right.stamp() && left.string("k") < right.string("k")) {
                result[key] = right
            }
        }
        return JsonObject(result)
    }

    fun equal(a: JsonObject, b: JsonObject): Boolean = a.keys == b.keys && a.all { (key, value) ->
        val left = value.jsonObject
        val right = b.getValue(key).jsonObject
        left.stamp() == right.stamp() && left["k"] == right["k"]
    }
}
