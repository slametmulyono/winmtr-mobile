package com.example.winmtr;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Riwayat hasil uji, disimpan di SharedPreferences sebagai JSON. Maksimal {@link #MAX} entri. */
final class History {
    private static final String PREFS = "winmtr_history";
    private static final String KEY = "items";
    static final int MAX = 200;

    static final class Entry {
        final long time;
        final String tool;
        final String summary;
        final String details;

        Entry(long time, String tool, String summary, String details) {
            this.time = time;
            this.tool = tool;
            this.summary = summary;
            this.details = details;
        }

        String dateText() {
            return new SimpleDateFormat("dd MMM yyyy, HH:mm:ss", new Locale("id", "ID")).format(new Date(time));
        }
    }

    private History() {
    }

    static synchronized void add(Context context, String tool, String summary, String details) {
        List<Entry> items = load(context);
        items.add(0, new Entry(System.currentTimeMillis(), tool, summary, details));
        while (items.size() > MAX) {
            items.remove(items.size() - 1);
        }
        save(context, items);
    }

    static synchronized List<Entry> load(Context context) {
        List<Entry> list = new ArrayList<>();
        String raw = prefs(context).getString(KEY, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                list.add(new Entry(o.getLong("t"), o.getString("tool"),
                        o.getString("summary"), o.optString("details", "")));
            }
        } catch (Exception ignored) {
            // Data rusak dianggap kosong.
        }
        return list;
    }

    /** Menghapus satu entri berdasarkan waktu simpannya. */
    static synchronized void delete(Context context, long time) {
        List<Entry> items = load(context);
        List<Entry> kept = new ArrayList<>();
        for (Entry e : items) {
            if (e.time != time) {
                kept.add(e);
            }
        }
        save(context, kept);
    }

    static synchronized void clear(Context context) {
        prefs(context).edit().remove(KEY).apply();
    }

    private static void save(Context context, List<Entry> items) {
        JSONArray array = new JSONArray();
        try {
            for (Entry e : items) {
                JSONObject o = new JSONObject();
                o.put("t", e.time);
                o.put("tool", e.tool);
                o.put("summary", e.summary);
                o.put("details", e.details);
                array.put(o);
            }
        } catch (Exception ignored) {
            return;
        }
        prefs(context).edit().putString(KEY, array.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
