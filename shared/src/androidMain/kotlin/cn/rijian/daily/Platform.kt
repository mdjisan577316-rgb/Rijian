package cn.rijian.daily

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.room.Room
import androidx.room.RoomDatabase
import android.content.Context
import android.graphics.BitmapFactory

interface AndroidHost : Host {
    val context: Context
}

internal actual fun databaseBuilder(host: Host): RoomDatabase.Builder<JournalDatabase> =
    Room.databaseBuilder<JournalDatabase>((host as AndroidHost).context.applicationContext, host.databasePath)

internal actual fun decodePhoto(bytes: ByteArray): ImageBitmap =
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
