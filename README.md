# Nokia X2-02 WhatsApp (J2ME + Baileys)

Proyek klien WhatsApp ringan untuk feature phone **Nokia X2-02** (Series 40, CLDC 1.1 / MIDP 2.0) yang terhubung ke server bridge Node.js berbasis `@whiskeysockets/baileys`.

## Struktur Proyek
- **`server/`** — Server bridge Node.js + Express + Baileys v7:
  - **Zero-Persistence Chat:** Riwayat chat & pesan hanya disimpan sementara di RAM (dengan TTL otomatis, default 6 jam) — disk hanya menyimpan `auth_info/` dan kamus alias kontak (`contacts.json`).
  - **Enkripsi Jalur 2G (`POST /j2me/rpc`):** Seluruh paket request/response terenkripsi **RFC 8439 ChaCha20 + HMAC-SHA256** (*Encrypt-then-MAC*) menggunakan kunci dari `AUTH_PIN`.
  - **Kompresi Gambar Otomatis:** Foto masuk dikompres via ImageMagick (`convert`) ke baseline JPEG kecil (`max 160x160`, quality `35%`) dan otomatis dihapus dari disk setelah 5 menit / 60 detik pasca diunduh.
  - **Halaman Kontak Web (`/contacts`):** Dilindungi HTTP Basic Auth (password = `AUTH_PIN`) + *rate limiter* anti brute-force.
- **`j2me/`** — Klien utama **NokiaWA** (`j2me/dist/NokiaWA.jar` & `.jad`) via internet 2G langsung:
  - Splash screen + auto-connect tersimpan di `RecordStore`.
  - Login langsung dari layar HP: **QR Code PNG 200×200** dan **Kode Pairing 8 Digit**.
  - Tab terpisah **`CHAT`** & **`GRUP`**, pagination 6 chat/halaman, *Load More* 8 pesan/muat, pemilih kontak, dan penampil multi-foto.
  - Shortcut keypad: `#` Refresh, `Kiri/Kanan` pindah tab, `*`/`0` halaman sebelumnya/berikutnya atau *Load More*, `5`/Tengah buka chat atau balas langsung.
- **`j2me_bt/` & `apk/`** — Varian opsional koneksi via **Bluetooth SPP (JSR-82)** melalui aplikasi Android Bridge (`apk/`) atau laptop (`server/bt_bridge.py`).
- **`j2me_browser/` & `j2me_netlab/`** — Utilitas J2ME tambahan (*MiniBrowser* & *NetLab* penguji konektivitas).

---

## 1. Menjalankan Server (`server/`)

Prasyarat: Node.js 20+ dan ImageMagick (`convert`) untuk kompresi gambar.

```bash
cd server
npm install
AUTH_PIN="GantiDenganPinKuat123" PORT=3000 npm start
```

- Atur alias nama kontak/grup di browser: `http://<SERVER>:3000/contacts` (Username bebas, Password = `AUTH_PIN`).
- Akses dari Nokia X2-02 (2G) memakai `http://<ALAMAT-SERVER>` dengan seluruh paket dienkripsi end-to-end memakai **ChaCha20 + HMAC-SHA256**.

---

## 2. Memasang di Nokia X2-02

1. Salin `j2me/dist/NokiaWA.jar` dan `j2me/dist/NokiaWA.jad` ke microSD / memori HP Nokia X2-02.
2. Buka **NokiaWA**, masukkan URL server (contoh: `http://wa.domainanda.com`) dan `AUTH_PIN` yang sama dengan server.
3. Jika server belum tertaut WhatsApp, layar Nokia otomatis menampilkan **QR Code** (atau pilih **Options → Kode 8 Digit**) untuk login langsung dari HP.

---

## 3. Build Ulang JAR (Opsional)

```bash
./j2me/build.sh
```
Output berada di `j2me/dist/NokiaWA.jar` dan `j2me/dist/NokiaWA.jad`.
