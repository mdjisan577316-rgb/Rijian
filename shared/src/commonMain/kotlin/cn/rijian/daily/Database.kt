package cn.rijian.daily

import androidx.room.*
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking

// 小块存储避免大图备份超过 Android CursorWindow，整组更新在同一个事务中提交。
@Entity(primaryKeys = ["slot", "position"])
internal data class Chunk(val slot: String, val position: Int, val payload: ByteArray)

@Dao
internal abstract class Slots {
    @Query("SELECT * FROM Chunk WHERE slot = :key ORDER BY position")
    abstract suspend fun read(key: String): List<Chunk>

    @Query("DELETE FROM Chunk WHERE slot = :key")
    abstract suspend fun clear(key: String)

    @Insert
    abstract suspend fun insert(chunk: Chunk)

    @Transaction
    open suspend fun publish(book: String, data: String, drafts: String, remaining: String?) {
        replace(book, data)
        replace(drafts, remaining)
    }

    @Transaction
    open suspend fun replace(key: String, value: String?) {
        clear(key)
        val bytes = value?.encodeToByteArray() ?: return
        val size = 256 * 1024
        for (offset in 0 until maxOf(bytes.size, 1) step size) {
            insert(Chunk(key, offset / size, bytes.copyOfRange(offset, minOf(bytes.size, offset + size))))
        }
    }
}

@Database(entities = [Chunk::class], version = 1, exportSchema = false)
@ConstructedBy(JournalConstructor::class)
internal abstract class JournalDatabase : RoomDatabase() {
    abstract fun slots(): Slots
}

@Suppress("KotlinNoActualForExpect")
internal expect object JournalConstructor : RoomDatabaseConstructor<JournalDatabase> {
    override fun initialize(): JournalDatabase
}

internal interface DraftStore : Store {
    fun publish(book: String, data: String, drafts: String, remaining: String?)
}

internal class RoomStore(database: JournalDatabase) : DraftStore {
    override fun publish(book: String, data: String, drafts: String, remaining: String?) {
        runBlocking(Dispatchers.IO) { slots.publish(book, data, drafts, remaining) }
    }

    private val slots = database.slots()
    override fun read(key: String): String? = runBlocking(Dispatchers.IO) {
        val chunks = slots.read(key)
        if (chunks.isEmpty()) return@runBlocking null
        val result = ByteArray(chunks.sumOf { it.payload.size })
        var offset = 0
        chunks.forEachIndexed { index, chunk ->
            check(index == chunk.position)
            chunk.payload.copyInto(result, offset)
            offset += chunk.payload.size
        }
        result.decodeToString(throwOnInvalidSequence = true)
    }

    override fun write(key: String, value: String?) {
        runBlocking(Dispatchers.IO) { slots.replace(key, value) }
    }
}

internal expect fun databaseBuilder(host: Host): RoomDatabase.Builder<JournalDatabase>

internal fun database(host: Host) = databaseBuilder(host)
    .setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(Dispatchers.IO)
    .build()
