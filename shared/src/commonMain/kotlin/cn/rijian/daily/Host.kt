package cn.rijian.daily

import androidx.compose.runtime.Composable

interface Host {
    val databasePath: String
    fun onBackground(callback: () -> Unit): () -> Unit = {}
    fun secret(key: String): String?
    fun putSecret(key: String, value: String?)
    fun pickImage(done: (String) -> Unit)
    fun importBackup(done: (String) -> Unit)
    fun exportBackup(text: String)
}

interface DeviceFeatures {
    @Composable fun Panel(app: JournalApp, route: String)
    @Composable fun Observe(app: JournalApp)
}

interface Store {
    fun read(key: String): String?
    fun write(key: String, value: String?)
}
