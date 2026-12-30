package cn.rijian.daily.cloud

import cn.rijian.daily.records.Records
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.test.*

class ProtocolTest {
    private val url = "https://exampletest.supabase.co"
    private val bytes = byteArrayOf(-1, -40, -1, 1, 2, 3)
    private val image = "data:image/jpeg;base64," + Base64.encode(bytes)

    @Test
    fun onlyProjectRootsAndMatchingPublicKeys() {
        fun jwt(role: String, ref: String): String {
            val claims = """{"role":"$role","ref":"$ref"}"""
            return "abc." + Base64.UrlSafe.encode(claims.encodeToByteArray()).trimEnd('=') + ".xyz"
        }
        val anon = jwt("anon", "exampletest")
        assertEquals(url, Project(" $url/ ", anon).root)
        assertFailsWith<CloudError> { Project("$url/other", anon) }
        assertFailsWith<CloudError> { Project("$url.attacker.test", anon) }
        assertFailsWith<CloudError> { Project(url, jwt("anon", "anotherproject")) }
        assertFailsWith<CloudError> { Project(url, jwt("service_role", "exampletest")) }
        assertFailsWith<CloudError> { Project(url, "sb_secret_example") }
    }

    @Test
    fun scopesAndLifetimeMatchRpc() {
        val args = tokenArgs(" 测试 ", setOf("write:tasks"), 365)
        assertEquals("测试", args.field("p_name"))
        assertEquals(JsonArray(listOf(JsonPrimitive("write:tasks"))), args["p_scopes"])
        assertEquals(JsonPrimitive(365), args["p_ttl_days"])
        assertFailsWith<CloudError> { tokenArgs(" ", setOf("read"), 1) }
        assertFailsWith<CloudError> { tokenArgs("a", emptySet(), 1) }
        assertFailsWith<CloudError> { tokenArgs("a", setOf("write"), 1) }
        assertFailsWith<CloudError> { tokenArgs("a", setOf("read"), 366) }
        assertFailsWith<CloudError> { tokenArgs("a", setOf("read"), null) }
    }

    private fun photos(): JsonObject = buildJsonObject {
        for (id in listOf("p1", "p2")) {
            putJsonObject("journal:$id") {
                put("t", 1)
                put("k", "a".repeat(24))
                putJsonObject("v") {
                    put("id", id)
                    put("text", "")
                    put("parent", "")
                    put("image", image)
                }
            }
        }
    }

    @Test
    fun legacyPhotosUploadOnceAndRestoreOffline() = runTest {
        val legacy = photos()
        val local = Records.view(legacy, true)
        var calls = 0
        val upload = prepare(legacy, legacy, local) { path, data ->
            calls++
            assertEquals(Records.photoPath(bytes), path)
            assertContentEquals(bytes, data)
            bytes
        }
        assertEquals(1, calls)
        assertTrue(Records.equal(legacy, upload.items))
        assertEquals(local, upload.snapshot)
        assertFalse(upload.items.toString().contains("base64"))
        val remote = upload.items
        val fresh = prepare(remote, remote, Records.empty()) { _, data ->
            calls++
            assertNull(data)
            bytes
        }
        assertEquals(2, calls)
        assertEquals(Records.view(legacy), fresh.snapshot)
        val cached = prepare(remote, remote, local) { _, _ -> error("不应重复传输") }
        assertEquals(local, cached.snapshot)
        assertFailsWith<CloudError> {
            prepare(remote, remote, Records.empty()) { _, _ -> bytes + 1.toByte() }
        }
    }
}
