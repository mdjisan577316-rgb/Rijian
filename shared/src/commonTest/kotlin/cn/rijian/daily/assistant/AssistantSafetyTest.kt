package cn.rijian.daily.assistant

import cn.rijian.daily.DemoStore
import cn.rijian.daily.Host
import cn.rijian.daily.JournalApp
import cn.rijian.daily.Store
import cn.rijian.daily.demoBook
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import kotlinx.coroutines.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*
import kotlin.test.*

private class AssistantFixture : Store, Host {
    private val state = DemoStore()
    var rejectBook = false
    var dropHistoryAfterWrite = false
    var commits = 0
    val requests = mutableListOf<String>()
    var reply = """{"choices":[{"message":{"content":"只作回复"}}]}"""
    val service = Service("https://mock.invalid/v1", "fictional", "dummy")
    override val databasePath = ""
    override fun read(key: String) = state.read(key)
    override fun write(key: String, value: String?) {
        if (key.startsWith("book:")) {
            check(!rejectBook)
            commits++
        }
        if (dropHistoryAfterWrite && commits > 0 && "ai.chats." in key) error("history full")
        state.write(key, value)
    }
    override fun secret(key: String): String? = null
    override fun putSecret(key: String, value: String?) = error("no credentials")
    override fun pickImage(done: (String) -> Unit) = error("unexpected picker")
    override fun importBackup(done: (String) -> Unit) = error("unexpected import")
    override fun exportBackup(text: String) = error("unexpected export")
    val engine = MockEngine { request ->
        assertEquals("https://mock.invalid/v1/chat/completions", request.url.toString())
        requests += request.body.toByteArray().decodeToString()
        respond(reply)
    }
    val client = HttpClient(engine)
    val app = JournalApp(this, this, client).apply {
        putPreference("ai.base", service.base)
        putPreference("ai.model.${service.base}", service.model)
        putPreference("ai.data.${service.base}", "diary,bills")
        putPreference("ai.tools.${service.base}", "true")
    }

    fun toolReply() {
        reply = """{"choices":[{"message":{"content":"已记账 18.75","tool_calls":[{"id":"reused","function":{"name":"create_expense","arguments":"{\"amountCents\":1875,\"type\":\"out\",\"category\":\"交通\"}"}}]}}]}"""
    }

    suspend fun propose(chat: Conversation): Confirmation {
        toolReply()
        chat.preview("准备记录", buildJsonObject {}, service, allowTools = true)
        val pending = assertNotNull(chat.pending)
        assertContains(pending.body, "create_expense")
        chat.send(pending)
        while (chat.busy && chat.confirmation == null) delay(5)
        return assertNotNull(chat.confirmation, chat.error)
    }
}

private fun assistantCase(block: suspend AssistantFixture.(Conversation) -> Unit) = runBlocking {
    withTimeout(20_000L) {
        val fixture = AssistantFixture()
        val chat = Conversation(fixture.app, fixture.service.base, fixture.client, this)
        try {
            fixture.block(chat)
        } finally {
            chat.job?.cancelAndJoin()
            fixture.client.close()
            fixture.engine.close()
        }
    }
}

class AssistantSafetyTest {
    private val date = "2026-12-29"

    @Test
    fun demoDoesNotInventLunch() {
        assertNull(demoExpense("qa77xyz", date))
        assertNull(demoExpense("不记 8.88", date))
        assertNull(demoExpense("77", date))
        val book = assertNotNull(demoExpense("book 8.88", date))
        assertEquals("其他", book.fields.string("category"))
        assertContains(book.demoPrompt(), "其他")
        assertContains(book.demoPrompt(), "8.88")
        assertFalse("午餐" in book.demoPrompt())
        val fare = assertNotNull(demoExpense("地铁 12.34 元", date))
        assertContains(fare.demoPrompt(), "交通")
        assertEquals(1234L, fare.fields.getValue("amount").jsonPrimitive.long)
    }

    @Test
    fun fullMonthTotalsAndHiddenAmounts() {
        val db = demoBook(LocalDate.parse(date), List(4) { "data:image/jpeg;base64,/9j/AAAA" })
        val ordinary = authorizedData(db, setOf("bills"), date)
        assertEquals(40, ordinary.rows("bills").size)
        val totals = ordinary.getValue("monthTotals").jsonObject
        assertEquals(75, totals.getValue("entries").jsonPrimitive.int)
        assertEquals(439896L, totals.getValue("expenseCents").jsonPrimitive.long)
        assertEquals(900000L, totals.getValue("incomeCents").jsonPrimitive.long)
        val hidden = JsonObject(db + ("hidden" to JsonPrimitive(true)))
        assertTrue(authorizedData(hidden, setOf("bills"), date).isEmpty())
        assertFalse("Cents" in reviewData(hidden, "month", LocalDate.parse(date), false).toString())
    }

    @Test
    fun reviewUsesActualInstancesAndDistinguishesMissingAndZero() {
        val db = Json.parseToJsonElement("""{
            "tasks":[{"date":"2026-12-01","repeat":"daily","time":"12:00","title":"daily"},
                     {"date":"2026-12-22","repeat":"weekly","time":"10:00","title":"today","done":["$date"]},
                     {"date":"2026-12-02","repeat":"weekly","time":"09:00","title":"weekly","note":"private"},
                     {"date":"2026-12-31","time":"07:00","title":"wrong-day"}],
            "bills":[{"date":"$date","type":"in","amount":42}]
        }""").jsonObject
        val day = LocalDate.parse(date)
        val minimal = reviewData(db, "day", day, false)
        assertFalse("tomorrow" in minimal)
        val today = minimal.getValue("current").jsonObject
        assertEquals(JsonPrimitive(2), today["taskCount"])
        assertEquals(JsonPrimitive(1), today["taskDone"])
        assertEquals(JsonPrimitive(0), today["expenseCents"])
        val previous = minimal.getValue("previous").jsonObject
        assertEquals("无记录", previous.string("billingStatus"))
        assertFalse("expenseCents" in previous)
        val requested = reviewData(db, "day", LocalDate.parse("2026-12-01"), false, day)
        val tomorrow = requested.getValue("tomorrow").jsonObject
        assertEquals("2026-12-30", tomorrow.string("date"))
        assertEquals(listOf("weekly", "daily"), tomorrow.rows("appointments").map { it.string("title") })
        assertFalse("private" in requested.toString())
        val hidden = reviewData(JsonObject(db + ("hidden" to JsonPrimitive(true))), "day", day, false, day)
        assertEquals("未授权", hidden.getValue("current").jsonObject.string("billingStatus"))
        assertFalse("Cents" in hidden.toString())
        assertFalse("title" in hidden.toString())
    }

    @Test
    fun conciseReviewSendsOnlyChosenSavedExcerptAfterPreview() = assistantCase { chat ->
        val db = Json.parseToJsonElement("""{
            "notes":[{"id":"private-id","date":"$date","text":"chosen-text","image":"private-photo"},
                     {"id":"n2","date":"$date","text":"private-other"},
                     {"id":"n3","date":"2026-12-28","text":"private-date"}],
            "journal":[{"parent":"private-id","text":"private-addition"}],
            "drafts":[{"date":"$date","text":"private-draft"}]
        }""").jsonObject
        val day = LocalDate.parse(date)
        val choices = excerptChoices(db, day, "day")
        assertEquals(2, choices.size)
        assertTrue(excerptChoices(JsonObject(db + ("hidden" to JsonPrimitive(true))), day, "day").isEmpty())
        val stats = reviewData(db, "day", day, false)
        assertFalse("chosen-text" in stats.toString())
        val chosen = choices.single { it.text == "chosen-text" }
        val updated = Json.parseToJsonElement(db.toString().replace("chosen-text", "revised")).jsonObject
        assertFalse(chosen in excerptChoices(updated, day, "day"))
        chat.select(Chat("previous", listOf(message("user", "private-history"))))
        chat.preview("复盘", stats.withExcerpts(setOf(chosen)), service, review = true,
            allowTools = true, includeHistory = true, concise = true)
        val request = assertNotNull(chat.pending)
        assertTrue(requests.isEmpty())
        assertContains(request.detail, "日记摘录 1 篇")
        assertContains(request.detail, "chosen-text")
        assertContains(request.body, "简洁直接")
        assertContains(request.body, "chosen-text")
        assertFalse("private" in request.body)
        assertFalse(request.tools)
        chat.send(request)
        chat.job?.join()
        assertEquals(request.body, requests.single())
        assertEquals(0, commits)
    }

    @Test
    fun noImplicitHistoryAndPreviewEqualsWire() = assistantCase { chat ->
        val previous = listOf(message("user", "history-tag"), message("local", "receipt-tag"))
        chat.select(Chat("c", previous))
        val attachment = buildJsonObject { put("diary", "diary-tag") }
        chat.preview("cancel-tag", attachment, service, includeHistory = true)
        val dismissed = assertNotNull(chat.pending)
        chat.dismissPreview()
        chat.send(dismissed)
        assertNull(chat.job)
        assertTrue(requests.isEmpty())

        chat.preview("question-tag", buildJsonObject {}, service)
        val first = assertNotNull(chat.pending)
        assertContains(first.detail, service.model)
        assertContains(first.detail, service.base)
        chat.send(first)
        chat.job?.join()
        assertEquals(first.body, requests.single())
        for (s in listOf("history-tag", "receipt-tag", "diary-tag", "cancel-tag", "dummy", "create_expense")) {
            assertFalse(s in first.body)
        }
        assertContains(first.body, "question-tag")

        chat.preview("next", attachment, service, includeHistory = true)
        val second = assertNotNull(chat.pending)
        assertContains(second.detail, "history-tag")
        assertContains(second.detail, "diary-tag")
        chat.send(second)
        chat.job?.join()
        assertEquals(second.body, requests.last())
        assertContains(second.body, "history-tag")
        assertContains(second.body, "diary-tag")
        assertFalse("receipt-tag" in second.body)
        chat.send(second)
        assertEquals(2, requests.size)
    }

    @Test
    fun changingMaskRevokesStaleFinancialContext() = assistantCase { chat ->
        val marker = buildJsonObject { put("bills", "receipt-tag") }
        chat.preview("q1", marker, service)
        val pending = assertNotNull(chat.pending)
        app.writeHidden(true)
        chat.send(pending)
        chat.job?.join()
        assertTrue(requests.isEmpty())
        chat.preview("q2", marker, service)
        assertNull(chat.pending)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun editThenDoubleConfirmHasOneLocalReceiptAndNoFollowupDisclosure() = assistantCase { chat ->
        val card = propose(chat)
        val original = card.draft
        val corrected = assertNotNull(demoExpense("地铁 18.76 元", app.today))
        card.update(corrected)
        assertFalse(card.decide(original))
        assertTrue(card.decide(card.draft))
        assertFalse(card.decide(card.draft))
        chat.job?.join()
        assertEquals(1, commits)
        assertEquals(1876L, app.snapshot.rows("bills").single().getValue("amount").jsonPrimitive.long)
        assertEquals(1, requests.size)
        assertFalse("1876" in requests.single())
        assertFalse("18.76" in requests.single())
        assertFalse("18.75" in chat.active.messages.toString())
        val receipt = chat.active.messages.last()
        assertEquals("local", receipt.string("role"))
        assertContains(receipt.string("content"), "18.76")
        assertNull(chat.retry)
        val another = propose(chat)
        another.update(corrected)
        assertTrue(another.decide(another.draft))
        chat.job?.join()
        assertEquals(2, commits)
        assertEquals(2, app.snapshot.rows("bills").map { it.string("id") }.distinct().size)
    }

    @Test
    fun writeFailureKeepsEditedCardAndRetryDoesNotCallModel() = assistantCase { chat ->
        val card = propose(chat)
        card.update(assertNotNull(demoExpense("地铁 18.76 元", app.today)))
        rejectBook = true
        assertTrue(card.decide(card.draft))
        while (card.saving) delay(5)
        assertTrue(card.error.isNotBlank())
        assertEquals(0, commits)
        assertFalse("已确认写入" in chat.active.messages.toString())
        rejectBook = false
        assertTrue(card.decide(card.draft))
        chat.job?.join()
        assertEquals(1, commits)
        assertEquals(1, requests.size)
        assertEquals(1876L, app.snapshot.rows("bills").single().getValue("amount").jsonPrimitive.long)
    }

    @Test
    fun rejectCancelAndAccountChangeCannotCommit() = assistantCase { chat ->
        val rejected = propose(chat)
        rejected.decide(null)
        chat.job?.join()
        val cancelled = propose(chat)
        chat.job?.cancelAndJoin()
        cancelled.decide(cancelled.draft)
        val stale = propose(chat)
        app.selectOwner("second")
        stale.decide(stale.draft)
        chat.job?.join()
        assertEquals(0, commits)
        assertTrue(app.snapshot.rows("bills").isEmpty())
        assertTrue(app.localSnapshot().rows("bills").isEmpty())
        assertFalse("已确认写入" in chat.active.messages.toString())
    }

    @Test
    fun droppedResponseBeforeCommitAndLostHistoryAfterCommit() = assistantCase { chat ->
        toolReply()
        reply = "data: " + reply + "\n" // Missing stream terminator.
        chat.preview("retry-tag", buildJsonObject {}, service, allowTools = true)
        val first = assertNotNull(chat.pending)
        chat.send(first)
        chat.job?.join()
        assertEquals("retry-tag", chat.retry)
        assertNull(chat.confirmation)
        assertEquals(0, commits)
        assertFalse("18.75" in chat.active.messages.toString())
        val card = propose(chat)
        dropHistoryAfterWrite = true
        card.update(assertNotNull(demoExpense("地铁 18.76 元", app.today)))
        card.decide(card.draft)
        chat.job?.join()
        assertEquals(1, commits)
        assertEquals(1876L, app.snapshot.rows("bills").single().getValue("amount").jsonPrimitive.long)
        assertNull(chat.retry)
        assertContains(chat.error, "已保留")
        assertContains(chat.active.messages.last().string("content"), "18.76")
        assertFalse(card.decide(card.draft))
        assertEquals(2, requests.size)
    }
}
