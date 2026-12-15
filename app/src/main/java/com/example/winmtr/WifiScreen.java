package com.example.winmtr;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.net.DhcpInfo;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Info koneksi Wi-Fi, hasil pindai, dan ringkasan penggunaan channel. */
final class WifiScreen extends ToolScreen {
    private final WifiManager wifi;
    private TextView connView;
    private TextView summaryView;
    private LinearLayout table;
    private boolean scanRequested;

    private final BroadcastReceiver scanReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (scanRequested) {
                scanRequested = false;
                status.setText("Pindai selesai.");
                showScanResults();
            }
        }
    };

    WifiScreen(MainActivity activity) {
        super(activity);
        wifi = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    @Override
    protected String title() {
        return "Wi-Fi & channel";
    }

    @Override
    protected void build() {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            content.addView(text("Android mewajibkan izin lokasi untuk membaca SSID dan hasil pindai Wi-Fi.",
                    13, Color.DKGRAY));
            content.addView(button("Izinkan lokasi",
                    v -> askPermissions(Manifest.permission.ACCESS_FINE_LOCATION)));
        }
        content.addView(button("Pindai ulang", v -> scan()));
        connView = text("", 13, Color.BLACK);
        content.addView(connView);
        summaryView = text("", 13, Color.rgb(35, 48, 62));
        content.addView(summaryView);
        table = table();
        content.addView(table);

        showConnection();
        showScanResults();
    }

    @Override
    protected void onShow() {
        IntentFilter filter = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(scanReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            activity.registerReceiver(scanReceiver, filter);
        }
    }

    @Override
    protected void onHide() {
        super.onHide();
        try {
            activity.unregisterReceiver(scanReceiver);
        } catch (IllegalArgumentException ignored) {
            // Receiver belum terdaftar.
        }
    }

    private void scan() {
        if (!wifi.isWifiEnabled()) {
            status.setText("Wi-Fi nonaktif.");
            return;
        }
        boolean started;
        try {
            started = wifi.startScan();
        } catch (SecurityException e) {
            started = false;
        }
        if (!started) {
            status.setText("Sistem membatasi pemindaian; menampilkan hasil terakhir.");
            showScanResults();
            return;
        }
        scanRequested = true;
        status.setText("Memindai…");
    }

    private void showConnection() {
        if (!wifi.isWifiEnabled()) {
            connView.setText("Wi-Fi nonaktif.");
            return;
        }
        WifiInfo info = wifi.getConnectionInfo();
        DhcpInfo dhcp = wifi.getDhcpInfo();

        String ssid = info == null ? null : info.getSSID();
        if (ssid == null || "<unknown ssid>".equals(ssid)) {
            ssid = "(tidak diketahui; aktifkan lokasi)";
        } else {
            ssid = ssid.replace("\"", "");
        }
        String bssid = info == null || info.getBSSID() == null ? "-" : info.getBSSID();
        int freq = info == null ? -1 : info.getFrequency();
        int channel = channelFor(freq);
        int rssi = info == null ? 0 : info.getRssi();
        int linkSpeed = info == null ? -1 : info.getLinkSpeed();
        String ip = dhcp == null || dhcp.ipAddress == 0 ? "-" : NetProbe.formatIp(dhcp.ipAddress);

        connView.setText(String.format(Locale.US,
                "Tersambung ke: %s\nBSSID: %s\nIP: %s\n"
                        + "Sinyal: %d dBm · Kecepatan link: %s\nBand: %s · Channel: %s",
                ssid, bssid, ip, rssi,
                linkSpeed < 0 ? "-" : linkSpeed + " Mbps",
                bandFor(freq), channel < 0 ? "-" : String.valueOf(channel)));
    }

    private void showScanResults() {
        List<ScanResult> results = new ArrayList<>();
        try {
            List<ScanResult> raw = wifi.getScanResults();
            if (raw != null) {
                results.addAll(raw);
            }
        } catch (SecurityException ignored) {
            // Izin lokasi belum diberikan; daftar tetap kosong.
        }
        Collections.sort(results, new Comparator<ScanResult>() {
            @Override
            public int compare(ScanResult a, ScanResult b) {
                if (a.frequency != b.frequency) {
                    return Integer.compare(a.frequency, b.frequency);
                }
                return Integer.compare(b.level, a.level);
            }
        });

        List<String[]> rows = new ArrayList<>();
        for (ScanResult r : results) {
            String name = r.SSID == null || r.SSID.isEmpty() ? "(tersembunyi)" : r.SSID;
            int channel = channelFor(r.frequency);
            rows.add(new String[]{
                    name,
                    channel < 0 ? "-" : String.valueOf(channel),
                    bandFor(r.frequency),
                    widthLabel(r.channelWidth),
                    String.valueOf(r.level)
            });
        }
        summaryView.setText(channelSummary(results));
        renderTable(table, new String[]{"SSID", "Ch", "Band", "Lebar MHz", "dBm"}, rows);
    }

    /** Ringkasan channel: saran 2.4 GHz (1/6/11) dan jumlah AP per channel 5 GHz. */
    static String channelSummary(List<ScanResult> results) {
        int[] candidates = {1, 6, 11};
        int best = -1;
        int bestScore = Integer.MAX_VALUE;
        Map<Integer, Integer> five = new TreeMap<>();
        int count24 = 0;

        for (ScanResult r : results) {
            int ch = channelFor(r.frequency);
            if (ch <= 0) {
                continue;
            }
            if (ch <= 14) {
                count24++;
            } else if (ch >= 36 && ch <= 177) {
                Integer n = five.get(ch);
                five.put(ch, n == null ? 1 : n + 1);
            }
        }

        StringBuilder sb = new StringBuilder();
        if (count24 == 0) {
            sb.append("2.4 GHz: tidak ada AP terdeteksi");
        } else {
            for (int c : candidates) {
                int score = 0;
                for (ScanResult r : results) {
                    int ch = channelFor(r.frequency);
                    if (ch >= 1 && ch <= 14 && Math.abs(ch - c) < 5) {
                        score++;
                    }
                }
                if (score < bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            sb.append("2.4 GHz: saran channel ").append(best)
                    .append(" (AP tumpang tindih: ").append(bestScore).append(")");
        }

        sb.append("\n5 GHz: ");
        if (five.isEmpty()) {
            sb.append("tidak ada AP terdeteksi");
        } else {
            int shown = 0;
            for (Map.Entry<Integer, Integer> e : five.entrySet()) {
                if (shown++ > 0) {
                    sb.append(", ");
                }
                sb.append("ch").append(e.getKey()).append(":").append(e.getValue());
                if (shown >= 8) {
                    break;
                }
            }
        }
        return sb.toString();
    }

    /** Nomor channel dari frekuensi (MHz); -1 jika tidak dikenal. */
    static int channelFor(int freq) {
        if (freq == 2484) {
            return 14;
        }
        if (freq >= 2412 && freq <= 2472) {
            return (freq - 2407) / 5;
        }
        if (freq >= 5150 && freq <= 5895) {
            return (freq - 5000) / 5;
        }
        if (freq >= 5955 && freq <= 7115) {
            return (freq - 5950) / 5;
        }
        return -1;
    }

    static String bandFor(int freq) {
        if (freq >= 2400 && freq < 2500) {
            return "2.4 GHz";
        }
        if (freq >= 5000 && freq < 5900) {
            return "5 GHz";
        }
        if (freq >= 5925 && freq < 7125) {
            return "6 GHz";
        }
        return "-";
    }

    static String widthLabel(int width) {
        if (width == ScanResult.CHANNEL_WIDTH_20MHZ) {
            return "20";
        }
        if (width == ScanResult.CHANNEL_WIDTH_40MHZ) {
            return "40";
        }
        if (width == ScanResult.CHANNEL_WIDTH_80MHZ) {
            return "80";
        }
        if (width == ScanResult.CHANNEL_WIDTH_160MHZ) {
            return "160";
        }
        return "-";
    }
}
