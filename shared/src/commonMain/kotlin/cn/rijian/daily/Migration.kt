package cn.rijian.daily

import cn.rijian.daily.records.Records
import cn.rijian.daily.records.cleanRow
import cn.rijian.daily.records.jpegPrefix
import cn.rijian.daily.records.photoRef
import cn.rijian.daily.records.string
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/** The Android bridge can call back from a different thread than the renderer client. */
class LegacyRead {
    // Only a completed Reply(null) means the old store was inspected and absent.
    private class Reply(val raw: String?)
    private val pending = CompletableDeferred<Reply>()
    val active get() = pending.isActive

    fun finish(raw: String?): Boolean = pending.complete(Reply(raw))
    fun fail(): Boolean = pending.completeExceptionally(IllegalStateException("旧版记录或图片读取失败"))

    suspend fun await(): String? {
        try {
            // Only our own deadline is translated. Parent cancellation must escape.
            val reply = withTimeoutOrNull(90_000) { pending.await() }
                ?: error("旧版记录读取超时，请重试")
            return reply.raw
        } finally {
            pending.cancel()
        }
    }
}

/** Validate in memory before the caller atomically replaces an absent account slot. */
internal fun validatedImport(raw: String, expectedOwner: String? = null): Pair<JsonObject, JsonObject> {
    val envelope = Json.parseToJsonElement(raw).jsonObject
    // Historical untagged native test/import envelopes were local. New browser reads are tagged.
    val owner = if ("owner" in envelope) envelope.string("owner") else "local"
    require(expectedOwner == null || owner == expectedOwner) { "迁移账号不匹配" }
    val original = envelope.getValue("snapshot").jsonObject
    val snapshot = Records.validate(original)
    val supplied = envelope.getValue("records").jsonObject
    val local = owner == "local"
    // Local books predate versions. A cloud book is already fully versioned, including deletions.
    val versions = if (local) Records.addMissing(supplied, snapshot)
        else Records.merge(JsonObject(emptyMap()), supplied)

    var liveCount = 0
    var remainderOut = 0L
    var remainderIn = 0L
    for (list in Records.lists) {
        val rows = snapshot.getValue(list).jsonArray
        require(rows.size == (original[list]?.jsonArray?.size ?: 0))
        liveCount += rows.size
        for (value in rows) {
            val row = value.jsonObject
            val key = list + ":" + row.string("id")
            val version = versions.getValue(key).jsonObject.getValue("v")
            require(version != JsonNull) { "旧版记录与删除标记冲突" }
            val stored = version.jsonObject.cleanRow(list)
            if (list == "bills") {
                val cents = row.getValue("amount").jsonPrimitive.long - stored.getValue("amount").jsonPrimitive.long
                if (row.string("type") == "out") remainderOut += cents else remainderIn += cents
            }
            if (list == "journal") verifyPicture(row, stored, local)
            else require(stored == row) { "旧版记录内容不一致" }
        }
    }
    require(remainderOut == 0L && remainderIn == 0L) { "旧版收支金额不一致" }
    require(liveCount == versions.values.count { it.jsonObject["v"] != JsonNull }) { "旧版记录数量不一致" }
    return snapshot to versions
}

private fun verifyPicture(row: JsonObject, stored: JsonObject, local: Boolean) {
    val image = row.string("image")
    val path = stored.string("image")
    if (image.isEmpty() || photoRef.matches(image)) {
        require(!local || image.isEmpty()) { "旧版本机图片缺失" }
        require(row == stored)
        return
    }
    val bytes = Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
        .decode(image.removePrefix(jpegPrefix))
    require(bytes.size in 4..165000 && bytes[0] == (-1).toByte() &&
        bytes[1] == (-40).toByte() && bytes[2] == (-1).toByte()) { "旧版图片无效" }
    if (image == path) {
        require(row == stored)
        return
    }
    // The browser embeds cached JPEGs in the snapshot only. Keep cloud paths and stamps unchanged.
    require(!local && path == Records.photoPath(bytes)) { "旧版图片校验失败" }
    stored["imageBytes"]?.let { require(it.jsonPrimitive.int == bytes.size) }
    require(row - "image" == stored - "image" - "imageBytes" - "imageMime")
}
