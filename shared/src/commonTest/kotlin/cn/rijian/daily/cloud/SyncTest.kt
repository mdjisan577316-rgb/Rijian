package cn.rijian.daily.cloud

import cn.rijian.daily.Host
import cn.rijian.daily.JournalApp
import cn.rijian.daily.Store
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

private class Memory : Host, Store {
    override val databasePath = ""
    private val values = mutableMapOf<String, String?>()
    private val secrets = mutableMapOf<String, String?>()
    override fun read(key: String) = values[key]
    override fun write(key: String, value: String?) { values[key] = value }
    override fun secret(key: String) = secrets[key]
    override fun putSecret(key: String, value: String?) { secrets[key] = value }
    override fun pickImage(done: (String) -> Unit) = error("unexpected image picker")
    override fun importBackup(done: (String) -> Unit) = error("unexpected backup")
    override fun exportBackup(text: String) = error("unexpected export")
}

class SyncTest {
    private val project = Project("https://exampletest.supabase.co", "sb_publishable_exampleonly123")
    private val uid = "11111111-2222-3333-4444-555555555555"
    private val email = "example@example.invalid"

    private fun auth(token: String, ttl: Int) = buildJsonObject {
        put("access_token", token)
        put("refresh_token", "rotate-$token")
        put("expires_in", ttl)
        putJsonObject("user") {
            put("id", uid)
            put("email", email)
        }
    }.toString()

    @Test
    // MockEngine 使用独立调度器，虚拟时钟会在响应返回前跳过网络超时。
    fun refreshConflictRetryAndLocalSignout() = runBlocking {
        val memory = Memory()
        var commits = 0
        var refreshes = 0
        val engine = MockEngine { request ->
            assertEquals(project.key, request.headers["apikey"])
            when (request.url.encodedPath) {
                "/auth/v1/token" -> when (request.url.parameters["grant_type"]) {
                    "password" -> respond(auth("expired", 0))
                    "refresh_token" -> {
                        refreshes++
                        assertContains(request.body.toByteArray().decodeToString(), "rotate-expired")
                        respond(auth("fresh", 3600))
                    }
                    else -> error("unexpected grant")
                }
                "/rest/v1/rijian_data" -> {
                    assertEquals("Bearer fresh", request.headers[HttpHeaders.Authorization])
                    assertEquals("eq.$uid", request.url.parameters["user_id"])
                    if (commits == 0) respond("[]")
                    else respond("""[{"revision":1,"items":{"notes:remote":{"t":10,"k":"aaaaaaaaaaaaaaaaaaaaaaaa","v":null}}}]""")
                }
                "/rest/v1/rpc/rijian_commit" -> {
                    val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    assertEquals(commits, body.getValue("expected_revision").jsonPrimitive.int)
                    val items = body.getValue("new_items").jsonObject
                    assertTrue("habits:mine" in items)
                    if (commits == 1) assertTrue("notes:remote" in items)
                    commits++
                    respond(if (commits == 1) "-1" else "2")
                }
                "/auth/v1/logout" -> respond("", HttpStatusCode.NoContent)
                else -> error("unexpected path")
            }
        }
        val client = HttpClient(engine)
        try {
            val app = JournalApp(memory, memory, client)
            app.setHidden(true)
            app.login(project, email, "fake", false)
            assertEquals("rj_exampletest_$uid", app.owner)
            assertEquals(JsonPrimitive(false), app.snapshot["hidden"])
            app.edit("habits", buildJsonObject {
                put("id", "mine")
                put("title", "阅读")
                putJsonArray("done") {}
            })
            app.connected { sync() }
            assertEquals(1, refreshes)
            assertEquals(2, commits)
            assertContains(app.secret(SESSION).orEmpty(), "rotate-fresh")
            assertEquals(setOf("habits:mine", "notes:remote"), app.records.keys)
            val owner = app.owner
            app.logout()
            assertEquals("local", app.owner)
            assertTrue(app.records.isEmpty())
            assertEquals(JsonPrimitive(true), app.snapshot["hidden"])
            app.switchOwner(owner)
            assertNull(app.secret(SESSION))
            assertTrue("habits:mine" in app.records)
        } finally {
            client.close()
        }
    }
}
