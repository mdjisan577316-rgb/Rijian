package cn.rijian.daily

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.room.Room
import androidx.room.RoomDatabase
import org.jetbrains.skia.Image

internal actual fun databaseBuilder(host: Host): RoomDatabase.Builder<JournalDatabase> =
    Room.databaseBuilder<JournalDatabase>(host.databasePath)

internal actual fun decodePhoto(bytes: ByteArray): ImageBitmap =
    Image.makeFromEncoded(bytes).toComposeImageBitmap()
