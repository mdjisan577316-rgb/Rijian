package cn.rijian.daily.cloud

import cn.rijian.daily.JournalApp
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.time.Clock

internal class CloudError(val reason: String) : Exception(reason)

internal fun ensureCloud(valid: Boolean, reason: String) {
    if (!valid) throw CloudError(reason)
}

internal fun JsonObject.field(key: String): String =
    get(key)?.jsonPrimitive?.contentOrNull.orEmpty()

internal class Project(url: String, publicKey: String) {
    val root = url.trim().trimEnd('/').lowercase()
    val key = publicKey.trim()
    val ref = root.substringAfter("https://").substringBefore('.')

    init {
        ensureCloud(root.matches(Regex("https://[a-z0-9]{8,64}[.]supabase[.]co")), "请填写 Supabase 项目根地址")
        val publishable = key.matches(Regex("sb_publishable_[A-Za-z0-9_-]{12,}"))
        ensureCloud(publishable || isAnon(), "请使用本项目的 Publishable 或 anon 公钥")
    }

    private fun isAnon(): Boolean = runCatching {
        val segments = key.split('.')
        require(segments.size == 3 && segments.all { it.matches(Regex("[A-Za-z0-9_-]+")) })
        val payload = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
            .decode(segments[1]).decodeToString()
        val claims = Json.parseToJsonElement(payload).jsonObject
        claims.field("role") == "anon" && ("ref" !in claims || claims.field("ref") == ref)
    }.getOrDefault(false)

    suspend fun request(
        client: HttpClient,
        path: String,
        token: String? = null,
        body: Any? = null
    ): HttpResponse = withTimeoutOrNull(30_000) {
        client.request(root + path) {
            expectSuccess = false
            method = if (body == null) HttpMethod.Get else HttpMethod.Post
            header("apikey", key)
            if (token != null) bearerAuth(token)
            when (body) {
                is ByteArray -> {
                    contentType(ContentType.Image.JPEG)
                    header("x-upsert", "false")
                    setBody(body)
                }
                is JsonObject -> {
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            }
        }
    } ?: throw CloudError("网络超时，请稍后重试")
}

internal suspend fun HttpResponse.result(): JsonElement {
    val raw = bodyAsText()
    if (status.isSuccess()) return Json.parseToJsonElement(raw)
    val code = runCatching { Json.parseToJsonElement(raw).jsonObject.field("code") }.getOrNull()
    throw CloudError(when {
        status.value == 429 -> "请求频繁，请稍后再试"
        status.value == 413 -> "数据过大，请先备份并整理记录"
        code == "weak_password" -> "请提高密码强度"
        code == "email_not_confirmed" -> "请先确认邮箱"
        code == "invalid_credentials" -> "邮箱或密码不正确"
        code == "user_already_exists" -> "邮箱已注册，请登录"
        status.value == 401 || code == "refresh_token_not_found" -> "登录已失效，请重新登录"
        status.value >= 500 -> "云端暂不可用，请稍后重试"
        else -> "请求失败（${status.value}），请检查登录信息、项目配置和权限"
    })
}

internal const val SESSION = "cloud.session"
internal const val EMAIL = "cloud.email"
internal const val PROJECT = "cloud.url"
internal const val PUBLIC_KEY = "cloud.key"
private val operation = Mutex()

private fun session(data: JsonObject): JsonObject {
    val user = data.getValue("user").jsonObject
    val id = user.field("id")
    ensureCloud(id.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")) &&
        user.field("email").isNotBlank(), "请使用邮箱账户登录")
    ensureCloud(data.field("access_token").isNotBlank() && data.field("refresh_token").isNotBlank(),
        "无法获取登录凭据")
    return buildJsonObject {
        put("uid", id)
        put("access", data.field("access_token"))
        put("refresh", data.field("refresh_token"))
        put("expires", data["expires_at"]?.jsonPrimitive?.longOrNull
            ?: (Clock.System.now().epochSeconds + data.getValue("expires_in").jsonPrimitive.long))
    }
}

private fun Project.owner(uid: String) = "rj_" + ref + "_" + uid

internal suspend fun JournalApp.login(
    project: Project, email: String, password: String, register: Boolean
) = operation.withLock {
    ensureCloud(owner == "local" && email.isNotBlank() && password.isNotEmpty(), "请填写邮箱和密码")
    val path = if (register) "signup" else "token?grant_type=password"
    val response = project.request(client, "/auth/v1/$path", body = buildJsonObject {
        put("email", email.trim())
        put("password", password)
    }).result().jsonObject
    ensureCloud(owner == "local", "账户已切换")
    if (register && response.field("access_token").isEmpty()) {
        message("请打开确认邮件，验证后登录")
        return@withLock
    }
    val auth = session(response)
    fun saveProject() {
        putPreference(PROJECT, project.root)
        putPreference(PUBLIC_KEY, project.key)
        putPreference(EMAIL, email.trim())
    }
    saveProject()
    selectOwner(project.owner(auth.field("uid")))
    try {
        ensureCloud(owner == project.owner(auth.field("uid")), "切换账户失败")
        saveProject()
        putSecret(SESSION, auth.toString())
    } catch (error: Exception) {
        selectOwner("local")
        throw error
    }
    message("已登录，正在同步")
}

internal suspend fun JournalApp.logout() = operation.withLock {
    val auth = secret(SESSION)
    val url = preference(PROJECT)
    val key = preference(PUBLIC_KEY)
    putSecret(SESSION, null)
    selectOwner("local")
    message("已切回本机数据")
    if (auth != null && url != null && key != null) {
        // Switching owner closes the account page and cancels its UI scope.
        withContext(NonCancellable) {
            withTimeoutOrNull(5000) {
                try {
                    val token = Json.parseToJsonElement(auth).jsonObject.field("access")
                    Project(url, key).request(client, "/auth/v1/logout?scope=local", token, buildJsonObject {})
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Local sign-out must also work offline.
                }
            }
        }
    }
}

internal suspend fun <T> JournalApp.connected(block: suspend Cloud.() -> T): T {
    val expected = owner
    return operation.withLock {
        ensureCloud(owner == expected && owner != "local", "账户已切换")
        Cloud(this).block()
    }
}

internal class Cloud(val app: JournalApp) {
    private val project = Project(app.preference(PROJECT).orEmpty(), app.preference(PUBLIC_KEY).orEmpty())
    private var auth = Json.parseToJsonElement(app.secret(SESSION)
        ?: throw CloudError("请重新登录")).jsonObject
    val uid = auth.field("uid")

    fun checkOwner() {
        ensureCloud(app.owner == project.owner(uid), "账户已切换")
    }

    private suspend fun refresh() = withContext(NonCancellable) {
        checkOwner()
        val response = project.request(app.client, "/auth/v1/token?grant_type=refresh_token",
            body = buildJsonObject { put("refresh_token", auth.field("refresh")) })
        val updated = session(response.result().jsonObject)
        checkOwner()
        ensureCloud(updated.field("uid") == uid, "请重新登录原账户")
        app.putSecret(SESSION, updated.toString())
        auth = updated
    }

    suspend fun send(path: String, body: Any? = null): HttpResponse {
        checkOwner()
        val expiring = auth.getValue("expires").jsonPrimitive.long <= Clock.System.now().epochSeconds + 60
        if (expiring) refresh()
        var response = project.request(app.client, path, auth.field("access"), body)
        if (response.status.value == 401 && !expiring) {
            refresh()
            response = project.request(app.client, path, auth.field("access"), body)
        }
        checkOwner()
        return response
    }

    suspend fun rpc(name: String, args: JsonObject = buildJsonObject {}) =
        send("/rest/v1/rpc/rijian_$name", args).result()
}
