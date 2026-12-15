# WokaBBWA — Klien WhatsApp untuk BlackBerry Bold 9900 (Dakota / BBOS 7)

Klien Java ME khusus **BlackBerry Bold 9900 (Dakota, BBOS 7.0 / 7.1)** yang terhubung langsung ke server WhatsApp Bridge Android (`com.woka.waserver`) melalui endpoint terenkripsi `POST /j2me/rpc` (**ChaCha20 + HMAC-SHA256**).

## Fitur Utama untuk BB Dakota 9900
- **Jalur Koneksi Tanpa BIS (Anti Mati BIS):**
  - **Auto (Wi-Fi → Direct TCP)** *(default)*: otomatis memakai `;interface=wifi` saat terhubung Wi-Fi dan otomatis beralih ke `;deviceside=true` saat memakai paket data seluler.
  - **Wi-Fi Saja (`;interface=wifi`)**
  - **Seluler Direct TCP (`;deviceside=true[;apn=...]`)** dengan kolom APN opsional.
  - **Standar / Emulator** (tanpa suffix transport).
- **Minimize & Multitasking Background (BBOS 7):**
  - Tekan tombol **Bg** di pojok kanan bawah, shortcut huruf **`B`**, tombol **Menu → Minimize (Background)**, atau tombol merah **End Call**.
  - Thread `SYNC` long-polling tetap berjalan di background dan otomatis memicu **getar, suara notifikasi, dan lampu layar** saat ada pesan baru masuk.
- **UI Landscape 640×480 (Touchscreen + Optical Trackpad + QWERTY):**
  - Ketuk langsung tab **Chat / Grup / Kontak**, geser layar untuk scroll, dan ketuk bubble foto untuk melihat gambar penuh.
  - Di ruang chat, cukup **langsung mengetik huruf apa saja di keyboard fisik QWERTY** untuk langsung membuka kotak balas (huruf pertama langsung terisi).
  - Shortcut keyboard di daftar chat: `R` (Refresh), `N` (Chat Baru), `S` (Pengaturan), `P` (Pairing 8 Digit), `B` (Minimize ke Background), `[` / `]` (Halaman sebelumnya / berikutnya).
- **Kamera & Foto:** Mendukung lihat foto terkompresi dari Native Media Bridge Android serta jepret & kirim foto kamera BB.

## Cara Build
```bash
./build.sh
```
Hasil build ada di:
- `dist/BBWA.jar`
- `dist/BBWA.jad`

*(Opsional)* Jika ingin membungkus ke format native `.cod` + `.alx` memakai BlackBerry Java SDK 7.1 (`rapc.jar`):
```bash
BB_SDK=/path/to/BB_JDE_7.1 ./build_cod.sh
```

## Cara Install di BlackBerry Bold 9900 (Dakota)
### Cara 1: Lewat Kartu MicroSD (Paling Mudah)
1. Salin **kedua file** `dist/BBWA.jad` dan `dist/BBWA.jar` ke dalam satu folder yang sama di kartu memori (misal `SDCard/BlackBerry/apps/`).
2. Di BB 9900, buka **Files (File Manager) → Media Card → folder tersebut**.
3. Klik **`BBWA.jad`** (bukan `.jar`), lalu pilih **Download / Install**.
4. Ikon **WokaBBWA** akan muncul di folder **Downloads** di Home Screen.

### Cara 2: Lewat Browser OTA
1. Taruh `BBWA.jad` dan `BBWA.jar` di satu direktori web server HTTP (pastikan MIME type `.jad` = `text/vnd.sun.j2me.app-descriptor` dan `.jar` = `application/java-archive`).
2. Buka `http://<host>/BBWA.jad` dari BlackBerry Browser lalu tekan **Download**.

## Pengaturan Awal di BB 9900
1. Buka **WokaBBWA → Set** (atau tekan tombol **`S`**).
2. Isi **URL Server (HTTP)** sesuai alamat server Android kamu (contoh: `http://nokia-ardi.wokaproject.id` — gunakan `http://`, payload tetap terenkripsi penuh dengan ChaCha20 + HMAC-SHA256).
3. Isi **PIN Server** sama persis dengan PIN di aplikasi Android `Woka WA Server` (default: `1234`).
4. Pilih jalur internet **Auto (Wi-Fi → Direct TCP)**. Jika pakai paket data seluler, isi APN operator di **Options → Device → Advanced System Settings → TCP IP** (atau isi di kolom **APN Seluler** di Pengaturan WokaBBWA).
5. Pilih **Simpan & Tes**.
