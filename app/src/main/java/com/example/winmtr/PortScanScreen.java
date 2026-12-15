package com.example.winmtr;

import android.content.Context;
import android.graphics.Color;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/** Pindai port TCP pada satu host: port umum atau rentang 1–1024. */
final class PortScanScreen extends ToolScreen {
    private static final int[] COMMON_PORTS = {
            21, 22, 23, 25, 53, 80, 110, 139, 143, 443, 445, 548,
            554, 631, 3389, 5000, 5555, 8000, 8080, 8443, 9100, 62078
    };
    private static final int TIMEOUT_MS = 500;
    private static final int THREADS = 64;
    private static final String[] HEADER = {"Port", "Layanan", "Status"};

    private EditText hostInput;
    private Spinner modeSpinner;
    private LinearLayout table;

    PortScanScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Port scan";
    }

    @Override
    protected void build() {
        hostInput = input("IP atau hostname tujuan", defaultHost(), InputType.TYPE_CLASS_TEXT);

        modeSpinner = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item,
                new String[]{"Port umum (" + COMMON_PORTS.length + " port)", "Rentang 1–1024"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(adapter);
        content.addView(modeSpinner);

        addStartStop("Pindai port", this::start, "Pemindaian dihentikan.");
        table = table();
        content.addView(table);
        renderTable(table, HEADER, new ArrayList<String[]>());
    }

    private String defaultHost() {
        WifiManager wifi = (WifiManager) activity.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        DhcpInfo dhcp = wifi == null ? null : wifi.getDhcpInfo();
        if (dhcp != null && dhcp.gateway != 0) {
            return NetProbe.formatIp(dhcp.gateway);
        }
        return "192.168.1.1";
    }

    private void start() {
        String host = hostInput.getText().toString().trim();
        if (host.isEmpty()) {
            hostInput.setError("Masukkan IP atau hostname");
            return;
        }
        final int[] ports;
        if (modeSpinner.getSelectedItemPosition() == 1) {
            ports = new int[1024];
            for (int i = 0; i < ports.length; i++) {
                ports[i] = i + 1;
            }
        } else {
            ports = COMMON_PORTS;
        }
        renderTable(table, HEADER, new ArrayList<String[]>());
        status.setText("Memeriksa " + host + "…");

        startSession("port-scan", session -> {
            InetAddress target = InetAddress.getByName(host);
            List<Integer> open = Collections.synchronizedList(new ArrayList<Integer>());
            AtomicInteger closed = new AtomicInteger();
            AtomicInteger filtered = new AtomicInteger();
            AtomicInteger done = new AtomicInteger();

            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            session.stopHook = pool::shutdownNow;

            List<Future<?>> futures = new ArrayList<>();
            for (int port : ports) {
                futures.add(pool.submit(() -> {
                    if (!session.active) {
                        return;
                    }
                    int result = checkPort(target, port);
                    if (result == 1) {
                        open.add(port);
                    } else if (result == 0) {
                        closed.incrementAndGet();
                    } else {
                        filtered.incrementAndGet();
                    }
                    int n = done.incrementAndGet();
                    if (n % 20 == 0 || n == ports.length) {
                        post(session, () -> status.setText("Memeriksa " + n + "/" + ports.length));
                    }
                }));
            }
            pool.shutdown();
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException ignored) {
                    // Satu port gagal tidak menghentikan pemindaian.
                }
            }

            List<Integer> sorted = new ArrayList<>(open);
            Collections.sort(sorted);
            List<String[]> rows = new ArrayList<>();
            for (int port : sorted) {
                rows.add(new String[]{String.valueOf(port), serviceName(port), "Terbuka"});
            }
            final String summary = "Terbuka: " + sorted.size()
                    + " · Tertutup: " + closed.get()
                    + " · Tidak merespons: " + filtered.get();
            StringBuilder detailBuilder = new StringBuilder();
            for (String[] row : rows) {
                detailBuilder.append(row[0]).append("  ").append(row[1]).append("  ").append(row[2]).append('\n');
            }
            final String detailText = detailBuilder.length() == 0
                    ? "Tidak ada port terbuka" : detailBuilder.toString().trim();
            final String historySummary = host + " · " + sorted.size() + " port terbuka";
            post(session, () -> {
                renderTable(table, HEADER, rows);
                status.setText(summary);
                saveHistory("Port scan", historySummary + " (" + summary + ")", detailText);
            });
        });
    }

    /** 1 = terbuka, 0 = tertutup (RST), -1 = tidak merespons. */
    private static int checkPort(InetAddress target, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(target, port), TIMEOUT_MS);
            return 1;
        } catch (ConnectException e) {
            return NetProbe.isRefused(e) ? 0 : -1;
        } catch (IOException e) {
            return -1;
        }
    }

    private static String serviceName(int port) {
        switch (port) {
            case 21: return "FTP";
            case 22: return "SSH";
            case 23: return "Telnet";
            case 25: return "SMTP";
            case 53: return "DNS";
            case 80: return "HTTP";
            case 110: return "POP3";
            case 139: return "NetBIOS";
            case 143: return "IMAP";
            case 443: return "HTTPS";
            case 445: return "SMB";
            case 548: return "AFP";
            case 554: return "RTSP";
            case 631: return "IPP (printer)";
            case 3389: return "RDP";
            case 5000: return "UPnP / layanan";
            case 5555: return "ADB";
            case 8000: return "HTTP alt";
            case 8080: return "HTTP proxy";
            case 8443: return "HTTPS alt";
            case 9100: return "Printer (raw)";
            case 62078: return "iPhone sync";
            default: return "-";
        }
    }
}
