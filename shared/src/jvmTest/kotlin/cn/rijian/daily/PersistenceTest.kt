package cn.rijian.daily

import cn.rijian.daily.diary.journalRow
import cn.rijian.daily.diary.noteRow
import cn.rijian.daily.records.Records
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

private class TestHost(override val databasePath: String) : Host {
    override fun secret(key: String): String? = null
    override fun putSecret(key: String, value: String?) = error("unexpected key")
    override fun pickImage(done: (String) -> Unit) = error("unexpected picker")
    override fun importBackup(done: (String) -> Unit) = error("unexpected import")
    override fun exportBackup(text: String) = error("unexpected export")
}

class PersistenceTest {
    @Test fun demoUsesRealSchemaAndDiscardsChanges() {
        val host = DemoHost(TestHost(""))
        val client = HttpClient(MockEngine { error("network") })
        try {
            val app = JournalApp(host, DemoStore(), client)
            for (day in listOf("2024-02-29", "2027-01-01", "2026-12-29")) {
                val sample = demoBook(kotlinx.datetime.LocalDate.parse(day), List(4) { "data:image/jpeg;base64,/9j/AA==" })
                app.applySync(sample, Records.addMissing(buildJsonObject {}, sample))
                assertTrue(Records.lists.all { app.snapshot.getValue(it).jsonArray.isNotEmpty() })
                assertEquals(sample, Records.restore(Records.backup(sample)))
            }
            app.putSecret("key", "demo")
            assertNull(app.secret("key"))
            app.putPreference("test", "demo")
            val fresh = JournalApp(host, DemoStore(), client)
            assertNull(fresh.preference("test"))
            assertEquals(Records.empty(), fresh.snapshot)
        } finally {
            client.close()
        }
    }

    @Test fun restartAfterMigrationAndDeletion() {
        val directory = Files.createTempDirectory("rijian-test").toFile()
        val host = TestHost(directory.resolve("test.db").absolutePath)
        val client = HttpClient(MockEngine { error("network") })
        val note = noteRow("n", "2026-12-29", "10:15", "冬日")
        val saved = Records.edit(Records.empty(), "notes", note)
        val backup = buildJsonObject {
            put("snapshot", saved)
            putJsonObject("records") {}
        }.toString()
        val longText = "日笺🌙".repeat(100000)
        fun open(block: (RoomStore, JournalApp) -> Unit) {
            val db = database(host)
            try {
                val store = RoomStore(db)
                block(store, JournalApp(host, store, client))
            } finally { db.close() }
        }
        try {
            open { store, app ->
                store.write("long", longText)
                runBlocking { app.migrate { backup } }
                assertEquals(saved, app.snapshot)
                app.delete("notes", "n")
                app.switchOwner("second")
                assertTrue(app.records.isEmpty())
                app.edit("notes", note)
            }
            open { store, app ->
                assertEquals(longText, store.read("long"))
                assertEquals("second", app.owner)
                assertEquals(saved, app.snapshot)
                app.switchOwner("local")
                runBlocking { app.migrate { error("must not re-import") } }
                assertEquals(JsonNull, app.records.getValue("notes:n").jsonObject["v"])
                assertTrue(app.snapshot.getValue("notes").jsonArray.isEmpty())
            }
        } finally {
            client.close()
            directory.deleteRecursively()
        }
    }

    @Test fun failedWriteDoesNotPublishPartialDiary() {
        val store = object : Store {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String?) = error("full")
        }
        val client = HttpClient(MockEngine { error("network") })
        try {
            val app = JournalApp(TestHost(""), store, client)
            assertFalse(app.change {
                val data = Records.edit(it, "notes", noteRow("n", "2026-12-29", "10:15", "雪"))
                Records.edit(data, "journal", journalRow("extra", "n", "补记"))
            })
            assertEquals(Records.empty(), app.snapshot)
            assertTrue(app.records.isEmpty())
            assertFails { app.switchOwner("other") }
            assertEquals("local", app.owner)
        } finally { client.close() }
    }
}
