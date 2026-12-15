package com.example.winmtr;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.DhcpInfo;
import android.net.LinkProperties;
import android.net.Network;
import android.net.wifi.WifiManager;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Cek domain: IP hasil resolver sistem, query DNS langsung (UDP/53) ke DNS perangkat
 * dan dua DNS publik, nameserver domain, lalu informasi tiap IP: nama host (PTR),
 * ASN dan perusahaan pemilik jaringan (Team Cymru), serta pemilik dan penyewa blok IP (RDAP).
 */
final class DnsScreen extends ToolScreen {
    private static final String DEFAULT_DOMAIN = "google.com";
    private static final String LOOKUP_DNS = "1.1.1.1";
    private static final int DNS_TIMEOUT_MS = 2000;
    private static final int HTTP_TIMEOUT_MS = 8000;
    private static final int TYPE_A = 1;
    private static final int TYPE_NS = 2;
    private static final int TYPE_CNAME = 5;
    private static final int TYPE_PTR = 12;
    private static final int TYPE_TXT = 16;
    private static final String[] HEADER = {"Server", "Status", "Hasil (IPv4)", "Waktu"};
    private static final String[] CDN_HINTS = {"cloudflare", "amazon", "aws", "google", "akamai",
            "microsoft", "azure", "fastly", "alibaba", "digitalocean", "ovh", "hetzner"};

    private EditText domainInput;
    private TextView infoView;
    private LinearLayout table;
    private LinearLayout ipCard;

    DnsScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "DNS & domain";
    }

    @Override
    protected void build() {
        domainInput = input("Nama domain, misalnya google.com", DEFAULT_DOMAIN, InputType.TYPE_CLASS_TEXT);
        addStartStop("Cek domain", this::start, "Pengecekan dihentikan.");

        LinearLayout info = card();
        info.addView(label("DNS yang dipakai perangkat"));
        infoView = text(systemDnsText(), 13, MUTED);
        info.addView(infoView);

        table = table();
        card().addView(table);
        renderTable(table, HEADER, new ArrayList<String[]>());

        ipCard = card();
        renderIpCard(new ArrayList<IpInfo>(), new ArrayList<String>(), false);
    }

    private String systemDnsText() {
        List<String> servers = systemDnsServers();
        if (servers.isEmpty()) {
            return "Tidak terbaca. Pastikan Wi-Fi atau data seluler aktif.";
        }
        return joinWith(", ", servers);
    }

    /** Pengganti String.join yang baru ada di API 26; aplikasi ini minSdk 23. */
    static String joinWith(String sep, List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String item : items) {
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(item);
        }
        return sb.toString();
    }

    /** DNS IPv4 dari jaringan aktif; jika tidak ada, dari DHCP Wi-Fi. */
    private List<String> systemDnsServers() {
        List<String> out = new ArrayList<>();
        try {
            ConnectivityManager cm = (ConnectivityManager) activity.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network net = cm == null ? null : cm.getActiveNetwork();
            LinkProperties lp = net == null ? null : cm.getLinkProperties(net);
            if (lp != null) {
                for (InetAddress a : lp.getDnsServers()) {
                    if (a instanceof Inet4Address) {
                        out.add(a.getHostAddress());
                    }
                }
            }
        } catch (SecurityException ignored) {
            // Akses status jaringan tidak tersedia.
        }
        if (out.isEmpty()) {
            WifiManager wifi = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            DhcpInfo dhcp = wifi == null ? null : wifi.getDhcpInfo();
            if (dhcp != null && dhcp.dns1 != 0) {
                out.add(NetProbe.formatIp(dhcp.dns1));
            }
            if (dhcp != null && dhcp.dns2 != 0) {
                out.add(NetProbe.formatIp(dhcp.dns2));
            }
        }
        return out;
    }

    private void start() {
        final String domain = domainInput.getText().toString().trim().toLowerCase(Locale.US);
        if (domain.isEmpty() || domain.contains(" ") || !domain.contains(".")) {
            domainInput.setError("Masukkan nama domain, misalnya google.com");
            return;
        }
        infoView.setText(systemDnsText());

        // Urutan: DNS sistem dulu, lalu dua DNS publik. Kunci = alamat server.
        final Map<String, String> servers = new LinkedHashMap<>();
        for (String s : systemDnsServers()) {
            servers.put(s, "DNS sistem");
        }
        servers.put("1.1.1.1", "Cloudflare");
        servers.put("8.8.8.8", "Google");

        renderTable(table, HEADER, new ArrayList<String[]>());
        renderIpCard(new ArrayList<IpInfo>(), new ArrayList<String>(), false);
        status.setText("Mencari " + domain + "…");

        startSession("dns-check", session -> {
            final List<String> details = new ArrayList<>();
            final Set<String> ipSet = new LinkedHashSet<>();

            // 1. Resolver sistem (yang dipakai aplikasi lain).
            long t0 = System.nanoTime();
            String sysLine;
            String sysIps;
            try {
                InetAddress[] found = InetAddress.getAllByName(domain);
                double ms = (System.nanoTime() - t0) / 1e6;
                List<String> ips = new ArrayList<>();
                for (InetAddress a : found) {
                    if (a instanceof Inet4Address) {
                        ips.add(a.getHostAddress());
                    }
                }
                ipSet.addAll(ips);
                sysIps = joinWith(", ", ips);
                sysLine = String.format(Locale.US, "Resolver sistem: %d alamat dalam %.0f ms", found.length, ms);
            } catch (UnknownHostException e) {
                sysIps = "-";
                sysLine = "Resolver sistem gagal: " + NetProbe.messageFor(e);
            }
            details.add(sysLine);
            details.add("Alamat: " + sysIps);
            final String sysFinal = sysLine;
            post(session, () -> status.setText(sysFinal));

            // 2. Query A langsung ke tiap server DNS.
            List<String[]> rows = new ArrayList<>();
            int okCount = 0;
            for (Map.Entry<String, String> entry : servers.entrySet()) {
                if (!session.active) {
                    break;
                }
                String server = entry.getKey();
                String label = entry.getValue();
                DnsAnswer answer = query(server, domain, TYPE_A);
                String result;
                String ips;
                String time;
                if (answer.error != null) {
                    result = answer.error;
                    ips = "-";
                    time = "-";
                } else {
                    result = "OK";
                    ips = joinWith(", ", answer.ips);
                    time = String.format(Locale.US, "%.0f ms", answer.millis);
                    okCount++;
                    ipSet.addAll(answer.ips);
                }
                rows.add(new String[]{server + "\n" + label, result, ips, time});
                details.add(server + " (" + label + "): " + result + " · " + ips + " · " + time);
                final List<String[]> snapshot = new ArrayList<>(rows);
                post(session, () -> renderTable(table, HEADER, snapshot));
            }

            // 3. Nameserver domain.
            final List<String> nameservers = new ArrayList<>();
            DnsAnswer nsAnswer = query(LOOKUP_DNS, domain, TYPE_NS);
            if (nsAnswer.error == null) {
                nameservers.addAll(nsAnswer.names);
            }
            details.add("Nameserver: " + (nameservers.isEmpty() ? "-" : joinWith(", ", nameservers)));

            // 4. Informasi tiap IP (nama host, ASN, pemilik blok IP).
            final List<IpInfo> infos = new ArrayList<>();
            for (String ip : ipSet) {
                if (!session.active) {
                    break;
                }
                IpInfo info = lookupIp(ip);
                infos.add(info);
                details.add(describe(info));
                final List<IpInfo> snapshot = new ArrayList<>(infos);
                post(session, () -> renderIpCard(snapshot, nameservers, true));
            }
            if (infos.isEmpty()) {
                post(session, () -> renderIpCard(infos, nameservers, true));
            }

            final String summary = domain + ": " + (ipSet.isEmpty() ? "-" : joinWith(", ", new ArrayList<>(ipSet)))
                    + " · " + okCount + "/" + servers.size() + " DNS menjawab";
            final String detailText = joinWith("\n", details);
            post(session, () -> {
                saveHistory("Cek DNS & domain", summary, detailText);
                status.setText("Selesai: " + summary);
            });
        });
    }

    // ---- Informasi IP ----------------------------------------------------------

    /** Informasi satu IP. Kolom yang tidak terbaca tetap "-". */
    static final class IpInfo {
        final String ip;
        String ptr = "-";
        String asn = "-";
        String asnName = "-";
        String prefix = "-";
        String rdapName = "-";
        String rdapCountry = "-";
        final List<String> holders = new ArrayList<>();
        String note;

        IpInfo(String ip) {
            this.ip = ip;
        }
    }

    private IpInfo lookupIp(String ip) {
        IpInfo info = new IpInfo(ip);
        String rev = reverse(ip);

        DnsAnswer ptr = query(LOOKUP_DNS, rev + ".in-addr.arpa", TYPE_PTR);
        if (ptr.error == null && !ptr.names.isEmpty()) {
            info.ptr = ptr.names.get(0);
        }

        DnsAnswer origin = query(LOOKUP_DNS, rev + ".origin.asn.cymru.com", TYPE_TXT);
        if (origin.error == null && !origin.texts.isEmpty()) {
            String[] parts = origin.texts.get(0).split("\\|");
            if (parts.length >= 2) {
                info.asn = "AS" + parts[0].trim();
                info.prefix = parts[1].trim();
            }
        }
        if (!info.asn.equals("-")) {
            String asnNumber = info.asn.substring(2);
            DnsAnswer asn = query(LOOKUP_DNS, "AS" + asnNumber + ".asn.cymru.com", TYPE_TXT);
            if (asn.error == null && !asn.texts.isEmpty()) {
                String[] parts = asn.texts.get(0).split("\\|");
                if (parts.length >= 5) {
                    info.asnName = parts[4].trim();
                }
            }
        }

        fetchRdap(ip, info);
        return info;
    }

    /** Membalik a.b.c.d menjadi d.c.b.a untuk query reverse. */
    static String reverse(String ip) {
        String[] p = ip.split("\\.");
        return p[3] + "." + p[2] + "." + p[1] + "." + p[0];
    }

    /** RDAP lewat rdap.org, yang meneruskan ke registry yang berwenang (ARIN, RIPE, APNIC, dan lainnya). */
    private static void fetchRdap(String ip, IpInfo info) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://rdap.org/ip/" + ip).openConnection();
            conn.setConnectTimeout(HTTP_TIMEOUT_MS);
            conn.setReadTimeout(HTTP_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/rdap+json, application/json");
            int code = conn.getResponseCode();
            if (code != 200) {
                info.note = "RDAP tidak menjawab (HTTP " + code + ")";
                return;
            }
            StringBuilder body = new StringBuilder();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    body.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                }
            }
            JSONObject root = new JSONObject(body.toString());
            info.rdapName = root.optString("name", "-");
            info.rdapCountry = root.optString("country", "-");
            collectEntities(root.optJSONArray("entities"), info.holders, 0);
        } catch (Exception e) {
            info.note = "RDAP gagal: " + NetProbe.messageFor(e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** Mengumpulkan nama entitas beserta perannya, termasuk entitas bersarang (penyewa blok). */
    private static void collectEntities(JSONArray entities, List<String> out, int depth) {
        if (entities == null || depth > 4) {
            return;
        }
        for (int i = 0; i < entities.length(); i++) {
            JSONObject e = entities.optJSONObject(i);
            if (e == null) {
                continue;
            }
            String name = null;
            JSONArray vcard = e.optJSONArray("vcardArray");
            if (vcard != null && vcard.length() > 1) {
                JSONArray props = vcard.optJSONArray(1);
                for (int p = 0; props != null && p < props.length(); p++) {
                    JSONArray prop = props.optJSONArray(p);
                    if (prop != null && "fn".equals(prop.optString(0))) {
                        name = prop.optString(3, null);
                        break;
                    }
                }
            }
            if (name == null) {
                name = e.optString("handle", "(tanpa nama)");
            }
            JSONArray roles = e.optJSONArray("roles");
            String roleText = "tanpa peran";
            if (roles != null && roles.length() > 0) {
                List<String> r = new ArrayList<>();
                for (int k = 0; k < roles.length(); k++) {
                    r.add(roles.optString(k));
                }
                roleText = joinWith(", ", r);
            }
            String line = name + " (" + roleText + ")";
            if (!out.contains(line)) {
                out.add(line);
            }
            collectEntities(e.optJSONArray("entities"), out, depth + 1);
        }
    }

    /** Petunjuk jika IP milik CDN atau cloud besar, sehingga server asli bisa berada di tempat lain. */
    static String cdnHint(IpInfo info) {
        String haystack = (info.asnName + " " + info.rdapName + " " + joinWith(" ", info.holders)
                + " " + info.ptr).toLowerCase(Locale.US);
        for (String hint : CDN_HINTS) {
            if (haystack.contains(hint)) {
                return "Terindikasi CDN/cloud (" + hint + "): server asli bisa berada di tempat lain.";
            }
        }
        return null;
    }

    private static String describe(IpInfo info) {
        return info.ip + " · PTR " + info.ptr + " · " + info.asn + " " + info.asnName
                + " · blok " + info.prefix + " · RDAP " + info.rdapName + " / " + info.rdapCountry
                + (info.holders.isEmpty() ? "" : " · pemilik: " + joinWith("; ", info.holders));
    }

    private void renderIpCard(List<IpInfo> infos, List<String> nameservers, boolean ran) {
        if (ipCard == null) {
            return;
        }
        ipCard.removeAllViews();
        ipCard.addView(label("Nameserver domain"));
        ipCard.addView(text(nameservers.isEmpty() ? (ran ? "Tidak ditemukan." : "Belum dicek.")
                : joinWith(", ", nameservers), 13, TEXT));

        if (infos.isEmpty()) {
            ipCard.addView(label("Informasi IP"));
            ipCard.addView(text(ran ? "Tidak ada IP untuk dicari." : "Belum dicek.", 13, MUTED));
            return;
        }
        ipCard.addView(label("Informasi IP"));
        for (IpInfo info : infos) {
            TextView ip = text(info.ip, 16, TEXT);
            ip.setTypeface(Typeface.DEFAULT_BOLD);
            ip.setPadding(0, dp(10), 0, dp(2));
            ipCard.addView(ip);
            ipCard.addView(text("Nama host (PTR): " + info.ptr, 13, TEXT));
            ipCard.addView(text("ASN: " + info.asn + " · " + info.asnName, 13, TEXT));
            ipCard.addView(text("Blok IP: " + info.prefix, 13, TEXT));
            ipCard.addView(text("Nama blok (RDAP): " + info.rdapName + " · negara " + info.rdapCountry, 13, TEXT));
            if (info.holders.isEmpty()) {
                ipCard.addView(text("Pemilik/penyewa: -", 13, TEXT));
            } else {
                ipCard.addView(text("Pemilik/penyewa:", 13, TEXT));
                for (String holder : info.holders) {
                    ipCard.addView(text("  · " + holder, 13, MUTED));
                }
            }
            String hint = cdnHint(info);
            if (hint != null) {
                TextView h = text(hint, 12, WARN);
                ipCard.addView(h);
            }
            if (info.note != null) {
                ipCard.addView(text(info.note, 12, BAD));
            }
        }
        ipCard.addView(text("Sumber: reverse DNS, Team Cymru (ASN), dan RDAP. Ini menunjukkan pemilik blok IP, "
                + "bukan lokasi fisik server.", 11, MUTED));
    }

    // ---- DNS wire format -------------------------------------------------------

    /** Hasil satu query: rekaman yang sesuai tipe permintaan, atau pesan error. */
    static final class DnsAnswer {
        final List<String> ips = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<String> texts = new ArrayList<>();
        double millis;
        String error;
    }

    /** Mengirim satu query (A, NS, PTR, atau TXT) ke server:53 lewat UDP lalu membaca jawabannya. */
    static DnsAnswer query(String server, String name, int qtype) {
        DnsAnswer answer = new DnsAnswer();
        int id = new Random().nextInt(0xFFFF);
        byte[] request = buildQuery(id, name, qtype);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(DNS_TIMEOUT_MS);
            InetAddress address = InetAddress.getByName(server);
            long start = System.nanoTime();
            socket.send(new DatagramPacket(request, request.length, address, 53));
            byte[] buf = new byte[4096];
            DatagramPacket reply = new DatagramPacket(buf, buf.length);
            socket.receive(reply);
            answer.millis = (System.nanoTime() - start) / 1e6;
            parseResponse(buf, reply.getLength(), id, qtype, answer);
        } catch (SocketTimeoutException e) {
            answer.error = "Tidak menjawab";
        } catch (IOException e) {
            answer.error = "Gagal: " + NetProbe.messageFor(e);
        }
        return answer;
    }

    static byte[] buildQuery(int id, String name, int qtype) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write((id >> 8) & 0xFF);
        out.write(id & 0xFF);
        out.write(0x01); // flags: recursion desired
        out.write(0x00);
        out.write(0x00); // QDCOUNT = 1
        out.write(0x01);
        for (int i = 0; i < 6; i++) {
            out.write(0x00); // ANCOUNT, NSCOUNT, ARCOUNT
        }
        for (String label : name.split("\\.")) {
            byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
            out.write(bytes.length);
            out.write(bytes, 0, bytes.length);
        }
        out.write(0x00);
        out.write((qtype >> 8) & 0xFF);
        out.write(qtype & 0xFF);
        out.write(0x00); // QCLASS = IN
        out.write(0x01);
        return out.toByteArray();
    }

    static void parseResponse(byte[] b, int len, int id, int qtype, DnsAnswer answer) {
        if (len < 12) {
            answer.error = "Jawaban terpotong";
            return;
        }
        int gotId = ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
        if (gotId != id) {
            answer.error = "ID tidak cocok";
            return;
        }
        int rcode = b[3] & 0x0F;
        if (rcode != 0) {
            answer.error = rcode == 3 ? "Domain tidak ada (NXDOMAIN)" : "Error DNS, kode " + rcode;
            return;
        }
        int qd = ((b[4] & 0xFF) << 8) | (b[5] & 0xFF);
        int an = ((b[6] & 0xFF) << 8) | (b[7] & 0xFF);
        int pos = 12;
        int[] next = new int[1];
        for (int i = 0; i < qd && pos < len; i++) {
            readName(b, pos, next);
            pos = next[0] + 4;
        }
        for (int i = 0; i < an && pos < len; i++) {
            readName(b, pos, next);
            pos = next[0];
            if (pos + 10 > len) {
                break;
            }
            int type = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
            int rdlen = ((b[pos + 8] & 0xFF) << 8) | (b[pos + 9] & 0xFF);
            pos += 10;
            int end = Math.min(pos + rdlen, len);
            if (type == TYPE_A && rdlen == 4 && pos + 4 <= len) {
                answer.ips.add((b[pos] & 0xFF) + "." + (b[pos + 1] & 0xFF) + "."
                        + (b[pos + 2] & 0xFF) + "." + (b[pos + 3] & 0xFF));
            } else if (type == TYPE_NS || type == TYPE_PTR || type == TYPE_CNAME) {
                readName(b, pos, next);
                answer.names.add(stripDot(readNameText(b, pos)));
            } else if (type == TYPE_TXT) {
                answer.texts.add(readTxt(b, pos, end));
            }
            pos = end;
        }
        boolean empty;
        if (qtype == TYPE_A) {
            empty = answer.ips.isEmpty();
            answer.error = empty ? "Tidak ada IPv4 (mungkin hanya IPv6)" : null;
        } else if (qtype == TYPE_TXT) {
            empty = answer.texts.isEmpty();
        } else {
            empty = answer.names.isEmpty();
        }
        if (empty && answer.error == null) {
            answer.error = "Tidak ada data";
        }
    }

    private static String readNameText(byte[] b, int pos) {
        int[] next = new int[1];
        return readName(b, pos, next);
    }

    private static String stripDot(String s) {
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    /** Membaca nama DNS termasuk pointer kompresi. next[0] menerima posisi setelah nama di aliran asal. */
    static String readName(byte[] b, int pos, int[] next) {
        StringBuilder sb = new StringBuilder();
        int p = pos;
        int end = -1;
        int guard = 0;
        while (p < b.length && guard++ < 128) {
            int len = b[p] & 0xFF;
            if (len == 0) {
                if (end < 0) {
                    end = p + 1;
                }
                break;
            }
            if ((len & 0xC0) == 0xC0) {
                if (end < 0) {
                    end = p + 2;
                }
                if (p + 1 >= b.length) {
                    break;
                }
                p = ((len & 0x3F) << 8) | (b[p + 1] & 0xFF);
                continue;
            }
            if (sb.length() > 0) {
                sb.append('.');
            }
            sb.append(new String(b, p + 1, Math.min(len, b.length - p - 1), StandardCharsets.US_ASCII));
            p += len + 1;
        }
        next[0] = end < 0 ? b.length : end;
        return sb.toString();
    }

    /** TXT: satu atau lebih string berawalan panjang; digabung dengan spasi. */
    private static String readTxt(byte[] b, int pos, int end) {
        StringBuilder sb = new StringBuilder();
        int p = pos;
        while (p < end) {
            int len = b[p] & 0xFF;
            int take = Math.min(len, end - p - 1);
            if (take < 0) {
                break;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(new String(b, p + 1, take, StandardCharsets.UTF_8));
            p += len + 1;
        }
        return sb.toString();
    }
}
