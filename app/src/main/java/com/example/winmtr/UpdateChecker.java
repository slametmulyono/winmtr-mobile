package com.example.winmtr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Mengecek rilis terbaru di GitHub. Jika versinya lebih baru dari aplikasi ini,
 * pengguna diberi tahu lewat banner di menu dan notifikasi sistem.
 * APK diunduh lewat browser, lalu Android menampilkan dialog pemasangan.
 */
final class UpdateChecker {
    static final String LATEST_API =
            "https://api.github.com/repos/slametmulyono/winmtr-mobile/releases/latest";
    static final String RELEASES_PAGE =
            "https://github.com/slametmulyono/winmtr-mobile/releases/latest";

    private static final String PREFS = "winmtr_update";
    private static final String KEY_LAST_CHECK = "last_check";
    private static final String KEY_TAG = "tag";
    private static final String KEY_APK_URL = "apk_url";
    private static final String CHANNEL_ID = "updates";
    private static final int NOTIFICATION_ID = 1001;
    private static final long AUTO_CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000;

    static final class Release {
        final String version;
        final String apkUrl;

        Release(String version, String apkUrl) {
            this.version = version;
            this.apkUrl = apkUrl;
        }
    }

    private UpdateChecker() {
    }

    /** Mengambil rilis terbaru dari GitHub. Blocking; panggil dari thread latar belakang. */
    static Release fetchLatest() throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(LATEST_API).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("User-Agent", "WinMTR-Mobile-App");
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("GitHub menjawab HTTP " + code);
            }
            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readAll(in);
            }
            JSONObject json = new JSONObject(body);
            String tag = json.getString("tag_name");
            JSONArray assets = json.optJSONArray("assets");
            String apkUrl = RELEASES_PAGE;
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.getJSONObject(i);
                    String name = asset.optString("name", "");
                    if (name.endsWith(".apk")) {
                        apkUrl = asset.getString("browser_download_url");
                        break;
                    }
                }
            }
            return new Release(tag, apkUrl);
        } catch (org.json.JSONException e) {
            throw new IOException("Respons rilis tidak valid", e);
        } finally {
            conn.disconnect();
        }
    }

    /** Membandingkan "v1.2.3" dengan "1.0". Mengabaikan awalan "v" dan sufiks non-angka. */
    static boolean isNewer(String remote, String local) {
        int[] a = parseVersion(remote);
        int[] b = parseVersion(local);
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) {
                return x > y;
            }
        }
        return false;
    }

    private static int[] parseVersion(String v) {
        String clean = v.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) {
            clean = clean.substring(1);
        }
        String[] parts = clean.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String digits = parts[i].replaceAll("[^0-9].*$", "");
            out[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
        }
        return out;
    }

    static String installedVersion(Context context) {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    static boolean autoCheckDue(Context context) {
        SharedPreferences prefs = prefs(context);
        return System.currentTimeMillis() - prefs.getLong(KEY_LAST_CHECK, 0) > AUTO_CHECK_INTERVAL_MS;
    }

    static void saveResult(Context context, Release release) {
        prefs(context).edit()
                .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                .putString(KEY_TAG, release.version)
                .putString(KEY_APK_URL, release.apkUrl)
                .apply();
    }

    /** Rilis yang tersimpan dari pengecekan terakhir, jika lebih baru dari aplikasi. */
    static Release pendingUpdate(Context context) {
        SharedPreferences prefs = prefs(context);
        String tag = prefs.getString(KEY_TAG, null);
        String apk = prefs.getString(KEY_APK_URL, null);
        if (tag == null || apk == null || !isNewer(tag, installedVersion(context))) {
            return null;
        }
        return new Release(tag, apk);
    }

    static Intent openUrlIntent(String url) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(url));
    }

    /** Menampilkan notifikasi sistem jika izin notifikasi sudah ada. */
    static void notifyUpdate(Context context, Release release) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Pembaruan aplikasi", NotificationManager.IMPORTANCE_DEFAULT);
            manager.createNotificationChannel(channel);
        }
        PendingIntent pending = PendingIntent.getActivity(context, 0,
                openUrlIntent(release.apkUrl), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        Notification notification = builder
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Pembaruan WinMTR Skaliska tersedia")
                .setContentText("Versi " + release.version + " siap diunduh. Ketuk untuk mengunduh APK.")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build();
        manager.notify(NOTIFICATION_ID, notification);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = in.read(buffer)) != -1) {
            out.write(buffer, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
