package com.example.winmtr;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * IPvFoo versi aplikasi: untuk satu halaman, tampilkan domain yang dipanggil (dari HTML awalnya)
 * beserta IPv4 (merah), IPv6 (hijau), ASN, dan negara. Lookup lewat HTTPS (DNS-over-HTTPS dan
 * ipwho.is), bukan UDP 53, supaya tetap jalan di jaringan seluler.
 */
final class IpvFooScreen extends ToolScreen {
    private static final String DEFAULT_URL = "https://www.google.com";
    private static final int MAX_HOSTS = 40;
    private static final int MAX_BYTES = 512 * 1024;
    private static final int TIMEOUT_MS = 8000;
    private static final int TYPE_A = 1;
    private static final int TYPE_AAAA = 28;
    private static final int IPV4_COLOR = Color.rgb(192, 32, 32);
    private static final int IPV6_COLOR = Color.rgb(28, 140, 60);
    private static final Pattern HOST_ATTR = Pattern.compile(
            "(?:src|href|srcset|data-src)\\s*=\\s*[\"']\\s*(?:https?:)?//([^/\"'\\s:,?#]+)",
            Pattern.CASE_INSENSITIVE);

    private EditText urlInput;
    private LinearLayout results;
    /** Hanya diakses dari thread kerja, jadi tidak perlu sinkronisasi. */
    private final Map<String, String> asnCache = new HashMap<>();

    IpvFooScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "IPvFoo";
    }

    @Override
    protected void build() {
        LinearLayout intro = card();
        intro.addView(text("Domain yang dipanggil halaman ini, beserta IPv4 (merah) dan IPv6 (hijau). "
                + "Daftar diambil dari HTML awal halaman, jadi domain yang dimuat lewat JavaScript tidak ikut.",
                13, MUTED));
        urlInput = input("Alamat halaman (https://)", DEFAULT_URL,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addStartStop("Periksa", this::start, "Pemeriksaan dihentikan.");
        results = new LinearLayout(activity);
        results.setOrientation(LinearLayout.VERTICAL);
        content.addView(results);
    }

    private void start() {
        String raw = urlInput.getText().toString().trim();
        if (!raw.startsWith("https://") && !raw.startsWith("http://")) {
            raw = "https://" + raw;
        }
        final String pageUrl = raw;
        results.removeAllViews();
        status.setText("Membaca halaman…");

        startSession("ipvfoo", session -> {
            String pageHost = new URL(pageUrl).getHost().toLowerCase(Locale.US);
            String html = fetchHtml(pageUrl);

            Set<String> hosts = new LinkedHashSet<>();
            hosts.add(pageHost);
            Matcher m = HOST_ATTR.matcher(html);
            while (m.find() && hosts.size() < MAX_HOSTS) {
                hosts.add(m.group(1).toLowerCase(Locale.US));
            }
            post(session, () -> status.setText("Memeriksa " + hosts.size() + " domain…"));

            List<String> details = new ArrayList<>();
            int ipCount = 0;
            for (String host : hosts) {
                if (!session.active) {
                    break;
                }
                List<String> ips = resolveAll(host);
                List<String[]> rows = new ArrayList<>();
                for (String ip : ips) {
                    if (!session.active) {
                        break;
                    }
                    rows.add(new String[]{ip, lookupAsn(ip)});
                    details.add(host + "  " + ip + "  " + rows.get(rows.size() - 1)[1]);
                }
                if (ips.isEmpty()) {
                    details.add(host + "  (tidak ada alamat)");
                }
                ipCount += ips.size();
                final String h = host;
                final boolean isPage = host.equals(pageHost);
                post(session, () -> addHostCard(h, rows, isPage));
            }

            final int total = ipCount;
            final int domains = hosts.size();
            final String detailText = DnsScreen.joinWith("\n", details);
            post(session, () -> {
                status.setText("Selesai: " + domains + " domain, " + total + " IP.");
                saveHistory("IPvFoo", pageHost + " · " + domains + " domain, " + total + " IP", detailText);
            });
        });
    }

    /** Kartu satu domain: nama domain, lalu tiap IP dengan warna sesuai versinya. */
    private void addHostCard(String host, List<String[]> rows, boolean isPage) {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(CARD, 16));
        c.setPadding(dp(14), dp(10), dp(14), dp(10));
        c.setElevation(dp(1));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(10));
        results.addView(c, params);

        TextView name = text(host + (isPage ? "  (halaman)" : ""), 15, TEXT);
        name.setTypeface(null, Typeface.BOLD);
        c.addView(name);

        if (rows.isEmpty()) {
            c.addView(text("Tidak ada alamat (DNS tidak menjawab)", 12, MUTED));
            return;
        }
        for (String[] r : rows) {
            boolean v6 = r[0].contains(":");
            TextView ip = text(r[0], 14, v6 ? IPV6_COLOR : IPV4_COLOR);
            ip.setTypeface(null, Typeface.BOLD);
            c.addView(ip);
            c.addView(text(r[1], 12, MUTED));
        }
    }

    /** Alamat A dan AAAA untuk satu nama lewat DNS-over-HTTPS Cloudflare. */
    private static List<String> resolveAll(String host) {
        List<String> ips = new ArrayList<>();
        dohAnswers(host, TYPE_A, ips);
        dohAnswers(host, TYPE_AAAA, ips);
        return ips;
    }

    private static void dohAnswers(String host, int type, List<String> out) {
        HttpURLConnection conn = null;
        try {
            String url = "https://cloudflare-dns.com/dns-query?name="
                    + URLEncoder.encode(host, "UTF-8") + "&type=" + type;
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestProperty("Accept", "application/dns-json");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            JSONObject d = new JSONObject(readAll(conn.getInputStream()));
            JSONArray answers = d.optJSONArray("Answer");
            if (answers == null) {
                return;
            }
            for (int i = 0; i < answers.length(); i++) {
                JSONObject a = answers.getJSONObject(i);
                String ip = a.optString("data", "");
                if (a.optInt("type") == type && !ip.isEmpty() && !out.contains(ip)) {
                    out.add(ip);
                }
            }
        } catch (IOException | RuntimeException | JSONException ignored) {
            // Domain yang gagal di-resolve tampil tanpa alamat.
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** Ringkasan "AS15169 · Google LLC · US" dari ipwho.is. Hasil disimpan per IP. */
    private String lookupAsn(String ip) {
        if (asnCache.containsKey(ip)) {
            return asnCache.get(ip);
        }
        String result = "ASN tidak diketahui";
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://ipwho.is/" + ip).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            JSONObject d = new JSONObject(readAll(conn.getInputStream()));
            if (d.optBoolean("success", false)) {
                JSONObject c = d.optJSONObject("connection");
                List<String> parts = new ArrayList<>();
                if (c != null && c.optLong("asn", 0) > 0) {
                    parts.add("AS" + c.optLong("asn"));
                }
                String org = c == null ? "" : c.optString("isp", c.optString("org", ""));
                if (!org.isEmpty()) {
                    parts.add(org);
                }
                String country = d.optString("country_code", "");
                if (!country.isEmpty()) {
                    parts.add(country);
                }
                if (!parts.isEmpty()) {
                    result = DnsScreen.joinWith(" · ", parts);
                }
            }
        } catch (IOException | RuntimeException | JSONException ignored) {
            // Info ASN bersifat opsional.
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        asnCache.put(ip, result);
        return result;
    }

    /** HTML halaman; gagal dibaca berarti hanya domain halaman yang diperiksa. */
    private static String fetchHtml(String pageUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(pageUrl).openConnection();
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) WinMTR-Skaliska");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            return readAll(conn.getInputStream());
        } catch (IOException | RuntimeException ignored) {
            return "";
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (InputStream stream = in) {
            byte[] buf = new byte[4096];
            int n;
            while (sb.length() < MAX_BYTES && (n = stream.read(buf)) > 0) {
                sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
            }
        }
        return sb.toString();
    }
}
