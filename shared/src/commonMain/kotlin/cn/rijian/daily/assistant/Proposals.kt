package cn.rijian.daily.assistant

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

private val toolDefinitions = """
[
 {"type":"function","function":{"name":"create_expense","description":"申请新增账单，金额为整数分。支出分类为餐饮、交通、购物、饮品、住房、娱乐、医疗、学习、人情、其他。收入分类为工资、奖金、兼职、红包、其他。",
 "parameters":{"type":"object","properties":{"amountCents":{"type":"integer","minimum":1,"maximum":9999999999},"type":{"type":"string","enum":["in","out"]},"category":{"type":"string"},"note":{"type":"string","maxLength":80},"date":{"type":"string"},"time":{"type":"string"}},"required":["amountCents","type"],"additionalProperties":false}}},
 {"type":"function","function":{"name":"create_task","description":"申请新增日程，lead 为提前提醒分钟数，-1 为不提醒。",
 "parameters":{"type":"object","properties":{"title":{"type":"string","maxLength":60},"repeat":{"type":"string","enum":["none","daily","weekdays","weekly"]},"lead":{"type":"integer","enum":[-1,0,5,10,15,30,60]},"date":{"type":"string"},"time":{"type":"string"}},"required":["title"],"additionalProperties":false}}},
 {"type":"function","function":{"name":"create_diary","description":"申请新增日记。",
 "parameters":{"type":"object","properties":{"text":{"type":"string","maxLength":5000},"date":{"type":"string"},"time":{"type":"string"}},"required":["text"],"additionalProperties":false}}}
]
"""
internal val toolSchemas = Json.parseToJsonElement(toolDefinitions).jsonArray
private val parameters = toolSchemas.map { it.jsonObject.getValue("function").jsonObject }
    .associate { it.string("name") to it.getValue("parameters").jsonObject.getValue("properties").jsonObject }

internal data class Proposal(val list: String, val fields: JsonObject, val summary: String)

internal fun proposal(name: String, arguments: String, today: String, now: String): Proposal? = runCatching {
    val schema = parameters.getValue(name)
    val args = Json.parseToJsonElement(arguments).jsonObject
    for ((key, value) in args) {
        val spec = schema.getValue(key).jsonObject
        require(value is JsonPrimitive && value !is JsonNull)
        if (spec.string("type") == "integer") require(!value.isString && value.longOrNull != null)
        else require(value.isString)
        spec["enum"]?.let { require(value in it.jsonArray) }
        spec["maxLength"]?.let { require(value.content.length <= it.jsonPrimitive.int) }
    }
    fun field(key: String, default: String) = if (key in args) args.string(key).trim() else default
    val date = field("date", today)
    val time = field("time", if (name == "create_task") "09:00" else now)
    require(date in "1900-01-01".."2100-12-31" && LocalDate.parse(date).toString() == date)
    require(Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(time))
    fun record(list: String, details: String, fields: JsonObjectBuilder.() -> Unit): Proposal {
        val row = buildJsonObject {
            put("date", date)
            put("time", time)
            fields()
        }
        return Proposal(list, row, "$date $time\n$details")
    }
    when (name) {
        "create_expense" -> {
            val cents = args.getValue("amountCents").jsonPrimitive.long
            require(cents in 1L..9_999_999_999L)
            val type = field("type", "out")
            val category = field("category", "其他")
            val allowed = if (type == "in") setOf("工资", "奖金", "兼职", "红包", "其他")
                else setOf("餐饮", "交通", "购物", "饮品", "住房", "娱乐", "医疗", "学习", "人情", "其他")
            require(category in allowed)
            val note = field("note", "")
            val money = "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
            val label = if (type == "in") "收入" else "支出"
            record("bills", "$label ¥$money · $category\n$note") {
                put("amount", cents)
                put("type", type)
                put("category", category)
                put("note", note)
            }
        }
        "create_task" -> {
            val title = args.string("title").trim()
            require(title.isNotEmpty())
            val repeat = field("repeat", "none")
            val frequency = mapOf("none" to "不重复", "daily" to "每天", "weekdays" to "工作日", "weekly" to "每周").getValue(repeat)
            val lead = args["lead"]?.jsonPrimitive?.int ?: 0
            val reminder = when (lead) {
                -1 -> "不提醒"
                0 -> "准时提醒"
                else -> "提前 ${lead} 分钟提醒"
            }
            record("tasks", "日程 · $frequency · $reminder\n$title") {
                put("title", title)
                put("repeat", repeat)
                put("lead", lead)
                put("done", JsonArray(emptyList()))
            }
        }
        "create_diary" -> {
            val text = args.string("text").trim()
            require(text.isNotEmpty())
            record("notes", "日记\n$text") { put("text", text) }
        }
        else -> error("未知工具")
    }
}.getOrNull()
