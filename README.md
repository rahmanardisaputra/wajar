<div align="center">

# 📱 WAJAR — WhatsApp untuk HP Jadul
### Hidupkan Kembali HP Java (Nokia / J2ME) & BlackBerry OS (BBOS) dengan WhatsApp!

[![HP Java J2ME](https://img.shields.io/badge/HP_Java_J2ME-CLDC_1.1_%2F_MIDP_2.0-124191?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar#2-aplikasi-hp-java--nokia-j2me)
[![BlackBerry OS](https://img.shields.io/badge/BlackBerry-BBOS_5%2F6%2F7_Universal-111111?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar#3-aplikasi-blackberry-bbos-universal)
[![Android](https://img.shields.io/badge/Android-Tanpa_Root_(ARM64)-25D366?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar#1-aplikasi-hp-android)

<br/>

[**⬇️ Pusat Download**](#-pusat-download-1-klik) &nbsp;•&nbsp;
[**🧭 Pilih Mode**](#-bingung-pilih-yang-mana) &nbsp;•&nbsp;
[**📖 Cara Install**](#-panduan-pasang-langkah-demi-langkah) &nbsp;•&nbsp;
[**⌨️ Tombol Pintas**](#%EF%B8%8F-tombol-pintas) &nbsp;•&nbsp;
[**❓ Tanya Jawab**](#-tanya-jawab-faq) &nbsp;•&nbsp;
[**🛠️ Developer**](#%EF%B8%8F-untuk-developer)

</div>

---

## 🧭 Bingung Pilih yang Mana?

WAJAR menyediakan **3 pilihan cara pakai** — cukup pilih yang paling cocok dengan kebutuhan kamu:

| Pilihan | 🔵 Mode Bluetooth (Smartwatch) | 🟢 Mode Online (Server di HP Android) | 🟣 Mode Online (VPS / Laptop) |
| :--- | :--- | :--- | :--- |
| **Cocok Untuk** | **Pemula (paling gampang!)** | **Keluar rumah bawa Nokia/BB saja** | Pengguna teknis / *self-host* |
| **Perangkat HP Jadul** | HP Java (Nokia, Sony Ericsson, dll.) ber-Bluetooth | **HP Java (J2ME)** & **BlackBerry (BBOS)** | **HP Java (J2ME)** & **BlackBerry (BBOS)** |
| **Butuh Server / VPS?** | **Tidak** | **Tidak** (HP Android jadi server!) | Ya (VPS / PC Node.js) |
| **Internet di HP Jadul** | **Tidak perlu** (tanpa SIM pun bisa) | Perlu Wi-Fi / paket data (2G/3G) | Perlu Wi-Fi / paket data (2G/3G) |
| **Jarak Pemakaian** | Dekat HP Android (±10 m) | **Bebas jarak** (di mana saja) | **Bebas jarak** (di mana saja) |
| **Kirim/Lihat Foto & Chat Baru** | Balas chat dari notif masuk | **Lengkap** (foto, kontak, grup, centang) | **Lengkap** (+ VN & video 3GP) |
| **Yang Perlu Di-download** | `wajar-bridge-bluetooth.apk` + `nokiawabt.jar` | `woka-wa-server.apk` + `NokiaWA.jar` / `BBWA` | Folder `server/` + `NokiaWA.jar` / `BBWA` |

---

## ⬇️ Pusat Download (1-Klik)

> **Tips:** Semua tombol hijau di bawah langsung mengunduh file siap pasang dari folder [`release/`](release/).

### 1. Aplikasi HP Android
*(Pilih sesuai mode yang ingin kamu pakai — keduanya berjalan **tanpa root**)*

| Aplikasi Android | Fungsi | Ukuran | Download |
| :--- | :--- | :---: | :---: |
| **WAJAR Bluetooth Bridge** | Jembatan Bluetooth untuk **Mode Smartwatch** (0% izin internet, 100% privasi lokal) | 12 MB | [![Download APK BT](https://img.shields.io/badge/⬇️_Download_APK-0284C7?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar/raw/main/release/android/wajar-bridge-bluetooth.apk) |
| **Woka WA Mini-Server** *(v1.2.2)* | **Mini-Server WhatsApp mandiri** di HP Android ARM64 (Node.js + Cloudflare Tunnel Gratis/Token + Resize Foto + Centang 1/2/Biru) | 66 MB | [![Download APK Server](https://img.shields.io/badge/⬇️_Download_APK-25D366?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar/raw/main/release/android/woka-wa-server.apk) |

---

### 2. Aplikasi HP Java / Nokia (J2ME)
*(Universal untuk HP Java yang mendukung **CLDC 1.1 / MIDP 2.0** — Nokia S40, Sony Ericsson, Samsung Java, dll.)*

| Aplikasi HP Java | Mode | Ukuran | Download `.jar` | Download `.jad` *(opsional)* |
| :--- | :--- | :---: | :---: | :---: |
| **NokiaWABT** | 🔵 **Mode Bluetooth** *(pasangan WAJAR Bluetooth Bridge)* | 27 KB | [![Download nokiawabt.jar](https://img.shields.io/badge/⬇️_nokiawabt.jar-0284C7?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar/raw/main/release/nokia-bluetooth/nokiawabt.jar) | [`nokiawabt.jad`](https://github.com/rahmanardisaputra/wajar/raw/main/release/nokia-bluetooth/nokiawabt.jad) |
| **NokiaWA** | 🟢 **Mode Online** *(pasangan Woka WA Server / VPS — kamera, foto, kontak, pairing)* | 53 KB | [![Download NokiaWA.jar](https://img.shields.io/badge/⬇️_NokiaWA.jar-25D366?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar/raw/main/release/nokia-online/NokiaWA.jar) | [`NokiaWA.jad`](https://github.com/rahmanardisaputra/wajar/raw/main/release/nokia-online/NokiaWA.jad) |

---

### 3. Aplikasi BlackBerry (BBOS Universal)
*(Universal untuk semua **BlackBerry OS 5 / 6 / 7** — adaptif berbagai resolusi layar, mendukung Touchscreen, Trackpad/Trackball & QWERTY, tanpa BIS, bisa **Minimize**, **Centang 1/2/Biru**, dan **Foto langsung tampil di chat**)*

| Aplikasi BlackBerry | Keterangan | Ukuran | Download `.jar` | Download `.jad` *(WAJIB)* |
| :--- | :--- | :---: | :---: | :---: |
| **WokaBBWA** | 🟢 **Mode Online** *(pasangan Woka WA Server / VPS)* | 39 KB | [![Download BBWA.jar](https://img.shields.io/badge/⬇️_BBWA.jar-111111?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar/raw/main/release/blackberry/BBWA.jar) | [![Download BBWA.jad](https://img.shields.io/badge/⬇️_BBWA.jad-075E54?style=for-the-badge)](https://github.com/rahmanardisaputra/wajar/raw/main/release/blackberry/BBWA.jad) |

> ⚠️ **Penting untuk BlackBerry:** Download **KEDUA file (`BBWA.jar` dan `BBWA.jad`)** lalu taruh di **satu folder yang sama** di kartu memori (MicroSD). Saat meng-install dari **Files** di BlackBerry, klik file **`BBWA.jad`**-nya.

---

<details>
<summary><b>🧰 Bonus Utilitas J2ME Tambahan (MiniBrowser & NetLab)</b> — klik untuk buka</summary>

<br/>

| Aplikasi | Kegunaan | Download `.jar` | Download `.jad` |
| :--- | :--- | :---: | :---: |
| **MiniBrowser** | Browser teks ringan untuk HP Java J2ME | [`MiniBrowser.jar`](https://github.com/rahmanardisaputra/wajar/raw/main/release/tools/MiniBrowser.jar) (`5.8 KB`) | [`MiniBrowser.jad`](https://github.com/rahmanardisaputra/wajar/raw/main/release/tools/MiniBrowser.jad) |
| **NetLab** | Alat uji koneksi HTTP/Socket di HP Java J2ME | [`NetLab.jar`](https://github.com/rahmanardisaputra/wajar/raw/main/release/tools/NetLab.jar) (`7.0 KB`) | [`NetLab.jad`](https://github.com/rahmanardisaputra/wajar/raw/main/release/tools/NetLab.jad) |

</details>

---

## 📖 Panduan Pasang (Langkah demi Langkah)

<details open>
<summary><b>🔵 Panduan 1 — Mode Bluetooth / Smartwatch (Nokia + Android)</b></summary>

1. **Di HP Android:**
   - Download & install **[`wajar-bridge-bluetooth.apk`](https://github.com/rahmanardisaputra/wajar/raw/main/release/android/wajar-bridge-bluetooth.apk)**.
   - Buka aplikasi **NokiaWA Smartwatch** dan selesaikan checklist izin:
     1. **Izin Bluetooth & Notifikasi** → *Izinkan*
     2. **Akses Notifikasi WA** → aktifkan **NokiaWA Smartwatch Bridge**
     3. **Baterai Tanpa Batas** → *Izinkan*
   - Tekan **Start Bridge**, lalu tekan **Buat Terlihat di Scan BT (120 dtk)**.
2. **Di HP Nokia / Java:**
   - Salin **[`nokiawabt.jar`](https://github.com/rahmanardisaputra/wajar/raw/main/release/nokia-bluetooth/nokiawabt.jar)** ke kartu memori / memori HP Nokia lalu buka.
   - Pilih **Scan Android** → pilih nama HP Android kamu.
   - Selesai! Setup cuma 1 kali; selanjutnya otomatis tersambung saat dibuka.

</details>

<details open>
<summary><b>🟢 Panduan 2 — Mode Online Mandiri di HP Android (Nokia & BlackBerry)</b></summary>

1. **Di HP Android (sebagai Mini-Server):**
   - Download & install **[`woka-wa-server.apk`](https://github.com/rahmanardisaputra/wajar/raw/main/release/android/woka-wa-server.apk)** *(khusus Android ARM64, Android 8+)*.
   - Buka **Woka WA Mini-Server**, tekan **Izinkan** pada banner optimasi baterai agar server tetap hidup saat layar mati.
   - Di **Kartu 1**, atur **PIN Akses** (4–6 digit, default `1234`) lalu pilih mode koneksi di **Kartu 3**:
     - **Mode 1 — Gratis (Quick Tunnel):** langsung jalan, otomatis dapat alamat `https://xxxx.trycloudflare.com` *(berubah tiap server restart)*.
     - **Mode 2 — Subdomain Permanen (Token):** masukkan token Cloudflare Tunnel kamu agar alamat tetap & tidak berubah.
   - Tekan **Start Server**.
   - Di **Kartu 2**, masukkan nomor WhatsApp kamu (`628xxx`) → tekan **Minta Kode Pairing** → masukkan kode 8 digit yang muncul ke **WhatsApp HP Utama → Perangkat Tertaut → Tautkan dengan nomor telepon**.
2. **Di HP Nokia (`NokiaWA.jar`):**
   - Salin **[`NokiaWA.jar`](https://github.com/rahmanardisaputra/wajar/raw/main/release/nokia-online/NokiaWA.jar)** ke HP Nokia lalu buka.
   - Masukkan **URL Server** dengan awalan **`http://`** *(contoh: `http://nama-domain.com` — jangan `https://` karena HP jadul tidak mendukung TLS 1.3; data tetap terenkripsi penuh dengan ChaCha20 + HMAC-SHA256)*.
   - Masukkan **PIN Server** sama persis dengan PIN di APK Android → tekan **Hubungkan**.

</details>

<details open>
<summary><b>🍓 Panduan 3 — Cara Install & Pakai di BlackBerry (BBOS Universal)</b></summary>

1. Pastikan server Android (**Woka WA Mini-Server**) sudah berjalan dan WhatsApp sudah **Connected**.
2. Download **kedua file** **[`BBWA.jar`](https://github.com/rahmanardisaputra/wajar/raw/main/release/blackberry/BBWA.jar)** dan **[`BBWA.jad`](https://github.com/rahmanardisaputra/wajar/raw/main/release/blackberry/BBWA.jad)**, lalu salin keduanya ke **satu folder yang sama** di kartu MicroSD BlackBerry (misal `Media Card/BlackBerry/apps/`).
3. Di BlackBerry, buka **Files → Media Card → folder tersebut**, lalu klik **`BBWA.jad`** → pilih **Download / Install**.
4. Buka aplikasi **WokaBBWA** (di folder *Downloads*), tekan tombol **Set** (atau huruf **`S`**):
   - **URL Server (HTTP):** `http://<alamat-tunnel-kamu>` *(pakai `http://`)*
   - **PIN Server:** samakan dengan PIN di aplikasi Android (default `1234`)
   - **Jalur Internet (Tanpa BIS):** pilih **Auto (Wi-Fi → Direct TCP)**. Jika memakai paket data seluler, pastikan APN operator sudah diisi di *Options → Device → Advanced System Settings → TCP IP* (atau di kolom **APN Seluler**).
   - Aktifkan **Notifikasi Background** → tekan **Simpan & Tes**.
5. **Cara Minimize di BlackBerry:** Tekan tombol **Bg** di kanan bawah, tekan huruf **`B`**, atau tekan tombol **Back** di halaman daftar chat. Aplikasi tetap aktif di background dan akan berbunyi + menampilkan pop-up saat ada chat WA baru masuk!

</details>

<details>
<summary><b>🟣 Panduan 4 — Menjalankan Server di VPS / Laptop Sendiri (Opsional)</b></summary>

Prasyarat: **Node.js 20+** (plus ImageMagick `convert` & `ffmpeg` jika ingin kompresi media/VN/video 3GP penuh).

```bash
cd server
npm install
AUTH_PIN="GantiDenganPinKuat123" PORT=3000 npm start
```
- Kelola alias nama kontak via browser: `http://<ALAMAT-SERVER>:3000/contacts` (Password = `AUTH_PIN`).

</details>

---

## ⌨️ Tombol Pintas

| Layar | 📟 HP Java Keypad (`NokiaWA` / `NokiaWABT`) | 🍓 BlackBerry QWERTY (`WokaBBWA`) |
| :--- | :--- | :--- |
| **Daftar Chat** | `2`/`8` Pilih • `4`/`6` Pindah Tab • `5` Buka • `#` Refresh • `*`/`0` Ganti Halaman | **Tap layar / Trackpad / Trackball** Pilih & Buka • **`R`** Refresh • **`N`** Chat Baru • **`S`** Pengaturan • **`P`** Pairing • **`B` / Back** Minimize • `[`/`]` Halaman |
| **Ruang Chat** | `2`/`8` Scroll • `5` Balas • `#` Refresh • `*` Muat Pesan Lama | **Geser layar / Trackpad / Trackball** Scroll • **Langsung ketik huruf di QWERTY** untuk balas • **Tap / klik foto** untuk lihat fullscreen • **Back** Kembali |

---

## ❓ Tanya Jawab (FAQ)

<details>
<summary><b>Apakah HP Android harus di-root untuk menjalankan Woka WA Mini-Server?</b></summary>
<br/>
<b>Tidak perlu root sama sekali.</b> Seluruh runtime (Node.js ARM64 & Cloudflare Tunnel) berjalan aman di dalam sandbox aplikasi standar Android 8–15.
</details>

<details>
<summary><b>Kenapa di Nokia / BlackBerry harus pakai <code>http://</code> bukan <code>https://</code>? Apakah aman?</b></summary>
<br/>
HP Nokia S40 dan BlackBerry OS 7 tidak mendukung sertifikat TLS 1.2/1.3 modern sehingga koneksi <code>https://</code> akan ditolak. Sebagai gantinya, seluruh data chat, PIN, dan foto di <code>POST /j2me/rpc</code> <b>sudah dienkripsi end-to-end dengan ChaCha20 + HMAC-SHA256</b> yang kuncinya diturunkan dari PIN kamu.
</details>

<details>
<summary><b>Apakah BlackBerry bisa jalan tanpa paket BIS (yang sudah ditutup)?</b></summary>
<br/>
<b>Bisa!</b> <code>WokaBBWA</code> secara otomatis menambahkan parameter transport <code>;interface=wifi</code> (Wi-Fi) dan <code>;deviceside=true</code> (Direct TCP seluler) sehingga tidak bergantung pada server BIS BlackBerry.
</details>

<details>
<summary><b>Apakah riwayat chat disimpan di memori server Android?</b></summary>
<br/>
<b>Tidak.</b> Riwayat chat, pesan, dan thumbnail foto disimpan <b>hanya di RAM</b> (maksimal 20 chat & 20 pesan/chat) dan otomatis hilang saat server dimatikan. Penyimpanan internal hanya menyimpan sesi login WhatsApp (<code>auth_info</code>) agar tidak perlu pairing ulang.
</details>

---

## 🛠️ Untuk Developer

<details>
<summary><b>Struktur Folder Source Code & Cara Build Ulang</b> — klik untuk buka</summary>

```text
wajar/
├── release/                # Semua file siap pakai (.apk, .jar, .jad)
│   ├── android/            # wajar-bridge-bluetooth.apk & woka-wa-server.apk
│   ├── nokia-bluetooth/    # nokiawabt.jar & nokiawabt.jad
│   ├── nokia-online/       # NokiaWA.jar & NokiaWA.jad
│   ├── blackberry/         # BBWA.jar & BBWA.jad
│   └── tools/              # MiniBrowser & NetLab
├── apk/                    # Source Android (Mode Bluetooth Bridge) -> ./gradlew assembleDebug
├── apk_wokawaserver/       # Source Android (Woka WA Mini-Server)  -> ./gradlew assembleDebug
├── j2me_bt/                # Source J2ME Nokia Mode Bluetooth       -> ./j2me_bt/build.sh
├── j2me/                   # Source J2ME Nokia Mode Online          -> ./j2me/build.sh
├── apk_bb_wa/              # Source J2ME BlackBerry OS Universal   -> ./apk_bb_wa/build.sh
├── server/                 # Source Server Node.js mandiri untuk VPS
├── j2me_browser/           # Source MiniBrowser J2ME
└── j2me_netlab/            # Source NetLab J2ME
```

</details>

---

<div align="center">
<sub>Dibuat dengan ❤️ oleh <b>WokaProject</b> — Menjaga HP legendaris tetap terhubung di era modern.</sub>
</div>
