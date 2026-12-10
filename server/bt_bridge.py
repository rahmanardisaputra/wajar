#!/usr/bin/env python3
"""
Bluetooth RFCOMM (SPP) Bridge untuk Nokia X2-02 -> Server Baileys (http://127.0.0.1:3000)
Tidak memerlukan paket data / APN di HP.
"""
import os
import socket
import subprocess
import threading
import urllib.parse
import urllib.request
import urllib.error

CHANNEL = int(os.environ.get("BT_CHANNEL", "4"))
API_BASE = os.environ.get("API_BASE", "http://127.0.0.1:3000").rstrip("/")


def register_sdp(channel: int):
    """Daftarkan layanan Serial Port (UUID 0x1101) via sdptool jika tersedia."""
    try:
        subprocess.run(
            ["sdptool", "add", f"--channel={channel}", "SP"],
            check=False,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        print(f"[BT] SDP Serial Port didaftarkan pada channel {channel}")
    except Exception as e:
        print(f"[BT] Info sdptool: {e}")


def call_http(method: str, path: str, form_data: dict | None = None) -> str:
    url = f"{API_BASE}{path}"
    data = None
    headers = {}
    if form_data is not None:
        data = urllib.parse.urlencode(form_data).encode("utf-8")
        headers["Content-Type"] = "application/x-www-form-urlencoded"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            return resp.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", errors="replace")
        return body if body else f"ERR|HTTP {e.code}"
    except Exception as e:
        return f"ERR|Server lokal tidak aktif ({e})"


def handle_command(line: str) -> str:
    parts = line.split("|", 3)
    cmd = parts[0].strip().upper()
    if cmd == "STATUS" and len(parts) >= 2:
        pin = urllib.parse.quote(parts[1])
        return call_http("GET", f"/j2me/status?pin={pin}")
    if cmd == "CHATS" and len(parts) >= 2:
        pin = urllib.parse.quote(parts[1])
        return call_http("GET", f"/j2me/chats?pin={pin}")
    if cmd == "CONTACTS" and len(parts) >= 2:
        pin = urllib.parse.quote(parts[1])
        return call_http("GET", f"/j2me/contacts?pin={pin}")
    if cmd == "MSGS" and len(parts) >= 3:
        pin = urllib.parse.quote(parts[1])
        jid = urllib.parse.quote(parts[2])
        return call_http("GET", f"/j2me/messages?pin={pin}&jid={jid}")
    if cmd == "SEND" and len(parts) >= 4:
        return call_http("POST", "/j2me/send", {"pin": parts[1], "to": parts[2], "text": parts[3]})
    return "ERR|Perintah tidak dikenal"


def fetch_media_bytes(pin: str, media_id: str) -> bytes:
    url = f"{API_BASE}/j2me/media/{urllib.parse.quote(media_id)}?pin={urllib.parse.quote(pin)}"
    req = urllib.request.Request(url, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            return resp.read()
    except Exception:
        return b""


def serve_client(client_sock, client_info):
    print(f"[BT] Nokia terhubung: {client_info}")
    rfile = client_sock.makefile("rb")
    try:
        for raw in rfile:
            line = raw.decode("utf-8", errors="replace").rstrip("\r\n")
            if not line:
                continue
            parts = line.split("|", 3)
            if parts[0].strip().upper() == "IMG" and len(parts) >= 3:
                data = fetch_media_bytes(parts[1], parts[2])
                header = f"BYTES|{len(data)}\n".encode("utf-8")
                client_sock.sendall(header + data)
                continue
            resp = handle_command(line)
            lines = resp.splitlines()
            if not lines:
                lines = ["ERR|Respon kosong"]
            payload = f"LEN|{len(lines)}\n" + "\n".join(lines) + "\n"
            client_sock.sendall(payload.encode("utf-8"))
    except Exception as e:
        print(f"[BT] Koneksi terputus ({client_info}): {e}")
    finally:
        try:
            rfile.close()
        except Exception:
            pass
        try:
            client_sock.close()
        except Exception:
            pass
        print(f"[BT] Menunggu koneksi berikutnya...")


def main():
    register_sdp(CHANNEL)
    srv = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
    srv.bind(("00:00:00:00:00:00", CHANNEL))
    srv.listen(2)
    print(f"[BT] Bridge Bluetooth aktif di RFCOMM channel {CHANNEL}")
    print(f"[BT] Pastikan server.js berjalan di {API_BASE}")
    try:
        while True:
            client_sock, client_info = srv.accept()
            t = threading.Thread(target=serve_client, args=(client_sock, client_info), daemon=True)
            t.start()
    except KeyboardInterrupt:
        print("\n[BT] Dihentikan.")
    finally:
        srv.close()


if __name__ == "__main__":
    main()
