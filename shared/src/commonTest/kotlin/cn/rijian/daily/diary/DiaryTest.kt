package cn.rijian.daily.diary

import cn.rijian.daily.records.Records
import kotlin.test.*

class DiaryTest {
    private val day = "2024-02-29"
    private val jpeg = "data:image/jpeg;base64,/9j/2Q=="

    @Test
    fun optionalMoodAndCanonicalStatusOrder() {
        val selected = DailyMood(day, statuses = setOf("tired", "focused"))
        val row = assertNotNull(selected.row())
        assertEquals("mood20240229", row.rowId)
        assertEquals("""{"mood":"","statuses":["focused","tired"]}""", row.field("text"))
        assertEquals(selected, decodeMood(row))
        assertEquals("专注 · 疲惫", selected.description)
        val happy = DailyMood(day, "happy")
        val db = Records.edit(Records.empty(), "journal", row)
        val edited = Records.edit(db, "journal", assertNotNull(happy.row()))
        assertEquals(happy, decodeMood(edited.rows("journal").single()))
        assertNull(DailyMood(day).row())
        assertTrue(Records.delete(edited, "journal", selected.id).rows("journal").isEmpty())
    }

    @Test
    fun invalidAndUnrelatedRowsAreIgnored() {
        val duplicate = """{"mood":"sad","statuses":["tired","tired"]}"""
        assertNull(decodeMood(journalRow("mood20240229", text = duplicate)))
        assertNull(decodeMood(journalRow("nickname", text = "用户")))
        assertNull(decodeMood(journalRow("mood20240229", text = "{")))
        val payload = """{"mood":"low","statuses":[]}"""
        assertNull(decodeMood(journalRow("mood20240229", "abc", payload)))
        assertNull(decodeMood(journalRow("mood20230229", text = payload)))
        assertFailsWith<IllegalArgumentException> { DailyMood(day, "bad").row() }
        assertFailsWith<IllegalArgumentException> { DailyMood(day, statuses = setOf("unknown")).row() }
        assertFalse(validMoodDate("2101-01-01"))
        assertTrue(validDate("9999-12-31"))
    }

    @Test
    fun pinnedFirstSearchAppendAndCascadeDelete() {
        var db = Records.edit(Records.empty(), "notes", noteRow("abc", day, "00:00", "  一  "))
        db = Records.edit(db, "notes", noteRow("def", "2024-03-01", "23:59", "二"))
        val children = listOf(
            journalRow("pinabc", "abc"),
            journalRow("photoabc", "abc", image = jpeg),
            journalRow("add2", "abc", "2024-03-01 08:00\nTest"),
            journalRow("add1", "abc", "2024-03-01 07:00\n早")
        )
        for (row in children + journalRow("signature", text = "保留")) db = Records.edit(db, "journal", row)
        val entries = Records.parse(Records.backup(db)).entriesForDiary()
        assertEquals(listOf("abc", "def"), entries.map { it.note.rowId })
        val first = entries.matching(day, " test ").single()
        assertEquals("一", first.note.field("text"))
        assertEquals(jpeg, first.photos.single().field("image"))
        assertEquals(listOf("add1", "add2"), first.additions.map { it.rowId })
        assertTrue(entries.matching("2024-03-01", "test").isEmpty())
        val deleted = Records.delete(db, "notes", "abc")
        assertEquals("signature", deleted.rows("journal").single().rowId)
        assertEquals("def", deleted.rows("notes").single().rowId)
    }

    @Test
    fun profileOnlyWritesChangedFields() {
        val original = listOf(
            journalRow("avatar", image = jpeg), journalRow("cover", image = jpeg),
            journalRow("nickname", text = "旧昵称"), journalRow("signature", text = "旧签名")
        ).associateBy { it.rowId }
        val changes = profileChanges(original, " 新昵称 ", "新签名", jpeg, "")
        assertEquals(listOf(
            journalRow("nickname", text = "新昵称"), journalRow("signature", text = "新签名"),
            journalRow("cover")
        ), changes)
        assertTrue(profileChanges(emptyMap(), "", "", "", "").isEmpty())
    }

    @Test
    fun noteBoundariesAndLongParentIds() {
        assertEquals(5000, noteRow("abc", day, "23:59", "字".repeat(5000)).field("text").length)
        assertFails { noteRow("abc", day, "24:00", "一") }
        assertFails { noteRow("abc", "1899-12-31", "00:00", "一") }
        assertFails { noteRow("abc", day, "00:00", "  ") }
        assertFails { noteRow("abc", day, "00:00", "字".repeat(5001)) }
        assertEquals(128, childId("photo", "a".repeat(123)) { error("unexpected") }.length)
        assertEquals("photonew", childId("photo", "a".repeat(124)) { "new" })
    }
}
