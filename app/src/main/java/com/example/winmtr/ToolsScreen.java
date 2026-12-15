package com.example.winmtr;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Tab Alat: versi terpasang, pengecekan pembaruan, dan daftar tool lanjutan. */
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
        banner.setVisibility(View.GONE);
        activity.setBannerContainer(banner);

        LinearLayout version = card();
        version.addView(label("Versi terpasang"));
        version.addView(text(installedLabel(activity), 16, TEXT));

        item("Riwayat uji", "Hasil uji yang tersimpan otomatis, lengkap dengan tanggal dan detail.",
                () -> activity.openSubScreen(new HistoryScreen(activity)));
        item("Traceroute", "Jalur per hop lewat TCP atau ICMP. Mode ICMP bisa menampilkan IP router.",
                () -> activity.openSubScreen(new TracerouteScreen(activity)));
        item("Ping & jitter", "Latensi, loss, dan jitter lewat TCP atau ICMP.",
                () -> activity.openSubScreen(new PingScreen(activity)));
        item("DNS & domain", "IP sebuah domain, DNS yang dipakai, dan waktu respons tiap DNS.",
                () -> activity.openSubScreen(new DnsScreen(activity)));
        item("IPvFoo", "IPv4 dan IPv6 setiap domain yang dipanggil sebuah halaman, dengan ASN dan negara.",
                () -> activity.openSubScreen(new IpvFooScreen(activity)));
        item("Port scan", "Periksa port TCP yang terbuka pada satu host.",
                () -> activity.openSubScreen(new PortScanScreen(activity)));
        item("Cek pembaruan", "Periksa rilis APK terbaru di GitHub.",
                () -> activity.checkForUpdates(true));
    }

    /** Contoh hasil: "1.3.3 (kode 7)". */
    static String installedLabel(MainActivity activity) {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return info.versionName + " (kode " + info.versionCode + ")";
        } catch (PackageManager.NameNotFoundException e) {
            return "tidak diketahui";
        }
    }

    private void item(String title, String description, Runnable action) {
        LinearLayout card = card();
        card.setClickable(true);
        card.setOnClickListener(v -> action.run());
        TextView titleView = text(title, 17, TEXT);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(titleView);
        card.addView(text(description, 13, MUTED));
    }
}
