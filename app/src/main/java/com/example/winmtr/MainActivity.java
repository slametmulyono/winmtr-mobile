package com.example.winmtr;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Menu utama. Setiap tool dibuka sebagai layar di dalam container ini. */
public class MainActivity extends Activity {
    private static final int REQUEST_TOOL_PERMISSIONS = 42;
    private static final int REQUEST_NOTIFICATIONS = 43;

    private FrameLayout container;
    private LinearLayout updateBanner;
    private ToolScreen activeTool;
    private ToolScreen pendingPermissionTool;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        container = new FrameLayout(this);
        setContentView(container);
        showHome();

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
        if (UpdateChecker.autoCheckDue(this)) {
            checkForUpdates(false);
        }
    }

    /** Mengecek rilis baru di latar belakang; hasilnya menampilkan banner dan notifikasi. */
    void checkForUpdates(boolean manual) {
        new Thread(() -> {
            try {
                UpdateChecker.Release latest = UpdateChecker.fetchLatest();
                UpdateChecker.saveResult(this, latest);
                boolean newer = UpdateChecker.isNewer(latest.version, UpdateChecker.installedVersion(this));
                runOnUiThread(() -> {
                    refreshBanner();
                    if (newer) {
                        if (!manual) {
                            UpdateChecker.notifyUpdate(this, latest);
                        }
                    } else if (manual) {
                        Toast.makeText(this, "Sudah versi terbaru.", Toast.LENGTH_SHORT).show();
                    }
                    if (manual && newer) {
                        Toast.makeText(this, "Versi baru tersedia: " + latest.version,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                if (manual) {
                    runOnUiThread(() -> Toast.makeText(this,
                            "Gagal memeriksa pembaruan: " + NetProbe.messageFor(e),
                            Toast.LENGTH_LONG).show());
                }
            }
        }, "update-check").start();
    }

    /** Menampilkan atau menyembunyikan banner sesuai hasil pengecekan terakhir. */
    private void refreshBanner() {
        if (updateBanner == null) {
            return;
        }
        updateBanner.removeAllViews();
        UpdateChecker.Release pending = UpdateChecker.pendingUpdate(this);
        if (pending == null) {
            updateBanner.setVisibility(View.GONE);
            return;
        }
        updateBanner.setVisibility(View.VISIBLE);
        TextView text = new TextView(this);
        text.setText("Pembaruan tersedia: " + pending.version
                + " (aplikasi ini " + UpdateChecker.installedVersion(this) + ")");
        text.setTextSize(14);
        text.setTextColor(Color.rgb(20, 60, 20));
        updateBanner.addView(text);
        Button download = new Button(this);
        download.setAllCaps(false);
        download.setText("Unduh APK " + pending.version);
        download.setOnClickListener(v -> startActivity(UpdateChecker.openUrlIntent(pending.apkUrl)));
        updateBanner.addView(download);
    }

    @Override
    protected void onDestroy() {
        if (activeTool != null) {
            activeTool.onHide();
            activeTool = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (activeTool != null) {
            showHome();
        } else {
            super.onBackPressed();
        }
    }

    private void showHome() {
        if (activeTool != null) {
            activeTool.onHide();
            activeTool = null;
        }
        container.removeAllViews();
        container.addView(buildHome());
    }

    void openTool(ToolScreen tool) {
        if (activeTool != null) {
            activeTool.onHide();
        }
        activeTool = tool;
        tool.init();
        container.removeAllViews();
        container.addView(tool.view());
        tool.onShow();
    }

    /** Dipanggil ToolScreen saat butuh izin runtime. Hasilnya dikirim ke tool tersebut. */
    void requestToolPermissions(ToolScreen tool, String[] permissions) {
        pendingPermissionTool = tool;
        requestPermissions(permissions, REQUEST_TOOL_PERMISSIONS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_TOOL_PERMISSIONS || pendingPermissionTool == null) {
            return;
        }
        ToolScreen tool = pendingPermissionTool;
        pendingPermissionTool = null;
        boolean granted = grantResults.length > 0;
        for (int result : grantResults) {
            if (result != PackageManager.PERMISSION_GRANTED) {
                granted = false;
            }
        }
        tool.onPermissionResult(granted);
    }

    private View buildHome() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView title = new TextView(this);
        title.setText("WinMTR Mobile");
        title.setTextSize(26);
        title.setTextColor(Color.rgb(28, 42, 58));
        list.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Alat uji jaringan untuk Android (tanpa root)");
        subtitle.setTextSize(14);
        subtitle.setPadding(0, dp(2), 0, dp(16));
        list.addView(subtitle);

        updateBanner = new LinearLayout(this);
        updateBanner.setOrientation(LinearLayout.VERTICAL);
        updateBanner.setBackgroundColor(Color.rgb(226, 244, 226));
        updateBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerParams.setMargins(0, 0, 0, dp(12));
        list.addView(updateBanner, bannerParams);
        refreshBanner();

        addMenu(list, "Traceroute (winmtr)", "Jalur TCP per hop, loss dan latensi",
                () -> openTool(new TracerouteScreen(this)));
        addMenu(list, "Ping & jitter", "Latensi, loss, dan jitter lewat TCP atau ICMP",
                () -> openTool(new PingScreen(this)));
        addMenu(list, "Wi-Fi & channel", "Sinyal, channel, dan hasil pindai Wi-Fi",
                () -> openTool(new WifiScreen(this)));
        addMenu(list, "Uji kecepatan", "Download, upload, latensi, dan jitter",
                () -> openTool(new SpeedScreen(this)));
        addMenu(list, "Pindai LAN", "Cari perangkat di subnet Wi-Fi",
                () -> openTool(new LanScanScreen(this)));
        addMenu(list, "Port scan", "Periksa port TCP terbuka pada satu host",
                () -> openTool(new PortScanScreen(this)));
        addMenu(list, "Cek pembaruan", "Periksa rilis APK terbaru di GitHub",
                () -> checkForUpdates(true));

        scroll.addView(list);
        return scroll;
    }

    private void addMenu(LinearLayout list, String title, String description, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setText(title + "\n" + description);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(10));
        list.addView(button, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
