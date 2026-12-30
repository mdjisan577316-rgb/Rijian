package cn.rijian.daily;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class PaymentDiagnostics {
    // Device-wide numeric counts only. One slot per clock hour, reused after 24 hours.
    enum Event {
        DISABLED,
        SOURCE_OFF,
        NO_PERMISSION,
        NO_OWNER,
        GROUP,
        CHAT,
        CHANNEL,
        TITLE,
        PRIVATE,
        FORMAT,
        REVIEW,
        SAVED,
        DUPLICATE,
        QUEUE_ERROR,
        IMPORT_ERROR,
        IMPORTED,
        READ_ERROR,
        CALLBACK_ERROR,
        RETRIED,
        RETRY_FAILED
    }
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("payment.diagnostics.151", 0);
    }
    static synchronized void count(Context c, int source, Event event) {
        long hour = System.currentTimeMillis() / 3600000L;
        // Key space is bounded even across restarts and changes to the device clock.
        String key = (hour % 24) + "." + source + "." + event.ordinal();
        SharedPreferences p = prefs(c);
        long old = p.getLong(key, 0);
        long value = old / 1000000 == hour ? Math.min(999999, old % 1000000 + 1) : 1;
        p.edit().putLong(key, hour * 1000000 + value).apply();
    }
    static synchronized String report(Context c) throws JSONException {
        long now = System.currentTimeMillis() / 3600000L;
        JSONObject reasons = new JSONObject();
        JSONArray bySource = new JSONArray();
        for (int i = 0; i < Payment.PACKAGES.length; i++) bySource.put(new JSONObject());
        int[] sources = new int[Payment.PACKAGES.length];
        for (java.util.Map.Entry<String, ?> item : prefs(c).getAll().entrySet()) {
            long v = (Long) item.getValue(), hour = v / 1000000;
            if (hour <= now - 24 || hour > now)
                continue;
            String[] parts = item.getKey().split("[.]");
            int src = Integer.parseInt(parts[1]), n = (int) (v % 1000000);
            String label = Event.values()[Integer.parseInt(parts[2])].name();
            if (src >= 0) {
                sources[src] += n;
                JSONObject counts = bySource.getJSONObject(src);
                counts.put(label, counts.optInt(label) + n);
            }
            reasons.put(label, reasons.optInt(label) + n);
        }
        JSONArray totals = new JSONArray();
        for (int n : sources) totals.put(n);
        return new JSONObject()
                .put("connected", PaymentListener.connected)
                .put("sources", totals)
                .put("bySource", bySource)
                .put("reasons", reasons)
                .toString();
    }
}
