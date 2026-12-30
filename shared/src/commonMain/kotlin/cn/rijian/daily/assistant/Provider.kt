package cn.rijian.daily.assistant

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal const val defaultEndpoint = "https://api.deepseek.com"

internal fun endpoint(input: String): String? {
    val base = input.trim().trimEnd('/')
    if (!Regex("https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~-]+)*").matches(base)) return null
    if (base.split('/').any { it == "." || it == ".." }) return null
    val url = runCatching { Url(base) }.getOrNull() ?: return null
    if (url.host.isBlank() || url.port !in 1..65535) return null
    return "https://" + url.host.lowercase() + (if (url.port == 443) "" else ":${url.port}") +
        base.removePrefix("https://").dropWhile { it != '/' }
}

internal class Service(val base: String, val model: String, private val token: String) {
    init {
        require(endpoint(base) == base && model.isNotBlank() && model.length <= 120)
        require(token.isNotBlank() && token.all { it.code in 33..126 })
    }

    suspend fun test(client: HttpClient) {
        withTimeout(20_000L) {
            client.prepareGet("$base/models") {
                expectSuccess = false
                bearerAuth(token)
            }.execute { checkStatus(it.status) }
        }
    }

    // The consent dialog and the HTTP client use the same frozen request body.
    fun body(messages: List<JsonObject>, tools: Boolean): String =
        buildJsonObject {
            put("model", model)
            put("stream", true)
            put("messages", JsonArray(messages))
            if (tools) put("tools", toolSchemas)
        }.toString()

    suspend fun complete(
        client: HttpClient,
        messages: List<JsonObject>,
        tools: Boolean,
        onText: (String) -> Unit
    ): Reply = complete(client, body(messages, tools), onText)

    suspend fun complete(client: HttpClient, body: String, onText: (String) -> Unit): Reply = withTimeout(180_000L) {
        client.preparePost("$base/chat/completions") {
            expectSuccess = false
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }.execute { response ->
            checkStatus(response.status)
            val channel = response.bodyAsChannel()
            val stream = ReplyStream()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = channel.readUTF8Line(1_048_576) ?: break
                if (stream.feed(line, onText)) break
            }
            stream.finish()
        }
    }
}

internal class ProviderError(message: String) : Exception(message)

private fun checkStatus(status: HttpStatusCode) {
    if (status.isSuccess()) return
    throw ProviderError(when (status.value) {
        401, 403 -> "请检查 API 密钥和模型权限"
        404 -> "请检查接口地址和模型名称"
        429 -> "请求过于频繁或额度不足"
        else -> "服务请求失败（HTTP ${status.value}）"
    })
}

internal fun failureText(error: Throwable) = when (error) {
    is ProviderError -> error.message.orEmpty()
    is TimeoutCancellationException -> "请求超时"
    is kotlinx.coroutines.CancellationException -> "已取消"
    else -> "连接失败或响应格式异常，请检查网络和服务设置"
}

internal fun message(role: String, content: String) = buildJsonObject {
    put("role", role)
    put("content", content)
}

internal data class Reply(val content: String, val calls: List<JsonObject>)

internal class ReplyStream {
    private class Call {
        var id = ""
        var name = ""
        val args = StringBuilder()
    }

    private val calls = mutableMapOf<Int, Call>()
    private val content = StringBuilder()
    private val plain = StringBuilder()
    private var size = 0
    private var streaming = false
    private var ended = false

    fun feed(line: String, onText: (String) -> Unit): Boolean {
        size += line.length
        require(size <= 2_000_000)
        val data = line.trim()
        if (data.isEmpty() || data.startsWith(':')) return false
        if (!data.startsWith("data:")) {
            if (!streaming && (plain.isNotEmpty() || data.startsWith('{'))) plain.appendLine(line)
            return false
        }
        streaming = true
        val payload = data.substringAfter(':').trim()
        if (payload == "[DONE]") {
            ended = true
            return true
        }
        if (payload.isNotEmpty()) parse(payload, onText)
        return false
    }

    private fun parse(payload: String, onText: (String) -> Unit) {
        val obj = Json.parseToJsonElement(payload).jsonObject
        if ("error" in obj) throw ProviderError("服务商返回错误，请检查配置或额度")
        val choice = obj.rows("choices").firstOrNull() ?: return
        when (choice.string("finish_reason")) {
            "stop", "tool_calls" -> ended = true
            "" -> Unit
            else -> throw ProviderError("回复被截断或受限，请缩短消息后重试")
        }
        val part = (choice["delta"] ?: choice["message"]) as? JsonObject ?: return
        val text = part.string("content")
        if (text.isNotEmpty()) {
            content.append(text)
            require(content.length <= 100_000)
            onText(content.toString())
        }
        for ((position, item) in part.rows("tool_calls").withIndex()) {
            val index = item["index"]?.jsonPrimitive?.int ?: position
            require(index in 0..7)
            val call = calls.getOrPut(index) { Call() }
            if (item.string("id").isNotBlank()) call.id = item.string("id")
            val function = item["function"] as? JsonObject ?: continue
            call.name += function.string("name")
            call.args.append(function.string("arguments"))
            require(call.name.length <= 64 && call.args.length <= 40_000)
        }
    }

    fun finish(): Reply {
        if (!streaming && plain.isNotEmpty()) parse(plain.toString()) {}
        if (streaming && !ended) throw ProviderError("流式回复中断")
        if (content.isBlank() && calls.isEmpty()) throw ProviderError("模型没有返回内容")
        val result = calls.keys.sorted().map { index ->
            val call = calls.getValue(index)
            buildJsonObject {
                put("id", call.id.ifBlank { "call_$index" })
                put("type", "function")
                putJsonObject("function") {
                    put("name", call.name)
                    put("arguments", call.args.toString())
                }
            }
        }
        require(result.map { it.string("id") }.distinct().size == result.size)
        return Reply(content.toString(), result)
    }
}
