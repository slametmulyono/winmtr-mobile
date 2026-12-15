package com.example.winmtr;

import android.graphics.Color;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.IOException;
import java.net.Inet4Address;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Traceroute dengan dua mode:
 * - TCP: probe TCP per TTL (gaya WinMTR). Tidak menampilkan IP router.
 * - ICMP: "ping -t TTL" per hop. Menampilkan IP router jika perangkat mengizinkan.
 */
final class TracerouteScreen extends ToolScreen {
    private static final int PORT = 443;
    private static final int MAX_TTL = 24;
    private static final int TIMEOUT_MS = 850;
    private static final String[] HEADER = {"TTL", "Alamat", "Loss", "Kirim", "Terakhir", "Rata-rata"};

    private static final class Hop {
        final NetProbe.RttStats stats = new NetProbe.RttStats();
        String address = "-";
    }

    private final List<Hop> hops = new ArrayList<>();
    private String lastHost = "";
    private boolean lastIcmp;
    private EditText hostInput;
    private Spinner modeSpinner;
    private LinearLayout table;
    private TextView rawView;

    TracerouteScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Traceroute";
    }

    @Override
    protected void build() {
        hostInput = input("Hostname atau alamat IPv4", "1.1.1.1",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);

        modeSpinner = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item,
                new String[]{"TCP (port 443, tanpa IP router)", "ICMP (tampilkan IP router)"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(adapter);
        content.addView(modeSpinner);

        addStartStop("Mulai", this::start, "Pemantauan dihentikan.");
        content.addView(text("Mode TCP: * berarti tidak ada respons TCP sebelum timeout. "
                + "Mode ICMP: alamat router tampil jika perangkat mengizinkan ping ICMP.", 12, Color.DKGRAY));
        table = table();
        content.addView(table);
        rawView = text("", 11, Color.DKGRAY);
        rawView.setTypeface(android.graphics.Typeface.MONOSPACE);
        content.addView(rawView);
        renderHops();
    }

    private void start() {
        String host = hostInput.getText().toString().trim();
        if (host.isEmpty()) {
            hostInput.setError("Masukkan hostname atau alamat IPv4");
            return;
        }
        final boolean icmp = modeSpinner.getSelectedItemPosition() == 1;
        lastHost = host;
        lastIcmp = icmp;
        hops.clear();
        rawView.setText("");
        renderHops();
        status.setText("Mencari alamat " + host + "…");

        if (icmp) {
            startSession("traceroute-icmp", session -> runIcmp(session, host));
        } else {
            startSession("traceroute-tcp", session -> runTcp(session, host));
        }
    }

    private void runTcp(Session session, String host) throws Exception {
        Inet4Address target = NetProbe.resolveIpv4(host);
        post(session, () -> status.setText("Memantau " + host + " (" + target.getHostAddress()
                + ") melalui TCP/" + PORT));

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
                post(session, () -> recordHop(hop, result.responded ? result.millis : -1, null, null));
                if (result.destinationReached) {
                    break;
                }
            }
            sleepRest(session, cycleStart);
        }
    }

    private void runIcmp(Session session, String host) throws Exception {
        post(session, () -> status.setText("Memantau " + host + " dengan ICMP…"));

        while (session.active) {
            long cycleStart = System.currentTimeMillis();
            for (int ttl = 1; ttl <= MAX_TTL && session.active; ttl++) {
                NetProbe.IcmpHop hop = NetProbe.icmpTraceProbe(host, ttl);
                if (!session.active) {
                    break;
                }
                final int index = ttl;
                post(session, () -> recordHop(index, hop.rttMs, hop.address, hop.raw));
                if (hop.reached) {
                    break;
                }
            }
            sleepRest(session, cycleStart);
        }
    }

    private static void sleepRest(Session session, long cycleStart) throws InterruptedException {
        long remaining = 1000 - (System.currentTimeMillis() - cycleStart);
        if (session.active && remaining > 0) {
            Thread.sleep(remaining);
        }
    }

    /** rtt negatif berarti tidak ada respons. address/raw null untuk mode TCP. */
    private void recordHop(int ttl, double rtt, String address, String raw) {
        while (hops.size() < ttl) {
            hops.add(new Hop());
        }
        Hop hop = hops.get(ttl - 1);
        hop.stats.record(rtt);
        if (address != null) {
            hop.address = address;
        }
        if (raw != null) {
            rawView.setText("Output mentah TTL " + ttl + ":\n" + raw);
        }
        renderHops();
    }

    @Override
    protected void stopByUser(String message) {
        if (!hops.isEmpty()) {
            StringBuilder details = new StringBuilder();
            String last = "-";
            for (int i = 0; i < hops.size(); i++) {
                Hop hop = hops.get(i);
                details.append(String.format(Locale.US, "TTL %d  %s  loss %.0f%%  rata-rata %s%n",
                        i + 1, hop.address, hop.stats.lossPercent(), ms(hop.stats.avg())));
                if (!hop.address.equals("-")) {
                    last = hop.address;
                }
            }
            saveHistory("Traceroute " + lastHost + (lastIcmp ? " (ICMP)" : " (TCP)"),
                    hops.size() + " hop · hop terakhir " + last, details.toString().trim());
        }
        super.stopByUser(message);
    }

    private void renderHops() {
        List<String[]> rows = new ArrayList<>();
        for (int i = 0; i < hops.size(); i++) {
            Hop hop = hops.get(i);
            NetProbe.RttStats stats = hop.stats;
            rows.add(new String[]{
                    String.valueOf(i + 1),
                    hop.address,
                    String.format(Locale.US, "%.0f%%", stats.lossPercent()),
                    String.valueOf(stats.sent),
                    ms(stats.last),
                    ms(stats.avg())
            });
        }
        renderTable(table, HEADER, rows);
    }
}
