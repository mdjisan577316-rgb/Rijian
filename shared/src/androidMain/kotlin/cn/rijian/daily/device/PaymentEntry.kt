package cn.rijian.daily.device

import cn.rijian.daily.finance.*
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.*

data class PaymentEntry(private val row: JsonObject) {
    val id = row.getValue("id").jsonPrimitive.content
    private val kind = row.str("kind")
    private val amount = row.number("amount")
    private val stamp = Instant.ofEpochMilli(row.getValue("stamp").jsonPrimitive.long)
        .atZone(ZoneId.systemDefault())
    val date = stamp.toLocalDate().toString()
    val time = stamp.toLocalTime().withSecond(0).withNano(0).toString()
    val description = listOf(row.str("merchant"), kind, row.str("source"))
        .filter(String::isNotBlank).joinToString(" · ")
    val reason = row.str("reason").ifEmpty {
        when {
            kind != "收入" && kind != "支出" -> "核对资金方向"
            amount !in 1L..9_999_999_999L -> "核对交易金额"
            else -> ""
        }
    }
    val initialAmount = if (amount > 0) decimal(amount) else ""

    fun displayAmount(hidden: Boolean) = if (amount > 0) money(amount, hidden) else "金额待核对"

    fun bill(direction: String = if (kind == "支出") "out" else "in", input: String = initialAmount): JsonObject? {
        val value = cents(input) ?: return null
        val category = row.str("category").takeIf { direction == "out" && it in expenses } ?: "其他"
        return buildJsonObject {
            put("id", id)
            put("date", date)
            put("time", time)
            put("amount", value)
            put("type", direction)
            put("category", category)
            put("note", description.take(80))
        }
    }

    fun accountedFor(snapshot: JsonObject, records: JsonObject): Boolean {
        val entry = records["bills:$id"] as? JsonObject
        return entry?.get("v") == JsonNull || snapshot.rows("bills").any { it.str("id") == id }
    }
}
