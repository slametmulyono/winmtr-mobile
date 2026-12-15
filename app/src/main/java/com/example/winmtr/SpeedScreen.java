package com.example.winmtr;

import android.graphics.Color;
import android.text.InputType;
import android.widget.EditText;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.URI;
import java.net.URL;
import java.util.Locale;
import java.util.Random;

/**
 * Uji kecepatan HTTPS: latensi TCP, download, dan upload. Server dapat diganti
 * (default server publik pihak ketiga). Hanya https, karena cleartext diblokir.
 */
final class SpeedScreen extends ToolScreen {
    private static final String DEFAULT_BASE = "https://speed.cloudflare.com";
    private static final long PHASE_MS = 10_000L;
    private static final long UI_INTERVAL_NS = 500_000_000L;
    private static final int CHUNK = 64 * 1024;

    private EditText baseInput;
    private TextView resultView;

    SpeedScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Uji kecepatan";
    }

    @Override
    protected void build() {
        baseInput = input("Base URL server (https://)", DEFAULT_BASE, InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        addStartStop("Mulai uji", this::start, "Uji dihentikan.");
        resultView = text("", 14, Color.rgb(35, 48, 62));
        content.addView(resultView);
        content.addView(text("Uji memakai server pihak ketiga yang bisa diganti di atas. "
                + "Hasil bergantung pada server dan koneksi.", 12, Color.DKGRAY));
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
        resultView.setText("");
        status.setText("Memulai…");

        startSession("speed", session -> {
            URI uri = URI.create(base);
            Inet4Address ip = NetProbe.resolveIpv4(uri.getHost());

            NetProbe.RttStats latency = new NetProbe.RttStats();
            post(session, () -> status.setText("Mengukur latensi…"));
            for (int i = 0; i < 5 && session.active; i++) {
                latency.record(NetProbe.tcpPing(ip, 443, 3000));
            }

            post(session, () -> status.setText("Mengukur download…"));
            double down = download(session, base);

            post(session, () -> status.setText("Mengukur upload…"));
            double up = upload(session, base);

            final String summary = String.format(Locale.US,
                    "Latensi rata-rata: %s\nJitter: %s\nPacket loss TCP: %.0f%%\n"
                            + "Download: %.1f Mbps\nUpload: %.1f Mbps",
                    ms(latency.avg()), ms(latency.jitterOrNeg()), latency.lossPercent(), down, up);
            post(session, () -> resultView.setText(summary));
        });
    }

    @Override
    protected String doneMessage() {
        return "Uji selesai.";
    }

    private double download(Session session, String base) throws IOException {
        URL url = new URL(base + "/__down?bytes=" + (200L * 1024 * 1024));
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        session.stopHook = conn::disconnect;

        byte[] buffer = new byte[CHUNK];
        long total = 0;
        long start = System.nanoTime();
        long lastUi = start;
        try (InputStream in = conn.getInputStream()) {
            while (session.active) {
                long now = System.nanoTime();
                if (now - start >= PHASE_MS * 1_000_000L) {
                    break;
                }
                int n = in.read(buffer);
                if (n < 0) {
                    break;
                }
                total += n;
                if (now - lastUi >= UI_INTERVAL_NS) {
                    lastUi = now;
                    final double mbps = mbps(total, now - start);
                    post(session, () -> status.setText(String.format(Locale.US,
                            "Download: %.1f Mbps", mbps)));
                }
            }
        } finally {
            session.stopHook = null;
            conn.disconnect();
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
                    final double mbps = mbps(total, now - start);
                    post(session, () -> status.setText(String.format(Locale.US,
                            "Upload: %.1f Mbps", mbps)));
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

    private static double mbps(long bytes, long nanos) {
        double seconds = nanos / 1e9;
        return seconds <= 0 ? 0 : bytes * 8.0 / seconds / 1_000_000.0;
    }
}
