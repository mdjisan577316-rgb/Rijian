package cn.rijian.daily.diary

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

internal fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal val JsonObject.rowId get() = field("id")
internal fun JsonObject.rows(key: String) = (get(key) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

internal fun journalRow(id: String, parent: String = "", text: String = "", image: String = "") =
    buildJsonObject {
        put("id", id)
        put("parent", parent)
        put("text", text)
        put("image", image)
    }

internal fun validDate(value: String) = value.length == 10 && value >= "1900-01-01" &&
    runCatching { LocalDate.parse(value).toString() == value }.getOrDefault(false)

private val clockPattern = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")

internal fun noteRow(id: String, date: String, time: String, text: String): JsonObject {
    require(validDate(date) && clockPattern.matches(time))
    require(text.isNotBlank() && text.length <= 5000)
    return buildJsonObject {
        put("id", id)
        put("date", date)
        put("time", time)
        put("text", text.trim())
    }
}

internal fun childId(prefix: String, parent: String, newId: () -> String): String =
    prefix + if (parent.length + prefix.length <= 128) parent else newId()

internal fun profileChanges(
    original: Map<String, JsonObject>, nickname: String, signature: String, avatar: String, cover: String
): List<JsonObject> = buildList {
    for ((key, value) in mapOf("nickname" to nickname, "signature" to signature)) {
        if (value != original[key]?.field("text").orEmpty()) add(journalRow(key, text = value.trim()))
    }
    for ((key, value) in mapOf("avatar" to avatar, "cover" to cover)) {
        if (value != original[key]?.field("image").orEmpty()) add(journalRow(key, image = value))
    }
}

internal data class Entry(val note: JsonObject, val children: List<JsonObject>) {
    val pins = children.filter { it.rowId.startsWith("pin") }
    val photos = children.filter { it.field("image").isNotEmpty() }
    val additions = children.filter { it.rowId.startsWith("add") }
        .sortedWith(compareBy({ it.field("text") }, { it.rowId }))
    val searchText = (listOf(note) + children).joinToString(" ") { it.field("text") }
}

internal fun JsonObject.entriesForDiary(): List<Entry> {
    val children = rows("journal").groupBy { it.field("parent") }
    return rows("notes").map { Entry(it, children[it.rowId].orEmpty()) }
        .sortedWith(compareByDescending<Entry> { it.pins.isNotEmpty() }
            .thenByDescending { it.note.field("date") }
            .thenByDescending { it.note.field("time") }
            .thenByDescending { it.note.rowId })
}

internal fun List<Entry>.matching(date: String, query: String) = filter {
    (date.isEmpty() || it.note.field("date") == date) && it.searchText.contains(query.trim(), ignoreCase = true)
}

internal val moods = mapOf("happy" to "开心", "calm" to "平静", "okay" to "还好", "low" to "低落", "sad" to "难过")
internal val tags = mapOf(
    "focused" to "专注", "fulfilled" to "充实", "relaxed" to "放松", "tired" to "疲惫",
    "anxious" to "焦虑", "stressed" to "压力大", "uncertain" to "迷茫"
)

internal fun validMoodDate(date: String) = validDate(date) && date <= "2100-12-31"

internal data class DailyMood(val date: String, val mood: String = "", val statuses: Set<String> = emptySet()) {
    val id get() = "mood" + date.replace("-", "")
    val description get() = (listOfNotNull(moods[mood]) + tags.filterKeys { it in statuses }.values)
        .joinToString(" · ")

    fun validate() {
        require(validMoodDate(date))
        require(mood.isEmpty() || mood in moods)
        require(tags.keys.containsAll(statuses))
    }

    fun row(): JsonObject? {
        validate()
        if (mood.isEmpty() && statuses.isEmpty()) return null
        val payload = buildJsonObject {
            put("mood", mood)
            putJsonArray("statuses") { tags.keys.filter { it in statuses }.forEach { add(it) } }
        }
        return journalRow(id, text = payload.toString())
    }
}

private val moodPattern = Regex("mood[0-9]{8}")

internal fun decodeMood(row: JsonObject): DailyMood? {
    val id = row.rowId
    if (!moodPattern.matches(id) || row.field("parent") != "" || row.field("image") != "") return null
    val date = id.substring(4, 8) + "-" + id.substring(8, 10) + "-" + id.substring(10)
    return runCatching {
        val data = Json.parseToJsonElement(row.field("text")).jsonObject
        val mood = data.getValue("mood").jsonPrimitive
        require(mood.isString)
        val statuses = data.getValue("statuses").jsonArray.map { it.jsonPrimitive.content }
        require(statuses.distinct().size == statuses.size)
        require(mood.content.isNotEmpty() || statuses.isNotEmpty())
        DailyMood(date, mood.content, statuses.toSet()).also { it.validate() }
    }.getOrNull()
}
