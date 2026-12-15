package com.example.winmtr;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.View;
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
import java.net.URLEncoder;
import java.net.InetAddress;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * IPvFoo versi aplikasi: untuk satu halaman, tampilkan tabel domain yang dipanggil (dari HTML awalnya)
 * dengan kolom Domain, IP, dan ASN. IPv4 merah, IPv6 hijau. Alamat diambil lewat DNS sistem,
 * yaitu DNS jaringan yang sedang dipakai, dan info ASN lewat ipwho.is.
 */
final class IpvFooScreen extends ToolScreen {
    private static final String DEFAULT_URL = "https://www.google.com";
    private static final int MAX_HOSTS = 40;
    private static final int MAX_BYTES = 512 * 1024;
    private static final int TIMEOUT_MS = 8000;
    private static final long LOOKUP_GAP_MS = 700L;
    private static final long RETRY_GAP_MS = 1200L;
    private static final int IPV4_COLOR = Color.rgb(140, 20, 20);
    private static final int IPV6_COLOR = Color.rgb(28, 120, 60);
    private static final int LINE_COLOR = Color.rgb(200, 205, 215);
    /** Grup 1: "https:" / "http:" / kosong (protokol-relatif). Grup 2: nama host. */
    private static final Pattern HOST_ATTR = Pattern.compile(
            "(?:src|href|srcset|data-src)\\s*=\\s*[\"']\\s*((?:https?:)?)//([^/\"'\\s:,?#]+)",
            Pattern.CASE_INSENSITIVE);

    private EditText urlInput;
    private LinearLayout table;
    /** Hasil per IP untuk pemeriksaan ini. */
    private final Map<String, String> asnCache = new HashMap<>();
    /** Cache antar-pemeriksaan: per /24 (IPv4) atau per IP (IPv6), dan nama organisasi per ASN. */
    private static final Map<String, String> CYMRU_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> ORG_CACHE = new ConcurrentHashMap<>();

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
        table = new LinearLayout(activity);
        table.setOrientation(LinearLayout.VERTICAL);
        table.setBackground(rounded(CARD, 16));
        table.setElevation(dp(1));
        content.addView(table, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void start() {
        String raw = urlInput.getText().toString().trim();
        if (!raw.startsWith("https://") && !raw.startsWith("http://")) {
            raw = "https://" + raw;
        }
        final String pageUrl = raw;
        table.removeAllViews();
        LinearLayout header = row();
        header.setPadding(dp(8), dp(6), dp(8), dp(6));
        header.addView(cell("Domain", 12, MUTED, 2.4f, true, false));
        header.addView(cell("IP", 12, MUTED, 1.7f, true, false));
        header.addView(cell("ASN", 12, MUTED, 2.0f, true, false));
        table.addView(header);
        status.setText("Membaca halaman…");

        startSession("ipvfoo", session -> {
            String pageHost = new URL(pageUrl).getHost().toLowerCase(Locale.US);
            boolean pageHttps = pageUrl.startsWith("https://");
            String html = fetchHtml(pageUrl);

            // Host -> apakah dipanggil lewat HTTPS.
            Map<String, Boolean> hosts = new LinkedHashMap<>();
            hosts.put(pageHost, pageHttps);
            Matcher m = HOST_ATTR.matcher(html);
            while (m.find() && hosts.size() < MAX_HOSTS) {
                String scheme = m.group(1).toLowerCase(Locale.US);
                boolean secure = scheme.equals("https:") || (scheme.isEmpty() && pageHttps);
                String host = m.group(2).toLowerCase(Locale.US);
                hosts.put(host, hosts.containsKey(host) ? (hosts.get(host) || secure) : secure);
            }
            post(session, () -> status.setText("Memeriksa " + hosts.size() + " domain…"));

            List<String> details = new ArrayList<>();
            int ipCount = 0;
            for (Map.Entry<String, Boolean> entry : hosts.entrySet()) {
                if (!session.active) {
                    break;
                }
                String host = entry.getKey();
                boolean secure = entry.getValue();
                boolean isPage = host.equals(pageHost);
                List<String> ips = resolveAll(host);
                if (ips.isEmpty()) {
                    details.add(host + "  (tidak ada alamat)");
                    final String h = host;
                    post(session, () -> addRow(h, "-", "", secure, isPage));
                    continue;
                }
                for (String ip : ips) {
                    if (!session.active) {
                        break;
                    }
                    String asn = lookupAsn(ip);
                    details.add(host + "  " + ip + "  " + asn);
                    ipCount++;
                    final String h = host;
                    final String addr = ip;
                    final String info = asn;
                    post(session, () -> addRow(h, addr, info, secure, isPage));
                }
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

    /** Satu baris tabel: Domain (dengan gembok jika HTTPS), IP berwarna sesuai versi, dan ASN. */
    private void addRow(String host, String ip, String asn, boolean secure, boolean isPage) {
        if (table.getChildCount() > 1) {
            View divider = new View(activity);
            divider.setBackgroundColor(LINE_COLOR);
            table.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        }
        LinearLayout r = row();
        r.setPadding(dp(8), dp(4), dp(8), dp(4));

        String domain = (secure ? "🔒 " : "") + host;
        r.addView(cell(domain, 13, TEXT, 2.4f, isPage, false));

        boolean v6 = ip.contains(":");
        int color = ip.equals("-") ? MUTED : (v6 ? IPV6_COLOR : IPV4_COLOR);
        r.addView(cell(ip, 12, color, 1.7f, true, true));

        r.addView(cell(asn, 11, MUTED, 2.0f, false, false));
        table.addView(r);
    }

    private TextView cell(String value, float sp, int color, float weight, boolean bold, boolean mono) {
        TextView t = new TextView(activity);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(mono ? Typeface.MONOSPACE : Typeface.DEFAULT, Typeface.BOLD);
        } else if (mono) {
            t.setTypeface(Typeface.MONOSPACE);
        }
        t.setPadding(dp(4), dp(4), dp(4), dp(4));
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return t;
    }

    /** Alamat IPv4 dan IPv6 lewat DNS sistem, yaitu DNS dari jaringan yang sedang dipakai (Wi-Fi atau seluler). */
    private static List<String> resolveAll(String host) {
        List<String> ips = new ArrayList<>();
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                String ip = address.getHostAddress();
                if (!ips.contains(ip)) {
                    ips.add(ip);
                }
            }
        } catch (UnknownHostException ignored) {
            // Domain tidak bisa di-resolve dari jaringan ini.
        }
        return ips;
    }

    /**
     * ASN dan organisasi: Team Cymru lewat DNS-over-HTTPS (dicoba dua kali), lalu ipwho.is.
     * Kalau semua gagal, teksnya menyebut alasan tiap sumber. Hasil disimpan per IP.
     */
    private String lookupAsn(String ip) {
        if (asnCache.containsKey(ip)) {
            return asnCache.get(ip);
        }
        try {
            Thread.sleep(LOOKUP_GAP_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        String cymruWhy = "-";
        String ipwhoWhy = "-";
        String result = null;
        for (int attempt = 0; attempt < 2 && result == null; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(RETRY_GAP_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                result = cymruAsn(ip);
            } catch (IOException e) {
                cymruWhy = describe(e);
            }
        }
        if (result == null) {
            try {
                result = ipwhoAsn(ip);
            } catch (IOException e) {
                ipwhoWhy = describe(e);
            }
        }
        if (result == null) {
            result = "ASN tidak diketahui (cymru: " + cymruWhy + "; ipwho: " + ipwhoWhy + ")";
        }
        asnCache.put(ip, result);
        return result;
    }

    /** Teks singkat penyebab error, misalnya "SocketTimeoutException: timeout". */
    private static String describe(Exception e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        String text = e.getClass().getSimpleName() + (msg.isEmpty() ? "" : ": " + msg);
        return text.length() > 80 ? text.substring(0, 80) + "..." : text;
    }

    /** Ringkasan "AS15169 · Google LLC · US" dari ipwho.is. Melempar IOException jika gagal. */
    private static String ipwhoAsn(String ip) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://ipwho.is/" + ip).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            JSONObject d = new JSONObject(readAll(conn.getInputStream()));
            if (!d.optBoolean("success", false)) {
                throw new IOException("ditolak " + d.optString("message", ""));
            }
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
            if (parts.isEmpty()) {
                throw new IOException("data kosong");
            }
            return DnsScreen.joinWith(" · ", parts);
        } catch (JSONException e) {
            throw new IOException(e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * Cadangan ASN lewat Team Cymru, dibaca sebagai TXT melalui DNS-over-HTTPS (HTTPS, bukan UDP 53).
     * Melempar IOException jika gagal.
     */
    private static String cymruAsn(String ip) throws IOException {
        byte[] b = InetAddress.getByName(ip).getAddress();
        boolean v4 = b.length == 4;
        String key = v4 ? (b[0] & 0xFF) + "." + (b[1] & 0xFF) + "." + (b[2] & 0xFF) : ip;
        String cached = CYMRU_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        String name;
        if (v4) {
            name = (b[3] & 0xFF) + "." + (b[2] & 0xFF) + "." + (b[1] & 0xFF) + "." + (b[0] & 0xFF)
                    + ".origin.asn.cymru.com";
        } else {
            StringBuilder hex = new StringBuilder();
            for (byte x : b) {
                hex.append(String.format(Locale.US, "%02x", x & 0xFF));
            }
            StringBuilder rev = new StringBuilder();
            for (int i = hex.length() - 1; i >= 0; i--) {
                rev.append(hex.charAt(i));
                rev.append('.');
            }
            name = rev + "origin6.asn.cymru.com";
        }
        List<String> origin = dohTxt(name);
        if (origin.isEmpty()) {
            throw new IOException("tidak ada data origin");
        }
        String[] o = origin.get(0).split("\\|");
        String asn = o[0].trim();
        String cc = o.length > 2 ? o[2].trim() : "";
        String org = ORG_CACHE.get(asn);
        if (org == null) {
            org = "";
            List<String> as = dohTxt("AS" + asn + ".asn.cymru.com");
            if (!as.isEmpty()) {
                String[] a = as.get(0).split("\\|");
                if (a.length >= 5) {
                    org = a[4].trim();
                }
            }
            if (!org.isEmpty()) {
                ORG_CACHE.put(asn, org);
            }
        }
        List<String> parts = new ArrayList<>();
        parts.add("AS" + asn);
        if (!org.isEmpty()) {
            parts.add(org);
        }
        if (!cc.isEmpty() && !org.endsWith(cc)) {
            parts.add(cc);
        }
        String result = DnsScreen.joinWith(" · ", parts);
        CYMRU_CACHE.put(key, result);
        return result;
    }

    private static List<String> dohTxt(String name) throws IOException {
        List<String> out = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://cloudflare-dns.com/dns-query?name="
                    + URLEncoder.encode(name, "UTF-8") + "&type=16").openConnection();
            conn.setRequestProperty("Accept", "application/dns-json");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            JSONObject d = new JSONObject(readAll(conn.getInputStream()));
            JSONArray answers = d.optJSONArray("Answer");
            if (answers == null) {
                return out;
            }
            for (int i = 0; i < answers.length(); i++) {
                JSONObject a = answers.getJSONObject(i);
                if (a.optInt("type") == 16) {
                    out.add(a.optString("data", "").replace("\"", ""));
                }
            }
        } catch (JSONException e) {
            throw new IOException(e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return out;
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
