# FiberFix

Alat teknisi untuk memasang patch firewall/remote-management pada ONU FiberHome
(HG6243C RP2726 dan build serumpun) — tersedia untuk **macOS** dan **Android**.

> Gunakan hanya pada perangkat yang Anda miliki atau berwenang untuk dikelola.
> Alat ini memakai fitur Config Restore firmware untuk bootstrap sementara
> (root shell LAN port 27) lalu membersihkannya otomatis. Baca bagian Keamanan.

## Nama & artefak

| Produk | Nama | Artefak |
|---|---|---|
| Brand | **FiberFix** | — |
| Desktop macOS | **FiberFix Desktop** | `FiberFix-Desktop-0.3.3-macOS-arm64.zip` |
| Android | **FiberFix Teknisi** (`id.fiberfix.teknisi`) | `FiberFix-Teknisi-0.3.3.apk` |

Artefak rilis tersedia di halaman **Releases** repo ini.

## Download v0.3.3

- [FiberFix Desktop 0.3.3 — macOS Apple Silicon](https://github.com/tsanys/fiberfix/releases/download/v0.3.3/FiberFix-Desktop-0.3.3-macOS-arm64.zip)
- [FiberFix Teknisi 0.3.3 — Android APK](https://github.com/tsanys/fiberfix/releases/download/v0.3.3/FiberFix-Teknisi-0.3.3.apk)
- [SHA256SUMS.txt](https://github.com/tsanys/fiberfix/releases/download/v0.3.3/SHA256SUMS.txt)

## Alur teknisi

Urutan kartu di aplikasi mengikuti alur lapangan:

1. **Cek Modem** — login web admin, baca model/software/hardware/serial, cocokkan
   dengan profil build. Build tak dikenal tidak diizinkan dipatch.
2. **Cek WAN** — daftar WAN, status PPPoE, IP. Klik WAN untuk melihat detail IP, netmask,
   gateway, DNS, uptime, MTU, NAT, binding, lalu **Tes Internet** (ping 8.8.8.8 lewat WAN
   dari ONU). Tambah dan Edit WAN memakai dialog; tombol Edit/Hapus ada di tiap item WAN.
   Edit boleh mengosongkan password untuk mempertahankan password lama. WAN baru default:
   INTERNET / Route / PPPoE, NAT + DNS aktif, MTU 1492, bind LAN 1–4 + SSID 1.
3. **Akses Remote** — hanya jika PPPoE sudah dapat IP: default route ke WAN itu,
   HTTPS, dan remote control.
4. **Patch ONU** — Pasang Patch, Verifikasi Rule, Restart ONU, Rollback. Patch ditahan
   jika PPPoE belum dapat IP atau route/HTTPS/remote belum aktif.
5. **Set SSID** — opsional, terakhir. Daftar SSID mengikuti `MBSSID_MAX` yang didukung
   ONU (di HG6243C RP2726 saat ini 1 SSID). Jika ONU mendukung lebih dari satu SSID,
   pilih SSID dari daftar lalu isi nama dan password Wi-Fi baru.

## Koneksi: LAN vs Wi-Fi

- **LAN (disarankan untuk semua proses patch):** koneksi kabel tidak berubah saat ONU reboot,
  jadi upload bootstrap, root shell, verifikasi, rollback, dan restart paling stabil.
- **Wi-Fi:** aplikasi mendeteksi jenis koneksi dan menampilkan peringatan bila memakai Wi-Fi.
  Saat ONU reboot, SSID ONU hilang sementara. Aplikasi menunggu hingga ±4 menit (240 detik),
  menampilkan status penantian, dan otomatis lanjut begitu perangkat tersambung kembali ke
  SSID ONU. Tetap di dekat ONU dan sambungkan kembali Wi-Fi ONU bila HP/laptop tidak
  reconnect otomatis. Untuk Cek WAN dan Siapkan Remote, Wi-Fi tidak masalah.
- **Set SSID dilakukan terakhir** setelah patch selesai. Jika koneksi putus karena SSID
  diganti, aplikasi tetap menganggap pengiriman berhasil dan meminta menyambung ke SSID baru
  untuk verifikasi ulang.

## Update aplikasi

- Aplikasi mengecek rilis terbaru GitHub otomatis saat dibuka. Tombol **Cek Update** di
  kanan atas berubah menjadi **Update vX.Y.Z** bila ada versi baru.
- **Desktop macOS**: klik tombol update → konfirmasi → app mengunduh zip, memverifikasi
  SHA-256, mengganti `.app` (di lokasi saat ini atau `~/Applications` jika lokasi tidak
  writable), lalu membuka ulang diri sendiri.
- **Android**: klik tombol update → APK diunduh dan diverifikasi SHA-256 → installer
  sistem terbuka; cukup setujui install (Android mewajibkan konfirmasi ini).
  Jika belum diizinkan, aplikasi membuka pengaturan "Install unknown apps".

## Isi repo

```
profiles/hg6243c_rp2726.json          # profil build teruji
hooks/hg6243c_rp2726.ip-up.hook       # hook final (md5 8e6812e40b11d1cbc39e3f840e381b76)
hooks/hg6243c_rp2726.factory.ip-up    # hook bawaan pabrik untuk rollback
desktop/                              # FiberFix Desktop (Electron, macOS/Windows)
android/                              # FiberFix Teknisi (Java Android native)
docs/TECHNICAL.md                     # catatan teknis singkat
```

## Pemakaian teknisi — macOS

1. Unduh `FiberFix-Desktop-0.3.3-macOS-arm64.zip`, ekstrak, buka
   `FiberFix Desktop.app`. Karena unsigned/ad-hoc: klik kanan → **Open**, atau:
   ```sh
   xattr -dr com.apple.quarantine "/Applications/FiberFix Desktop.app"
   ```
2. Sambungkan laptop ke LAN / Wi-Fi ONU.
3. Ikuti kartu berurutan: **1. Cek Modem** → **2. Cek WAN** → **3. Akses Remote**
   → **4. Patch ONU** → **5. Set SSID** (opsional).

## Pemakaian teknisi — Android

1. Install `FiberFix-Teknisi-0.3.3.apk` (izinkan install dari sumber tidak
   dikenal).
2. Sambungkan HP ke Wi-Fi/LAN ONU.
3. Ikuti kartu berurutan: **1. Cek Modem** → **2. Cek WAN** → **3. Akses Remote**
   → **4. Patch ONU** → **5. Set SSID** (opsional).

## Cara kerja teknis

Detail akar masalah ada di [`docs/TECHNICAL.md`](docs/TECHNICAL.md). Ringkasnya:

1. Firmware RP2726 kehilangan rule remote web (web ANI), WAN ACL multipro, dan
   TR-069 connection-request setelah boot/IP PPPoE berubah.
2. Perbaikan final: hook idempoten di `/fhconf/ppp/ip-up` yang dijalankan
   `pppd` setiap koneksi.
3. Karena CLI/telnet LAN tidak aktif secara default, FiberFix memakai fitur
   **Config Restore** (`/goform/cfg_upload`, arsip `tar.gz` + CRC32 trailer)
   untuk menaruh hook bootstrap + penanda `root_debug`, reboot, lalu memakai
   root shell LAN sementara (`busybox telnetd -p 27 -l /bin/sh`) untuk
   memasang hook final bersih, verifikasi, dan cleanup.
4. Cleanup menghapus `root_debug`, rule ACCEPT port 27, telnetd debug, dan file
   sementara. Tidak ada flashing firmware dan tidak mengubah `/fhrom`.

## Build dari source

### Desktop macOS

```sh
cd desktop
npm install
sh build_mac.sh
```

Butuh Node.js 22+. Hasil: `desktop/dist/FiberFix Desktop-darwin-arm64/FiberFix Desktop.app`
dan zip. Untuk Intel: `ARCH=x64 sh build_mac.sh`.

### Windows (nanti)

```sh
cd desktop
npm run package:win
```

Disarankan build di mesin Windows/CI agar signing & icon rapi.

### Android APK

Butuh JDK 17+, Gradle 9.x, Android SDK platform 34 (build-tools 34/36):

```sh
cd android
sh build_apk.sh
```

Script menyalin profil/hook ke assets, membuat keystore self-signed lokal bila
belum ada (`fiberfix-release.jks` + `keystore.properties`, tidak di-commit),
lalu build APK release dan menaruhnya di `android/dist/`.

## Test engine via terminal (desktop)

```sh
cd desktop
node test_engine.js check    192.168.1.1
node test_engine.js install  192.168.1.1
node test_engine.js verify   192.168.1.1
node test_engine.js reboot   192.168.1.1
node test_engine.js rollback 192.168.1.1
```

## Menambah model/build HG lain

1. Siapkan hook final + hook bawaan pabrik di `hooks/`.
2. Buat profil JSON baru di `profiles/` (ikuti `hg6243c_rp2726.json`).
3. Uji `check`, `install`, `rollback` di lab sebelum distribusi.

## Keamanan

- Password admin default ada di profil untuk kemudahan lapangan — sebaiknya
  segera diganti setelah instalasi.
- Bootstrap membuka root shell LAN sementara di port 27. App selalu mencoba
  cleanup; periksa log bila ada peringatan “Port debug 27 masih terbuka”.
- Setelah instalasi, pastikan port 23/26/27 tertutup dan password admin/ACS kuat.
- Jangan flash firmware hasil repack. Factory reset / upgrade firmware resmi
  dapat menghapus hook; pasang ulang bila perlu.
- Repo ini publik dan berisi detail teknis exploit Config Restore; gunakan
  secara bertanggung jawab hanya pada perangkat yang berwenang.
