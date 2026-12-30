package cn.rijian.daily.finance

import androidx.compose.runtime.*
import cn.rijian.daily.JournalApp
import cn.rijian.daily.records.Records
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject

internal class RecordChanged : IllegalStateException()

// Compare against the current row inside the ordered write, never the snapshot from dialog open.
internal fun checkedChange(
    latest: JsonObject, list: String, original: JsonObject?, replacement: JsonObject?
): JsonObject {
    val id = requireNotNull(original ?: replacement).str("id")
    require(replacement == null || replacement.str("id") == id)
    if (latest.rows(list).firstOrNull { it.str("id") == id } != original) throw RecordChanged()
    return if (replacement == null) Records.delete(latest, list, id)
    else Records.edit(latest, list, replacement)
}

internal class FinanceWrite(private val scope: CoroutineScope, private val app: JournalApp) {
    private val owner = app.owner
    private val generation = app.generation
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun clearError() { error = null }

    fun submit(list: String, original: JsonObject?, replacement: JsonObject?, saved: () -> Unit) {
        if (busy || !scope.isActive) return
        busy = true
        clearError()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (app.owner != owner || app.generation != generation) throw RecordChanged()
                app.writeChange { checkedChange(it, list, original, replacement) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: RecordChanged) {
                error = "记录已变更，请保留输入后重新打开。"
                return@launch
            } catch (_: Exception) {
                error = "操作失败，请检查内容和存储空间后重试。"
                return@launch
            } finally {
                busy = false
            }
            if (isActive && app.owner == owner && app.generation == generation) saved()
        }
    }
}

@Composable
internal fun rememberFinanceWrite(app: JournalApp): FinanceWrite {
    val scope = rememberCoroutineScope()
    return remember(app, app.owner, app.generation) { FinanceWrite(scope, app) }
}
