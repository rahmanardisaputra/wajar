# WAJAR — WhatsApp untuk Nokia X2-02 & HP Java (J2ME)

Aplikasi klien WhatsApp ringan untuk HP jadul **Nokia X2-02** (Series 40) dan HP Java lain yang mendukung **CLDC 1.1 / MIDP 2.0**.

Proyek ini menyediakan **2 versi** yang bisa dipilih sesuai kebutuhan Anda:

| Fitur | Versi 1: Bluetooth (Mode Smartwatch) | Versi 2: Server Mandiri (2G Direct) |
| :--- | :--- | :--- |
| **File Utama** | `wajar-bridge.apk` (Android) + `j2me_bt/dist/nokiawabt.jar` | `server/` (Node.js) + `j2me/dist/NokiaWA.jar` |
| **Cocok Untuk** | **Pengguna umum (paling mudah)** | Pengguna teknis / *self-host* VPS |
| **Butuh Server / VPS?** | **Tidak** (100% lokal di HP Anda) | Ya (VPS / laptop yang menjalankan Node.js) |
| **Butuh Paket Data di Nokia?** | **Tidak** (bahkan bisa tanpa kartu SIM) | Ya (internet 2G / EDGE di HP Nokia) |
| **Risiko Akun WA** | **0%** (memakai WhatsApp resmi di Android) | Menggunakan *unofficial API* (Baileys) |
| **Jarak Pemakaian** | Dekat HP Android (jangkauan Bluetooth ±10 m) | **Mandiri** (bisa keluar rumah bawa Nokia saja) |
| **Mulai Chat Baru & Foto** | Hanya balas chat yang masuk notifikasi | Bisa pilih kontak/nomor baru + lihat foto terkompres |

---

## Versi 1: Mode Bluetooth / Smartwatch (Tanpa Server)

Cara kerja mirip *smartwatch*: aplikasi Android membaca notifikasi WhatsApp resmi lewat `NotificationListenerService` dan membalasnya lewat *Direct Reply* (`RemoteInput`), lalu mengirimkannya ke HP Nokia lewat **Bluetooth SPP (JSR-82)**.

> **Privasi 100% Lokal:** Aplikasi Android (`apk/`) sengaja dibuat **tanpa izin `INTERNET`**, sehingga dijamin tidak ada data chat yang dikirim ke luar perangkat Anda.

### Cara Pakai Versi Bluetooth
1. **Pasang Aplikasi Android Bridge (`wajar-bridge.apk`):**
   - Unduh dan install **`wajar-bridge.apk`** di HP Android Anda *(atau build sendiri dari folder `apk/` via `cd apk && ./gradlew assembleDebug`)*.
   - Buka **NokiaWA Smartwatch** dan selesaikan **Checklist 3 Langkah**:
     1. **Izin Bluetooth & Notif** → *Izinkan*
     2. **Akses Notifikasi WA** → *Buka* lalu aktifkan **NokiaWA Smartwatch Bridge**
     3. **Baterai Tanpa Batas** → *Atur* (agar tidak dimatikan di latar belakang)
   - Tekan **Start Bridge**, lalu tekan **Buat Terlihat di Scan BT (120 dtk)** untuk setup pertama kali.
2. **Pasang di HP Nokia / J2ME:**
   - Unduh dan salin `j2me_bt/dist/nokiawabt.jar` (dan opsional `j2me_bt/dist/nokiawabt.jad`) ke microSD / memori HP Nokia (via kabel USB / card reader microSD).
   - Buka **NokiaWABT** → pilih **Scan Android** → pilih nama HP Android Anda.
   - Setup cukup dilakukan **1 kali**; pembukaan berikutnya otomatis menyambung ulang langsung dari *splash screen*.

---

## Versi 2: Mode Server Mandiri (2G Direct + Enkripsi)

Cocok jika Anda ingin memakai Nokia X2-02 **sendirian tanpa membawa HP Android**, dengan server bridge Node.js (`@whiskeysockets/baileys`) yang Anda jalankan sendiri.

### Fitur Keamanan & Performa Versi Server
- **Zero-Persistence Chat:** Riwayat pesan & daftar chat hanya disimpan di RAM server (otomatis terhapus berdasarkan TTL, default 6 jam). Disk server hanya menyimpan sesi login (`server/auth_info/`) dan alias nama kontak (`server/contacts.json`).
- **Enkripsi End-to-End 2G (`POST /j2me/rpc`):** Seluruh paket request/response (PIN, daftar chat, pesan, foto, QR) dienkripsi memakai **RFC 8439 ChaCha20 + HMAC-SHA256** (*Encrypt-then-MAC*) dengan kunci dari `AUTH_PIN`.
- **Kompresi Foto Otomatis:** Foto masuk dikompres via ImageMagick (`convert`) ke baseline JPEG kecil (`max 160×160`, kualitas `35%`) dan otomatis dihapus dari disk setelah 5 menit / 60 detik pasca diunduh.
- **Proteksi Admin & Rate Limit:** Halaman manajemen nama kontak (`/contacts`) dilindungi HTTP Basic Auth (password = `AUTH_PIN`) + blokir IP otomatis setelah 5× salah PIN.
- **Login Langsung dari Nokia:** Tampilkan **QR Code PNG 200×200** di layar Nokia atau gunakan **Kode Pairing 8 Digit** tanpa perlu membuka terminal server.

### Cara Pakai Versi Server
1. **Jalankan Server (`server/`):**
   Prasyarat: Node.js 20+ dan ImageMagick (`convert`).
   ```bash
   cd server
   npm install
   AUTH_PIN="GantiDenganPinKuat123" PORT=3000 npm start
   ```
   - Halaman atur alias nama kontak/grup: `http://<ALAMAT-SERVER>:3000/contacts` (Username bebas, Password = `AUTH_PIN`).
   - Pastikan server dapat diakses lewat HTTP oleh HP Nokia (isi paket tetap terenkripsi ChaCha20 + HMAC-SHA256).
2. **Pasang di HP Nokia / J2ME:**
   - Salin `j2me/dist/NokiaWA.jar` dan `j2me/dist/NokiaWA.jad` ke microSD / memori HP.
   - Buka **NokiaWA**, isi **URL Server** (contoh: `http://your-server.example.com`) dan **Kunci/PIN Server** (`AUTH_PIN`), lalu tekan **Hubungkan**.
   - Jika WhatsApp belum tertaut, layar HP otomatis menampilkan **QR Code** (atau pilih **Options → Kode 8 Digit**).

---

## Shortcut Keypad Nokia (Berlaku di Kedua Versi)
- **Di Daftar Chat (`CHAT` & `GRUP` terpisah, 6 chat/halaman):**
  - `Atas / Bawah` (`2` / `8`): Pilih chat (sorotan biru terang)
  - `Kiri / Kanan` (`4` / `6`): Pindah tab **CHAT** ↔ **GRUP**
  - `Tengah` (`5`): Buka chat
  - `#`: Refresh instan
  - `*` / `0`: Halaman sebelumnya / berikutnya
- **Di Ruang Chat (8 pesan/muat):**
  - `Atas / Bawah` (`2` / `8`): Scroll pesan
  - `Tengah` (`5`): Langsung **Balas**
  - `#`: Refresh pesan terbaru
  - `*`: Muat 8 pesan lebih lama (*Load More*)

---

## Struktur Folder & Build Ulang
- `wajar-bridge.apk` — File APK siap pasang untuk HP Android (Bluetooth Bridge Mode Smartwatch).
- `apk/` — Source project Android Studio (Kotlin + Jetpack Compose) untuk `wajar-bridge.apk` (`cd apk && ./gradlew assembleDebug`).
- `j2me_bt/` — Source & hasil build **Versi Bluetooth** (`./j2me_bt/build.sh` → `j2me_bt/dist/nokiawabt.jar`).
- `server/` — Server Node.js + Baileys untuk **Versi Server Mandiri**.
- `j2me/` — Source & hasil build **Versi Server 2G** (`./j2me/build.sh` → `j2me/dist/NokiaWA.jar`).
- `j2me_browser/` & `j2me_netlab/` — Utilitas J2ME tambahan (*MiniBrowser* & *NetLab* penguji konektivitas).
