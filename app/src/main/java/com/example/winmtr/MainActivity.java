package com.example.winmtr;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Kerangka aplikasi: navigasi bawah dengan lima tab (Speed, Sinyal, Scan, Perangkat,
 * Alat). Tool lanjutan dibuka dari tab Alat sebagai layar anak dengan tombol kembali.
 */
public class MainActivity extends Activity {
    private static final int REQUEST_TOOL_PERMISSIONS = 42;
    private static final int REQUEST_NOTIFICATIONS = 43;
    private static final String[] TAB_NAMES = {"Speed", "Sinyal", "Scan", "Perangkat", "Alat"};

    private FrameLayout body;
    private LinearLayout nav;
    private final TextView[] navItems = new TextView[TAB_NAMES.length];
    private final ToolScreen[] tabs = new ToolScreen[TAB_NAMES.length];
    private int currentTab = -1;
    private ToolScreen subScreen;
    private LinearLayout bannerContainer;
    private ToolScreen pendingPermissionTool;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ToolScreen.BG);

        body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        nav = buildNav();
        root.addView(nav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout frame = new FrameLayout(this);
        frame.addView(root);
        setContentView(frame);
        showSplash(frame);

        selectTab(0);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
        if (UpdateChecker.autoCheckDue(this)) {
            checkForUpdates(false);
        }
    }

    @Override
    protected void onDestroy() {
        if (subScreen != null) {
            subScreen.onHide();
            subScreen = null;
        } else if (currentTab >= 0 && tabs[currentTab] != null) {
            tabs[currentTab].onHide();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (subScreen != null) {
            closeSubScreen();
        } else {
            super.onBackPressed();
        }
    }

    // ---- Navigasi ----------------------------------------------------------

    private LinearLayout buildNav() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.WHITE);
        bar.setElevation(dp(6));
        bar.setPadding(dp(6), dp(8), dp(6), dp(10));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int index = i;
            TextView item = new TextView(this);
            item.setText(TAB_NAMES[i]);
            item.setGravity(Gravity.CENTER);
            item.setTextSize(13);
            item.setPadding(dp(4), dp(8), dp(4), dp(8));
            item.setOnClickListener(v -> selectTab(index));
            navItems[i] = item;
            bar.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        return bar;
    }

    private void updateNav() {
        for (int i = 0; i < navItems.length; i++) {
            boolean active = i == currentTab;
            TextView item = navItems[i];
            item.setTextColor(active ? ToolScreen.PRIMARY : ToolScreen.MUTED);
            item.setTypeface(null, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            if (active) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.rgb(226, 236, 255));
                bg.setCornerRadius(dp(14));
                item.setBackground(bg);
            } else {
                item.setBackground(null);
            }
        }
    }

    void selectTab(int index) {
        if (subScreen != null) {
            closeSubScreen();
        }
        if (currentTab >= 0 && tabs[currentTab] != null) {
            tabs[currentTab].onHide();
        }
        currentTab = index;
        if (tabs[index] == null) {
            tabs[index] = createTab(index);
            tabs[index].init();
        }
        body.removeAllViews();
        body.addView(tabs[index].view());
        tabs[index].onShow();
        nav.setVisibility(View.VISIBLE);
        updateNav();
    }

    private ToolScreen createTab(int index) {
        switch (index) {
            case 0:
                return new SpeedScreen(this);
            case 1:
                return new SignalScreen(this);
            case 2:
                return new WifiScanScreen(this);
            case 3:
                return new LanScanScreen(this);
            default:
                return new ToolsScreen(this);
        }
    }

    /** Membuka tool lanjutan di atas tab. Navigasi bawah disembunyikan sementara. */
    void openSubScreen(ToolScreen tool) {
        if (currentTab >= 0 && tabs[currentTab] != null) {
            tabs[currentTab].onHide();
        }
        subScreen = tool;
        tool.setSubScreen(true);
        tool.init();
        body.removeAllViews();
        body.addView(tool.view());
        nav.setVisibility(View.GONE);
        tool.onShow();
    }

    void closeSubScreen() {
        if (subScreen == null) {
            return;
        }
        subScreen.onHide();
        subScreen = null;
        nav.setVisibility(View.VISIBLE);
        body.removeAllViews();
        if (currentTab >= 0) {
            body.addView(tabs[currentTab].view());
            tabs[currentTab].onShow();
        }
    }

    // ---- Izin ---------------------------------------------------------------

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

    // ---- Pembaruan ----------------------------------------------------------

    /** Banner pembaruan ditampilkan di tab Alat. */
    void setBannerContainer(LinearLayout container) {
        bannerContainer = container;
        refreshBanner();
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
                    if (newer && !manual) {
                        UpdateChecker.notifyUpdate(this, latest);
                    }
                    if (newer) {
                        Toast.makeText(this, "Versi baru tersedia: " + latest.version,
                                Toast.LENGTH_SHORT).show();
                    } else if (manual) {
                        Toast.makeText(this, "Sudah versi terbaru.", Toast.LENGTH_SHORT).show();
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
        if (bannerContainer == null) {
            return;
        }
        bannerContainer.removeAllViews();
        UpdateChecker.Release pending = UpdateChecker.pendingUpdate(this);
        if (pending == null) {
            bannerContainer.setVisibility(View.GONE);
            return;
        }
        bannerContainer.setVisibility(View.VISIBLE);
        TextView title = new TextView(this);
        title.setText("Pembaruan tersedia: " + pending.version);
        title.setTextSize(16);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(ToolScreen.TEXT);
        bannerContainer.addView(title);
        TextView detail = new TextView(this);
        detail.setText("Aplikasi ini versi " + UpdateChecker.installedVersion(this) + ".");
        detail.setTextSize(13);
        detail.setTextColor(ToolScreen.MUTED);
        bannerContainer.addView(detail);
        Button download = new Button(this);
        download.setAllCaps(false);
        download.setText("Unduh APK " + pending.version);
        download.setTextColor(Color.WHITE);
        download.setTypeface(null, android.graphics.Typeface.BOLD);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ToolScreen.PRIMARY);
        bg.setCornerRadius(dp(25));
        download.setBackground(bg);
        download.setOnClickListener(v -> startActivity(UpdateChecker.openUrlIntent(pending.apkUrl)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        params.setMargins(0, dp(10), 0, 0);
        bannerContainer.addView(download, params);
    }

    /**
     * Layar pembuka: logo QNET muncul membesar sambil memudar, lalu nama aplikasi dan versi.
     * Hilang sendiri setelah sekitar 2 detik, atau langsung jika layar disentuh.
     */
    private void showSplash(FrameLayout frame) {
        final LinearLayout splash = new LinearLayout(this);
        splash.setOrientation(LinearLayout.VERTICAL);
        splash.setGravity(Gravity.CENTER);
        splash.setBackgroundColor(Color.WHITE);

        final ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo_smk);
        logo.setAdjustViewBounds(true);
        splash.addView(logo, new LinearLayout.LayoutParams(dp(260), ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView name = new TextView(this);
        name.setText("WinMTR Skaliska");
        name.setTextSize(22);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setTextColor(ToolScreen.TEXT);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(20), 0, 0);
        splash.addView(name);

        final TextView version = new TextView(this);
        version.setText("Versi " + ToolsScreen.installedLabel(this));
        version.setTextSize(14);
        version.setTextColor(ToolScreen.MUTED);
        version.setGravity(Gravity.CENTER);
        version.setPadding(0, dp(6), 0, 0);
        splash.addView(version);

        logo.setAlpha(0f);
        logo.setScaleX(0.6f);
        logo.setScaleY(0.6f);
        name.setAlpha(0f);
        version.setAlpha(0f);
        frame.addView(splash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(800)
                .setInterpolator(new OvershootInterpolator(1.2f)).start();
        name.animate().alpha(1f).setStartDelay(500).setDuration(500).start();
        version.animate().alpha(1f).setStartDelay(700).setDuration(500).start();

        final Handler handler = new Handler(Looper.getMainLooper());
        final Runnable dismiss = () -> splash.animate().alpha(0f).setDuration(350)
                .withEndAction(() -> frame.removeView(splash)).start();
        handler.postDelayed(dismiss, 2000);
        splash.setOnClickListener(v -> {
            handler.removeCallbacks(dismiss);
            dismiss.run();
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
