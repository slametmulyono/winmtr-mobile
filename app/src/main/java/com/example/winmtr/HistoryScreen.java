package com.example.winmtr;

import android.graphics.Color;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Riwayat hasil uji: tanggal, jenis uji, ringkasan, dan detail yang bisa dibuka. */
final class HistoryScreen extends ToolScreen {

    HistoryScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Riwayat uji";
    }

    @Override
    protected void build() {
        List<History.Entry> items = History.load(activity);
        LinearLayout top = row();
        top.setPadding(0, 0, 0, dp(12));
        TextView count = text(items.size() + " hasil tersimpan (maks " + History.MAX + ")", 13, MUTED);
        top.addView(count, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (!items.isEmpty()) {
            top.addView(action("Hapus semua", BAD, Color.WHITE, v -> {
                History.clear(activity);
                rebuild();
            }), new LinearLayout.LayoutParams(dp(130), dp(40)));
        }
        content.addView(top);

        if (items.isEmpty()) {
            LinearLayout c = card();
            c.addView(text("Belum ada riwayat. Hasil uji akan tersimpan otomatis setelah selesai.", 14, MUTED));
            return;
        }
        for (History.Entry entry : items) {
            addEntry(entry);
        }
    }

    private void addEntry(History.Entry entry) {
        LinearLayout c = card();
        c.setClickable(true);

        LinearLayout head = row();
        TextView tool = text(entry.tool, 15, TEXT);
        tool.setTypeface(null, Typeface.BOLD);
        head.addView(tool, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView date = text(entry.dateText(), 12, MUTED);
        head.addView(date);
        c.addView(head);

        c.addView(text(entry.summary, 13, TEXT));

        TextView details = text(entry.details, 12, MUTED);
        details.setTypeface(Typeface.MONOSPACE);
        details.setVisibility(View.GONE);
        c.addView(details);

        LinearLayout foot = row();
        foot.setPadding(0, dp(6), 0, 0);
        TextView toggle = text("Lihat detail", 13, PRIMARY);
        toggle.setTypeface(null, Typeface.BOLD);
        foot.addView(toggle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView remove = text("Hapus", 13, BAD);
        remove.setTypeface(null, Typeface.BOLD);
        remove.setOnClickListener(v -> {
            History.delete(activity, entry.time);
            rebuild();
        });
        foot.addView(remove);
        c.addView(foot);

        View.OnClickListener toggleListener = v -> {
            boolean show = details.getVisibility() != View.VISIBLE;
            details.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText(show ? "Sembunyikan detail" : "Lihat detail");
        };
        c.setOnClickListener(toggleListener);
        toggle.setOnClickListener(toggleListener);
    }
}
