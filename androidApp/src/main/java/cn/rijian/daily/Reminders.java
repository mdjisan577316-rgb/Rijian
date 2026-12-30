package cn.rijian.daily;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A single OS alarm wakes us for the earliest item. Future occurrences use local
 * calendar dates, so a clock or time zone change cannot shift the routine.
 */
public final class Reminders extends BroadcastReceiver {
    static final String CHANNEL = "schedule";
    private static final String WAKE = "cn.rijian.daily.WAKE";
    private static final String TEST = "cn.rijian.daily.TEST";
    private static final String PREFIX = "task/";
    private static final int FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    private static final int NOTICE_ID = 101;
    private static final Pattern SLOT_NAME = Pattern.compile("[a-z0-9_-]{1,128}");
    private static final String EMPTY =
            "{\"version\":1,\"tasks\":[],\"bills\":[],\"notes\":[],\"hidden\":false}";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("rijian", Context.MODE_PRIVATE);
    }
    static String data(Context c) {
        return prefs(c).getString("data", "");
    }
    // Account envelopes never share a preference file with the legacy local diary.
    static String readSlot(Context c, String slot) {
        if (slot == null || !SLOT_NAME.matcher(slot).matches())
            return "";
        return c.getSharedPreferences("rijian.slot." + slot, Context.MODE_PRIVATE).getString("value", "");
    }
    static boolean writeSlot(Context c, String slot, String value) {
        if (slot == null || !SLOT_NAME.matcher(slot).matches() || value == null)
            return false;
        try {
            SharedPreferences.Editor edit =
                    c.getSharedPreferences("rijian.slot." + slot, Context.MODE_PRIVATE).edit();
            if (value.isEmpty())
                return edit.remove("value").commit();
            new JSONObject(value);
            return edit.putString("value", value).commit();
        } catch (JSONException | RuntimeException ignored) {
            return false;
        }
    }

    // A positive list also strips account metadata nested inside individual rows.
    private static JSONArray records(JSONArray rows, String... keys) throws JSONException {
        JSONArray result = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            JSONObject copy = new JSONObject();
            for (String key : keys) {
                if (!row.has(key))
                    continue;
                Object value = row.get(key);
                if ("done".equals(key)) {
                    JSONArray days = row.getJSONArray(key);
                    for (int j = 0; j < days.length(); j++) {
                        if (!(days.get(j) instanceof String))
                            throw new JSONException("Invalid completion date");
                    }
                } else if (!(value instanceof String) && !(value instanceof Number)) {
                    throw new JSONException("Invalid record");
                }
                copy.put(key, value);
            }
            result.put(copy);
        }
        return result;
    }
    private static String current(Context c) {
        String active = prefs(c).getString("active", null);
        return active != null ? active : data(c);
    }
    static void channel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) != null)
            return;
        NotificationChannel ch =
                new NotificationChannel(CHANNEL, "日程提醒", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("按你设定的时间提醒日程");
        ch.enableVibration(true);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        nm.createNotificationChannel(ch);
    }
    static boolean enabled(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
        return nm.areNotificationsEnabled()
                && (ch == null || ch.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }
    static boolean exact(Context c) {
        return android.os.Build.VERSION.SDK_INT < 31
                || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }
    private static PendingIntent wake(Context c, String action) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, Reminders.class).setAction(action), FLAGS);
    }
    private static boolean arm(Context c, String action, long when) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = wake(c, action);
        if (when == Long.MAX_VALUE) {
            am.cancel(pi);
            return true;
        }
        if (exact(c)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
                return true;
            } catch (SecurityException ignored) { /* exact access changed concurrently */
            }
        }
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            return true;
        } catch (RuntimeException e) {
            Log.w("Rijian", "Alarm unavailable");
            return false;
        }
    }
    static boolean test(Context c) {
        return arm(c, TEST, System.currentTimeMillis() + 10_000);
    }
    static synchronized boolean save(Context c, String json) {
        if (json == null || json.isEmpty())
            return false;
        return select(c, json, true);
    }
    static synchronized boolean activate(Context c, String json) {
        if (json == null)
            return false;
        return select(c, json, false);
    }
    private static boolean select(Context c, String json, boolean writeLocal) {
        try {
            String selected = json.isEmpty() ? data(c) : json;
            JSONObject state = new JSONObject(selected.isEmpty() ? EMPTY : selected);
            if (writeLocal)
                state.getJSONArray("bills");
            JSONArray tasks = reminderTasks(state);
            SharedPreferences.Editor edit = prefs(c).edit();
            // Keep only the fields needed to restore alarms for the selected account.
            // Only save() edits the legacy key. activate("") simply deselects the account.
            if (writeLocal)
                edit.putString("data", json).remove("active");
            else if (json.isEmpty())
                edit.remove("active");
            else
                edit.putString("active", new JSONObject().put("tasks", tasks).toString());
            if (!edit.commit())
                return false;
            // A committed diary remains saved even if the OS temporarily rejects an alarm.
            try {
                boolean scheduled = schedule(c, tasks);
                return writeLocal || scheduled;
            } catch (Exception failure) {
                Log.w("Rijian", "Cannot schedule reminders");
                return writeLocal;
            }
        } catch (Exception ex) {
            Log.w("Rijian", "Cannot select diary");
            return false;
        }
    }
    static synchronized void reconcile(Context c) {
        String json = current(c);
        try {
            schedule(c, json.isEmpty() ? new JSONArray() : reminderTasks(new JSONObject(json)));
        } catch (Exception ex) {
            Log.w("Rijian", "Cannot restore reminders");
        }
    }
    @Override
    public void onReceive(Context c, Intent i) {
        channel(c);
        if (TEST.equals(i.getAction())) {
            show(c, "test", LocalDate.now().toString(), "测试提醒", "日笺可以给你发送日程提醒了。");
        } else {
            reconcile(c);
        }
    }

    private static final String REVIEW_ID = "review/daily";
    private static JSONArray reminderTasks(JSONObject state) throws JSONException {
        JSONArray tasks =
                records(state.getJSONArray("tasks"), "id", "date", "time", "title", "repeat", "lead", "done");
        JSONArray journal = state.optJSONArray("journal");
        if (journal != null)
            for (int i = 0; i < journal.length(); i++) {
                JSONObject row = journal.getJSONObject(i);
                if ("evening".equals(row.optString("id")) && "21:00".equals(row.optString("text"))) {
                    tasks.put(new JSONObject()
                                    .put("id", REVIEW_ID)
                                    .put("title", "每日回顾")
                                    .put("date", "2000-01-01")
                                    .put("time", "21:00")
                                    .put("lead", 0)
                                    .put("repeat", "daily"));
                    break;
                }
            }
        return tasks;
    }
    private static final class Plan {
        final String id, title, repeat;
        final LocalDate start;
        final LocalTime time;
        final int lead;
        final Set<String> done = new HashSet<>();
        Plan(JSONObject t) throws Exception {
            id = t.getString("id");
            title = t.getString("title");
            start = LocalDate.parse(t.getString("date"));
            time = LocalTime.parse(t.getString("time"));
            repeat = t.optString("repeat", "none");
            lead = t.optInt("lead", -1);
            JSONArray d = t.optJSONArray("done");
            if (d != null)
                for (int j = 0; j < d.length(); j++) done.add(d.optString(j));
        }
        boolean occurs(LocalDate d) {
            if (d.isBefore(start) || done.contains(d.toString()))
                return false;
            switch (repeat) {
                case "daily":
                    return true;
                case "weekdays":
                    return d.getDayOfWeek().getValue() <= 5;
                case "weekly":
                    return start.getDayOfWeek() == d.getDayOfWeek();
                default:
                    return start.equals(d);
            }
        }
        long at(LocalDate d, ZoneId zone) {
            return d.atTime(time).atZone(zone).minusMinutes(lead).toInstant().toEpochMilli();
        }
        LocalDate next(LocalDate today, long now, ZoneId zone) {
            LocalDate d = today.isAfter(start) ? today : start;
            if ("weekly".equals(repeat)) {
                long weeks = ChronoUnit.WEEKS.between(start, d);
                d = start.plusWeeks(weeks);
            }
            if ("none".equals(repeat))
                return occurs(d) && at(d, zone) > now ? d : null;
            // At most two non-working dates per week, plus any explicitly checked off.
            for (int i = 0, limit = 10 + 2 * done.size(); i < limit; i++) {
                if (occurs(d) && at(d, zone) > now)
                    return d;
                d = d.plusDays("weekly".equals(repeat) ? 7 : 1);
            }
            return null;
        }
    }

    private static boolean schedule(Context c, JSONArray tasks) throws Exception {
        ZoneId zone = ZoneId.systemDefault();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        SharedPreferences pref = prefs(c);
        JSONObject previous = new JSONObject(pref.getString("pending", "{}"));
        JSONObject pending = new JSONObject();
        long first = Long.MAX_VALUE;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        java.util.Map<String, String> active = new java.util.HashMap<>();
        try {
            for (StatusBarNotification n : nm.getActiveNotifications()) {
                String tag = n.getTag();
                if (tag != null && tag.startsWith(PREFIX))
                    active.put(
                            tag.substring(PREFIX.length()), n.getNotification().extras.getString("day", ""));
            }
        } catch (RuntimeException ignored) {
        }
        for (int i = 0; i < tasks.length(); i++) {
            try {
                Plan p = new Plan(tasks.getJSONObject(i));
                if (p.lead < 0 || p.lead > 60 || p.id.isEmpty())
                    continue;
                String current = active.get(p.id);
                if (current != null && !current.isEmpty() && p.occurs(LocalDate.parse(current)))
                    active.remove(p.id);
                JSONObject prior = previous.optJSONObject(p.id);
                if (prior != null) {
                    LocalDate date = LocalDate.parse(prior.getString("date"));
                    long due = prior.getLong("at");
                    if (due <= now && now - due < 86_400_000L && p.occurs(date) && p.at(date, zone) == due) {
                        long minutes = (due + p.lead * 60_000L - now + 59_999L) / 60_000L;
                        String desc = (date.isAfter(today)                   ? "明天 "
                                                      : date.isBefore(today) ? "昨天 "
                                                                             : "")
                                + p.time + (minutes > 0 ? "  ·  还有 " + minutes + " 分钟" : "  ·  日程提醒");
                        show(c, PREFIX + p.id, date.toString(), p.title, desc);
                        active.remove(p.id);
                    }
                }
                LocalDate next = p.next(today, now, zone);
                if (next != null) {
                    long due = p.at(next, zone);
                    pending.put(p.id, new JSONObject().put("date", next.toString()).put("at", due));
                    first = Math.min(first, due);
                }
            } catch (Exception e) {
                Log.w("Rijian", "Skipped one malformed reminder");
            }
        }
        for (String id : active.keySet()) nm.cancel(PREFIX + id, NOTICE_ID);
        String encoded = pending.toString();
        if (!encoded.equals(pref.getString("pending", "{}")))
            pref.edit().putString("pending", encoded).commit();
        return arm(c, WAKE, first);
    }

    private static void show(Context c, String tag, String date, String title, String text) {
        if (!enabled(c))
            return;
        Intent open = new Intent(c, MainActivity.class)
                              .setAction(Intent.ACTION_VIEW)
                              .setData(Uri.parse("rijian://"
                                      + ((PREFIX + REVIEW_ID).equals(tag) ? "review/" : "schedule/") + date))
                              .putExtra("review", (PREFIX + REVIEW_ID).equals(tag))
                              .putExtra("day", date)
                              .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap = PendingIntent.getActivity(c, 0, open, FLAGS);
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                                         .setSmallIcon(R.drawable.ic_stat)
                                         .setColor(Color.rgb(40, 95, 80))
                                         .setVisibility(Notification.VISIBILITY_PRIVATE)
                                         .setCategory(Notification.CATEGORY_REMINDER)
                                         .setAutoCancel(true)
                                         .setContentTitle(title)
                                         .setContentText(text)
                                         .setContentIntent(tap);
        b.getExtras().putString("day", date);
        try {
            c.getSystemService(NotificationManager.class).notify(tag, NOTICE_ID, b.build());
        } catch (SecurityException ignored) { /* user disabled delivery */
        }
    }
}
