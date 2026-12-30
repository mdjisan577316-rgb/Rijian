package cn.rijian.daily.legacy

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import cn.rijian.daily.LegacyRead
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One-shot, off-screen reader for the original Android WebView profile. */
class LegacyReader(private val activity: Activity) {
    suspend fun read(owner: String): String? {
        require(owner == "local" || cloudOwner.matches(owner))
        val (saved, absent) = withContext(Dispatchers.IO) {
            // "active" belongs to the reminder scheduler and can describe another account.
            val local = owner == "local"
            val file = if (local) "rijian" else "rijian.slot.$owner"
            val root = File(activity.applicationInfo.dataDir)
            val prefs = activity.getSharedPreferences(file, Context.MODE_PRIVATE)
            val raw = prefs.getString(if (local) "data" else "value", null)
            // XML 解析失败时系统也可能返回空映射。保留可疑文件，禁止落空账本。
            if (raw == null && prefs.all.isEmpty()) checkPreferenceAbsence(root, file)
            raw to (raw == null && noBrowserStorage(root))
        }
        if (absent) return null
        return withContext(Dispatchers.Main.immediate) {
            val view = WebView(activity)
            val bridge = MigrationBridge(saved)
            var released = false
            // This WebView is never attached. Both paths run on its UI thread.
            fun release() {
                if (released) return
                released = true
                view.destroy()
            }
            try {
                start(view, bridge, owner, ::release)
                bridge.result.await()
            } finally {
                release()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun start(view: WebView, bridge: MigrationBridge, owner: String, release: () -> Unit) {
        with(view.settings) {
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = true
            javaScriptEnabled = true
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // Do not call ordinary WebView methods on a dead renderer.
                bridge.fail()
                release()
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) bridge.fail()
            }
        }
        view.addJavascriptInterface(bridge, "Legacy")
        // Only the validated slot name enters the document. User data is never evaluated.
        view.loadDataWithBaseURL(
            "https://appassets.androidplatform.net/index.html",
            """<!doctype html><meta http-equiv="Content-Security-Policy"
                content="default-src 'none'; script-src 'unsafe-inline'">
                <script>const owner = '$owner';
                $readerScript
                </script>""",
            "text/html", "UTF-8", null
        )
    }
}

private val cloudOwner = Regex("rj_[a-z0-9]{8,64}_[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")

private class MigrationBridge(private val saved: String?) {
    val result = LegacyRead()
    private val output = StringBuilder()

    @JavascriptInterface fun source(): String? = saved

    @JavascriptInterface fun append(chunk: String): Boolean {
        if (!result.active) return false
        output.append(chunk)
        return true
    }

    @JavascriptInterface fun absent() {
        if (saved == null && output.isEmpty()) result.finish(null) else fail()
    }

    @JavascriptInterface fun finish() {
        if (output.isEmpty()) fail() else if (result.active) result.finish(output.toString())
    }

    @JavascriptInterface fun fail() {
        result.fail()
    }
}

private val readerScript = """
    'use strict';
    const lists = ['bills','tasks','notes','journal','habits','focus','budgets'];
    const photo = /^photos\/[a-f0-9]{64}\.jpg$/;

    function unpack(raw) {
        const data = JSON.parse(raw.replace(/^\uFEFF/, ''));
        if (data.owner !== undefined && data.owner !== owner) throw Error();
        if (owner === 'local') {
            if (data.version !== 1 || !Array.isArray(data.bills) || !Array.isArray(data.tasks))
                throw Error();
            for (const name of lists) if (data[name] === undefined) data[name] = [];
            return {owner, snapshot: data, records: {}};
        }
        const records = data.items;
        if (!records || typeof records !== 'object' || Array.isArray(records)) throw Error();
        const snapshot = {version: 1, hidden: data.hidden === undefined ? false : data.hidden};
        for (const name of lists) snapshot[name] = [];
        const entries = Object.entries(records).sort((a,b) =>
            b[1].t - a[1].t || b[0].localeCompare(a[0]));
        for (const [key, entry] of entries) {
            const [name, id] = key.split(':');
            if (!lists.includes(name) || !/^[a-z0-9]{1,128}$/.test(id) ||
                key !== name + ':' + id || !Number.isSafeInteger(entry.t) || entry.t <= 0 ||
                !/^[a-f0-9]{24}$/.test(entry.k)) throw Error();
            if (entry.v === null) continue;
            if (entry.v.id !== id) throw Error();
            // The versioned value must keep its original path even after embedding.
            snapshot[name].push(Object.assign({}, entry.v));
        }
        return {owner, snapshot, records};
    }

    async function openMedia() {
        const name = 'rijian-private-media';
        if (indexedDB.databases && !(await indexedDB.databases()).some(db => db.name === name))
            return null;
        return new Promise((resolve, reject) => {
            const request = indexedDB.open(name);
            // Older WebViews lack databases(). Abort creation if the store is absent.
            let absent = false;
            request.onupgradeneeded = () => {
                absent = true;
                request.transaction.abort();
            };
            request.onerror = () => absent ? resolve(null) : reject(Error());
            request.onsuccess = () => resolve(request.result);
        });
    }

    async function embed(db, row) {
        const path = row.image;
        const bytes = db && await new Promise((resolve, reject) => {
            const tx = db.transaction('images', 'readonly');
            const request = tx.objectStore('images').get(owner + '/' + path);
            tx.oncomplete = () => resolve(request.result);
            tx.onabort = () => reject(Error());
        });
        if (!bytes) {
            // A cloud image may never have been downloaded on this device.
            if (owner === 'local') throw Error();
            return;
        }
        if (!(bytes instanceof Uint8Array) || !bytes.length || bytes.length > 165000) throw Error();
        if (row.imageBytes !== undefined && row.imageBytes !== bytes.length) throw Error();
        const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes));
        const hex = Array.from(hash, n => n.toString(16).padStart(2, '0')).join('');
        if (path !== 'photos/' + hex + '.jpg') throw Error();
        let binary = '';
        for (let i = 0; i < bytes.length; i += 8192)
            binary += String.fromCharCode(...bytes.subarray(i, i + 8192));
        row.image = 'data:image/jpeg;base64,' + btoa(binary);
    }

    async function read() {
        const saved = Legacy.source();
        const raw = saved === null ? localStorage.getItem(owner === 'local' ? 'rijian-v1' : owner) : saved;
        if (raw === null) return Legacy.absent();
        const data = unpack(raw);
        const images = data.snapshot.journal.filter(row => photo.test(row.image));
        if (images.length) {
            const db = await openMedia();
            try {
                for (const row of images) await embed(db, row);
            } finally {
                if (db) db.close();
            }
        }
        const output = JSON.stringify(data);
        for (let i = 0; i < output.length; i += 65536)
            if (!Legacy.append(output.slice(i, i + 65536))) return;
        Legacy.finish();
    }
    read().catch(() => Legacy.fail());
"""
