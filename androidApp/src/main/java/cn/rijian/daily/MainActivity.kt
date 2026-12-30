package cn.rijian.daily

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import cn.rijian.daily.legacy.LegacyReader
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*

class MainActivity : ComponentActivity(), AndroidHost, UpgradeSource {
    override val context get() = this
    override val databasePath get() = getDatabasePath("rijian.db").absolutePath
    private val services by lazy { AndroidServices(this) }
    private var target by mutableStateOf<Intent?>(null)
    private var receiveImage: ((String) -> Unit)? = null
    private var receiveBackup: ((String) -> Unit)? = null
    private var export: String? = null
    private val photos = registerForActivityResult(GetContent()) { uri ->
        val callback = receiveImage
        receiveImage = null
        if (uri != null && callback != null) process { callback(withContext(Dispatchers.IO) { jpeg(uri) }) }
    }
    private val documents = registerForActivityResult(OpenDocument()) { uri ->
        val callback = receiveBackup
        receiveBackup = null
        if (uri != null && callback != null) process {
            callback(withContext(Dispatchers.IO) {
                requireNotNull(contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() }
            })
        }
    }
    private val save = registerForActivityResult(CreateDocument("application/json")) { uri ->
        val data = export
        export = null
        if (uri != null && data != null) process {
            withContext(Dispatchers.IO) {
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(data) }
            }
            Toast.makeText(this@MainActivity, "已保存备份", Toast.LENGTH_SHORT).show()
        }
    }

    private fun process(action: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                action()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Toast.makeText(this@MainActivity, "无法处理文件，请检查格式和存储空间", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Paper stays light even when the operating system uses a dark theme.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(0x00000000, 0x66000000))
        target = intent
        val panel = DevicePanel(services)
        setContent {
            Rijian(this, panel, target?.getStringExtra("day"), target?.getBooleanExtra("review", false) == true,
                buildLabel = if (BuildConfig.DEBUG) "内测 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）" else null,
                demoEnabled = BuildConfig.DEBUG, reduceMotion = !android.animation.ValueAnimator.areAnimatorsEnabled())
        }
    }

    private val backgroundListeners = mutableSetOf<() -> Unit>()
    override fun onBackground(callback: () -> Unit): () -> Unit {
        backgroundListeners += callback
        return { backgroundListeners -= callback }
    }

    override fun onStop() {
        backgroundListeners.toList().forEach { it() }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        services.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        target = intent
    }

    override suspend fun legacy(owner: String) = LegacyReader(this).read(owner)

    private val secure by lazy { getSharedPreferences("private-v2", MODE_PRIVATE) }
    private val master by lazy {
        val alias = "rijian.keys.v2"
        val vault = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        vault.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    override fun secret(key: String): String? {
        val raw = secure.getString(key, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(key.encodeToByteArray())
            cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
        }.getOrNull()
    }
    override fun putSecret(key: String, value: String?) {
        val encoded = value?.let {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, master)
            cipher.updateAAD(key.encodeToByteArray())
            Base64.encodeToString(cipher.iv + cipher.doFinal(it.encodeToByteArray()), Base64.NO_WRAP)
        }
        check(secure.edit().putString(key, encoded).commit())
    }

    override fun exportBackup(text: String) {
        export = text
        save.launch("日笺-${java.time.LocalDate.now()}.json")
    }
    override fun importBackup(done: (String) -> Unit) {
        receiveBackup = done
        documents.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
    }
    override fun pickImage(done: (String) -> Unit) {
        receiveImage = done
        photos.launch("image/*")
    }
    private fun jpeg(uri: Uri): String {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        fun decode() = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        decode()
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 1600) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        var image = requireNotNull(decode())
        val output = ByteArrayOutputStream()
        while (true) {
            output.reset()
            check(image.compress(Bitmap.CompressFormat.JPEG, 82, output))
            if (output.size() <= 164982) break
            image = Bitmap.createScaledBitmap(image, maxOf(1, image.width * 3 / 4), maxOf(1, image.height * 3 / 4), true)
        }
        return "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }
}
