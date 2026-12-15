package com.example.winmtr;

import android.content.Context;
import android.graphics.Color;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pindai subnet /24 Wi-Fi. Perangkat dianggap ada jika ada respons TCP (terbuka
 * atau ditolak) pada salah satu port umum. Tidak memakai ICMP.
 */
final class LanScanScreen extends ToolScreen {
    private static final int[] PROBE_PORTS = {80, 443, 22, 445, 5555, 62078};
    private static final int PROBE_TIMEOUT_MS = 300;
    private static final int NB_TIMEOUT_MS = 700;
    private static final int SSDP_TIMEOUT_MS = 800;
    private static final int THREADS = 32;
    private static final String[] HEADER = {"IP", "Nama", "MAC"};

    private TextView netInfo;
    private LinearLayout table;
    private String gatewayIp = "";
    private String selfIp = "";

    LanScanScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Perangkat";
    }

    @Override
    protected void build() {
        LinearLayout info = card();
        netInfo = text("Tekan Mulai untuk memindai subnet Wi-Fi (/24).", 14, MUTED);
        info.addView(netInfo);
        addStartStop("Mulai pindai", this::start, "Pemindaian dihentikan.");
        table = table();
        card().addView(table);
        renderDevices(new ArrayList<String[]>());
    }

    /** Daftar perangkat sebagai baris kartu, dengan label Gateway dan Saya. */
    private void renderDevices(List<String[]> devices) {
        table.removeAllViews();
        if (devices.isEmpty()) {
            table.addView(text("Belum ada perangkat ditemukan.", 14, MUTED));
            return;
        }
        for (String[] d : devices) {
            LinearLayout r = row();
            r.setPadding(0, dp(8), 0, dp(8));
            LinearLayout names = new LinearLayout(activity);
            names.setOrientation(LinearLayout.VERTICAL);
            TextView name = text(d[1].equals("-") ? "Perangkat" : d[1], 15, TEXT);
            name.setTypeface(null, android.graphics.Typeface.BOLD);
            names.addView(name);
            List<String> sub = new ArrayList<>();
            sub.add(d[0]);
            if (d.length > 3 && !d[3].equals("-")) {
                sub.add("Merek: " + d[3]);
            }
            if (!d[2].equals("-")) {
                sub.add(d[2]);
            }
            names.addView(text(joinParts(sub), 12, MUTED));
            r.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (d[0].equals(gatewayIp)) {
                r.addView(tag("Gateway", PRIMARY, Color.rgb(226, 236, 255)));
            } else if (d[0].equals(selfIp)) {
                r.addView(tag("Saya", GOOD, Color.rgb(222, 245, 232)));
            }
            table.addView(r);
        }
    }

    private TextView tag(String label, int textColor, int background) {
        TextView t = text(label, 12, textColor);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        t.setBackground(rounded(background, 12));
        return t;
    }

    private void start() {
        WifiManager wifi = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        DhcpInfo dhcp = wifi.getDhcpInfo();
        if (dhcp == null || dhcp.ipAddress == 0) {
            status.setText("Tidak terhubung ke Wi-Fi (alamat IP tidak ditemukan).");
            return;
        }
        byte[] own = toBytes(dhcp.ipAddress);
        final byte[] prefix = {own[0], own[1], own[2]};
        final int self = own[3] & 0xFF;
        final Map<String, String> arp = readArp();
        final String dnsServer = dhcp.dns1 == 0 ? null : NetProbe.formatIp(dhcp.dns1);
        final String ownName = android.os.Build.MODEL;
        final String ownBrand = capitalize(android.os.Build.MANUFACTURER);

        selfIp = NetProbe.formatIp(dhcp.ipAddress);
        gatewayIp = dhcp.gateway == 0 ? "" : NetProbe.formatIp(dhcp.gateway);
        netInfo.setText(String.format("Subnet: %d.%d.%d.0/24 · Anda: %s",
                prefix[0] & 0xFF, prefix[1] & 0xFF, prefix[2] & 0xFF, selfIp));
        renderDevices(new ArrayList<String[]>());
        status.setText("Memindai…");

        startSession("lan-scan", session -> {
            List<String[]> found = Collections.synchronizedList(new ArrayList<String[]>());
            AtomicInteger done = new AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            session.stopHook = pool::shutdownNow;

            List<Future<?>> futures = new ArrayList<>();
            for (int x = 1; x <= 254; x++) {
                if (x == self) {
                    continue;
                }
                final byte[] address = {prefix[0], prefix[1], prefix[2], (byte) x};
                futures.add(pool.submit(() -> {
                    if (session.active) {
                        String[] hit = probeHost(address, arp, dnsServer);
                        if (hit != null) {
                            found.add(hit);
                        }
                    }
                    int n = done.incrementAndGet();
                    if (n % 16 == 0) {
                        post(session, () -> status.setText("Memindai… " + n + "/253"));
                    }
                }));
            }
            pool.shutdown();
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException ignored) {
                    // Satu host gagal tidak menghentikan pemindaian.
                }
            }

            List<String[]> rows = new ArrayList<>(found);
            // Perangkat sendiri tidak dipindai, jadi ditambahkan manual agar tag "Saya" muncul.
            rows.add(new String[]{selfIpFinal(prefix, self), ownName, "-", ownBrand});
            Collections.sort(rows, (a, b) -> Integer.compare(lastOctet(a[0]), lastOctet(b[0])));
            StringBuilder detailBuilder = new StringBuilder();
            for (String[] d : rows) {
                detailBuilder.append(d[0]).append("  ").append(d[1]).append("  ").append(d[2]).append('\n');
            }
            final String detailText = detailBuilder.length() == 0
                    ? "Tidak ada perangkat" : detailBuilder.toString().trim();
            post(session, () -> {
                renderDevices(rows);
                status.setText("Ditemukan " + rows.size() + " perangkat.");
                saveHistory("Pindai perangkat", netInfo.getText() + " · " + rows.size() + " perangkat",
                        detailText);
            });
        });
    }

    private static String selfIpFinal(byte[] prefix, int self) {
        return (prefix[0] & 0xFF) + "." + (prefix[1] & 0xFF) + "." + (prefix[2] & 0xFF) + "." + self;
    }

    /**
     * Mengembalikan {ip, nama, mac} jika host merespons, atau null.
     * Nama dicari dari PTR di DNS router, lalu dari NetBIOS (PC Windows).
     */
    private static String[] probeHost(byte[] address, Map<String, String> arp, String dnsServer) {
        try {
            InetAddress host = InetAddress.getByAddress(address);
            boolean alive = false;
            for (int port : PROBE_PORTS) {
                if (isAlive(host, port)) {
                    alive = true;
                    break;
                }
            }
            if (!alive) {
                return null;
            }
            String ip = host.getHostAddress();
            String name = null;
            if (dnsServer != null) {
                DnsScreen.DnsAnswer ptr = DnsScreen.query(dnsServer, DnsScreen.reverse(ip) + ".in-addr.arpa", 12);
                if (ptr.error == null && !ptr.names.isEmpty()) {
                    name = stripLan(ptr.names.get(0));
                }
            }
            if (name == null) {
                name = netbiosName(ip);
            }
            if (name == null) {
                name = "-";
            }
            String mac = arp.containsKey(ip) ? arp.get(ip) : "-";
            String brand = ssdpBrand(ip);
            return new String[]{ip, name, mac, brand == null ? "-" : brand};
        } catch (IOException e) {
            return null;
        }
    }

    /** Nama NetBIOS (NBSTAT) dari PC Windows atau perangkat Samba. Null jika tidak menjawab. */
    static String netbiosName(String ip) {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(NB_TIMEOUT_MS);
            byte[] q = new byte[50];
            q[0] = 0x13;
            q[1] = 0x37;
            q[5] = 0x01; // QDCOUNT = 1
            int p = 12;
            q[p++] = 0x20; // panjang label terenkode = 32
            byte[] raw = new byte[16];
            raw[0] = '*'; // nama wildcard
            for (byte rb : raw) {
                q[p++] = (byte) ('A' + ((rb >> 4) & 0x0F));
                q[p++] = (byte) ('A' + (rb & 0x0F));
            }
            q[p++] = 0x00; // akhir nama
            q[p++] = 0x00; // TYPE = 0x0021 (NBSTAT)
            q[p++] = 0x21;
            q[p++] = 0x00; // CLASS = IN (0x0001)
            q[p] = 0x01;   // p = 49, panjang paket 50
            socket.send(new DatagramPacket(q, q.length, InetAddress.getByName(ip), 137));

            byte[] buf = new byte[1024];
            DatagramPacket reply = new DatagramPacket(buf, buf.length);
            socket.receive(reply);
            int len = reply.getLength();
            int[] next = new int[1];
            DnsScreen.readName(buf, 12, next);
            int pos = next[0] + 4; // melewati pertanyaan
            DnsScreen.readName(buf, pos, next);
            pos = next[0] + 10; // melewati nama, type, class, ttl, rdlength
            if (pos >= len) {
                return null;
            }
            int count = buf[pos] & 0xFF;
            for (int i = 0; i < count; i++) {
                int off = pos + 1 + 18 * i;
                if (off + 18 > len) {
                    break;
                }
                int suffix = buf[off + 15] & 0xFF;
                if (suffix == 0x00) { // nama workstation unik
                    String name = new String(buf, off, 15, java.nio.charset.StandardCharsets.US_ASCII).trim();
                    if (!name.isEmpty()) {
                        return name;
                    }
                }
            }
            return null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static boolean isAlive(InetAddress host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), PROBE_TIMEOUT_MS);
            return true;
        } catch (ConnectException e) {
            return NetProbe.isRefused(e);
        } catch (IOException e) {
            return false;
        }
    }

    /** Membaca tabel ARP. Android 10+ sering membatasi isinya, jadi bisa kosong. */
    private static Map<String, String> readArp() {
        Map<String, String> map = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/net/arp"))) {
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null) {
                String[] cols = line.trim().split("\\s+");
                if (cols.length >= 4 && !"00:00:00:00:00:00".equals(cols[3])) {
                    map.put(cols[0], cols[3]);
                }
            }
        } catch (IOException ignored) {
            // Tabel ARP tidak tersedia; MAC ditampilkan sebagai "-".
        }
        return map;
    }

    private static byte[] toBytes(int ip) {
        return new byte[]{(byte) ip, (byte) (ip >> 8), (byte) (ip >> 16), (byte) (ip >>> 24)};
    }

    /** Membuang akhiran ".lan" dari nama yang diberikan router, misalnya "TOTOLINK.lan" menjadi "TOTOLINK". */
    static String stripLan(String name) {
        String lower = name.toLowerCase(java.util.Locale.US);
        if (lower.endsWith(".lan")) {
            return name.substring(0, name.length() - 4);
        }
        return name;
    }

    static String capitalize(String s) {
        if (s == null || s.isEmpty()) {
            return "-";
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static String joinParts(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(p);
        }
        return sb.toString();
    }

    /**
     * Merek lewat UPnP/SSDP: kirim M-SEARCH langsung ke perangkat, lalu baca manufacturer dan
     * modelName dari deskripsi XML-nya. Perangkat yang tidak menjawab SSDP (kebanyakan ponsel) mengembalikan null.
     */
    static String ssdpBrand(String ip) {
        String request = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n"
                + "MAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n";
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(SSDP_TIMEOUT_MS);
            byte[] out = request.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            socket.send(new DatagramPacket(out, out.length, InetAddress.getByName(ip), 1900));
            byte[] buf = new byte[2048];
            DatagramPacket reply = new DatagramPacket(buf, buf.length);
            socket.receive(reply);
            String text = new String(buf, 0, reply.getLength(), java.nio.charset.StandardCharsets.US_ASCII);
            String location = httpHeader(text, "LOCATION");
            if (location != null) {
                String xml = httpGetSmall(location);
                if (xml != null) {
                    String manufacturer = xmlTag(xml, "manufacturer");
                    String model = xmlTag(xml, "modelName");
                    if (manufacturer != null) {
                        return model == null ? manufacturer : manufacturer + " " + model;
                    }
                }
            }
            String server = httpHeader(text, "SERVER");
            return server == null ? null : server.trim();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String httpHeader(String text, String name) {
        for (String line : text.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
        }
        return null;
    }

    private static String xmlTag(String xml, String tag) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<" + tag + ">([^<]{1,120})</" + tag + ">").matcher(xml);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String httpGetSmall(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(SSDP_TIMEOUT_MS);
            conn.setReadTimeout(SSDP_TIMEOUT_MS);
            if (conn.getResponseCode() != 200) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while (sb.length() < 32768 && (n = in.read(buf)) > 0) {
                    sb.append(new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8));
                }
            }
            return sb.toString();
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static int lastOctet(String ip) {
        return Integer.parseInt(ip.substring(ip.lastIndexOf('.') + 1));
    }
}
