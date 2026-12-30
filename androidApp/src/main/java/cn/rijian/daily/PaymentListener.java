package cn.rijian.daily;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.os.Build;
import android.service.notification.*;
import java.util.Arrays;
import org.json.*;

public final class PaymentListener extends NotificationListenerService {
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("payment_settings", 0);
    }
    static boolean granted(Context c) {
        ComponentName component = new ComponentName(c, PaymentListener.class);
        if (Build.VERSION.SDK_INT >= 27)
            return c.getSystemService(NotificationManager.class)
                    .isNotificationListenerAccessGranted(component);
        String list = android.provider.Settings.Secure.getString(
                c.getContentResolver(), "enabled_notification_listeners");
        if (list != null)
            for (String entry : list.split(":"))
                if (component.equals(ComponentName.unflattenFromString(entry)))
                    return true;
        return false;
    }
    static volatile boolean connected;
    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
    }
    @Override
    public void onListenerDisconnected() {
        connected = false;
        super.onListenerDisconnected();
        reconnect(this);
    }
    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }
    static void reconnect(Context c) {
        if (!connected && prefs(c).getBoolean("enabled", false) && granted(c))
            try {
                requestRebind(new ComponentName(c, PaymentListener.class));
            } catch (RuntimeException ignored) {
            }
    }
    @Override
    public void onNotificationPosted(StatusBarNotification s) {
        int src = Arrays.asList(Payment.PACKAGES).indexOf(s.getPackageName());
        if (src < 0)
            return;
        PaymentDiagnostics.Event outcome;
        try {
            outcome = handle(s, src);
        } catch (RuntimeException ignored) {
            outcome = PaymentDiagnostics.Event.CALLBACK_ERROR;
        }
        PaymentDiagnostics.count(this, src, outcome);
    }
    private PaymentDiagnostics.Event handle(StatusBarNotification s, int src) {
        SharedPreferences cfg = prefs(this);
        if (!cfg.getBoolean("enabled", false))
            return PaymentDiagnostics.Event.DISABLED;
        if (!cfg.getBoolean("s" + src, true))
            return PaymentDiagnostics.Event.SOURCE_OFF;
        if (!granted(this))
            return PaymentDiagnostics.Event.NO_PERMISSION;
        String owner = cfg.getString("owner", "");
        if (owner.trim().isEmpty())
            return PaymentDiagnostics.Event.NO_OWNER;
        Notification n = s.getNotification();
        Ranking rank = new Ranking();
        boolean ranked = getCurrentRanking().getRanking(s.getKey(), rank);
        String label = ranked && rank.getChannel() != null ? String.valueOf(rank.getChannel().getName()) : "";
        String title = String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TITLE, "")).trim();
        if (title.matches("(?is).*(验证码|校验码|动态码|密码|verification code|OTP|支付失败|支付取消).*"))
            return PaymentDiagnostics.Event.PRIVATE;
        boolean message = Notification.CATEGORY_MESSAGE.equals(n.category) || n.getShortcutId() != null
                || n.extras.containsKey("android.messages")
                || (Build.VERSION.SDK_INT >= 30 && ranked && rank.isConversation());
        Payment.Route route = Payment.route(src, n.getChannelId(), label, title, message,
                (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0, "wxpay".equals(n.getShortcutId()));
        Payment p;
        PaymentDiagnostics.Event outcome;
        switch (route) {
            case GROUP:
                return PaymentDiagnostics.Event.GROUP;
            case CHAT:
                return PaymentDiagnostics.Event.CHAT;
            case CHANNEL:
                return PaymentDiagnostics.Event.CHANNEL;
            case TITLE:
            case TITLE_ONLY:
                p = Payment.pending(s.getPostTime());
                p.amountReason = "仅识别到标题";
                outcome = route == Payment.Route.TITLE ? PaymentDiagnostics.Event.TITLE
                                                       : PaymentDiagnostics.Event.REVIEW;
                break;
            default:
                String body = String.valueOf(n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT, ""));
                if (body.trim().isEmpty())
                    body = String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TEXT, ""));
                if (body.trim().isEmpty()) {
                    CharSequence[] lines = n.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
                    if (lines != null)
                        body = android.text.TextUtils.join("\n", lines);
                }
                p = Payment.parse(title, body, s.getPostTime());
                if (p == null)
                    return PaymentDiagnostics.Event.PRIVATE;
                outcome = p.cents == 0 || p.kind.equals("待确认") ? PaymentDiagnostics.Event.FORMAT
                                                                  : PaymentDiagnostics.Event.SAVED;
        }
        String id = p.identifier(owner, src, s.getKey(), s.getPostTime());
        try {
            return queue(this).store(owner, src, p, id) ? outcome : PaymentDiagnostics.Event.DUPLICATE;
        } catch (RuntimeException ignored) {
            retryWrite(getApplicationContext(), owner, src, p, id, 0);
            return PaymentDiagnostics.Event.QUEUE_ERROR;
        }
    }
    // Retry only sanitized parsed fields and the stable digest, never the notification.
    private static void retryWrite(Context c, String owner, int src, Payment p, String id, int attempt) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            SharedPreferences settings = prefs(c);
            if (!settings.getBoolean("enabled", false) || !settings.getBoolean("s" + src, true)
                    || !owner.equals(settings.getString("owner", "")) || !granted(c))
                return;
            try {
                queue(c).store(owner, src, p, id);
                PaymentDiagnostics.count(c, -1, PaymentDiagnostics.Event.RETRIED);
            } catch (RuntimeException ex) {
                if (attempt < 2)
                    retryWrite(c, owner, src, p, id, attempt + 1);
                else
                    PaymentDiagnostics.count(c, -1, PaymentDiagnostics.Event.RETRY_FAILED);
            }
        }, 1000L << (attempt * 2));
    }
    static boolean selfTest(Context c) {
        // A null SQLiteOpenHelper name creates a separate in-memory database.
        try (Queue probe = new Queue(c, null)) {
            long now = 1700000000000L;
            if (Payment.route(0, "payment", "", "微信支付", true, false, false) != Payment.Route.BODY)
                return false;
            Payment p = Payment.parse("微信支付", "支付成功 CNY 5.00 商户：测试餐厅", now);
            if (p == null || p.cents != 500 || !probe.add("fixture", 0, p, "fixture", now)
                    || probe.add("fixture", 0, p, "fixture", now))
                return false;
            Payment topup = Payment.parse("充值通知", "充值成功 ￥1.00", now + 1);
            if (topup == null || !probe.add("fixture", 0, topup, "second", now + 1))
                return false;
            JSONArray rows = new JSONArray(probe.read("fixture"));
            return rows.length() == 2 && rows.getJSONObject(0).getLong("amount") == 500
                    && rows.getJSONObject(1).getLong("amount") == 100
                    && !rows.getJSONObject(1).getString("reason").isEmpty()
                    && new JSONArray(probe.read("other")).length() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }
    private static Queue instance;
    static synchronized Queue queue(Context c) {
        if (instance == null)
            instance = new Queue(c.getApplicationContext());
        return instance;
    }
    static final class Queue extends SQLiteOpenHelper {
        Queue(Context c) {
            this(c, "payment_queue.db");
        }
        Queue(Context c, String name) {
            super(c, name, null, 1);
        }
        public void onCreate(SQLiteDatabase db) {
            db.execSQL(
                    "CREATE TABLE events(id TEXT PRIMARY KEY,owner TEXT,src INTEGER,stamp INTEGER,cents INTEGER,kind TEXT,merchant TEXT,ref TEXT,category TEXT,reason TEXT,done INTEGER DEFAULT 0)");
            db.execSQL("CREATE INDEX candidates ON events(owner,cents,stamp)");
        }
        public void onUpgrade(SQLiteDatabase db, int from, int to) {
            throw new IllegalStateException();
        }
        boolean add(String owner, int src, Payment p, String key, long posted) {
            return store(owner, src, p, p.identifier(owner, src, key, posted));
        }
        boolean store(String owner, int src, Payment p, String id) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                String reason = p.cents == 0                             ? p.amountReason
                        : Arrays.asList("支出", "收入").contains(p.kind) ? ""
                                                                         : "核对资金方向";
                boolean matched = false, possibleDuplicate = false;
                String[] args = {owner, "" + p.cents, "" + (p.time - 300000), "" + (p.time + 300000)};
                try (Cursor c = db.rawQuery(
                             "SELECT src,merchant,ref,kind FROM events WHERE owner=? AND cents=? AND stamp BETWEEN ? AND ?",
                             args)) {
                    while (c.moveToNext()) {
                        int comparison =
                                p.compare(src, c.getInt(0), c.getString(1), c.getString(2), c.getString(3));
                        if (comparison == 2)
                            matched = true;
                        if (comparison == 1)
                            possibleDuplicate = true;
                    }
                }
                if (possibleDuplicate)
                    reason = reason.isEmpty() ? "可能重复，请核对账本" : reason + "；可能重复";
                db.execSQL("INSERT OR IGNORE INTO events VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                        new Object[] {id, owner, src, p.time, p.cents, p.kind, p.merchant, p.reference,
                                p.category, reason, matched ? 1 : 0});
                boolean inserted =
                        android.database.DatabaseUtils.longForQuery(db, "SELECT changes()", null) > 0;
                db.setTransactionSuccessful();
                return inserted && !matched;
            } finally {
                db.endTransaction();
            }
        }
        String read(String owner) {
            JSONArray out = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                         "SELECT id,src,stamp,cents,kind,merchant,category,reason FROM events WHERE owner=? AND done=0 ORDER BY stamp,rowid",
                         new String[] {owner})) {
                while (c.moveToNext())
                    out.put(new JSONObject()
                                    .put("id", c.getString(0))
                                    .put("source", Payment.LABELS[c.getInt(1)])
                                    .put("stamp", c.getLong(2))
                                    .put("amount", c.getLong(3))
                                    .put("kind", c.getString(4))
                                    .put("merchant", c.getString(5))
                                    .put("category", c.getString(6))
                                    .put("reason", c.getString(7)));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
            return out.toString();
        }
    }
}
