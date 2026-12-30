package cn.rijian.daily.finance

import cn.rijian.daily.*
import cn.rijian.daily.diary.journalRow
import cn.rijian.daily.diary.noteRow
import cn.rijian.daily.records.Records
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.test.*

private class WriteFixture : Store, Host {
    private val store = DemoStore()
    var reject = false
    var writes = 0
    override val databasePath = ""
    override fun read(key: String) = store.read(key)
    override fun write(key: String, value: String?) {
        if (key.startsWith("book:")) {
            check(!reject) { "simulated full disk" }
            writes++
        }
        store.write(key, value)
    }
    override fun secret(key: String): String? = null
    override fun putSecret(key: String, value: String?) = error("unexpected credentials")
    override fun pickImage(done: (String) -> Unit) = error("unexpected picker")
    override fun importBackup(done: (String) -> Unit) = error("unexpected import")
    override fun exportBackup(text: String) = error("unexpected export")
}

class FinanceWriteTest {
    private val bill = Json.parseToJsonElement("""
        {"id":"fare","date":"2026-12-29","type":"out","category":"交通","amount":1234,"note":"地铁"}
    """).jsonObject

    @Test
    fun staleEditAndDeleteCannotOverwriteAChangedOrRemovedRecord() {
        val initial = checkedChange(Records.empty(), "bills", null, bill)
        val replacement = JsonObject(bill + ("amount" to JsonPrimitive(1235)))
        val latest = checkedChange(initial, "bills", bill, replacement)
        assertFailsWith<RecordChanged> { checkedChange(latest, "bills", bill, replacement) }
        assertFailsWith<RecordChanged> { checkedChange(latest, "bills", bill, null) }
        assertFailsWith<RecordChanged> { checkedChange(initial, "bills", null, bill) }
        val deleted = checkedChange(initial, "bills", bill, null)
        assertFailsWith<RecordChanged> { checkedChange(deleted, "bills", bill, replacement) }
        val unrelated = checkedChange(initial, "journal", null, journalRow("day20261229", text = "晴"))
        val merged = checkedChange(unrelated, "bills", bill, replacement)
        assertEquals("晴", merged.rows("journal").single().str("text"))
        assertEquals(1235L, merged.rows("bills").single().number("amount"))
    }

    @Test
    fun failureRetryDoubleClickAndStaleAccountAreGuarded() = runBlocking {
        withTimeout(20_000L) {
            val fixture = WriteFixture()
            val engine = MockEngine { error("unexpected network") }
            val client = HttpClient(engine)
            val app = JournalApp(fixture, fixture, client)
            var receipts = 0
            try {
                val examples = listOf(
                    "bills" to bill,
                    "budgets" to requireNotNull(budgetRow("2026-12", mapOf("total" to "100"), true)),
                    "notes" to noteRow("summary", "2026-12-29", "21:00", "今日总结"),
                    "journal" to journalRow("day20261229", text = "我的感想")
                )
                examples.forEachIndexed { i, (list, row) ->
                    val write = FinanceWrite(this, app)
                    fixture.reject = true
                    write.submit(list, null, row) { receipts++ }
                    while (write.busy) delay(5)
                    assertNotNull(write.error)
                    assertEquals(i, receipts)
                    assertTrue(app.snapshot.rows(list).isEmpty())
                    write.clearError()
                    assertNull(write.error)
                    fixture.reject = false
                    repeat(2) { write.submit(list, null, row) { receipts++ } }
                    while (write.busy) delay(5)
                    assertEquals(i + 1, receipts)
                    assertEquals(i + 1, fixture.writes)
                    assertEquals(row, app.snapshot.rows(list).single())
                }
                val stale = FinanceWrite(this, app)
                app.switchOwner("another")
                stale.submit("bills", null, bill) { receipts++ }
                while (stale.busy) delay(5)
                assertNotNull(stale.error)
                assertEquals(examples.size, receipts)
                assertTrue(app.snapshot.rows("bills").isEmpty())
            } finally {
                client.close()
                engine.close()
            }
        }
    }
}
