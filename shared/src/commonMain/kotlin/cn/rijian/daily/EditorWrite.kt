package cn.rijian.daily

import androidx.compose.runtime.*
import cn.rijian.daily.records.Records
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal class ChangedEntry : IllegalStateException("记录已更新，请保留当前内容并重新打开")

internal fun JsonObject.requireCurrent(list: String, id: String, expected: JsonObject?) {
    val actual = getValue(list).jsonArray.firstOrNull { it.jsonObject["id"]?.jsonPrimitive?.content == id }
    if (actual != expected) throw ChangedEntry()
}

/** One in-flight write per control. Editor errors belong inside the modal. */
internal class EditorWrite(
    private val app: JournalApp,
    private val scope: CoroutineScope
) {
    private val token = app.generation
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
    fun clear() { error = "" }
    fun run(inline: Boolean = true, success: () -> Unit = {}, write: suspend () -> Unit) {
        if (busy || !scope.isActive || token != app.generation) return
        busy = true
        clear()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                write()
                if (token == app.generation && isActive) success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (app.generation == token) {
                    error = if (e is ChangedEntry) e.message.orEmpty() else "保存失败，输入已保留，请检查存储空间后重试"
                    if (!inline) app.message(error)
                }
            } finally {
                busy = false
            }
        }
    }

    fun update(list: String, previous: JsonObject?, row: JsonObject?, inline: Boolean = true, success: () -> Unit = {}) {
        val id = (row ?: requireNotNull(previous)).getValue("id").jsonPrimitive.content
        run(inline, success) {
            app.writeChange { latest ->
                latest.requireCurrent(list, id, previous)
                if (row == null) Records.delete(latest, list, id) else Records.edit(latest, list, row)
            }
        }
    }
}

@Composable
internal fun rememberEditorWrite(app: JournalApp, key: Any? = null): EditorWrite {
    val scope = rememberCoroutineScope()
    return remember(app, app.generation, key) { EditorWrite(app, scope) }
}
