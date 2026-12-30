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

internal class FixtureHost(override val databasePath: String) : Host {
    override fun secret(key: String): String? = null
    override fun putSecret(key: String, value: String?) = error("unexpected key")
    override fun pickImage(done: (String) -> Unit) = error("unexpected picker")
    override fun importBackup(done: (String) -> Unit) = error("unexpected import")
    override fun exportBackup(text: String) = error("unexpected export")
}

class WriteProfileTest {
    @Test fun accountMaskAndFixtureCosts() {
        val folder = Files.createTempDirectory("rijian-metrics").toFile()
        val host = FixtureHost(folder.resolve("sample.db").absolutePath)
        val client = HttpClient(MockEngine { error("network forbidden") })
        val room = database(host)
        val slots = RoomStore(room)
        try {
            val app = JournalApp(host, slots, client)
            val day = "2026-12-29"
            val thousand = JsonObject(Records.empty() + ("bills" to buildJsonArray {
                repeat(1000) { index -> addJsonObject {
                    put("id", "r$index"); put("date", day); put("time", "08:00")
                    put("type", "out"); put("amount", 1234); put("category", "交通"); put("note", "地铁")
                } }
            }))
            val photos = demoBook(kotlinx.datetime.LocalDate.parse(day),
                List(4) { "data:image/jpeg;base64,/9j/" + "QUFB".repeat(36000) + "/9k=" })
            for ((kind, sample) in listOf("empty" to Records.empty(), "1000" to thousand, "photos" to photos)) {
                app.applySync(sample, Records.addMissing(buildJsonObject {}, sample))
                val before = slots.read("book:local")
                val maskTimes = mutableListOf<Long>()
                val editTimes = mutableListOf<Long>()
                repeat(7) { index ->
                    val start = System.nanoTime()
                    app.setHidden(index % 2 == 0)
                    maskTimes.add((System.nanoTime() - start) / 1000)
                }
                val rewritten = before != slots.read("book:local")
                assertTrue(app.snapshot.getValue("hidden").jsonPrimitive.boolean)
                app.setHidden(false)
                repeat(7) { index ->
                    val row = noteRow("bench", day, "09:30", "今日散步 $index")
                    val start = System.nanoTime()
                    app.edit("notes", row)
                    editTimes.add((System.nanoTime() - start) / 1000)
                }
                println("PROFILE $kind mask_us=$maskTimes note_us=$editTimes book_replaced=$rewritten")
                assertEquals("今日散步 6", app.snapshot.getValue("notes").jsonArray.last().jsonObject.getValue("text").jsonPrimitive.content)
            }
        } finally {
            room.close()
            client.close()
            folder.deleteRecursively()
        }
    }
}
