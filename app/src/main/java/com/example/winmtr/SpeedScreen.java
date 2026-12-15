package com.example.winmtr;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Tab Speed: uji latensi TCP, download, dan upload lewat HTTPS. Angka utama besar
 * di tengah seperti tampilan speed test. Server dapat diganti.
 */
final class SpeedScreen extends ToolScreen {
    private static final String DEFAULT_BASE = "https://speed.cloudflare.com";
    private static final long PHASE_MS = 10_000L;
    private static final long UI_INTERVAL_NS = 300_000_000L;
    private static final int CHUNK = 64 * 1024;
    /** Server Cloudflare menolak satu permintaan di atas ~100 MB (HTTP 403). */
    private static final long DOWNLOAD_PART = 25L * 1024 * 1024;

    private EditText baseInput;
    private TextView deviceView;
    private TextView ispView;
    private TextView ipView;
    private TextView serverView;
    private TextView pathView;
    private TextView heroLabel;
    private TextView heroValue;
    private TextView heroUnit;
    private TextView uploadValue;
    private TextView latencyValue;
    private TextView jitterValue;
    private TextView lossValue;

    SpeedScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Speed";
    }

    @Override
    protected void build() {
        LinearLayout info = card();
        info.addView(label("Perangkat & jalur"));
        deviceView = infoLine(info, "Perangkat penguji");
        ispView = infoLine(info, "ISP");
        ipView = infoLine(info, "IP publik");
        serverView = infoLine(info, "Server edge");
        pathView = infoLine(info, "Jalur");
        deviceView.setText(LanScanScreen.capitalize(android.os.Build.MANUFACTURER) + " " + android.os.Build.MODEL);

        LinearLayout hero = card();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        heroLabel = text("SIAP DIUJI", 12, MUTED);
        heroLabel.setTypeface(null, Typeface.BOLD);
        heroLabel.setGravity(Gravity.CENTER);
        hero.addView(heroLabel);
        heroValue = text("--", 64, TEXT);
        heroValue.setTypeface(null, Typeface.BOLD);
        heroValue.setGravity(Gravity.CENTER);
        hero.addView(heroValue);
        heroUnit = text("Mbps download", 15, MUTED);
        heroUnit.setGravity(Gravity.CENTER);
        hero.addView(heroUnit);

        LinearLayout metrics = row();
        metrics.setPadding(0, 0, 0, dp(12));
        uploadValue = metricCard(metrics, "Upload", "Mbps");
        latencyValue = metricCard(metrics, "Latensi", "ms");
        jitterValue = metricCard(metrics, "Jitter", "ms");
        lossValue = metricCard(metrics, "Loss TCP", "%");
        content.addView(metrics);

        baseInput = input("Base URL server (https://)", DEFAULT_BASE,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addStartStop("Mulai uji", this::start, "Uji dihentikan.");
        content.addView(text("Server pihak ketiga yang bisa diganti di atas. Hasil bergantung pada server dan koneksi.",
                12, MUTED));
    }

    /** Satu baris "judul: nilai" di kartu info. Mengembalikan TextView nilainya. */
    private TextView infoLine(LinearLayout parent, String key) {
        LinearLayout r = row();
        r.setPadding(0, dp(4), 0, dp(4));
        TextView k = text(key, 13, MUTED);
        r.addView(k, new LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = text("-", 13, TEXT);
        v.setTypeface(null, Typeface.BOLD);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        parent.addView(r);
        return v;
    }

    /** Kartu kecil di baris metrik. Mengembalikan TextView nilainya. */
    private TextView metricCard(LinearLayout parent, String label, String unit) {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(CARD, 16));
        c.setPadding(dp(10), dp(12), dp(10), dp(12));
        c.setElevation(dp(1));
        TextView lbl = text(label, 12, MUTED);
        lbl.setTypeface(null, Typeface.BOLD);
        c.addView(lbl);
        TextView value = text("--", 20, TEXT);
        value.setTypeface(null, Typeface.BOLD);
        c.addView(value);
        c.addView(text(unit, 11, MUTED));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        params.setMargins(0, 0, dp(6), 0);
        parent.addView(c, params);
        return value;
    }

    private void start() {
        String trimmed = baseInput.getText().toString().trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (!trimmed.startsWith("https://")) {
            baseInput.setError("Gunakan alamat https://");
            return;
        }
        final String base = trimmed;
        heroValue.setText("--");
        heroLabel.setText("MENYIAPKAN");
        heroUnit.setText("");
        uploadValue.setText("--");
        latencyValue.setText("--");
        jitterValue.setText("--");
        lossValue.setText("--");
        status.setText("Memulai…");

        startSession("speed", session -> {
            URI uri = URI.create(base);
            Inet4Address ip = NetProbe.resolveIpv4(uri.getHost());

            // IP publik dan edge dari Cloudflare; ISP dari layanan HTTPS (DNS seluler sering diblokir).
            final Meta meta = fetchMeta(base);
            fillIsp(meta);
            post(session, () -> showMeta(meta));

            NetProbe.RttStats latency = new NetProbe.RttStats();
            post(session, () -> heroLabel.setText("LATENSI"));
            for (int i = 0; i < 5 && session.active; i++) {
                latency.record(NetProbe.tcpPing(ip, 443, 3000));
            }
            post(session, () -> {
                latencyValue.setText(latency.avg() < 0 ? "*" : String.format(Locale.US, "%.0f", latency.avg()));
                jitterValue.setText(latency.jitterOrNeg() < 0 ? "*" : String.format(Locale.US, "%.1f", latency.jitterOrNeg()));
                lossValue.setText(String.format(Locale.US, "%.0f", latency.lossPercent()));
            });

            post(session, () -> {
                heroLabel.setText("DOWNLOAD");
                heroUnit.setText("Mbps");
            });
            double down = download(session, base);

            post(session, () -> {
                heroLabel.setText("UPLOAD");
                heroUnit.setText("Mbps");
            });
            double up = upload(session, base);

            // Jalur ke server uji: hop per hop lewat ICMP, berhenti saat tujuan tercapai.
            List<String> hops = new ArrayList<>();
            post(session, () -> pathView.setText("Menelusuri jalur…"));
            for (int ttl = 1; ttl <= 12 && session.active; ttl++) {
                NetProbe.IcmpHop hop;
                try {
                    hop = NetProbe.icmpTraceProbe(uri.getHost(), ttl);
                } catch (IOException e) {
                    break;
                }
                boolean silent = hop.address == null || hop.address.equals("-") || hop.address.equals("*");
                String line = silent ? ttl + ". *"
                        : ttl + ". " + hop.address + (hop.rttMs >= 0
                        ? String.format(Locale.US, " (%.0f ms)", hop.rttMs) : "");
                hops.add(line);
                final String snapshot = DnsScreen.joinWith("\n", hops);
                post(session, () -> pathView.setText(snapshot));
                if (hop.reached) {
                    break;
                }
            }
            final String pathText = hops.isEmpty() ? "Tidak ada hasil" : DnsScreen.joinWith("\n", hops);
            post(session, () -> pathView.setText(pathText));

            post(session, () -> {
                heroValue.setText(String.format(Locale.US, "%.1f", down));
                heroLabel.setText("DOWNLOAD");
                heroUnit.setText("Mbps download");
                uploadValue.setText(String.format(Locale.US, "%.1f", up));
                String summary = String.format(Locale.US, "↓ %.1f Mbps · ↑ %.1f Mbps · latensi %s",
                        down, up, ms(latency.avg()));
                String details = "Server: " + base + "\n"
                        + "Download: " + String.format(Locale.US, "%.2f Mbps", down) + "\n"
                        + "Upload: " + String.format(Locale.US, "%.2f Mbps", up) + "\n"
                        + "Latensi rata-rata: " + ms(latency.avg()) + " · jitter " + ms(latency.jitterOrNeg())
                        + " · loss " + String.format(Locale.US, "%.0f%%", latency.lossPercent());
                saveHistory("Uji kecepatan", summary, details);
            });
        });
    }

    @Override
    protected String doneMessage() {
        return "Uji selesai.";
    }

    /**
     * Download dipecah per DOWNLOAD_PART dan diulang sampai waktu uji habis.
     * Kode HTTP error ditampilkan agar penyebab kegagalan jelas.
     */
    private double download(Session session, String base) throws IOException {
        byte[] buffer = new byte[CHUNK];
        long total = 0;
        long start = System.nanoTime();
        long deadline = start + PHASE_MS * 1_000_000L;
        long lastUi = start;

        while (session.active && System.nanoTime() < deadline) {
            URL url = new URL(base + "/__down?bytes=" + DOWNLOAD_PART);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            session.stopHook = conn::disconnect;
            try {
                int code = conn.getResponseCode();
                if (code >= 400) {
                    throw new IOException("Server menolak uji download, HTTP " + code);
                }
                try (InputStream in = conn.getInputStream()) {
                    while (session.active) {
                        long now = System.nanoTime();
                        if (now >= deadline) {
                            break;
                        }
                        int n = in.read(buffer);
                        if (n < 0) {
                            break;
                        }
                        total += n;
                        if (now - lastUi >= UI_INTERVAL_NS) {
                            lastUi = now;
                            final double live = mbps(total, now - start);
                            post(session, () -> heroValue.setText(String.format(Locale.US, "%.1f", live)));
                        }
                    }
                }
            } finally {
                session.stopHook = null;
                conn.disconnect();
            }
        }
        return mbps(total, System.nanoTime() - start);
    }

    private double upload(Session session, String base) throws IOException {
        URL url = new URL(base + "/__up");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(15000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setChunkedStreamingMode(CHUNK);
        conn.setRequestProperty("Content-Type", "application/octet-stream");
        session.stopHook = conn::disconnect;

        byte[] chunk = new byte[CHUNK];
        new Random(42).nextBytes(chunk);
        long total = 0;
        long start = System.nanoTime();
        long lastUi = start;
        int code;
        try (OutputStream out = conn.getOutputStream()) {
            while (session.active) {
                long now = System.nanoTime();
                if (now - start >= PHASE_MS * 1_000_000L) {
                    break;
                }
                out.write(chunk);
                total += chunk.length;
                if (now - lastUi >= UI_INTERVAL_NS) {
                    lastUi = now;
                    final double live = mbps(total, now - start);
                    post(session, () -> heroValue.setText(String.format(Locale.US, "%.1f", live)));
                }
            }
        }
        try {
            code = conn.getResponseCode();
        } finally {
            session.stopHook = null;
            conn.disconnect();
        }
        if (code >= 400) {
            throw new IOException("Upload ditolak server, HTTP " + code);
        }
        return mbps(total, System.nanoTime() - start);
    }

    /** Info jaringan HP: IP publik, ISP, ASN, dan server edge Cloudflare yang menjawab. */
    static final class Meta {
        String ip = "-";
        String colo = "-";
        String isp = "-";
        String asn = "-";
        String city = "-";
        String country = "-";
    }

    /** Kode data center Cloudflare yang umum dipakai Indonesia dan sekitarnya. */
    private static String coloName(String code) {
        switch (code) {
            case "CGK": return "Jakarta";
            case "SUB": return "Surabaya";
            case "DPS": return "Denpasar";
            case "SIN": return "Singapura";
            case "KUL": return "Kuala Lumpur";
            case "HKG": return "Hong Kong";
            case "NRT": return "Tokyo";
            case "SYD": return "Sydney";
            default: return code;
        }
    }

    private static Meta fetchMeta(String base) {
        Meta meta = new Meta();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(base + "/__down?bytes=1").openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.connect();
            meta.ip = headerOr(conn, "cf-meta-ip", meta.ip);
            // CF-RAY berakhiran kode data center, misalnya "...-CGK".
            String ray = headerOr(conn, "CF-RAY", "");
            int dash = ray.lastIndexOf('-');
            if (dash >= 0 && dash < ray.length() - 1) {
                meta.colo = ray.substring(dash + 1);
            }
            try (InputStream in = conn.getInputStream()) {
                while (in.read() >= 0) {
                    // Konten diabaikan; header sudah cukup.
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Info tambahan bersifat opsional.
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return meta;
    }

    private static String headerOr(HttpURLConnection conn, String name, String fallback) {
        String value = conn.getHeaderField(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    /** Isi ISP, ASN, dan lokasi dari ipwho.is (HTTPS). Gagal diam-diam jika layanan tidak bisa dijangkau. */
    private static void fillIsp(Meta meta) {
        if (meta.ip.equals("-")) {
            return;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://ipwho.is/" + meta.ip).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            StringBuilder sb = new StringBuilder();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[2048];
                int n;
                while (sb.length() < 16384 && (n = in.read(buf)) > 0) {
                    sb.append(new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8));
                }
            }
            org.json.JSONObject d = new org.json.JSONObject(sb.toString());
            if (!d.optBoolean("success", false)) {
                return;
            }
            org.json.JSONObject c = d.optJSONObject("connection");
            if (c != null) {
                meta.isp = c.optString("isp", meta.isp);
                meta.asn = String.valueOf(c.optLong("asn", 0));
            }
            meta.city = d.optString("city", meta.city);
            meta.country = d.optString("country", meta.country);
        } catch (IOException | RuntimeException | org.json.JSONException ignored) {
            // Info ISP bersifat opsional.
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private void showMeta(Meta meta) {
        ispView.setText(meta.isp.equals("-") ? "-" : meta.isp + (meta.asn.equals("0") || meta.asn.equals("-")
                ? "" : " (AS" + meta.asn + ")"));
        ipView.setText(meta.ip);
        String place = meta.city.equals("-") ? meta.country : meta.city + ", " + meta.country;
        String colo = meta.colo.equals("-") ? "-" : coloName(meta.colo) + " (" + meta.colo + ")";
        serverView.setText(colo + " · " + place);
    }

    private static double mbps(long bytes, long nanos) {
        double seconds = nanos / 1e9;
        return seconds <= 0 ? 0 : bytes * 8.0 / seconds / 1_000_000.0;
    }
}
