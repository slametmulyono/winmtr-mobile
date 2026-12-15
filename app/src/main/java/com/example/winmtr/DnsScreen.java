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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Cek domain: IP hasil resolver sistem, plus query DNS langsung (UDP/53) ke
 * DNS yang sedang dipakai perangkat dan dua DNS publik, dengan waktu respons.
 */
final class DnsScreen extends ToolScreen {
    private static final String DEFAULT_DOMAIN = "google.com";
    private static final int DNS_TIMEOUT_MS = 2000;
    private static final String[] HEADER = {"Server", "Status", "Hasil (IPv4)", "Waktu"};

    private EditText domainInput;
    private TextView infoView;
    private LinearLayout table;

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
        status.setText("Mencari " + domain + "…");

        startSession("dns-check", session -> {
            final List<String> details = new ArrayList<>();

            // 1. Resolver sistem (yang dipakai aplikasi lain).
            long t0 = System.nanoTime();
            String sysLine;
            String sysIps;
            try {
                InetAddress[] found = InetAddress.getAllByName(domain);
                double ms = (System.nanoTime() - t0) / 1e6;
                List<String> ips = new ArrayList<>();
                for (InetAddress a : found) {
                    ips.add(a.getHostAddress());
                }
                sysIps = joinWith(", ", ips);
                sysLine = String.format(Locale.US, "Resolver sistem: %d alamat dalam %.0f ms", ips.size(), ms);
            } catch (UnknownHostException e) {
                sysIps = "-";
                sysLine = "Resolver sistem gagal: " + NetProbe.messageFor(e);
            }
            details.add(sysLine);
            details.add("Alamat: " + sysIps);
            final String sysFinal = sysLine;
            post(session, () -> status.setText(sysFinal));

            // 2. Query langsung ke tiap server DNS.
            List<String[]> rows = new ArrayList<>();
            int okCount = 0;
            for (Map.Entry<String, String> entry : servers.entrySet()) {
                if (!session.active) {
                    break;
                }
                String server = entry.getKey();
                String label = entry.getValue();
                DnsAnswer answer = queryA(server, domain);
                String result;
                String ips;
                String time;
                if (answer.error != null) {
                    result = answer.error;
                    ips = "-";
                    time = "-";
                } else {
                    result = "OK";
                    ips = answer.ips.isEmpty() ? "(kosong)" : joinWith(", ", answer.ips);
                    time = String.format(Locale.US, "%.0f ms", answer.millis);
                    okCount++;
                }
                rows.add(new String[]{server + "\n" + label, result, ips, time});
                details.add(server + " (" + label + "): " + result + " · " + ips + " · " + time);
                final List<String[]> snapshot = new ArrayList<>(rows);
                post(session, () -> renderTable(table, HEADER, snapshot));
            }
            final String summary = domain + ": " + sysIps.split(",")[0].trim()
                    + " · " + okCount + "/" + servers.size() + " DNS menjawab";
            final String detailText = joinWith("\n", details);
            post(session, () -> {
                saveHistory("Cek DNS & domain", summary, detailText);
                status.setText("Selesai: " + summary);
            });
        });
    }

    /** Hasil satu query A: daftar IPv4 dan waktu, atau pesan error. */
    private static final class DnsAnswer {
        final List<String> ips = new ArrayList<>();
        double millis;
        String error;
    }

    /** Mengirim query A ke server:53 lewat UDP lalu membaca jawabannya. */
    static DnsAnswer queryA(String server, String domain) {
        DnsAnswer answer = new DnsAnswer();
        int id = new Random().nextInt(0xFFFF);
        byte[] query = buildQuery(id, domain);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(DNS_TIMEOUT_MS);
            InetAddress address = InetAddress.getByName(server);
            long start = System.nanoTime();
            socket.send(new DatagramPacket(query, query.length, address, 53));
            byte[] buf = new byte[1500];
            DatagramPacket reply = new DatagramPacket(buf, buf.length);
            socket.receive(reply);
            answer.millis = (System.nanoTime() - start) / 1e6;
            parseResponse(buf, reply.getLength(), id, answer);
        } catch (java.net.SocketTimeoutException e) {
            answer.error = "Tidak menjawab";
        } catch (IOException e) {
            answer.error = "Gagal: " + NetProbe.messageFor(e);
        }
        return answer;
    }

    static byte[] buildQuery(int id, String domain) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.write((id >> 8) & 0xFF);
        out.write(id & 0xFF);
        out.write(0x01); // flags: recursion desired
        out.write(0x00);
        out.write(0x00); // QDCOUNT = 1
        out.write(0x01);
        for (int i = 0; i < 6; i++) {
            out.write(0x00); // ANCOUNT, NSCOUNT, ARCOUNT
        }
        for (String label : domain.split("\\.")) {
            byte[] bytes = label.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            out.write(bytes.length);
            out.write(bytes, 0, bytes.length);
        }
        out.write(0x00);
        out.write(0x00); // QTYPE = A
        out.write(0x01);
        out.write(0x00); // QCLASS = IN
        out.write(0x01);
        return out.toByteArray();
    }

    static void parseResponse(byte[] b, int len, int id, DnsAnswer answer) {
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
        for (int i = 0; i < qd; i++) {
            pos = skipName(b, pos);
            pos += 4;
        }
        for (int i = 0; i < an && pos < len; i++) {
            pos = skipName(b, pos);
            if (pos + 10 > len) {
                break;
            }
            int type = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
            int rdlen = ((b[pos + 8] & 0xFF) << 8) | (b[pos + 9] & 0xFF);
            pos += 10;
            if (type == 1 && rdlen == 4 && pos + 4 <= len) {
                answer.ips.add((b[pos] & 0xFF) + "." + (b[pos + 1] & 0xFF) + "."
                        + (b[pos + 2] & 0xFF) + "." + (b[pos + 3] & 0xFF));
            }
            pos += rdlen;
        }
        if (answer.ips.isEmpty()) {
            answer.error = "Tidak ada IPv4 (mungkin hanya IPv6)";
        }
    }

    /** Melewati nama DNS, termasuk bentuk pointer kompresi. Mengembalikan posisi setelahnya. */
    private static int skipName(byte[] b, int pos) {
        while (pos < b.length) {
            int len = b[pos] & 0xFF;
            if (len == 0) {
                return pos + 1;
            }
            if ((len & 0xC0) == 0xC0) {
                return pos + 2;
            }
            pos += len + 1;
        }
        return pos;
    }
}
