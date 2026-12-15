package com.example.winmtr;

import android.graphics.Typeface;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Tab Alat: daftar tool lanjutan dan pengecekan pembaruan. */
final class ToolsScreen extends ToolScreen {

    ToolsScreen(MainActivity activity) {
        super(activity);
    }

    @Override
    protected String title() {
        return "Alat";
    }

    @Override
    protected void build() {
        LinearLayout banner = card();
        banner.setVisibility(android.view.View.GONE);
        activity.setBannerContainer(banner);

        item("Traceroute", "Jalur per hop lewat TCP atau ICMP. Mode ICMP bisa menampilkan IP router.",
                () -> activity.openSubScreen(new TracerouteScreen(activity)));
        item("Ping & jitter", "Latensi, loss, dan jitter lewat TCP atau ICMP.",
                () -> activity.openSubScreen(new PingScreen(activity)));
        item("Port scan", "Periksa port TCP yang terbuka pada satu host.",
                () -> activity.openSubScreen(new PortScanScreen(activity)));
        item("Cek pembaruan", "Periksa rilis APK terbaru di GitHub.",
                () -> activity.checkForUpdates(true));
    }

    private void item(String title, String description, Runnable action) {
        LinearLayout card = card();
        card.setClickable(true);
        card.setOnClickListener(v -> action.run());
        TextView titleView = text(title, 17, TEXT);
        titleView.setTypeface(null, Typeface.BOLD);
        card.addView(titleView);
        card.addView(text(description, 13, MUTED));
    }
}
