package cn.rijian.daily

import androidx.compose.foundation.Image
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlin.io.encoding.Base64

internal expect fun decodePhoto(bytes: ByteArray): ImageBitmap

@Composable
fun Photo(source: String, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val image = remember(source) {
        runCatching { decodePhoto(Base64.decode(source.substringAfter("base64,"))) }.getOrNull()
    }
    if (image != null) Image(image, "日记图片", modifier, contentScale = contentScale)
    else Text("图片暂不可用", modifier)
}
