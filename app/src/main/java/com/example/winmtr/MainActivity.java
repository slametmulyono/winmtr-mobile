package com.example.winmtr;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.FileDescriptor;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int CONNECT_TIMEOUT_MS = 850;
    private static final int MAX_TTL = 24;
    private static final int PORT = 443;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<HopStats> hops = new ArrayList<>();

    private EditText hostInput;
    private TextView statusView;
    private LinearLayout rowsContainer;
    private Button startButton;
    private Button stopButton;
    private volatile boolean running;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildScreen();
    }

    @Override
    protected void onDestroy() {
        running = false;
        executor.shutdownNow();
        super.onDestroy();
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));

        TextView title = new TextView(this);
        title.setText("WinMTR Mobile");
        title.setTextSize(24);
        title.setTextColor(Color.rgb(28, 42, 58));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Pemantauan rute TCP · IPv4 · port 443");
        subtitle.setTextSize(14);
        subtitle.setPadding(0, dp(2), 0, dp(12));
        root.addView(subtitle);

        hostInput = new EditText(this);
        hostInput.setSingleLine(true);
        hostInput.setHint("Hostname atau alamat IPv4");
        hostInput.setText("1.1.1.1");
        hostInput.setInputType( android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(hostInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, dp(8));
        startButton = new Button(this);
        startButton.setText("Mulai");
        stopButton = new Button(this);
        stopButton.setText("Berhenti");
        stopButton.setEnabled(false);
        actions.addView(startButton, new LinearLayout.LayoutParams(0, dp(48), 1));
        actions.addView(stopButton, new LinearLayout.LayoutParams(0, dp(48), 1));
        root.addView(actions);

        statusView = new TextView(this);
        statusView.setText("Masukkan host lalu mulai pemantauan.");
        statusView.setTextSize(13);
        statusView.setPadding(0, dp(2), 0, dp(8));
        root.addView(statusView);

        TextView limitation = new TextView(this);
        limitation.setText("Android tanpa root tidak dapat menampilkan IP router tiap hop secara andal. "
                + "Tabel menampilkan statistik respons probe TTL; * berarti tidak ada respons TCP sebelum timeout.");
        limitation.setTextSize(12);
        limitation.setTextColor(Color.DKGRAY);
        limitation.setPadding(0, 0, 0, dp(8));
        root.addView(limitation);

        HorizontalScrollView horizontal = new HorizontalScrollView(this);
        horizontal.setFillViewport(true);
        LinearLayout table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);
        table.addView(createTableRow("TTL", "Loss", "Kirim", "Terakhir", "Rata-rata", true));
        rowsContainer = table;
        horizontal.addView(table);

        ScrollView vertical = new ScrollView(this);
        vertical.addView(horizontal);
        root.addView(vertical, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        setContentView(root);
        startButton.setOnClickListener(v -> startMonitoring());
        stopButton.setOnClickListener(v -> stopMonitoring("Pemantauan dihentikan."));
    }

    private void startMonitoring() {
        String host = hostInput.getText().toString().trim();
        if (host.isEmpty()) {
            hostInput.setError("Masukkan hostname atau alamat IPv4");
            return;
        }
        running = true;
        hops.clear();
        rowsContainer.removeViews(1, Math.max(0, rowsContainer.getChildCount() - 1));
        hostInput.setEnabled(false);
        startButton.setEnabled(false);
        stopButton.setEnabled(true);
        statusView.setText("Mencari alamat " + host + "…");

        executor.execute(() -> {
            try {
                InetAddress[] addresses = InetAddress.getAllByName(host);
                Inet4Address ipv4 = null;
                for (InetAddress address : addresses) {
                    if (address instanceof Inet4Address) {
                        ipv4 = (Inet4Address) address;
                        break;
                    }
                }
                if (ipv4 == null) {
                    throw new IllegalArgumentException("Host tidak memiliki alamat IPv4.");
                }
                mainHandler.post(() -> {
                    if (running) {
                        statusView.setText(
                                "Memantau " + host + " (" + ipv4.getHostAddress() + ") melalui TCP/" + PORT);
                    }
                });
                monitorLoop(ipv4);
            } catch (Exception e) {
                mainHandler.post(() -> stopMonitoring("Kesalahan: " + messageFor(e)));
            }
        });
    }

    private void monitorLoop(Inet4Address target) {
        while (running && !Thread.currentThread().isInterrupted()) {
            long cycleStarted = System.currentTimeMillis();
            for (int ttl = 1; ttl <= MAX_TTL && running; ttl++) {
                ProbeResult result = probe(target, ttl);
                updateStats(ttl, result);
                if (result.destinationReached) {
                    break;
                }
            }
            long remaining = 1000 - (System.currentTimeMillis() - cycleStarted);
            if (running && remaining > 0) {
                try {
                    Thread.sleep(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private ProbeResult probe(Inet4Address target, int ttl) {
        FileDescriptor fd = null;
        long start = System.nanoTime();
        try {
            fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_STREAM, OsConstants.IPPROTO_TCP);
            Os.setsockoptInt(fd, OsConstants.IPPROTO_IP, OsConstants.IP_TTL, ttl);
            Os.fcntlInt(fd, OsConstants.F_SETFL, OsConstants.O_NONBLOCK);

            try {
                Os.connect(fd, new InetSocketAddress(target, PORT));
                return ProbeResult.reply(elapsedMillis(start), true);
            } catch (ErrnoException e) {
                if (e.errno == OsConstants.ECONNREFUSED) {
                    return ProbeResult.reply(elapsedMillis(start), true);
                }
                if (e.errno != OsConstants.EINPROGRESS && e.errno != OsConstants.EALREADY) {
                    if (e.errno == OsConstants.EHOSTUNREACH || e.errno == OsConstants.ENETUNREACH) {
                        return ProbeResult.reply(elapsedMillis(start), false);
                    }
                    return ProbeResult.failure(e.getMessage());
                }
            }

            StructPollfd pollfd = new StructPollfd();
            pollfd.fd = fd;
            pollfd.events = (short) (OsConstants.POLLOUT | OsConstants.POLLERR | OsConstants.POLLHUP);
            int ready = Os.poll(new StructPollfd[]{pollfd}, CONNECT_TIMEOUT_MS);
            if (ready == 0) {
                return ProbeResult.timeout();
            }

            int socketError = Os.getsockoptInt(fd, OsConstants.SOL_SOCKET, OsConstants.SO_ERROR);
            boolean reached = socketError == 0 || socketError == OsConstants.ECONNREFUSED;
            if (!reached && socketError != OsConstants.EHOSTUNREACH
                    && socketError != OsConstants.ENETUNREACH
                    && socketError != OsConstants.ETIMEDOUT) {
                return ProbeResult.failure("Socket probe failed with errno " + socketError);
            }
            if (socketError == OsConstants.ETIMEDOUT) {
                return ProbeResult.timeout();
            }
            return ProbeResult.reply(elapsedMillis(start), reached);
        } catch (ErrnoException e) {
            return ProbeResult.failure(e.getMessage());
        } catch (SecurityException e) {
            return ProbeResult.failure(messageFor(e));
        } finally {
            if (fd != null) {
                try {
                    Os.close(fd);
                } catch (ErrnoException ignored) {
                    // Closing a probe socket is best-effort.
                }
            }
        }
    }

    private void updateStats(int ttl, ProbeResult result) {
        if (result.error != null) {
            running = false;
            mainHandler.post(() -> stopMonitoring("Kesalahan probe: " + result.error));
            return;
        }
        mainHandler.post(() -> {
            if (!running) {
                return;
            }
            while (hops.size() < ttl) {
                hops.add(new HopStats());
            }
            HopStats stats = hops.get(ttl - 1);
            stats.sent++;
            if (result.responded) {
                stats.received++;
                stats.totalMillis += result.millis;
                stats.lastMillis = result.millis;
                stats.hasLast = true;
            } else {
                stats.hasLast = false;
            }
            renderRows();
        });
    }

    private void renderRows() {
        rowsContainer.removeViews(1, Math.max(0, rowsContainer.getChildCount() - 1));
        for (int i = 0; i < hops.size(); i++) {
            HopStats stats = hops.get(i);
            String loss = String.format(Locale.US, "%.0f%%",
                    100.0 * (stats.sent - stats.received) / stats.sent);
            String last = stats.hasLast ? String.format(Locale.US, "%.1f ms", stats.lastMillis) : "*";
            String average = stats.received == 0 ? "*" : String.format(Locale.US, "%.1f ms",
                    stats.totalMillis / stats.received);
            rowsContainer.addView(createTableRow(
                    String.valueOf(i + 1), loss, String.valueOf(stats.sent), last, average, false));
        }
    }

    private View createTableRow(String ttl, String loss, String sent, String last, String avg,
                                boolean header) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        String[] values = {ttl, loss, sent, last, avg};
        int[] widths = {56, 76, 64, 100, 100};
        for (int i = 0; i < values.length; i++) {
            TextView cell = new TextView(this);
            cell.setText(values[i]);
            cell.setTextSize(13);
            cell.setTextColor(header ? Color.BLACK : Color.rgb(35, 48, 62));
            if (header) {
                cell.setTypeface(null, android.graphics.Typeface.BOLD);
            }
            cell.setGravity(i == 0 ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
            row.addView(cell, new LinearLayout.LayoutParams(dp(widths[i]), dp(32)));
        }
        if (header) {
            row.setBackgroundColor(Color.rgb(232, 238, 244));
        }
        return row;
    }

    private void stopMonitoring(String message) {
        running = false;
        hostInput.setEnabled(true);
        startButton.setEnabled(true);
        stopButton.setEnabled(false);
        statusView.setText(message);
    }

    private static long elapsedMillis(long startNanos) {
        return Math.max(0, (System.nanoTime() - startNanos) / 1_000_000);
    }

    private static String messageFor(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class HopStats {
        int sent;
        int received;
        long totalMillis;
        long lastMillis;
        boolean hasLast;
    }

    private static final class ProbeResult {
        final boolean responded;
        final boolean destinationReached;
        final long millis;
        final String error;

        private ProbeResult(boolean responded, boolean destinationReached, long millis, String error) {
            this.responded = responded;
            this.destinationReached = destinationReached;
            this.millis = millis;
            this.error = error;
        }

        static ProbeResult reply(long millis, boolean destinationReached) {
            return new ProbeResult(true, destinationReached, millis, null);
        }

        static ProbeResult timeout() {
            return new ProbeResult(false, false, 0, null);
        }

        static ProbeResult failure(String error) {
            return new ProbeResult(false, false, 0, error);
        }
    }
}
