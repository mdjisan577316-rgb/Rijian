package cn.rijian.daily

import cn.rijian.daily.diary.journalRow
import cn.rijian.daily.diary.noteRow
import cn.rijian.daily.records.Records
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.*
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*

class MigrationTest {
    private val empty = JsonObject(emptyMap())
    private val account = "rj_testdata_00000000-0000-0000-0000-000000000001"
    private val bytes = byteArrayOf(-1, -40, -1, -39)
    private val photo = journalRow("pic", "note", image = "data:image/jpeg;base64,/9j/2Q==")
    private val note = noteRow("note", "2026-12-29", "22:00", "合成记录")
    private val diary = Records.edit(Records.edit(Records.empty(), "notes", note), "journal", photo)
    private fun payload(snapshot: JsonObject, records: JsonObject = empty, owner: String? = null) =
        buildJsonObject {
            if (owner != null) put("owner", owner)
            put("snapshot", snapshot)
            put("records", records)
        }.toString()

    @Test fun emptyIsDifferentFromTimeoutAndOuterCancellation() = runTest {
        val absent = LegacyRead()
        assertTrue(absent.finish(null))
        assertFalse(absent.fail())
        assertNull(absent.await())

        val pending = LegacyRead()
        val failure = assertFailsWith<IllegalStateException> { pending.await() }
        assertTrue(failure.message.orEmpty().contains("超时"))
        assertFalse(pending.finish(null))

        val cancelled = LegacyRead()
        assertFailsWith<TimeoutCancellationException> {
            withTimeout(1_000) { cancelled.await() }
        }
        assertFalse(cancelled.finish("too late"))
    }

    @Test fun rendererFailureCannotTurnIntoConfirmedAbsence() = runTest {
        val read = LegacyRead()
        assertTrue(read.fail())
        assertFalse(read.finish(null))
        assertFalse(read.finish(payload(diary)))
        assertFailsWith<IllegalStateException> { read.await() }
    }

    @Test fun legacyLocalPhotosAndIntegerCentsSurvive() {
        val old = Records.parse("""{"version":1,"hidden":true,"bills":[
            {"id":"a","date":"2026-12-29","type":"out","category":"交通","amount":1234,"note":""},
            {"id":"b","date":"2026-12-29","type":"in","category":"其他","amount":9999999999,"note":""}
        ],"tasks":[]}""")
        val source = Records.mergeLocal(old, diary)
        val (snapshot, items) = validatedImport(payload(source), "local")
        assertEquals(source, snapshot)
        assertEquals(Records.flat(source), Records.flat(Records.view(items)))
        assertEquals(9_999_999_999L, items.getValue("bills:b").jsonObject
            .getValue("v").jsonObject.getValue("amount").jsonPrimitive.long)
        val broken = payload(source).replace("/9j/2Q==", "/9j/A")
        assertFails { validatedImport(broken) }
        assertFails { validatedImport(payload(source).replace("1234", "1234.01")) }
        assertFails { validatedImport(payload(source).replace("/9j/2Q==", "/9j/2Q===")) }
    }

    @Test fun cloudImagesAndTombstonesKeepTheirOriginalVersions() {
        val referenced = Records.edit(diary, "journal",
            journalRow("pic", "note", image = Records.photoPath(bytes)))
        val old = Records.edit(referenced, "notes", noteRow("deleted", "2026-12-29", "21:30", "已删"))
        val records = Records.diff(Records.addMissing(empty, old, 9), old, referenced, 10)
        val (snapshot, items) = validatedImport(payload(diary, records, account), account)
        assertEquals(diary, snapshot)
        assertEquals(records, items)
        assertEquals(JsonNull, items.getValue("notes:deleted").jsonObject["v"])
        // The original app allowed cloud photos not yet downloaded on this device.
        assertEquals(referenced, validatedImport(payload(referenced, records, account), account).first)
        assertFails { validatedImport(payload(referenced), "local") }
        assertFails { validatedImport(payload(diary, records, account), "local") }
        assertFails { validatedImport(payload(diary, records, account), account.dropLast(1) + "2") }
        assertFails { validatedImport(payload(diary, records, account).replace("/9j/2Q==", "/9j/AA=="), account) }
        assertFails { validatedImport(payload(old, records, account), account) }
        assertFails { validatedImport(payload(Records.empty(), records, account), account) }
        assertFails { validatedImport(payload(diary, empty, account), account) }
    }

    @Test fun failedReadAndInvalidPayloadLeaveBookAvailableForRetry() = runTest {
        val store = DemoStore()
        val client = HttpClient(MockEngine { error("unexpected network") })
        val host = object : Host {
            override val databasePath = ""
            override fun secret(key: String) = null
            override fun putSecret(key: String, value: String?) = error("secret")
            override fun pickImage(done: (String) -> Unit) = error("picker")
            override fun importBackup(done: (String) -> Unit) = error("import")
            override fun exportBackup(text: String) = error("export")
        }
        try {
            val first = JournalApp(host, store, client)
            assertFails { first.migrate { error("renderer exited") } }
            var reopened = false
            val retry = JournalApp(host, store, client)
            assertFails { retry.migrate { reopened = true; null } }
            assertFalse(reopened)
            assertFails { retry.migrate(retry = true) { "{" } }
            assertNull(store.read("book:local"))
            retry.migrate(retry = true) { payload(diary) }
            assertEquals(diary, retry.snapshot)
            val next = JournalApp(host, store, client)
            next.migrate { error("must not read twice") }
            assertEquals(diary, next.snapshot)

            val fresh = DemoStore()
            fresh.write("migration:local", "reading")
            fresh.write("book:$account", "untouched")
            val restarted = JournalApp(host, fresh, client)
            assertFails { restarted.migrate { null } }
            assertNull(fresh.read("book:local"))
            restarted.migrate(retry = true) { null }
            assertNull(fresh.read("migration:local"))
            assertEquals("untouched", fresh.read("book:$account"))
            assertNotNull(fresh.read("book:local"))
            JournalApp(host, fresh, client).migrate { error("empty source already confirmed") }
        } finally {
            client.close()
        }
    }
}
