package cn.rijian.daily

import cn.rijian.daily.diary.*
import cn.rijian.daily.records.Records
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class DraftPersistenceTest {
    private val date = "2026-12-29"
    private fun offline(test: suspend (JournalApp) -> Unit) = runBlocking {
        val client = HttpClient(MockEngine { error("no network") })
        try { test(JournalApp(FixtureHost(""), DemoStore(), client)) } finally { client.close() }
    }

    @Test fun twoDraftsSurviveRoomReopenAndOnlyChosenDraftIsPublished() = runBlocking {
        val dir = Files.createTempDirectory("r17draft").toFile()
        val host = FixtureHost(dir.resolve("book.db").absolutePath)
        val client = HttpClient(MockEngine { error("no network") })
        suspend fun open(test: suspend (JournalApp) -> Unit) {
            val db = database(host)
            try { test(JournalApp(host, RoomStore(db), client)) } finally { db.close() }
        }
        try {
            open { app ->
                for (line in listOf("今晚风很舒服", "私密草稿B")) {
                    val s = app.drafts.create(date, "23:59")
                    app.drafts.save(s, s.start.copy(text = line, revision = 1))
                }
                assertTrue(app.snapshot.rows("notes").isEmpty())
                assertTrue(app.records.isEmpty())
                assertFalse(Records.backup(app.snapshot).contains("私密草稿B"))
            }
            open { app ->
                app.today = "2026-12-30"
                val drafts = app.drafts.list()
                assertEquals(2, drafts.size)
                val s = app.drafts.resume(drafts.single { it.text == "今晚风很舒服" })
                assertEquals(date, s.start.date)
                app.drafts.submit(s, s.start)
                assertFails { app.drafts.submit(s, s.start) }
                app.drafts.save(s, s.start.copy(revision = 10))
            }
            open { app ->
                assertEquals("私密草稿B", app.drafts.list().single().text)
                val saved = app.snapshot.rows("notes").single()
                assertEquals("今晚风很舒服", saved.field("text"))
                assertEquals(date, saved.field("date"))
                assertFalse(Records.backup(app.snapshot).contains("私密草稿B"))
            }
        } finally { client.close(); dir.deleteRecursively() }
    }

    @Test fun accountChangeAndLateSaveCannotReplaceNewerText() = offline { app ->
        val s = app.drafts.create(date, "10:30")
        app.drafts.save(s, s.start.copy(text = "最新", revision = 2))
        app.drafts.save(s, s.start.copy(text = "较早", revision = 1))
        app.selectOwner("fixture2")
        assertTrue(app.drafts.list().isEmpty())
        assertFails { app.drafts.save(s, s.start.copy(text = "跨账号", revision = 3)) }
        app.selectOwner("local")
        assertFails { app.drafts.submit(s, s.start.copy(text = "跨会话", revision = 4)) }
        val restored = app.drafts.resume(app.drafts.list().single())
        assertEquals("最新", restored.start.text)
        app.drafts.discard(restored)
        app.drafts.save(restored, restored.start.copy(revision = 3))
        assertTrue(app.drafts.list().isEmpty())
    }

    @Test fun changedEntryCanBeKeptAlongsideTheRestoredCopy() = offline { app ->
        app.writeEdit("notes", noteRow("n", date, "12:00", "昨天"))
        val s = app.drafts.create("2026-12-30", "14:00", app.snapshot.entriesForDiary().single())
        assertEquals(date, s.start.date)
        val edit = s.start.copy(text = "本机修改", revision = 1)
        app.drafts.save(s, edit)
        app.writeEdit("notes", noteRow("n", date, "12:00", "同步修改"))
        val reopened = app.drafts.resume(app.drafts.list().single())
        assertFailsWith<ChangedEntry> { app.drafts.submit(reopened, edit) }
        assertEquals(edit, app.drafts.list().single())
        app.drafts.submit(reopened, edit, asCopy = true)
        assertEquals(setOf("本机修改", "同步修改"), app.snapshot.rows("notes").map { it.field("text") }.toSet())
        assertTrue(app.drafts.list().isEmpty())
    }

    @Test fun publishFailureKeepsBothTheBookAndDraft() = offline { base ->
        val store = object : DraftStore by DemoStore() {
            override fun publish(book: String, data: String, drafts: String, remaining: String?) = error("full")
        }
        val app = JournalApp(base.host, store, base.client)
        val s = app.drafts.create(date, "10:00")
        val note = s.start.copy(revision = 1, text = "保留文字")
        app.drafts.save(s, note)
        assertFails { app.drafts.submit(s, note) }
        assertTrue(app.snapshot.rows("notes").isEmpty())
        assertEquals(note, app.drafts.list().single())
    }
}
