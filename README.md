# WinMTR Mobile

Aplikasi Android tanpa root untuk menguji jaringan. Menu utama berisi:

- **Traceroute (winmtr)**: pemantauan rute TCP berulang per hop (TTL), dengan
  loss, latensi terakhir, dan rata-rata.
- **Ping & jitter**: latensi, loss, min/rata/maks, dan jitter (RFC 3550) lewat
  TCP connect ke port pilihan, atau ICMP lewat binary `ping` sistem.
- **Wi-Fi & channel**: SSID, BSSID, sinyal, kecepatan link, band, channel, dan
  hasil pindai dengan saran channel 2.4 GHz (1/6/11).
- **Uji kecepatan**: latensi, jitter, download, dan upload lewat HTTPS. Server
  default `https://speed.cloudflare.com` pihak ketiga; bisa diganti.
- **Pindai LAN**: cari perangkat di subnet /24 Wi-Fi lewat probe TCP, dengan
  nama host dan MAC bila tersedia dari tabel ARP.
- **Port scan**: pindai 22 port umum atau rentang 1–1024 pada satu host.

Izin yang dipakai: internet, status jaringan dan Wi-Fi, dan lokasi (wajib di
Android untuk membaca SSID dan hasil pindai Wi-Fi).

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
