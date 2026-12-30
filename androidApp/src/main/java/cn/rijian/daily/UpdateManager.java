package cn.rijian.daily;

import android.content.Context;
import android.content.Intent;
import android.content.pm.*;
import android.net.Uri;
import android.provider.Settings;
import java.io.*;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class UpdateManager {
    /* Community builds do not contact the original maintainer's release service. */
    static final String ROOT = "";
    static final long MAX = 134217728;
    final Context context;
    private JSONObject release;
    private String phase = "idle", error = "";
    private int progress, epoch;
    private HttpsURLConnection connection;
    private File verified;
    UpdateManager(Context context) {
        this.context = context;
    }
    private PackageInfo installed() throws Exception {
        return context.getPackageManager().getPackageInfo(context.getPackageName(), signatureFlags());
    }
    synchronized String state() {
        try {
            return new JSONObject()
                    .put("phase", phase)
                    .put("progress", progress)
                    .put("error", error)
                    .put("release", release)
                    .put("current", installed().versionName)
                    .toString();
        } catch (Exception ex) {
            return "{}";
        }
    }
    private synchronized HttpsURLConnection open(String url, int token) throws Exception {
        if (token != epoch)
            throw new IOException();
        HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        connection = c;
        return c;
    }
    private synchronized void failed(int token, String message) {
        if (token == epoch) {
            phase = "error";
            error = message;
        }
    }
    synchronized void cancel() {
        epoch++;
        phase = "idle";
        error = "";
        progress = 0;
        release = null;
        verified = null;
        if (connection != null)
            connection.disconnect();
    }
    synchronized void check() {
        // Public forks have no remote updater unless their maintainer explicitly configures it.
        if (ROOT.isEmpty()) {
            cancel();
            phase = "error";
            error = "社区构建未配置独立更新源，请从自己的仓库获取更新";
            return;
        }
        if ("checking".equals(phase) || "downloading".equals(phase))
            return;
        final int token = ++epoch;
        phase = "checking";
        error = "";
        release = null;
        verified = null;
        progress = 0;
        new Thread(() -> {
            HttpsURLConnection c = null;
            try {
                c = open(ROOT + "latest.json", token);
                if (c.getResponseCode() != 200)
                    throw new IOException();
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[2048];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (data.size() + n > 16384)
                            throw new IOException();
                        data.write(buf, 0, n);
                    }
                }
                JSONObject r = new JSONObject(data.toString("UTF-8"));
                int code = r.getInt("versionCode");
                long size = r.getLong("size");
                if (code < 1 || size <= 0 || size > MAX || !r.getString("sha256").matches("[0-9a-f]{64}")
                        || !r.getString("url").equals(ROOT + "rijian-" + code + ".apk")
                        || r.getString("changelog").length() > 4000
                        || !r.getString("versionName").matches("[0-9A-Za-z.-]{1,40}"))
                    throw new IOException();
                synchronized (this) {
                    if (token == epoch) {
                        release = r;
                        phase = code > code(installed()) ? "available" : "current";
                    }
                }
            } catch (Exception e) {
                failed(token, "无法读取版本清单，请检查网络或发布配置");
            } finally {
                if (c != null)
                    c.disconnect();
            }
        }, "ReleaseCheck").start();
    }
    private int signatureFlags() {
        return android.os.Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES
                                                      : PackageManager.GET_SIGNATURES;
    }
    private byte[] signer(PackageInfo info) {
        Signature[] signatures = android.os.Build.VERSION.SDK_INT >= 28
                ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners())
                : info.signatures;
        return signatures != null && signatures.length == 1 ? signatures[0].toByteArray() : null;
    }
    private long code(PackageInfo info) {
        return android.os.Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }
    private void verify(File file, JSONObject r) throws Exception {
        ReleaseChecks.bytes(file, r.getLong("size"), r.getString("sha256"));
        PackageInfo p = context.getPackageManager().getPackageArchiveInfo(file.getPath(), signatureFlags()),
                    old = installed();
        if (p == null)
            throw new IOException();
        ReleaseChecks.identity(p.packageName, old.packageName, code(p), code(old), r.getInt("versionCode"),
                p.versionName, r.getString("versionName"), signer(p), signer(old));
    }
    synchronized void download() {
        if (release == null || !("available".equals(phase) || "error".equals(phase)))
            return;
        final JSONObject r = release;
        final int token = ++epoch;
        phase = "downloading";
        progress = 0;
        error = "";
        new Thread(() -> {
            File temporary = null;
            HttpsURLConnection c = null;
            try {
                temporary = File.createTempFile("update-", ".part", context.getCacheDir());
                c = open(r.getString("url"), token);
                if (c.getResponseCode() != 200)
                    throw new IOException();
                long count = 0, size = r.getLong("size");
                try (InputStream in = c.getInputStream();
                        OutputStream out = new FileOutputStream(temporary)) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        count += n;
                        if (count > size)
                            throw new IOException();
                        synchronized (this) {
                            if (token != epoch)
                                throw new IOException();
                            progress = (int) (100 * count / size);
                        }
                        out.write(buf, 0, n);
                    }
                }
                verify(temporary, r);
                synchronized (this) {
                    if (token != epoch)
                        return;
                    File target =
                            new File(context.getCacheDir(), "release-" + r.getString("sha256") + ".apk");
                    if (!temporary.renameTo(target))
                        throw new IOException();
                    verified = target;
                    phase = "ready";
                }
            } catch (Exception ex) {
                failed(token, "下载或安装包校验失败，请重试");
            } finally {
                if (c != null)
                    c.disconnect();
                if (temporary != null)
                    temporary.delete();
            }
        }, "ReleaseDownload").start();
    }
    synchronized void install() {
        if (!"ready".equals(phase) || verified == null)
            return;
        try {
            if (!context.getPackageManager().canRequestPackageInstalls()) {
                context.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.getPackageName()))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            }
            // Only this process can write the verified, digest-named cache file.
            if (!verified.isFile())
                throw new IOException();
            Intent intent =
                    new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(Uri.parse("content://" + context.getPackageName() + ".updates/"
                                                    + verified.getName()),
                                    "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Exception ex) {
            phase = "error";
            error = "无法启动安装，请重新检查更新或安装权限";
        }
    }
}
