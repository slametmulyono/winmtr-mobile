# WinMTR Mobile

Aplikasi Android untuk pemantauan rute TCP berulang ke host IPv4 melalui port
443. Tabel menampilkan TTL, persentase probe tanpa respons, jumlah probe,
latensi terakhir, dan rata-rata latensi.

## Batasan Android tanpa root

Aplikasi tanpa root umumnya tidak dapat membaca alamat sumber paket ICMP Time
Exceeded dari router perantara. Karena itu aplikasi tidak menampilkan IP atau
hostname router. `*` berarti probe TCP tidak menerima respons sebelum timeout;
ini tidak selalu berarti paket hilang pada hop tersebut. Aplikasi ini bukan
pengganti penuh WinMTR berbasis ICMP.

## Build APK

Workflow GitHub Actions **Build Android APK** berjalan saat ada push ke `main`,
pull request ke `main`, atau saat dijalankan manual. Unduh artifact
`winmtr-mobile-debug-apk` dari halaman workflow run yang selesai.

Build lokal memerlukan JDK 17, Gradle 8.9, Android SDK platform 35, dan
build-tools 35.0.0:

```sh
gradle assembleDebug
```

APK debug dibuat di `app/build/outputs/apk/debug/app-debug.apk`.
