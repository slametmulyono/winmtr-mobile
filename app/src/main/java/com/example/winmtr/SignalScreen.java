package com.example.winmtr;

import android.Manifest;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.DhcpInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Locale;

/** Tab Sinyal: info koneksi Wi-Fi dan latensi ke gateway serta internet. */
final class SignalScreen extends ToolScreen {
    private static final String INTERNET_IP = "1.1.1.1";

    private final WifiManager wifi;
    private NetProbe.RttStats gatewayStats = new NetProbe.RttStats();
    private NetProbe.RttStats internetStats = new NetProbe.RttStats();

    private TextView ssidView;
    private TextView bssidView;
    private TextView rssiView;
    private TextView bandView;
    private TextView channelView;
    private TextView speedView;
    private TextView ipView;
    private TextView gatewayView;
    private TextView gatewayPingView;
    private TextView internetPingView;
    private TextView lossView;

    SignalScreen(MainActivity activity) {
        super(activity);
        wifi = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    @Override
    protected String title() {
        return "Sinyal";
    }

    @Override
    protected void build() {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            LinearLayout card = card();
            card.addView(text("Izin lokasi diperlukan untuk membaca nama jaringan (SSID).", 14, MUTED));
            card.addView(action("Izinkan lokasi", PRIMARY, Color.WHITE,
                    v -> askPermissions(Manifest.permission.ACCESS_FINE_LOCATION)));
        }

        LinearLayout conn = card();
        conn.addView(label("Jaringan Wi-Fi"));
        ssidView = text("-", 22, TEXT);
        ssidView.setTypeface(null, Typeface.BOLD);
        conn.addView(ssidView);
        bssidView = text("-", 12, MUTED);
        conn.addView(bssidView);

        LinearLayout signal = row();
        signal.setPadding(0, dp(10), 0, dp(6));
        rssiView = text("-", 48, TEXT);
        rssiView.setTypeface(null, Typeface.BOLD);
        signal.addView(rssiView);
        TextView unit = text("dBm", 16, MUTED);
        unit.setPadding(dp(6), 0, 0, dp(8));
        signal.addView(unit);
        conn.addView(signal);

        bandView = kvValue(conn, "Band");
        channelView = kvValue(conn, "Channel");
        speedView = kvValue(conn, "Kecepatan link");
        ipView = kvValue(conn, "IP perangkat");
        gatewayView = kvValue(conn, "Gateway");

        LinearLayout latency = card();
        latency.addView(label("Latensi"));
        gatewayPingView = kvValue(latency, "Gateway (TCP)");
        internetPingView = kvValue(latency, "Internet (" + INTERNET_IP + ")");
        lossView = kvValue(latency, "Loss");

        addStartStop("Mulai pantau", this::startMonitor, "Pemantauan dihentikan.");
        refreshConnection();
        renderLatency();
    }

    @Override
    protected void onShow() {
        refreshConnection();
    }

    /** Menambahkan baris kunci/nilai dan mengembalikan TextView nilainya. */
    private TextView kvValue(LinearLayout parent, String key) {
        LinearLayout r = row();
        r.setPadding(0, dp(5), 0, dp(5));
        TextView k = text(key, 14, MUTED);
        r.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = text("-", 14, TEXT);
        v.setTypeface(null, Typeface.BOLD);
        v.setGravity(Gravity.END);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        parent.addView(r);
        return v;
    }

    private void refreshConnection() {
        if (ssidView == null) {
            return;
        }
        if (!wifi.isWifiEnabled()) {
            ssidView.setText("Wi-Fi nonaktif");
            bssidView.setText("");
            rssiView.setText("-");
            return;
        }
        WifiInfo info = wifi.getConnectionInfo();
        DhcpInfo dhcp = wifi.getDhcpInfo();

        String ssid = info == null ? null : info.getSSID();
        if (ssid == null || "<unknown ssid>".equals(ssid)) {
            ssid = "Tidak diketahui (aktifkan lokasi)";
        } else {
            ssid = ssid.replace("\"", "");
        }
        ssidView.setText(ssid);
        String bssid = info == null || info.getBSSID() == null ? "-" : info.getBSSID();
        bssidView.setText("BSSID " + bssid);

        int rssi = info == null ? -127 : info.getRssi();
        rssiView.setText(String.valueOf(rssi));
        rssiView.setTextColor(WifiUtil.signalColor(rssi));

        int freq = info == null ? -1 : info.getFrequency();
        int channel = WifiUtil.channelFor(freq);
        bandView.setText(WifiUtil.bandFor(freq));
        channelView.setText(channel < 0 ? "-" : String.valueOf(channel));
        int linkSpeed = info == null ? -1 : info.getLinkSpeed();
        speedView.setText(linkSpeed < 0 ? "-" : linkSpeed + " Mbps");
        boolean hasIp = dhcp != null && dhcp.ipAddress != 0;
        ipView.setText(hasIp ? NetProbe.formatIp(dhcp.ipAddress) : "-");
        gatewayView.setText(hasIp && dhcp.gateway != 0 ? NetProbe.formatIp(dhcp.gateway) : "-");
    }

    private void startMonitor() {
        DhcpInfo dhcp = wifi.getDhcpInfo();
        final int gateway = dhcp == null ? 0 : dhcp.gateway;
        gatewayStats = new NetProbe.RttStats();
        internetStats = new NetProbe.RttStats();
        renderLatency();
        status.setText("Memantau latensi…");

        startSession("signal-latency", session -> {
            final InetAddress gw = gateway == 0 ? null : bytesToAddress(gateway);
            final Inet4Address internet = NetProbe.resolveIpv4(INTERNET_IP);
            while (session.active) {
                long cycleStart = System.currentTimeMillis();
                double gwRtt = -1;
                if (gw != null) {
                    gwRtt = NetProbe.tcpPing(gw, 80, 1000);
                }
                double netRtt = NetProbe.tcpPing(internet, 443, 1500);
                final double g = gwRtt;
                final double n = netRtt;
                post(session, () -> {
                    if (gw != null) {
                        gatewayStats.record(g);
                    }
                    internetStats.record(n);
                    renderLatency();
                });
                long remaining = 1000 - (System.currentTimeMillis() - cycleStart);
                if (session.active && remaining > 0) {
                    Thread.sleep(remaining);
                }
            }
        });
    }

    @Override
    protected void stopByUser(String message) {
        if (internetStats.sent > 0 && ssidView != null) {
            String summary = ssidView.getText() + " · " + rssiView.getText() + " dBm · internet "
                    + ms(internetStats.avg()) + " · loss " + String.format(Locale.US, "%.0f%%", internetStats.lossPercent());
            String details = "SSID: " + ssidView.getText() + "\n"
                    + "BSSID: " + bssidView.getText() + "\n"
                    + "Sinyal: " + rssiView.getText() + " dBm · band " + bandView.getText()
                    + " · channel " + channelView.getText() + "\n"
                    + "Kecepatan link: " + speedView.getText() + "\n"
                    + "IP: " + ipView.getText() + " · gateway " + gatewayView.getText() + "\n"
                    + "Gateway: " + ms(gatewayStats.avg()) + " rata-rata\n"
                    + "Internet (" + INTERNET_IP + "): " + ms(internetStats.avg())
                    + " rata-rata, loss " + String.format(Locale.US, "%.0f%%", internetStats.lossPercent());
            saveHistory("Pantau sinyal", summary, details);
        }
        super.stopByUser(message);
    }

    private void renderLatency() {
        if (gatewayPingView == null) {
            return;
        }
        gatewayPingView.setText(ms(gatewayStats.last));
        gatewayPingView.setTextColor(latencyColor(gatewayStats.last));
        internetPingView.setText(ms(internetStats.last));
        internetPingView.setTextColor(latencyColor(internetStats.last));
        lossView.setText(String.format(Locale.US, "%.0f%% (rata-rata %s)",
                internetStats.lossPercent(), ms(internetStats.avg())));
        lossView.setTextColor(internetStats.lossPercent() > 0 ? WARN : GOOD);
    }

    private static int latencyColor(double ms) {
        if (ms < 0) {
            return BAD;
        }
        if (ms <= 50) {
            return GOOD;
        }
        if (ms <= 120) {
            return WARN;
        }
        return BAD;
    }

    private static InetAddress bytesToAddress(int ip) throws IOException {
        return InetAddress.getByAddress(new byte[]{
                (byte) ip, (byte) (ip >> 8), (byte) (ip >> 16), (byte) (ip >>> 24)});
    }
}
