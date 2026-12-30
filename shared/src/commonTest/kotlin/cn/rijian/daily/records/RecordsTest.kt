package cn.rijian.daily.records

import kotlin.test.*
import kotlinx.serialization.json.*

class RecordsTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val legacy = """{"version":1,"hidden":true,"bills":[{"id":"a","date":"2000-02-29","type":"out","category":"交通","amount":123.0,"note":"","extra":1}],"tasks":[]}"""
    private val note = obj("""{"id":"a","date":"2024-01-01","time":"09:00","text":"日记"}""")
    private val image = obj("""{"id":"photoa","parent":"a","text":"","image":"data:image/jpeg;base64,/9j/2Q=="}""")

    @Test
    fun oldBackupAndWhitelist() {
        val data = Records.restore("\uFEFF" + legacy)
        assertEquals(JsonPrimitive(true), data["hidden"])
        val bill = data.getValue("bills").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive(123), bill["amount"])
        assertFalse("extra" in bill || "time" in bill)
        assertEquals(Records.empty().keys, data.keys)
        assertEquals(data, Records.restore(Records.backup(data)))
        for (bad in listOf("0", "1.5", "10000000000", "\"100\"", "true")) {
            assertFails { Records.parse(legacy.replace("123.0", bad)) }
        }
        assertFails { Records.parse(legacy.replace("2000", "1900")) }
        assertFails { Records.parse(legacy.replace("交通", "工资")) }
        assertFails { Records.parse(legacy.replace("true", "\"true\"")) }
        assertFails { Records.parse(legacy.replace("\"tasks\":[]", "\"tasks\":[],\"notes\":null")) }
    }

    @Test
    fun allListsAndLocalMerge() {
        val data = Records.parse("""{
            "version":1,"hidden":false,"bills":[],
            "tasks":[{"id":"a","date":"2024-01-01","time":"23:59","title":"周会","lead":-1,"repeat":"weekly","done":[]}],
            "habits":[{"id":"a","title":"阅读","done":["2024-01-02","2024-01-01"]}],
            "focus":[{"id":"a","start":1,"end":10,"durationMs":9,"subject":"阅读","taskId":""}],
            "budgets":[{"id":"m202401","month":"2024-01","total":9999999999,"categories":{"餐饮":0},"warn":true}]
        }""")
        val flat = Records.flat(data)
        assertEquals("2024-01-01", flat.getValue("habits:a").jsonObject.getValue("done").jsonArray.first().jsonPrimitive.content)
        assertFalse("taskId" in flat.getValue("focus:a").jsonObject)
        val original = Records.edit(Records.parse(legacy), "notes", note)
        val modified = Records.edit(data, "notes", JsonObject(note + ("text" to JsonPrimitive("新内容"))))
        val merged = Records.mergeLocal(original, modified)
        assertEquals(6, Records.flat(merged).size)
        assertEquals(note, Records.flat(merged)["notes:a"])
        assertEquals(JsonPrimitive(true), merged["hidden"])
        for ((from, to) in listOf("23:59" to "24:00", "weekly" to "monthly", "m202401" to "m202402",
            "2024-01-02" to "2024-01-01", "餐饮" to "工资")) {
            assertFails { Records.parse(data.toString().replace(from, to)) }
        }
        assertFails { Records.parse(original.toString().replace(note.toString(), "$note,$note")) }
    }

    @Test
    fun photoRoundTripAndNoteDeletion() {
        val diary = Records.edit(Records.edit(Records.empty(), "notes", note), "journal", image)
        val bytes = byteArrayOf(-1, -40, -1, -39)
        val staged = Records.restore(Records.backup(diary)) {
            assertContentEquals(bytes, it)
            Records.photoPath(it)
        }
        assertFails { Records.restore(staged.toString()) }
        assertFails { Records.backup(staged) }
        assertFails { Records.backup(staged) { bytes + 0.toByte() } }
        assertEquals(diary, Records.restore(Records.backup(staged) { bytes }))
        val ref = Records.flat(staged).getValue("journal:photoa").jsonObject
        val sized = Records.edit(staged, "journal", JsonObject(ref + ("imageBytes" to JsonPrimitive(4))))
        assertEquals(JsonPrimitive("image/jpeg"), Records.flat(sized).getValue("journal:photoa").jsonObject["imageMime"])
        assertEquals(Records.empty(), Records.delete(diary, "notes", "a"))
        assertFails { Records.restore(diary.toString().replace("/9j/", "/abc")) }
    }

    @Test
    fun moodAndProfile() {
        fun journal(id: String, text: String) = Records.edit(Records.empty(), "journal", buildJsonObject {
            put("id", id)
            put("text", text)
            put("image", "")
            put("parent", "")
        })
        val status = """{"mood":"","statuses":["tired"]}"""
        val data = journal("mood20240229", status)
        assertEquals(data, Records.restore(Records.backup(data)))
        assertFails { journal("mood20230229", status) }
        assertFails { journal("mood20240229", status.replace("tired", "other")) }
        assertFails { journal("mood20240229", status.replace("tired", "tired\",\"tired")) }
        assertFails { journal("nickname", "名".repeat(41)) }
    }

    @Test
    fun deletionSurvivesRollbackAndOldBackup() {
        val blank = Records.empty()
        val data = Records.edit(blank, "notes", note)
        val items = Records.addMissing(JsonObject(emptyMap()), data, 100)
        val deleted = Records.diff(items, data, blank, 50)
        val tombstone = deleted.getValue("notes:a").jsonObject
        assertEquals(JsonPrimitive(101), tombstone["t"])
        assertEquals(JsonNull, tombstone["v"])
        assertEquals(deleted, Records.addMissing(deleted, data, 200))
        assertEquals(deleted, Records.merge(items, deleted))
        assertEquals(deleted, Records.merge(deleted, items))
        assertEquals(blank, Records.view(deleted))
        val hidden = Records.view(items, true)
        assertEquals(JsonPrimitive(true), hidden["hidden"])
        assertTrue(Records.equal(items, Records.diff(items, data, hidden, 120)))
    }

    @Test
    fun sameTimeConflictAndBadRemote() {
        val low = obj("""{"notes:a":{"t":1,"k":"000000000000000000000000","v":$note}}""")
        val high = obj("""{"notes:a":{"t":1,"k":"000000000000000000000001","v":null}}""")
        assertEquals(high, Records.merge(high, low))
        assertEquals(high, Records.merge(low, high))
        assertFalse(Records.equal(low, high))
        for ((from, to) in listOf("notes:a" to "notes:b", "09:00" to "24:61", "0000" to "xxxx",
            "\"t\":1" to "\"t\":9007199254740992")) {
            assertFails { Records.merge(high, obj(low.toString().replace(from, to))) }
        }
    }
}
