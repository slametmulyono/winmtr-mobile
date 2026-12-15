package com.example.winmtr;

import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/**
 * Kelas dasar layar. Gaya visual mengikuti tema kartu: latar abu-abu muda,
 * kartu putih membulat, dan tombol pill. Sesi kerja per layar dijaga agar hasil
 * dari sesi yang sudah dihentikan tidak pernah tampil.
 */
abstract class ToolScreen {
    static final int BG = Color.rgb(242, 244, 248);
    static final int CARD = Color.WHITE;
    static final int PRIMARY = Color.rgb(20, 102, 245);
    static final int TEXT = Color.rgb(29, 36, 48);
    static final int MUTED = Color.rgb(107, 114, 128);
    static final int GOOD = Color.rgb(34, 165, 90);
    static final int WARN = Color.rgb(230, 160, 0);
    static final int BAD = Color.rgb(229, 72, 77);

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

    private final LinearLayout outer;
    private final TextView titleView;
    private final TextView backView;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean subScreen;
    private Session current;
    private Button startBtn;
    private Button stopBtn;

    protected ToolScreen(MainActivity activity) {
        this.activity = activity;

        outer = new LinearLayout(activity);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG);
        outer.setPadding(dp(16), dp(10), dp(16), 0);

        LinearLayout header = row();
        header.setPadding(0, dp(6), 0, dp(10));
        backView = new TextView(activity);
        backView.setText("←");
        backView.setTextSize(24);
        backView.setTextColor(TEXT);
        backView.setPadding(0, 0, dp(12), 0);
        backView.setVisibility(View.GONE);
        backView.setOnClickListener(v -> activity.closeSubScreen());
        header.addView(backView);
        titleView = new TextView(activity);
        titleView.setTextSize(24);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setTextColor(TEXT);
        header.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView logo = new ImageView(activity);
        logo.setImageResource(R.drawable.logo_smk);
        logo.setAdjustViewBounds(true);
        logo.setScaleType(ImageView.ScaleType.FIT_END);
        header.addView(logo, new LinearLayout.LayoutParams(dp(56), dp(56)));
        outer.addView(header);

        status = text("", 13, MUTED);
        outer.addView(status);

        ScrollView scroll = new ScrollView(activity);
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(4), 0, dp(24));
        scroll.addView(content);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
    }

    // ---- Siklus hidup, dipanggil MainActivity -------------------------------

    protected abstract String title();

    /** Mengisi {@link #content}. Dipanggil ulang lewat {@link #rebuild()}. */
    protected abstract void build();

    /** Layar anak (dibuka dari menu Alat) menampilkan tombol kembali. */
    final void setSubScreen(boolean sub) {
        subScreen = sub;
    }

    final void init() {
        titleView.setText(title());
        backView.setVisibility(subScreen ? View.VISIBLE : View.GONE);
        build();
    }

    final View view() {
        return outer;
    }

    protected void onShow() {
    }

    /** Dipanggil saat layar ditinggalkan. Menghentikan sesi yang sedang berjalan. */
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

    /** Menyimpan hasil uji ke riwayat dengan tanggal saat ini. Panggil dari main thread. */
    protected void saveHistory(String tool, String summary, String details) {
        History.add(activity, tool, summary, details);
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
            startBtn.setAlpha(running ? 0.45f : 1f);
        }
        if (stopBtn != null) {
            stopBtn.setEnabled(running);
            stopBtn.setAlpha(running ? 1f : 0.45f);
        }
    }

    /** Baris tombol Mulai (biru) dan Berhenti (abu-abu). */
    protected void addStartStop(String startLabel, Runnable onStart, String stopMessage) {
        LinearLayout row = row();
        row.setPadding(0, 0, 0, dp(12));
        startBtn = action(startLabel, PRIMARY, Color.WHITE, v -> onStart.run());
        stopBtn = action("Berhenti", Color.rgb(226, 230, 238), TEXT, v -> stopByUser(stopMessage));
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(0, dp(50), 1);
        startParams.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(0, dp(50), 1);
        stopParams.setMargins(dp(6), 0, 0, 0);
        row.addView(startBtn, startParams);
        row.addView(stopBtn, stopParams);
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

    protected GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    /** Kartu putih membulat. Langsung ditambahkan ke layar. */
    protected LinearLayout card() {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(CARD, 16));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setElevation(dp(1));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(12));
        content.addView(card, params);
        return card;
    }

    protected TextView label(String value) {
        TextView view = text(value, 12, MUTED);
        view.setTypeface(null, Typeface.BOLD);
        view.setPadding(0, 0, 0, dp(6));
        return view;
    }

    /** Baris "kunci: nilai" dengan nilai tebal. */
    protected LinearLayout kv(String key, String value, int valueColor) {
        LinearLayout r = row();
        r.setPadding(0, dp(5), 0, dp(5));
        TextView k = text(key, 14, MUTED);
        r.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = text(value, 14, valueColor);
        v.setTypeface(null, Typeface.BOLD);
        v.setGravity(Gravity.END);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return r;
    }

    protected TextView text(String value, float sp, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setPadding(0, dp(3), 0, dp(3));
        return view;
    }

    protected Button action(String label, int background, int textColor, View.OnClickListener listener) {
        Button button = new Button(activity);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(textColor);
        button.setTypeface(null, Typeface.BOLD);
        button.setBackground(rounded(background, 25));
        button.setOnClickListener(listener);
        return button;
    }

    protected Button button(String label, View.OnClickListener listener) {
        return action(label, PRIMARY, Color.WHITE, listener);
    }

    /** Kolom isian dalam kartu sendiri. */
    protected EditText input(String hint, String value, int inputType) {
        EditText edit = new EditText(activity);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setText(value);
        edit.setInputType(inputType);
        edit.setTextColor(TEXT);
        edit.setHintTextColor(MUTED);
        edit.setBackground(rounded(BG, 12));
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        card().addView(edit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return edit;
    }

    protected LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    protected LinearLayout table() {
        LinearLayout table = new LinearLayout(activity);
        table.setOrientation(LinearLayout.VERTICAL);
        return table;
    }

    protected LinearLayout tableRow(boolean header, String... values) {
        LinearLayout row = row();
        row.setPadding(0, dp(7), 0, dp(7));
        for (String value : values) {
            TextView cell = new TextView(activity);
            cell.setText(value);
            cell.setTextSize(12);
            cell.setTextColor(header ? MUTED : TEXT);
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
