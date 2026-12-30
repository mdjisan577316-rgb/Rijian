package cn.rijian.daily.assistant

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*
import kotlin.test.*

class AssistantTest {
    private val date = "2026-12-29"
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun onlySelectedFieldsAndDates() {
        val db = obj("""{
            "notes":[{"date":"2026-12-15","id":"private","text":"${"字".repeat(410)}","image":"private"},
                     {"date":"2026-12-14","text":"private"},{"date":"2026-12-30","text":"private"}],
            "bills":[{"date":"2026-12-29","amount":123,"note":"private"}],
            "tasks":[{"date":"2027-01-12","title":"ok","done":["2025-01-01","2026-12-29"]}],
            "habits":[{"title":"阅读","done":["2026-12-27","2026-12-28"]}],
            "journal":[{"text":"private"}]
        }""")
        assertTrue(authorizedData(db, emptySet(), date).isEmpty())
        val scope = authorizedData(db, setOf("diary", "tasks", "habits", "journal"), date)
        assertFalse("diary" in scope) // A category-level preference alone is never sufficient.
        val choice = excerptChoices(db, LocalDate.parse(date), null).single()
        val data = scope.withExcerpts(setOf(choice))
        assertEquals(setOf("diary", "tasks", "habits"), data.keys)
        assertEquals(400, data.rows("diary").single().string("text").length)
        assertEquals(JsonArray(listOf(JsonPrimitive(date))), data.rows("tasks").single()["done"])
        assertEquals(JsonPrimitive(2), data.rows("habits").single()["streak"])
        assertFalse("private" in data.toString())
    }

    @Test
    fun reviewAggregatesOnlyAndMoodIsOptIn() {
        val db = obj("""{
            "notes":[{"date":"2026-12-31","text":"private"}],
            "bills":[{"date":"2026-12-29","amount":412,"type":"out","category":"交通","note":"private"}],
            "journal":[{"id":"mood20261229","text":"{\"mood\":\"calm\",\"statuses\":[\"tired\",\"private\"]}"}]
        }""")
        val day = LocalDate.parse(date)
        val review = reviewData(db, "week", day, false)
        val current = review.getValue("current").jsonObject
        assertEquals("2026-12-28", current.string("from"))
        assertEquals("2027-01-03", current.string("to"))
        assertEquals(JsonPrimitive(412L), current["expenseCents"])
        assertFalse("statusDays" in current)
        assertFalse("private" in review.toString())
        val withMood = reviewData(db, "month", day, true)
        assertEquals(obj("""{"calm":1,"tired":1}"""), withMood.getValue("current").jsonObject["statusDays"])
        assertFalse("private" in withMood.toString())
    }

    @Test
    fun validateWritesBeforeConfirmation() {
        fun checkCall(name: String, args: String) = proposal(name, args, date, "12:34")
        assertNull(checkCall("delete", "{}"))
        assertNull(checkCall("create_expense", """{"amountCents":1.1}"""))
        assertNull(checkCall("create_expense", """{"amountCents":"5"}"""))
        assertNull(checkCall("create_expense", """{"amountCents":5,"category":"工资"}"""))
        assertNull(checkCall("create_task", """{"title":"学习","lead":7}"""))
        assertNull(checkCall("create_task", """{"title":"学习","id":"override"}"""))
        assertNull(checkCall("create_diary", """{"text":"日记","date":"2026-02-29"}"""))
        assertNull(checkCall("create_diary", """{"text":"日记","time":"24:00"}"""))
        val bill = assertNotNull(checkCall("create_expense", """{"amountCents":9999999999,"type":"in"}"""))
        assertEquals(JsonPrimitive(9999999999L), bill.fields["amount"])
        assertTrue("99999999.99" in bill.summary)
        val task = assertNotNull(checkCall("create_task", """{"title":"学习"}"""))
        assertEquals("09:00", task.fields.string("time"))
        assertEquals(JsonArray(emptyList()), task.fields["done"])
        assertEquals("notes", checkCall("create_diary", """{"text":"日记"}""")?.list)
    }

    @Test
    fun fragmentedCallsAndText() {
        val stream = ReplyStream()
        val chunks = mutableListOf<String>()
        stream.feed("""data: {"choices":[{"delta":{"content":"日","tool_calls":[{"index":0,"id":"a","function":{"name":"create_","arguments":"{\"title\":"}}]}}]}""") { chunks.add(it) }
        stream.feed("""data: {"choices":[{"delta":{"content":"程","tool_calls":[{"index":0,"function":{"name":"task","arguments":"\"学习\"}"}}]}}]}""") { chunks.add(it) }
        assertTrue(stream.feed("data: [DONE]") {})
        val answer = stream.finish()
        assertEquals(listOf("日", "日程"), chunks)
        val call = answer.calls.single().getValue("function").jsonObject
        assertEquals("create_task", call.string("name"))
        assertEquals("""{"title":"学习"}""", call.string("arguments"))
    }

    @Test
    fun interruptedStreamAndPlainFallback() {
        val stream = ReplyStream()
        stream.feed("""data: {"choices":[{"delta":{"content":"一半"}}]}""") {}
        assertFailsWith<ProviderError> { stream.finish() }
        val plain = ReplyStream()
        plain.feed("{") {}
        plain.feed(""""choices":[{"message":{"content":"完整"}}]}""") {}
        assertEquals("完整", plain.finish().content)
    }

    @Test
    fun endpointsAndHistoryStayScoped() {
        assertNull(endpoint("http://example.org"))
        assertNull(endpoint("https://secret@example.org"))
        assertNull(endpoint("https://example.org/v1?key=private"))
        assertNull(endpoint("https://example.org/v1/../v2"))
        assertEquals("https://example.org/V1", endpoint("https://EXAMPLE.org:443/V1/"))
        val history = history("""[{"id":"c","messages":[{"role":"local","content":"private"},{"role":"user","content":"hello","extra":"private"}]}]""")
        assertEquals(listOf(message("user", "hello")), providerHistory(history.single()))
    }

    @Test
    fun cancellationReleasesRequestAndRetryStartsFresh() = runTest {
        val started = CompletableDeferred<Unit>()
        var count = 0
        val engine = MockEngine { request ->
            assertEquals("https://example.org/v1/chat/completions", request.url.toString())
            assertEquals("Bearer dummy", request.headers[HttpHeaders.Authorization])
            if (++count == 1) {
                started.complete(Unit)
                awaitCancellation()
            }
            respond("""{"choices":[{"message":{"content":"完成"}}]}""")
        }
        val client = HttpClient(engine)
        try {
            val service = Service("https://example.org/v1", "demo", "dummy")
            val messages = listOf(message("user", "hello"))
            val job = launch(Dispatchers.Default) { service.complete(client, messages, false) {} }
            started.await()
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            val result = withContext(Dispatchers.Default) { service.complete(client, messages, false) {} }
            assertEquals("完成", result.content)
            assertEquals(2, count)
        } finally {
            client.close()
            engine.close()
        }
    }
}
