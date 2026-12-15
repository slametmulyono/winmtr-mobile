package com.example.winmtr;

import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/**
 * Kelas dasar untuk setiap layar tool. Menangani satu sesi kerja (thread) per tool,
 * tombol Mulai/Berhenti, dan helper tampilan. Hasil dari sesi yang sudah dihentikan
 * selalu diabaikan, sehingga tidak ada race antara Stop dan Start.
 */
abstract class ToolScreen {

    interface Work {
        void run(Session session) throws Exception;
    }

    static final class Session {
        volatile boolean active = true;
        volatile Thread thread;
        volatile Runnable stopHook;

        void stop() {
            active = false;
            Runnable hook = stopHook;
            if (hook != null) {
                try {
                    hook.run();
                } catch (RuntimeException ignored) {
                    // Hook penutupan bersifat best-effort.
                }
            }
            Thread t = thread;
            if (t != null) {
                t.interrupt();
            }
        }
    }

    protected final MainActivity activity;
    protected final LinearLayout content;
    protected final TextView status;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LinearLayout outer;
    private Session current;
    private Button startBtn;
    private Button stopBtn;

    protected ToolScreen(MainActivity activity) {
        this.activity = activity;

        outer = new LinearLayout(activity);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(16), dp(12), dp(16), dp(12));

        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);

        status = text("", 13, Color.rgb(35, 48, 62));
    }

    // ---- Siklus hidup, dipanggil MainActivity -------------------------------

    protected abstract String title();

    /** Mengisi {@link #content}. Dipanggil ulang lewat {@link #rebuild()}. */
    protected abstract void build();

    final void init() {
        TextView title = new TextView(activity);
        title.setText(title());
        title.setTextSize(20);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.rgb(28, 42, 58));
        title.setPadding(0, 0, 0, dp(6));
        outer.removeAllViews();
        outer.addView(title);
        outer.addView(status);

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        build();
    }

    final View view() {
        return outer;
    }

    /** Dipanggil setelah layar ditampilkan. */
    protected void onShow() {
    }

    /** Dipanggil saat layar ditutup. Menghentikan sesi yang sedang berjalan. */
    protected void onHide() {
        stopSession();
    }

    /** Dipanggil setelah pengguna menjawab permintaan izin. */
    protected void onPermissionResult(boolean granted) {
        rebuild();
    }

    protected void rebuild() {
        stopSession();
        content.removeAllViews();
        startBtn = null;
        stopBtn = null;
        build();
    }

    // ---- Sesi kerja --------------------------------------------------------

    protected boolean isRunning() {
        return current != null;
    }

    /** Menjalankan pekerjaan di thread baru. Hanya satu sesi aktif per layar. */
    protected void startSession(String threadName, Work work) {
        stopSession();
        Session session = new Session();
        current = session;
        updateButtons(true);

        Thread thread = new Thread(() -> {
            try {
                work.run(session);
            } catch (Exception e) {
                if (session.active) {
                    String message = "Kesalahan: " + NetProbe.messageFor(e);
                    ui.post(() -> {
                        if (session == current) {
                            endSession(message);
                        }
                    });
                }
                return;
            }
            ui.post(() -> {
                if (session == current) {
                    endSession(doneMessage());
                }
            });
        }, threadName);
        thread.setDaemon(true);
        session.thread = thread;
        thread.start();
    }

    /** Menjalankan aksi di main thread hanya jika sesi tersebut masih aktif. */
    protected void post(Session session, Runnable action) {
        ui.post(() -> {
            if (session == current) {
                action.run();
            }
        });
    }

    protected void stopSession() {
        Session session = current;
        current = null;
        if (session != null) {
            session.stop();
        }
        updateButtons(false);
    }

    protected void stopByUser(String message) {
        stopSession();
        status.setText(message);
    }

    protected void endSession(String message) {
        stopSession();
        status.setText(message);
    }

    protected String doneMessage() {
        return "Selesai.";
    }

    private void updateButtons(boolean running) {
        if (startBtn != null) {
            startBtn.setEnabled(!running);
        }
        if (stopBtn != null) {
            stopBtn.setEnabled(running);
        }
    }

    /** Menambahkan baris tombol Mulai dan Berhenti. */
    protected void addStartStop(String startLabel, Runnable onStart, String stopMessage) {
        LinearLayout row = row();
        startBtn = button(startLabel, v -> onStart.run());
        stopBtn = button("Berhenti", v -> stopByUser(stopMessage));
        row.addView(startBtn, new LinearLayout.LayoutParams(0, dp(48), 1));
        row.addView(stopBtn, new LinearLayout.LayoutParams(0, dp(48), 1));
        content.addView(row);
        updateButtons(false);
    }

    // ---- Izin -------------------------------------------------------------

    protected boolean hasPermission(String permission) {
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    protected void askPermissions(String... permissions) {
        activity.requestToolPermissions(this, permissions);
    }

    // ---- Helper tampilan --------------------------------------------------

    protected int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    protected TextView text(String value, float sp, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setPadding(0, dp(4), 0, dp(4));
        return view;
    }

    protected Button button(String label, View.OnClickListener listener) {
        Button button = new Button(activity);
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        return button;
    }

    protected EditText input(String hint, String value, int inputType) {
        EditText edit = new EditText(activity);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setText(value);
        edit.setInputType(inputType);
        content.addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        return edit;
    }

    protected LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));
        return row;
    }

    protected LinearLayout table() {
        LinearLayout table = new LinearLayout(activity);
        table.setOrientation(LinearLayout.VERTICAL);
        return table;
    }

    protected LinearLayout tableRow(boolean header, String... values) {
        LinearLayout row = row();
        row.setPadding(0, dp(6), 0, dp(6));
        if (header) {
            row.setBackgroundColor(Color.rgb(232, 238, 244));
        }
        for (String value : values) {
            TextView cell = new TextView(activity);
            cell.setText(value);
            cell.setTextSize(12);
            cell.setTextColor(header ? Color.BLACK : Color.rgb(35, 48, 62));
            if (header) {
                cell.setTypeface(null, Typeface.BOLD);
            }
            cell.setGravity(Gravity.CENTER);
            row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        return row;
    }

    protected void renderTable(LinearLayout table, String[] header, List<String[]> rows) {
        table.removeAllViews();
        table.addView(tableRow(true, header));
        for (String[] values : rows) {
            table.addView(tableRow(false, values));
        }
    }

    /** Format milidetik; nilai negatif berarti tidak ada respons. */
    protected static String ms(double value) {
        return value < 0 ? "*" : String.format(Locale.US, "%.1f ms", value);
    }
}
