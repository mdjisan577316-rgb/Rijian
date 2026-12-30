package cn.rijian.daily.legacy

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

private fun File.entries(): List<File> {
    check(Files.isDirectory(toPath(), NOFOLLOW_LINKS))
    return checkNotNull(listFiles()).toList()
}

internal fun checkPreferenceAbsence(root: File, name: String) {
    val folder = root.entries().singleOrNull { it.name == "shared_prefs" } ?: return
    check(folder.entries().none { it.name == "$name.xml" || it.name == "$name.xml.bak" })
}

// 1.7 首次中断可能只留下锁和空 Default。仅认可明确的空壳，
// 未知文件、其他配置目录及任何存储痕迹都不能用迁移标记推断为空。
internal fun noBrowserStorage(root: File): Boolean {
    val profiles = root.entries().filter { it.name.startsWith("app_webview") }
    if (profiles.isEmpty()) return true
    val profile = profiles.singleOrNull() ?: error("存在多个旧版配置目录")
    check(profile.name == "app_webview")
    return profile.entries().all { entry ->
        when (entry.name) {
            "webview_data.lock" -> Files.isRegularFile(entry.toPath(), NOFOLLOW_LINKS)
            "Default" -> entry.entries().isEmpty()
            else -> false
        }
    }
}
