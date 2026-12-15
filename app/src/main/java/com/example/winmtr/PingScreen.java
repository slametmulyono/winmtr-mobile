package com.example.winmtr;

import android.graphics.Color;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.IOException;
import java.net.Inet4Address;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Ping TCP (per port) atau ICMP, dengan latensi, loss, dan jitter. */
final class PingScreen extends ToolScreen {
    private static final int TIMEOUT_MS = 2000;
    private static final int LOG_LINES = 15;

    private EditText hostInput;
    private EditText portInput;
    private Spinner modeSpinner;
    private TextView summaryView;
    private TextView logView;

    private NetProbe.RttStats stats = new NetProbe.RttStats();
    private final List<String> recent = new ArrayList<>();
    private String lastTarget = "";

    PingScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Ping & jitter";
    }

    @Override
    protected void build() {
        hostInput = input("Hostname atau alamat IPv4", "1.1.1.1", InputType.TYPE_CLASS_TEXT);
        portInput = input("Port (untuk mode TCP)", "443", InputType.TYPE_CLASS_NUMBER);

        modeSpinner = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item, new String[]{"TCP (connect ke port)", "ICMP (ping)"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(adapter);
        content.addView(modeSpinner);

        addStartStop("Mulai", this::start, "Pengukuran dihentikan.");

        summaryView = text("", 13, Color.rgb(35, 48, 62));
        content.addView(summaryView);
        logView = text("", 12, Color.DKGRAY);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        content.addView(logView);
        renderPing();
    }

    private void start() {
        String host = hostInput.getText().toString().trim();
        if (host.isEmpty()) {
            hostInput.setError("Masukkan hostname atau alamat IPv4");
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portInput.getText().toString().trim());
        } catch (NumberFormatException e) {
            port = -1;
        }
        if (port < 1 || port > 65535) {
            portInput.setError("Port harus 1–65535");
            return;
        }
        final int tcpPort = port;
        final boolean icmp = modeSpinner.getSelectedItemPosition() == 1;

        stats = new NetProbe.RttStats();
        recent.clear();
        lastTarget = host + (icmp ? " (ICMP)" : " (TCP/" + tcpPort + ")");
        renderPing();
        status.setText("Memulai…");

        startSession("ping", session -> {
            Inet4Address target = NetProbe.resolveIpv4(host);
            post(session, () -> status.setText((icmp ? "ICMP" : "TCP/" + tcpPort)
                    + " ke " + host + " (" + target.getHostAddress() + ")"));

            while (session.active) {
                long cycleStart = System.currentTimeMillis();
                double rtt = -1;
                String note = "timeout";
                try {
                    rtt = icmp ? NetProbe.icmpPing(host) : NetProbe.tcpPing(target, tcpPort, TIMEOUT_MS);
                } catch (IOException e) {
                    rtt = -1;
                    note = NetProbe.messageFor(e);
                }
                final double value = rtt;
                final String message = note;
                post(session, () -> recordPing(value, message));

                long remaining = 1000 - (System.currentTimeMillis() - cycleStart);
                if (session.active && remaining > 0) {
                    Thread.sleep(remaining);
                }
            }
        });
    }

    @Override
    protected void stopByUser(String message) {
        if (stats.sent > 0) {
            String summary = lastTarget + " · kirim " + stats.sent
                    + " · loss " + String.format(Locale.US, "%.0f%%", stats.lossPercent())
                    + " · rata-rata " + ms(stats.avg()) + " · jitter " + ms(stats.jitterOrNeg());
            String details = "Kirim " + stats.sent + " · diterima " + stats.received
                    + " · loss " + String.format(Locale.US, "%.0f%%", stats.lossPercent()) + "\n"
                    + "Min " + ms(stats.minOrNeg()) + " · rata-rata " + ms(stats.avg())
                    + " · maks " + ms(stats.maxOrNeg()) + "\n"
                    + "Jitter " + ms(stats.jitterOrNeg());
            saveHistory("Ping & jitter", summary, details);
        }
        super.stopByUser(message);
    }

    private void recordPing(double rtt, String note) {
        stats.record(rtt);
        recent.add(0, "#" + stats.sent + "  " + (rtt < 0 ? note : ms(rtt)));
        while (recent.size() > LOG_LINES) {
            recent.remove(recent.size() - 1);
        }
        renderPing();
    }

    private void renderPing() {
        summaryView.setText(String.format(Locale.US,
                "Kirim %d · Diterima %d · Hilang %.0f%%\n"
                        + "Min %s · Rata-rata %s · Maks %s\n"
                        + "Jitter %s · Terakhir %s",
                stats.sent, stats.received, stats.lossPercent(),
                ms(stats.minOrNeg()), ms(stats.avg()), ms(stats.maxOrNeg()),
                ms(stats.jitterOrNeg()), ms(stats.last)));
        StringBuilder log = new StringBuilder();
        for (String line : recent) {
            log.append(line).append('\n');
        }
        logView.setText(log.toString());
    }
}
