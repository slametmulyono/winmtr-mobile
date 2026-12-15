package com.example.winmtr;

import android.graphics.Color;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.io.IOException;
import java.net.Inet4Address;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Traceroute berbasis TCP (gaya WinMTR). Jalur dan statistik per hop. */
final class TracerouteScreen extends ToolScreen {
    private static final int PORT = 443;
    private static final int MAX_TTL = 24;
    private static final int TIMEOUT_MS = 850;

    private final List<NetProbe.RttStats> hops = new ArrayList<>();
    private EditText hostInput;
    private LinearLayout table;

    TracerouteScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Traceroute (TCP)";
    }

    @Override
    protected void build() {
        hostInput = input("Hostname atau alamat IPv4", "1.1.1.1",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addStartStop("Mulai", this::start, "Pemantauan dihentikan.");
        content.addView(text("Android tanpa root tidak dapat menampilkan IP router tiap hop. "
                + "* berarti tidak ada respons TCP sebelum timeout.", 12, Color.DKGRAY));
        table = table();
        content.addView(table);
        renderHops();
    }

    private void start() {
        String host = hostInput.getText().toString().trim();
        if (host.isEmpty()) {
            hostInput.setError("Masukkan hostname atau alamat IPv4");
            return;
        }
        hops.clear();
        renderHops();
        status.setText("Mencari alamat " + host + "…");

        startSession("traceroute", session -> {
            Inet4Address target = NetProbe.resolveIpv4(host);
            post(session, () -> status.setText("Memantau " + host + " ("
                    + target.getHostAddress() + ") melalui TCP/" + PORT));

            while (session.active) {
                long cycleStart = System.currentTimeMillis();
                for (int ttl = 1; ttl <= MAX_TTL && session.active; ttl++) {
                    NetProbe.ProbeResult result = NetProbe.traceProbe(target, ttl, PORT, TIMEOUT_MS);
                    if (!session.active) {
                        break;
                    }
                    if (result.error != null) {
                        throw new IOException(result.error);
                    }
                    final int hop = ttl;
                    post(session, () -> recordHop(hop, result));
                    if (result.destinationReached) {
                        break;
                    }
                }
                long remaining = 1000 - (System.currentTimeMillis() - cycleStart);
                if (session.active && remaining > 0) {
                    Thread.sleep(remaining);
                }
            }
        });
    }

    private void recordHop(int ttl, NetProbe.ProbeResult result) {
        while (hops.size() < ttl) {
            hops.add(new NetProbe.RttStats());
        }
        hops.get(ttl - 1).record(result.responded ? result.millis : -1);
        renderHops();
    }

    private void renderHops() {
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < hops.size(); i++) {
            NetProbe.RttStats stats = hops.get(i);
            rows.add(new String[]{
                    String.valueOf(i + 1),
                    String.format(Locale.US, "%.0f%%", stats.lossPercent()),
                    String.valueOf(stats.sent),
                    ms(stats.last),
                    ms(stats.avg())
            });
        }
        renderTable(table, new String[]{"TTL", "Loss", "Kirim", "Terakhir", "Rata-rata"}, rows);
    }
}
