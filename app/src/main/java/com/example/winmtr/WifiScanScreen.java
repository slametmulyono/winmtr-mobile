package com.example.winmtr;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Tab Scan: daftar jaringan Wi-Fi di sekitar dan kepadatan channel. */
final class WifiScanScreen extends ToolScreen {
    private static final int[] DOT_COLORS = {
            Color.rgb(233, 77, 156), Color.rgb(47, 133, 230), Color.rgb(132, 84, 214),
            Color.rgb(64, 192, 170), Color.rgb(242, 153, 74), Color.rgb(120, 200, 90),
            Color.rgb(230, 90, 90), Color.rgb(90, 160, 220)
    };
    private static final int FILTER_ALL = 0;
    private static final int FILTER_24 = 1;
    private static final int FILTER_5 = 2;

    private final WifiManager wifi;
    private List<ScanResult> results = new ArrayList<>();
    private int filter = FILTER_ALL;
    private boolean scanRequested;
    private LinearLayout listCard;
    private LinearLayout healthCard;
    private TextView countView;

    private final BroadcastReceiver scanReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            boolean requested = scanRequested;
            if (scanRequested) {
                scanRequested = false;
                status.setText("Pindai selesai.");
            }
            loadResults();
            render();
            if (requested) {
                saveScan();
            }
        }
    };

    private void saveScan() {
        int with24 = 0;
        int with5 = 0;
        StringBuilder details = new StringBuilder();
        for (ScanResult r : results) {
            String band = WifiUtil.bandFor(r.frequency);
            if (band.equals("2.4 GHz")) {
                with24++;
            } else if (band.equals("5 GHz")) {
                with5++;
            }
            String name = r.SSID == null || r.SSID.isEmpty() ? "(tersembunyi)" : r.SSID;
            details.append(name).append("  ").append(r.level).append(" dBm  ch ")
                    .append(WifiUtil.channelFor(r.frequency)).append("  ").append(band).append('\n');
        }
        String summary = results.size() + " jaringan · 2.4 GHz: " + with24 + " · 5 GHz: " + with5;
        saveHistory("Scan Wi-Fi", summary, details.length() == 0 ? "Tidak ada jaringan" : details.toString().trim());
    }

    WifiScanScreen(MainActivity activity) {
        super(activity);
        wifi = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    @Override
    protected String title() {
        return "Scan Wi-Fi";
    }

    @Override
    protected void build() {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            LinearLayout card = card();
            card.addView(text("Izin lokasi diperlukan untuk melihat jaringan di sekitar.", 14, MUTED));
            card.addView(action("Izinkan lokasi", PRIMARY, Color.WHITE,
                    v -> askPermissions(Manifest.permission.ACCESS_FINE_LOCATION)));
        }

        LinearLayout top = row();
        top.setPadding(0, 0, 0, dp(12));
        top.addView(filterChip("Semua", FILTER_ALL), chipParams());
        top.addView(filterChip("2.4 GHz", FILTER_24), chipParams());
        top.addView(filterChip("5 GHz", FILTER_5), chipParams());
        content.addView(top);

        LinearLayout scanRow = row();
        scanRow.setPadding(0, 0, 0, dp(12));
        countView = text("", 13, MUTED);
        scanRow.addView(countView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        scanRow.addView(action("Pindai ulang", PRIMARY, Color.WHITE, v -> scan()),
                new LinearLayout.LayoutParams(dp(140), dp(42)));
        content.addView(scanRow);

        healthCard = card();
        listCard = card();

        loadResults();
        render();
    }

    private TextView filterChip(String label, int value) {
        TextView chip = text(label, 14, filter == value ? PRIMARY : MUTED);
        chip.setTypeface(null, Typeface.BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable bg = rounded(filter == value ? Color.rgb(226, 236, 255) : CARD, 20);
        chip.setBackground(bg);
        chip.setOnClickListener(v -> {
            filter = value;
            rebuild();
        });
        return chip;
    }

    private LinearLayout.LayoutParams chipParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, dp(8), 0);
        return params;
    }

    @Override
    protected void onShow() {
        IntentFilter filterIntent = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(scanReceiver, filterIntent, Context.RECEIVER_EXPORTED);
        } else {
            activity.registerReceiver(scanReceiver, filterIntent);
        }
        loadResults();
        render();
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
            loadResults();
            render();
            return;
        }
        scanRequested = true;
        status.setText("Memindai…");
    }

    private void loadResults() {
        results = new ArrayList<>();
        try {
            List<ScanResult> raw = wifi.getScanResults();
            if (raw != null) {
                results.addAll(raw);
            }
        } catch (SecurityException ignored) {
            // Izin lokasi belum ada; daftar tetap kosong.
        }
        Collections.sort(results, new Comparator<ScanResult>() {
            @Override
            public int compare(ScanResult a, ScanResult b) {
                return Integer.compare(b.level, a.level);
            }
        });
    }

    private boolean matchesFilter(ScanResult r) {
        if (filter == FILTER_ALL) {
            return true;
        }
        String band = WifiUtil.bandFor(r.frequency);
        return filter == FILTER_24 ? band.equals("2.4 GHz") : band.equals("5 GHz");
    }

    private void render() {
        if (listCard == null) {
            return;
        }
        List<ScanResult> shown = new ArrayList<>();
        for (ScanResult r : results) {
            if (matchesFilter(r)) {
                shown.add(r);
            }
        }
        countView.setText(shown.size() + " jaringan terlihat");

        healthCard.removeAllViews();
        healthCard.addView(label("Kepadatan channel 2.4 GHz"));
        healthCard.addView(text(WifiUtil.channelSummary(results), 12, MUTED));
        for (int ch = 1; ch <= 13; ch++) {
            int count = 0;
            for (ScanResult r : results) {
                if (WifiUtil.channelFor(r.frequency) == ch) {
                    count++;
                }
            }
            if (filter == FILTER_5) {
                break;
            }
            healthCard.addView(channelBar(ch, count));
        }

        listCard.removeAllViews();
        listCard.addView(label("Jaringan"));
        if (shown.isEmpty()) {
            listCard.addView(text("Belum ada hasil. Tekan Pindai ulang.", 14, MUTED));
        }
        for (ScanResult r : shown) {
            listCard.addView(networkRow(r));
        }
    }

    private View channelBar(int channel, int count) {
        LinearLayout r = row();
        r.setPadding(0, dp(3), 0, dp(3));
        TextView ch = text("Ch " + channel, 12, MUTED);
        r.addView(ch, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT));
        View bar = new View(activity);
        bar.setBackground(rounded(count >= 3 ? BAD : count == 2 ? WARN : GOOD, 4));
        r.addView(bar, new LinearLayout.LayoutParams(Math.max(dp(4), dp(18) * count), dp(8)));
        TextView n = text(String.valueOf(count), 12, MUTED);
        n.setPadding(dp(8), 0, 0, 0);
        r.addView(n);
        return r;
    }

    private LinearLayout networkRow(ScanResult r) {
        LinearLayout row = row();
        row.setPadding(0, dp(8), 0, dp(8));

        View dot = new View(activity);
        dot.setBackground(rounded(DOT_COLORS[Math.abs(hash(r)) % DOT_COLORS.length], 10));
        row.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));

        LinearLayout names = new LinearLayout(activity);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(12), 0, 0, 0);
        String name = r.SSID == null || r.SSID.isEmpty() ? "(tersembunyi)" : r.SSID;
        TextView title = text(name, 16, TEXT);
        title.setTypeface(null, Typeface.BOLD);
        names.addView(title);
        int channel = WifiUtil.channelFor(r.frequency);
        names.addView(text("Ch " + (channel < 0 ? "-" : channel) + " · "
                + WifiUtil.bandFor(r.frequency) + " · " + WifiUtil.widthLabel(r.channelWidth) + " MHz",
                12, MUTED));
        row.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        boolean weak = r.level <= -100;
        TextView level = text(weak ? "Tidak ada sinyal" : r.level + " dBm", 14,
                weak ? MUTED : WifiUtil.signalColor(r.level));
        level.setTypeface(null, Typeface.BOLD);
        row.addView(level);
        return row;
    }

    private static int hash(ScanResult r) {
        String key = r.SSID == null ? r.BSSID : r.SSID;
        return key == null ? 0 : key.hashCode();
    }
}
