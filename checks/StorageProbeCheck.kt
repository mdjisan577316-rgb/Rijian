package cn.rijian.daily.legacy

import java.nio.file.Files

// 独立 JVM 检查，只在临时目录创建虚构文件。
fun main() {
    val root = Files.createTempDirectory("rijian-probe").toFile()
    try {
        check(noBrowserStorage(root))
        checkPreferenceAbsence(root, "rijian")
        val prefs = root.resolve("shared_prefs").apply { mkdir() }
        prefs.resolve("rijian.xml.bak").writeText("broken")
        check(runCatching { checkPreferenceAbsence(root, "rijian") }.isFailure)
        checkPreferenceAbsence(root, "rijian.slot.test")
        val profile = root.resolve("app_webview").apply { mkdir() }
        check(noBrowserStorage(root))
        profile.resolve("webview_data.lock").createNewFile()
        val folder = profile.resolve("Default").apply { mkdir() }
        check(noBrowserStorage(root))
        folder.resolve("Local Storage").mkdir()
        check(!noBrowserStorage(root))
        folder.resolve("IndexedDB").mkdir()
        check(!noBrowserStorage(root))
        root.resolve("app_webview_other").mkdir()
        check(runCatching { noBrowserStorage(root) }.isFailure)
        check(runCatching { noBrowserStorage(root.resolve("missing")) }.isFailure)
        println("StorageProbe OK")
    } finally {
        root.deleteRecursively()
    }
}
