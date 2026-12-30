package cn.rijian.daily.cloud

import cn.rijian.daily.records.Records
import cn.rijian.daily.records.jpegPrefix
import cn.rijian.daily.records.photoRef
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

internal fun photoPath(bytes: ByteArray): String {
    ensureCloud(bytes.size in 4..165000 && bytes[0] == (-1).toByte() &&
        bytes[1] == (-40).toByte() && bytes[2] == (-1).toByte(), "JPEG 图片格式或大小无效")
    return Records.photoPath(bytes)
}

private fun decodePhoto(data: String): ByteArray {
    ensureCloud(data.startsWith(jpegPrefix) && data.length <= 220000, "无效的日记图片")
    return Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
        .decode(data.removePrefix(jpegPrefix))
}

private suspend fun Cloud.fetchPhoto(path: String, upload: ByteArray?): ByteArray {
    ensureCloud(photoRef.matches(path), "无效的图片路径")
    val bucket = "rijian-images/$uid/$path"
    val read = "/storage/v1/object/authenticated/$bucket"
    var response = send(read)
    if (upload != null && response.status.value in listOf(400, 404)) {
        val write = send("/storage/v1/object/$bucket", upload)
        ensureCloud(write.status.isSuccess() || write.status.value in listOf(400, 409), "图片上传失败，请检查私有桶配置")
        response = send(read)
    }
    ensureCloud(response.status.isSuccess(), "图片读取失败，请稍后重试")
    return response.bodyAsBytes()
}

private fun JsonElement.image(): String =
    (jsonObject["v"] as? JsonObject)?.field("image").orEmpty()

internal class Prepared(val items: JsonObject, val snapshot: JsonObject)

internal suspend fun prepare(
    merged: JsonObject,
    remote: JsonObject,
    snapshot: JsonObject,
    transfer: suspend (String, ByteArray?) -> ByteArray
): Prepared {
    val known = remote.values.map { it.image() }.filter(photoRef::matches).toMutableSet()
    val inline = mutableMapOf<String, String>()
    for (row in snapshot.getValue("journal").jsonArray) {
        val data = row.jsonObject.field("image")
        if (data.startsWith(jpegPrefix)) inline[photoPath(decodePhoto(data))] = data
    }
    val items = merged.toMutableMap()
    for ((id, entry) in merged) {
        if (!id.startsWith("journal:")) continue
        val image = entry.image()
        if (image.isEmpty()) continue
        val bytes = if (photoRef.matches(image)) null else decodePhoto(image)
        val path = if (bytes != null) photoPath(bytes) else image
        if (bytes != null) inline[path] = image
        if (known.add(path) || path !in inline) {
            val verified = transfer(path, bytes ?: inline[path]?.let(::decodePhoto))
            ensureCloud(photoPath(verified) == path, "云端图片校验失败")
            inline[path] = jpegPrefix + Base64.encode(verified)
        }
        if (bytes != null) {
            val row = entry.jsonObject.getValue("v").jsonObject
            val updated = buildJsonObject {
                row.forEach { (key, value) -> put(key, value) }
                put("image", path)
                put("imageMime", "image/jpeg")
                put("imageBytes", bytes.size)
            }
            items[id] = JsonObject(entry.jsonObject + ("v" to updated))
        }
    }
    val prepared = JsonObject(items)
    val view = Records.view(prepared, snapshot.getValue("hidden").jsonPrimitive.boolean)
    val journal = view.getValue("journal").jsonArray.map { element ->
        val row = element.jsonObject
        val path = row.field("image")
        if (path.isEmpty()) row else JsonObject(
            row - "imageMime" - "imageBytes" + ("image" to JsonPrimitive(inline.getValue(path)))
        )
    }
    return Prepared(prepared, Records.validate(JsonObject(view + ("journal" to JsonArray(journal)))))
}

internal suspend fun Cloud.sync(additions: JsonObject? = null, knownRevision: Long? = null): Long {
    val query = "/rest/v1/rijian_data?user_id=eq.$uid&select=revision"
    if (knownRevision != null && additions == null) {
        val before = app.records
        val head = send(query).result().jsonArray
        val latest = head.singleOrNull()?.jsonObject?.getValue("revision")?.jsonPrimitive?.long
        if (knownRevision == latest && before == app.records) return knownRevision
    }
    repeat(5) {
        val rows = send("$query,items").result().jsonArray
        ensureCloud(rows.size <= 1, "云端记录不唯一")
        val row = rows.firstOrNull()?.jsonObject
        val revision = row?.getValue("revision")?.jsonPrimitive?.long ?: 0L
        ensureCloud(row == null || revision > 0, "云端版本无效")
        val remote = row?.getValue("items")?.jsonObject ?: buildJsonObject {}
        checkOwner()
        val local = app.records
        val snapshot = app.snapshot
        val current = Records.merge(remote, local)
        val merged = if (additions == null) current else Records.addMissing(current, additions)
        val prepared = prepare(merged, remote, snapshot, ::fetchPhoto)
        checkOwner()
        if (app.records != local || app.snapshot != snapshot) return@repeat
        val saved = if (prepared.items != remote) {
            val next = rpc("commit", buildJsonObject {
                put("expected_revision", revision)
                put("new_items", prepared.items)
            }).jsonPrimitive.long
            if (next == -1L) return@repeat
            ensureCloud(next > revision, "云端未确认写入")
            next
        } else revision
        // Edits and deletions made while the commit was in flight must be merged again.
        checkOwner()
        if (app.records != local || app.snapshot != snapshot) return@repeat
        if (local != prepared.items || snapshot != prepared.snapshot) {
            if (!app.acceptSync(prepared.snapshot, prepared.items, snapshot, local)) return@repeat
        }
        return saved
    }
    throw CloudError("其他设备正在编辑，稍后将重新合并")
}
