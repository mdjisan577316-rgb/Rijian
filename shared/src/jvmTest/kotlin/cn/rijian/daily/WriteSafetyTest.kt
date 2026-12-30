package cn.rijian.daily

import cn.rijian.daily.diary.noteRow
import cn.rijian.daily.records.Records
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.test.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WriteSafetyTest {
    private val host = FixtureHost("")
    private fun note(id: String) = noteRow(id, "2026-12-29", "20:00", "本地合成内容")
    @Test fun hiddenPreferenceSurvivesRestartAndLegacyAndIsAccountScoped() = runBlocking {
        val store = DemoStore()
        val client = HttpClient(MockEngine { error("offline") })
        try {
            val previous = JsonObject(Records.empty() + ("hidden" to JsonPrimitive(true)))
            store.write("book:local", buildJsonObject { put("snapshot", previous); putJsonObject("records") {} }.toString())
            val a = JournalApp(host, store, client)
            assertTrue(a.snapshot.getValue("hidden").jsonPrimitive.boolean)
            val old = store.read("book:local")
            val records = a.records
            a.writeHidden(false)
            assertEquals(old, store.read("book:local"))
            assertSame(records, a.records)
            a.selectOwner("second")
            a.writeHidden(true)
            val b = JournalApp(host, store, client)
            assertTrue(b.snapshot.getValue("hidden").jsonPrimitive.boolean)
            b.selectOwner("local")
            assertFalse(b.snapshot.getValue("hidden").jsonPrimitive.boolean)
        } finally { client.close() }
    }

    @Test fun orderedWriteRejectsStaleSyncAndRetainsCommittedRows() = runBlocking {
        val client = HttpClient(MockEngine { error("network forbidden") })
        try {
            val store = DemoStore()
            val a = JournalApp(host, store, client)
            val base = a.snapshot
            val entries = a.records
            val ui = Thread.currentThread()
            val first = async(start = CoroutineStart.UNDISPATCHED) {
                a.writeChange {
                    assertNotSame(ui, Thread.currentThread())
                    Records.edit(it, "notes", note("first"))
                }
            }
            val next = async { a.writeEdit("notes", note("next")) }
            first.await()
            next.await()
            assertFalse(a.acceptSync(base, entries, base, entries))
            assertEquals(2, JournalApp(host, store, client).snapshot.getValue("notes").jsonArray.size)
            assertFailsWith<ChangedEntry> {
                a.writeChange { it.requireCurrent("notes", "first", null); it }
            }
            Unit
        } finally { client.close() }
    }

    @Test fun pendingWorkCannotWriteIntoNewAccount() = runBlocking {
        val client = HttpClient(MockEngine { error("offline") })
        try {
            val a = JournalApp(host, DemoStore(), client)
            val started = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val saving = launch(start = CoroutineStart.UNDISPATCHED) {
                a.writeChange {
                    started.countDown()
                    check(resume.await(10, TimeUnit.SECONDS))
                    Records.edit(it, "notes", note("local"))
                }
            }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            val switch = launch(start = CoroutineStart.UNDISPATCHED) { a.selectOwner("second") }
            val stale = async(start = CoroutineStart.UNDISPATCHED) { runCatching { a.writeEdit("notes", note("stale")) } }
            resume.countDown()
            saving.join()
            switch.join()
            assertTrue(stale.await().isFailure)
            assertEquals("second", a.owner)
            assertTrue(a.records.isEmpty())
            a.selectOwner("local")
            assertEquals(setOf("notes:local"), a.records.keys)
        } finally { client.close() }
    }
}
