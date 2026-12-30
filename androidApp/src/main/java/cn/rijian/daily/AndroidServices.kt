package cn.rijian.daily

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/** Activity-scoped entry point. Queue and diary operations are synchronous. */
class AndroidServices(context: Context) {
    private val app = context.applicationContext
    private val activity = context as? Activity
    private val preferences = PaymentListener.prefs(app)
    private val updates = UpdateManager(app)

    init {
        Reminders.channel(app)
    }

    fun onResume() {
        reconnectPayments()
        Reminders.reconcile(app)
    }

    fun load(): String = Reminders.data(app)
    fun save(json: String): Boolean = Reminders.save(app, json)
    fun readSlot(slot: String): String = Reminders.readSlot(app, slot)
    fun writeSlot(slot: String, value: String): Boolean = Reminders.writeSlot(app, slot, value)

    /** Pass an empty string to restore reminders for the local diary. */
    fun activate(json: String): Boolean = Reminders.activate(app, json)

    fun status(): String = JSONObject()
        .put("notifications", Reminders.enabled(app))
        .put("exact", Reminders.exact(app))
        .toString()

    fun test(): Boolean = Reminders.enabled(app) && Reminders.test(app)

    private fun openSettings(intent: Intent): Boolean = try {
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: RuntimeException) {
        false
    }

    fun requestNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && activity != null) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            val prefs = activity.getPreferences(Context.MODE_PRIVATE)
            if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED &&
                (!prefs.getBoolean("asked", false) || activity.shouldShowRequestPermissionRationale(permission))
            ) {
                prefs.edit().putBoolean("asked", true).apply()
                activity.requestPermissions(arrayOf(permission), 21)
                return true
            }
        }
        val manager = app.getSystemService(NotificationManager::class.java)
        val channel = manager?.getNotificationChannel(Reminders.CHANNEL)
        val settings = if (manager?.areNotificationsEnabled() == true &&
            channel?.importance == NotificationManager.IMPORTANCE_NONE
        ) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_CHANNEL_ID, Reminders.CHANNEL)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
        return openSettings(settings.putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName))
    }

    fun requestExact(): Boolean = Build.VERSION.SDK_INT < 31 || Reminders.exact(app) ||
        openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${app.packageName}")))

    fun paymentGrant(): Boolean = openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))

    /** Set before reading the queue. Empty owner suspends collection during account changes. */
    fun paymentOwner(owner: String): Boolean = preferences.edit().putString("owner", owner).commit()

    fun paymentOption(key: String, value: Boolean): Boolean {
        if (key != "enabled" && key !in Payment.PACKAGES.indices.map { "s$it" }) return false
        val saved = preferences.edit().putBoolean(key, value).commit()
        if (saved && key == "enabled" && value) reconnectPayments()
        return saved
    }

    fun paymentState(): String {
        val sources = JSONArray()
        for (index in Payment.PACKAGES.indices) sources.put(preferences.getBoolean("s$index", true))
        return JSONObject()
            .put("sources", sources)
            .put("enabled", preferences.getBoolean("enabled", false))
            .put("granted", PaymentListener.granted(app))
            .toString()
    }

    fun reconnectPayments() = PaymentListener.reconnect(app)
    fun paymentSelfTest(): Boolean = PaymentListener.selfTest(app)
    fun paymentDiagnostics(): String = PaymentDiagnostics.report(app)

    private fun isActive(owner: String) = owner.isNotBlank() && owner == preferences.getString("owner", "")

    /** JSON null indicates unavailable data. Only rows with empty reason may be auto-imported. */
    fun paymentRows(owner: String): String {
        if (!isActive(owner)) return "null"
        return try {
            val rows = PaymentListener.queue(app).read(owner)
            if (isActive(owner)) rows else "null"
        } catch (_: RuntimeException) {
            PaymentDiagnostics.count(app, -1, PaymentDiagnostics.Event.READ_ERROR)
            "null"
        }
    }

    /** Acknowledge only after durable, idempotent insertion or an explicit skip. */
    fun finishPayment(owner: String, id: String): Boolean {
        if (!isActive(owner)) return false
        return try {
            val values = ContentValues().apply { put("done", 1) }
            val db = PaymentListener.queue(app).writableDatabase
            db.update("events", values, "owner=? AND id=?", arrayOf(owner, id)) == 1
        } catch (_: RuntimeException) {
            false
        }
    }

    fun paymentImportResult(success: Boolean) {
        val event = if (success) PaymentDiagnostics.Event.IMPORTED else PaymentDiagnostics.Event.IMPORT_ERROR
        PaymentDiagnostics.count(app, -1, event)
    }

    fun updateState(): String = updates.state()
    fun checkUpdate() = updates.check()
    fun downloadUpdate() = updates.download()
    fun cancelUpdate() = updates.cancel()
    fun installUpdate() = updates.install()
}
