package cn.rijian.daily.records

import kotlinx.serialization.json.*

internal val recordId = Regex("[a-z0-9]{1,128}")
internal val photoRef = Regex("photos/[a-f0-9]{64}\\.jpg")
internal const val jpegPrefix = "data:image/jpeg;base64,"
private val jpegData = Regex("/9j/[A-Za-z0-9+/]+=*")
private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
private val monthPattern = Regex("[0-9]{4}-(0[1-9]|1[0-2])")
private val timePattern = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
private val moodId = Regex("mood[0-9]{8}")
private val expenses = setOf("餐饮", "交通", "购物", "饮品", "住房", "娱乐", "医疗", "学习", "人情", "其他")
private val income = setOf("工资", "奖金", "兼职", "红包", "其他")
private val moods = setOf("", "happy", "calm", "okay", "low", "sad")
private val statuses = setOf("focused", "fulfilled", "relaxed", "tired", "anxious", "stressed", "uncertain")
private const val maxCents = 9_999_999_999L

private fun JsonElement.string(): String {
    require(this is JsonPrimitive && isString)
    return content
}

internal fun JsonObject.string(name: String) = getValue(name).string()

private fun JsonElement.flag(): Boolean {
    require(this is JsonPrimitive && !isString)
    return boolean
}

// JS 会把 1.0、1e0 等数值读作同一个整数，写回时统一为整数。
internal fun JsonElement.integer(min: Long, max: Long): Long {
    require(this is JsonPrimitive && !isString)
    val value = double
    val number = value.toLong()
    require(number in min..max && number.toDouble() == value)
    return number
}

private fun checkDate(date: String) {
    require(datePattern.matches(date) && date >= "1900-01-01")
    val year = date.take(4).toInt()
    val last = when (date.substring(5, 7).toInt()) {
        2 -> if (year % 400 == 0 || year % 4 == 0 && year % 100 != 0) 29 else 28
        4, 6, 9, 11 -> 30
        in 1..12 -> 31
        else -> 0
    }
    require(date.takeLast(2).toInt() in 1..last)
}

private fun JsonObject.done(habit: Boolean): JsonArray {
    val days = getValue("done").jsonArray
    require(!habit || days.size <= 3660)
    val dates = days.map { it.string().also(::checkDate) }
    require(dates.distinct().size == dates.size)
    return if (habit) JsonArray(dates.sorted().map { JsonPrimitive(it) }) else days
}

private fun checkMood(id: String, text: String) {
    val date = id.substring(4, 8) + "-" + id.substring(8, 10) + "-" + id.takeLast(2)
    checkDate(date)
    require(date <= "2100-12-31")
    val payload = Json.parseToJsonElement(text).jsonObject
    val mood = payload.string("mood")
    val tags = payload.getValue("statuses").jsonArray.map { it.string() }
    require(mood in moods && (mood.isNotEmpty() || tags.isNotEmpty()))
    require(tags.all { it in statuses } && tags.distinct().size == tags.size)
}

private fun JsonObject.journalRow(id: String): JsonObject {
    val parent = string("parent")
    val text = string("text")
    val image = string("image")
    require(parent.isEmpty() || recordId.matches(parent))
    require(text.length <= 5000)
    val ref = photoRef.matches(image)
    require(image.isEmpty() || ref || (image.length <= 220000 &&
        image.startsWith(jpegPrefix) && jpegData.matches(image.substring(jpegPrefix.length))))
    if (moodId.matches(id)) {
        require(parent.isEmpty() && image.isEmpty())
        checkMood(id, text)
    }
    if (id == "nickname") require(parent.isEmpty() && image.isEmpty() && text.length <= 40)
    val size = if (ref) get("imageBytes")?.integer(1, 165000) else null
    return buildJsonObject {
        put("id", id)
        put("parent", parent)
        put("text", text)
        put("image", image)
        if (size != null) {
            put("imageMime", "image/jpeg")
            put("imageBytes", size)
        }
    }
}

internal fun JsonObject.cleanRow(list: String): JsonObject {
    val row = this
    val id = string("id")
    require(recordId.matches(id))
    if (list == "journal") return journalRow(id)
    return buildJsonObject {
        put("id", id)
        if (list in setOf("bills", "tasks", "notes")) {
            put("date", row.string("date").also(::checkDate))
            if (list != "bills" || "time" in row) {
                put("time", row.string("time").also { require(timePattern.matches(it)) })
            }
        }
        when (list) {
            "bills" -> {
                val type = row.string("type")
                val category = row.string("category")
                require(type == "out" && category in expenses || type == "in" && category in income)
                put("type", type)
                put("category", category)
                put("amount", row.getValue("amount").integer(1, maxCents))
                put("note", row.string("note").also { require(it.length <= 80) })
            }
            "tasks", "habits" -> {
                put("title", row.string("title").also { require(it.isNotBlank() && it.length <= 60) })
                if (list == "tasks") {
                    val lead = row.getValue("lead").integer(-1, 60)
                    require(lead in setOf(-1L, 0L, 5L, 10L, 15L, 30L, 60L))
                    val repeat = row.string("repeat")
                    require(repeat in setOf("none", "daily", "weekdays", "weekly"))
                    put("lead", lead)
                    put("repeat", repeat)
                }
                put("done", row.done(list == "habits"))
            }
            "notes" -> put("text", row.string("text").also { require(it.isNotBlank() && it.length <= 5000) })
            "focus" -> {
                val start = row.getValue("start").integer(1, 4102444800000L)
                put("start", start)
                put("end", row.getValue("end").integer(start, 4102444800000L))
                put("durationMs", row.getValue("durationMs").integer(1, 86400000))
                put("subject", row.string("subject").also { require(it.length <= 60) })
                val taskId = row["taskId"]?.string().orEmpty()
                if (taskId.isNotEmpty()) {
                    require(recordId.matches(taskId))
                    put("taskId", taskId)
                }
            }
            "budgets" -> {
                val month = row.string("month")
                require(monthPattern.matches(month) && id == "m" + month.replace("-", ""))
                put("month", month)
                put("total", row.getValue("total").integer(0, maxCents))
                putJsonObject("categories") {
                    for ((name, limit) in row.getValue("categories").jsonObject) {
                        require(name in expenses)
                        put(name, limit.integer(0, maxCents))
                    }
                }
                put("warn", row.getValue("warn").flag())
            }
            else -> error("未知记录类型")
        }
    }
}

internal fun cleanSnapshot(snapshot: JsonObject): JsonObject = buildJsonObject {
    put("version", snapshot.getValue("version").integer(1, 1))
    for (list in Records.lists) {
        val rows = snapshot[list]
        require(rows != null || list != "bills" && list != "tasks")
        val seen = mutableSetOf<String>()
        putJsonArray(list) {
            for (value in rows?.jsonArray.orEmpty()) {
                val row = value.jsonObject.cleanRow(list)
                require(seen.add(row.string("id"))) { "重复记录 $list" }
                add(row)
            }
        }
    }
    put("hidden", snapshot.getValue("hidden").flag())
}
