package cn.rijian.daily

import androidx.compose.runtime.*
import cn.rijian.daily.diary.*
import cn.rijian.daily.records.Records
import kotlinx.serialization.json.*

// Original values stay in the private draft slot so a restored edit can be checked
// even after a restart or a replacement of the active book.
internal data class DiaryDraft(
    val id: String, val date: String, val time: String, val text: String, val image: String,
    val original: Entry? = null, val revision: Long = 0
) {
    fun encode() = buildJsonObject {
        put("id", id)
        put("date", date)
        put("time", time)
        put("text", text)
        put("image", image)
        put("revision", revision)
        original?.let {
            put("note", it.note)
            put("children", JsonArray(it.children))
        }
    }

    companion object {
        fun decode(data: JsonObject): DiaryDraft {
            fun value(name: String) = data.getValue(name).jsonPrimitive.content
            val original = data["note"]?.let { note ->
                Entry(note.jsonObject, data.getValue("children").jsonArray.map { it.jsonObject })
            }
            return DiaryDraft(value("id"), value("date"), value("time"), value("text"),
                value("image"), original, value("revision").toLong())
        }
    }
}

internal class DraftSession(
    val owner: String, val generation: Int, val start: DiaryDraft, var stored: DiaryDraft?
) {
    var finished = false
    val slot = "drafts:v1:" + owner.length + ":" + owner
}

internal class DiaryDrafts(private val app: JournalApp, private val store: Store) {
    var version by mutableIntStateOf(0)
        private set

    fun create(date: String, time: String, entry: Entry? = null): DraftSession {
        val note = entry?.note
        val start = DiaryDraft(app.id(), note?.field("date") ?: date, note?.field("time") ?: time,
            note?.field("text").orEmpty(), entry?.photos?.firstOrNull()?.field("image").orEmpty(), entry)
        return DraftSession(app.owner, app.generation, start, null)
    }

    fun resume(draft: DiaryDraft) = DraftSession(app.owner, app.generation, draft, draft)

    private fun read(slot: String): List<DiaryDraft> {
        val source = store.read(slot) ?: return emptyList()
        val items = Json.parseToJsonElement(source).jsonArray.map { DiaryDraft.decode(it.jsonObject) }
        check(items.map { it.id }.distinct().size == items.size)
        return items
    }

    private fun List<DiaryDraft>.encoded() = if (isEmpty()) null else JsonArray(map { it.encode() }).toString()

    suspend fun list(): List<DiaryDraft> = app.ordered {
        read("drafts:v1:" + app.owner.length + ":" + app.owner)
    }

    private fun remaining(session: DraftSession): List<DiaryDraft> {
        check(app.generation == session.generation && app.owner == session.owner && !session.finished)
        val items = read(session.slot)
        if (items.find { it.id == session.start.id } != session.stored) throw ChangedEntry()
        return items.filterNot { it.id == session.start.id }
    }

    suspend fun save(session: DraftSession, draft: DiaryDraft) = app.ordered {
        check(draft.id == session.start.id)
        if (session.finished || draft.revision <= (session.stored?.revision ?: 0)) return@ordered
        val next = listOf(draft) + remaining(session)
        store.write(session.slot, next.encoded())
        session.stored = draft
        version++
    }

    suspend fun discard(session: DraftSession) = app.ordered {
        val next = remaining(session)
        store.write(session.slot, next.encoded())
        session.finished = true
        version++
    }

    suspend fun submit(session: DraftSession, draft: DiaryDraft, asCopy: Boolean = false): JsonObject = app.ordered {
        val others = remaining(session)
        check(draft.id == session.start.id && draft.revision >= (session.stored?.revision ?: 0))
        val original = if (asCopy) null else session.start.original
        val id = original?.note?.rowId ?: draft.id
        val latest = app.snapshot
        val current = latest.entriesForDiary().find { it.note.rowId == id }
        if (current?.note != original?.note || current?.photos != original?.photos) throw ChangedEntry()
        val note = noteRow(id, draft.date, draft.time, draft.text)
        val edited = Records.edit(latest, "notes", note)
        val photo = original?.photos?.firstOrNull()
        val result = when {
            draft.image == photo?.field("image").orEmpty() -> edited
            draft.image.isEmpty() && photo != null -> Records.delete(edited, "journal", photo.rowId)
            else -> Records.edit(edited, "journal",
                journalRow(photo?.rowId ?: childId("photo", id, app::id), id, image = draft.image))
        }
        app.publishDiary(result, session.slot, others.encoded())
        session.finished = true
        version++
        note
    }

    suspend fun delete(session: DraftSession) = app.ordered {
        val others = remaining(session)
        val original = requireNotNull(session.start.original)
        val id = original.note.rowId
        if (app.snapshot.entriesForDiary().find { it.note.rowId == id } != original) throw ChangedEntry()
        app.publishDiary(Records.delete(app.snapshot, "notes", id), session.slot, others.encoded())
        session.finished = true
        version++
    }
}
