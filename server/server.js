const express = require('express');
const pino = require('pino');
const qrcodeTerminal = require('qrcode-terminal');
const QRCode = require('qrcode');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const { execFile } = require('child_process');
const {
  default: makeWASocket,
  useMultiFileAuthState,
  DisconnectReason,
  fetchLatestBaileysVersion,
  downloadMediaMessage
} = require('@whiskeysockets/baileys');

const PORT = Number(process.env.PORT || 3000);
const AUTH_PIN = String(process.env.AUTH_PIN || '1234');
const CHAT_TTL_MS = Number(process.env.CHAT_TTL_HOURS || 6) * 60 * 60 * 1000;
const DISABLE_WEB_CONTACTS = process.env.DISABLE_WEB_CONTACTS === '1';
const MEDIA_TTL_MS = 5 * 60 * 1000; // Hapus media dari disk setelah 5 menit

const AUTH_DIR = path.join(__dirname, 'auth_info');
const CONTACTS_PATH = path.join(__dirname, 'contacts.json');
const LEGACY_DB_PATH = path.join(__dirname, 'db.json');
const MEDIA_DIR = path.join(__dirname, 'media');
const J2ME_DIST_DIR = path.join(__dirname, '..', 'j2me', 'dist');

const MAX_CHATS = 100;
const MAX_MSGS_PER_CHAT = 50;
const MAX_TEXT_LEN = 300;
const MAX_RAW_MEDIA_REFS = 25;

// Kunci enkripsi ChaCha20 + HMAC-SHA256 diturunkan dari AUTH_PIN
const ENC_KEY = crypto.createHash('sha256').update('NOKIAWA-ENC-V1:' + AUTH_PIN, 'utf8').digest();
const MAC_KEY = crypto.createHash('sha256').update('NOKIAWA-MAC-V1:' + AUTH_PIN, 'utf8').digest();

// Pastikan izin direktori ketat (chmod 700) & bersihkan media lama saat startup
function ensureSecureDir(dirPath) {
  if (!fs.existsSync(dirPath)) {
    fs.mkdirSync(dirPath, { recursive: true, mode: 0o700 });
  }
  try { fs.chmodSync(dirPath, 0o700); } catch (_) {}
}

ensureSecureDir(AUTH_DIR);
ensureSecureDir(MEDIA_DIR);
try {
  for (const f of fs.readdirSync(MEDIA_DIR)) {
    try { fs.unlinkSync(path.join(MEDIA_DIR, f)); } catch (_) {}
  }
} catch (_) {}

// ============================================================
// RFC 8439 ChaCha20 + HMAC-SHA256 (Encrypt-then-MAC)
// ============================================================
function rotl32(v, c) {
  return ((v << c) | (v >>> (32 - c))) >>> 0;
}

function quarterRound(s, a, b, c, d) {
  s[a] = (s[a] + s[b]) >>> 0; s[d] = rotl32(s[d] ^ s[a], 16);
  s[c] = (s[c] + s[d]) >>> 0; s[b] = rotl32(s[b] ^ s[c], 12);
  s[a] = (s[a] + s[b]) >>> 0; s[d] = rotl32(s[d] ^ s[a], 8);
  s[c] = (s[c] + s[d]) >>> 0; s[b] = rotl32(s[b] ^ s[c], 7);
}

function chacha20Block(key32, counter, nonce12) {
  const state = new Uint32Array(16);
  state[0] = 0x61707865;
  state[1] = 0x3320646e;
  state[2] = 0x79622d32;
  state[3] = 0x6b206574;
  for (let i = 0; i < 8; i++) {
    state[4 + i] = key32.readUInt32LE(i * 4);
  }
  state[12] = counter >>> 0;
  state[13] = nonce12.readUInt32LE(0);
  state[14] = nonce12.readUInt32LE(4);
  state[15] = nonce12.readUInt32LE(8);

  const w = new Uint32Array(state);
  for (let i = 0; i < 10; i++) {
    quarterRound(w, 0, 4, 8, 12);
    quarterRound(w, 1, 5, 9, 13);
    quarterRound(w, 2, 6, 10, 14);
    quarterRound(w, 3, 7, 11, 15);
    quarterRound(w, 0, 5, 10, 15);
    quarterRound(w, 1, 6, 11, 12);
    quarterRound(w, 2, 7, 8, 13);
    quarterRound(w, 3, 4, 9, 14);
  }

  const out = Buffer.alloc(64);
  for (let i = 0; i < 16; i++) {
    out.writeUInt32LE((w[i] + state[i]) >>> 0, i * 4);
  }
  return out;
}

function chacha20Xor(key32, nonce12, counterStart, inputBuf) {
  const out = Buffer.alloc(inputBuf.length);
  let counter = counterStart >>> 0;
  for (let offset = 0; offset < inputBuf.length; offset += 64) {
    const block = chacha20Block(key32, counter, nonce12);
    counter = (counter + 1) >>> 0;
    const n = Math.min(64, inputBuf.length - offset);
    for (let i = 0; i < n; i++) {
      out[offset + i] = inputBuf[offset + i] ^ block[i];
    }
  }
  return out;
}

function encryptPacket(plainBuf) {
  const nonce = crypto.randomBytes(12);
  const cipher = chacha20Xor(ENC_KEY, nonce, 1, plainBuf);
  const macInput = Buffer.concat([nonce, cipher]);
  const tag = crypto.createHmac('sha256', MAC_KEY).update(macInput).digest().subarray(0, 16);
  return Buffer.concat([nonce, cipher, tag]);
}

function decryptPacket(pktBuf) {
  if (!Buffer.isBuffer(pktBuf) || pktBuf.length < 28) {
    return null;
  }
  const nonce = pktBuf.subarray(0, 12);
  const cipher = pktBuf.subarray(12, pktBuf.length - 16);
  const recvTag = pktBuf.subarray(pktBuf.length - 16);
  const macInput = pktBuf.subarray(0, pktBuf.length - 16);
  const expectedTag = crypto.createHmac('sha256', MAC_KEY).update(macInput).digest().subarray(0, 16);
  if (!crypto.timingSafeEqual(recvTag, expectedTag)) {
    return null;
  }
  return chacha20Xor(ENC_KEY, nonce, 1, cipher);
}

// ============================================================
// Penerjemah Emoji 2-Arah (WA <-> Nokia X2-02 ASCII)
// ============================================================
const EMOJI_TO_ASCII = [
  ['😂', '[ngakak]'], ['🤣', '[ngakak]'], ['😹', '[ngakak]'],
  ['😭', '[nangis]'], ['😢', ':('], ['😥', ':('], ['😔', ':('], ['😞', ':('], ['🥺', ':('],
  ['😀', ':D'], ['😃', ':D'], ['😄', ':D'], ['😁', ':D'], ['😆', 'xD'], ['😅', ':)'],
  ['😊', ':)'], ['🙂', ':)'], ['☺️', ':)'], ['☺', ':)'], ['😌', ':)'], ['🤗', ':)'],
  ['😉', ';)'], ['😜', ';P'], ['😛', ':P'], ['😝', 'xP'], ['😋', ':P'],
  ['😍', '<3'], ['🥰', '<3'], ['😘', ':*'], ['😗', ':*'], ['😚', ':*'],
  ['😎', 'B)'], ['🤓', 'B)'], ['🤔', '[mikir]'], ['🤨', '[hmm]'], ['😐', ':|'], ['😑', '-_-'],
  ['🙄', '[hmm]'], ['😏', ';)'], ['😬', ':S'], ['😮', ':O'], ['😯', ':O'], ['😲', ':O'], ['😱', ':O'], ['🤯', '[kaget]'],
  ['😴', '[ngantuk]'], ['🥱', '[ngantuk]'], ['🤒', '[sakit]'], ['🤕', '[sakit]'], ['🤢', '[mual]'], ['🤧', '[flu]'],
  ['😡', '>:('], ['😠', '>:('], ['🤬', '>:('], ['😤', '>:('],
  ['😇', 'O:)'], ['🥳', '[selamat]'], ['🫡', '[siap]'], ['🤫', '[ssst]'], ['🤭', '[hehe]'],
  ['🙏', '(pray)'], ['🤲', '(doa)'], ['🙌', '[hore]'], ['👏', '[tepuk]'],
  ['👍', '(y)'], ['👎', '(n)'], ['👌', '[ok]'], ['✌️', '[peace]'], ['✌', '[peace]'],
  ['🤞', '[semoga]'], ['🤝', '[deal]'], ['💪', '[semangat]'], ['👋', '[halo]'],
  ['👆', '[atas]'], ['👇', '[bawah]'], ['👉', '->'], ['👈', '<-'], ['👀', '[lihat]'],
  ['❤️', '<3'], ['❤', '<3'], ['🧡', '<3'], ['💛', '<3'], ['💚', '<3'], ['💙', '<3'], ['💜', '<3'], ['🖤', '<3'], ['🤍', '<3'], ['💖', '<3'], ['💕', '<3'], ['💗', '<3'], ['💓', '<3'], ['💞', '<3'],
  ['💔', '</3'], ['💋', ':*'], ['🔥', '[api]'], ['💯', '[100]'],
  ['🎉', '[selamat]'], ['🎊', '[selamat]'], ['🎂', '[ultah]'], ['🎁', '[kado]'], ['🏆', '[juara]'],
  ['✅', '[v]'], ['✔️', '[v]'], ['✔', '[v]'], ['☑️', '[v]'], ['❌', '[x]'], ['❎', '[x]'],
  ['⚠️', '[!]'], ['⚠', '[!]'], ['❗', '[!]'], ['❓', '[?]'], ['⭐', '[*]'], ['🌟', '[*]'], ['✨', '[*]'],
  ['☕', '[kopi]'], ['🍵', '[teh]'], ['🍔', '[makan]'], ['🍕', '[makan]'], ['🍜', '[makan]'], ['🍚', '[makan]'], ['🍽️', '[makan]'],
  ['🚗', '[mobil]'], ['🚕', '[mobil]'], ['🛵', '[motor]'], ['🏍️', '[motor]'], ['✈️', '[pesawat]'], ['✈', '[pesawat]'],
  ['🏠', '[rumah]'], ['🏢', '[kantor]'], ['🕌', '[masjid]'], ['🏥', '[RS]'],
  ['📞', '[telp]'], ['☎️', '[telp]'], ['📱', '[HP]'], ['💻', '[laptop]'], ['📷', '[foto]'], ['📸', '[foto]'],
  ['🎵', '[musik]'], ['🎶', '[musik]'], ['🎤', '[mic]'], ['🎧', '[musik]'],
  ['💰', '[uang]'], ['💵', '[uang]'], ['💸', '[uang]'], ['📄', '[file]'], ['📌', '[pin]'], ['📍', '[lokasi]'],
  ['⏰', '[jam]'], ['⏳', '[tunggu]'], ['☀️', '[cerah]'], ['☀', '[cerah]'], ['🌧️', '[hujan]'], ['☔', '[hujan]'], ['🌙', '[malam]'],
  ['🌸', '[bunga]'], ['🌹', '[bunga]'], ['🌺', '[bunga]']
];

const ASCII_TO_EMOJI = [
  ['(pray)', '🙏'], [':pray:', '🙏'], ['(doa)', '🤲'], [':doa:', '🤲'],
  ['(y)', '👍'], ['(Y)', '👍'], ['(n)', '👎'], ['(N)', '👎'],
  ['</3', '💔'], ['<3', '❤️'],
  [':ngakak:', '😂'], [':nangis:', '😭'], [':api:', '🔥'], [':ok:', '👌'], [':siap:', '🫡'], [':halo:', '👋'],
  ['>:(', '😡'], ['O:)', '😇'], ['B)', '😎'],
  [':D', '😄'], ['xD', '😆'], [':)', '😊'], [';)', '😉'], [':(', '😢'], [':*', '😘'], [':P', '😛'], [':O', '😮']
];

function emojiToNokia(str) {
  if (!str) return '';
  let s = String(str);
  // Buang skin tone modifiers & zero-width joiners agar variasi emoji ikut cocok
  s = s.replace(/[\u{1F3FB}-\u{1F3FF}]/gu, '');
  for (const [emo, rep] of EMOJI_TO_ASCII) {
    if (s.includes(emo)) {
      s = s.split(emo).join(rep);
    }
  }
  s = s.replace(/[\uFE0E\uFE0F\u200D]/g, '');
  // Sisa emoji Unicode tak dikenal -> [emoji] agar tidak muncul kotak [][] di Nokia
  s = s.replace(/[\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\u{2300}-\u{23FF}]+/gu, '[emoji]');
  return s;
}

function escapeRegex(str) {
  return str.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function nokiaToEmoji(str) {
  if (!str) return '';
  let s = String(str);
  for (const [token, emo] of ASCII_TO_EMOJI) {
    const re = new RegExp(`(^|\\s)${escapeRegex(token)}(?=\\s|$|[.,!?])`, 'g');
    s = s.replace(re, `$1${emo}`);
  }
  return s;
}

// ============================================================
// Rate Limiter per IP (blokir 15 menit setelah 5x gagal)
// ============================================================
const failTracker = new Map(); // ip -> { count, resetAt }
const MAX_AUTH_FAILS = 5;
const BLOCK_WINDOW_MS = 15 * 60 * 1000;

function getClientIp(req) {
  const xff = req.headers['x-forwarded-for'];
  if (xff) return String(xff).split(',')[0].trim();
  return req.ip || req.socket?.remoteAddress || 'unknown';
}

function isIpBlocked(ip) {
  const rec = failTracker.get(ip);
  if (!rec) return false;
  if (Date.now() > rec.resetAt) {
    failTracker.delete(ip);
    return false;
  }
  return rec.count >= MAX_AUTH_FAILS;
}

function recordAuthFail(ip) {
  const now = Date.now();
  const rec = failTracker.get(ip);
  if (!rec || now > rec.resetAt) {
    failTracker.set(ip, { count: 1, resetAt: now + BLOCK_WINDOW_MS });
  } else {
    rec.count += 1;
    rec.resetAt = now + BLOCK_WINDOW_MS;
  }
}

function clearAuthFail(ip) {
  failTracker.delete(ip);
}

function safePinEqual(candidate) {
  const a = Buffer.from(String(candidate || ''), 'utf8');
  const b = Buffer.from(AUTH_PIN, 'utf8');
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
}

// ============================================================
// State WhatsApp & Zero-Persistence RAM Store
// ============================================================
const app = express();
app.use(express.urlencoded({ extended: true }));
app.use('/j2me/rpc', express.raw({ type: '*/*', limit: '512kb' }));

process.on('unhandledRejection', (err) => {
  console.error('[WA Warn] Unhandled rejection:', err?.message || err);
});
process.on('uncaughtException', (err) => {
  console.error('[WA Warn] Uncaught exception:', err?.message || err);
});

let sock = null;
let waState = 'connecting';
let waUser = '';
let waDetail = '';
let latestQrString = '';
let latestQrPng = null;
let reconnectTimer = null;
let cachedVersion = null;
let groupsFetched = false;

// Event sync (Long-Polling notifikasi real-time untuk Nokia 2G)
let eventSeq = 1;
let lastEvent = { seq: 1, jid: '', name: '', preview: '' };
const syncWaiters = new Set();

function notifySyncWaiters() {
  for (const wake of syncWaiters) {
    try { wake(); } catch (_) {}
  }
  syncWaiters.clear();
}

// Disk HANYA menyimpan nama kontak/alias (contacts.json) — TIDAK menyimpan isi chat!
const contacts = new Map();       // jid -> name otomatis WA/grup
const customContacts = new Map(); // jid -> alias manual user
// RAM-only untuk daftar chat & riwayat pesan (ephemeral + TTL)
const chats = new Map();          // jid -> { id, name, lastMsg, lastTs, unread }
const messages = new Map();       // jid -> Array<{ id, fromMe, sender, text, ts, mediaId, mediaType }>
// Referensi media sementara (RAM-only, max 25 item, TTL 5 mnt) untuk transcode video/audio on-demand
const rawMediaRefs = new Map();   // mediaId -> { msg, kind, addedAt }
let saveContactsTimer = null;

function loadContactsOnly() {
  if (fs.existsSync(LEGACY_DB_PATH)) {
    try {
      const legacy = JSON.parse(fs.readFileSync(LEGACY_DB_PATH, 'utf8'));
      if (legacy.customContacts) {
        for (const [k, v] of Object.entries(legacy.customContacts)) customContacts.set(k, v);
      }
      if (legacy.contacts) {
        for (const [k, v] of Object.entries(legacy.contacts)) contacts.set(k, v);
      }
      fs.unlinkSync(LEGACY_DB_PATH);
      console.log('[SEC] db.json lama (plaintext chat) dihapus; alias kontak dipindah ke contacts.json.');
      scheduleSaveContacts();
    } catch (e) {
      console.error('[SEC] Gagal migrasi db.json:', e.message);
    }
  }
  if (!fs.existsSync(CONTACTS_PATH)) return;
  try {
    const raw = JSON.parse(fs.readFileSync(CONTACTS_PATH, 'utf8'));
    if (raw.contacts) {
      for (const [k, v] of Object.entries(raw.contacts)) contacts.set(k, v);
    }
    if (raw.customContacts) {
      for (const [k, v] of Object.entries(raw.customContacts)) customContacts.set(k, v);
    }
    console.log(`[CONTACTS] Dimuat: ${customContacts.size} kontak manual, ${contacts.size} nama WA.`);
  } catch (e) {
    console.error('[CONTACTS] Gagal baca contacts.json:', e.message);
  }
}

function scheduleSaveContacts() {
  if (saveContactsTimer) return;
  saveContactsTimer = setTimeout(() => {
    saveContactsTimer = null;
    try {
      const data = {
        contacts: Object.fromEntries(contacts),
        customContacts: Object.fromEntries(customContacts)
      };
      fs.writeFileSync(CONTACTS_PATH, JSON.stringify(data, null, 2), { encoding: 'utf8', mode: 0o600 });
      try { fs.chmodSync(CONTACTS_PATH, 0o600); } catch (_) {}
    } catch (e) {
      console.error('[CONTACTS] Gagal simpan contacts.json:', e.message);
    }
  }, 1500);
}

loadContactsOnly();

// Pembersih RAM TTL (hapus pesan lama & referensi media setiap 2 menit)
setInterval(() => {
  const cutoffSec = Math.floor((Date.now() - CHAT_TTL_MS) / 1000);
  for (const [jid, list] of messages.entries()) {
    const kept = list.filter((m) => (m.ts || 0) >= cutoffSec);
    if (kept.length === 0) {
      messages.delete(jid);
      const ch = chats.get(jid);
      if (ch && (ch.lastTs || 0) < cutoffSec) chats.delete(jid);
    } else if (kept.length !== list.length) {
      messages.set(jid, kept);
    }
  }
  const mediaCutoff = Date.now() - MEDIA_TTL_MS;
  for (const [id, ref] of rawMediaRefs.entries()) {
    if (ref.addedAt < mediaCutoff) rawMediaRefs.delete(id);
  }
}, 2 * 60 * 1000);

function sanitize(str, maxLen = MAX_TEXT_LEN) {
  if (!str) return '';
  let s = emojiToNokia(String(str))
    .replace(/\|/g, '/')
    .replace(/[\r\n]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  if (s.length > maxLen) {
    s = s.substring(0, maxLen - 3) + '...';
  }
  return s;
}

function formatTime(tsSec) {
  const d = new Date((tsSec || Math.floor(Date.now() / 1000)) * 1000);
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  return `${hh}:${mm}`;
}

function getDisplayName(jid) {
  if (!jid) return 'Unknown';
  const bare = jid.split('@')[0];
  if (customContacts.has(jid)) return customContacts.get(jid);
  if (customContacts.has(bare)) return customContacts.get(bare);
  if (contacts.has(jid)) return contacts.get(jid);
  if (contacts.has(bare)) return contacts.get(bare);
  const chat = chats.get(jid);
  if (chat && chat.name && chat.name !== bare) return chat.name;
  return bare;
}

function getUnreadCounts() {
  let privUnread = 0;
  let grpUnread = 0;
  for (const ch of chats.values()) {
    const u = Number(ch.unread || 0);
    if (ch.id.endsWith('@g.us')) grpUnread += u;
    else privUnread += u;
  }
  return { privUnread, grpUnread };
}

function unwrapMessage(m) {
  let cur = m;
  for (let i = 0; i < 5 && cur; i++) {
    if (cur.ephemeralMessage && cur.ephemeralMessage.message) cur = cur.ephemeralMessage.message;
    else if (cur.viewOnceMessage && cur.viewOnceMessage.message) cur = cur.viewOnceMessage.message;
    else if (cur.viewOnceMessageV2 && cur.viewOnceMessageV2.message) cur = cur.viewOnceMessageV2.message;
    else if (cur.viewOnceMessageV2Extension && cur.viewOnceMessageV2Extension.message) cur = cur.viewOnceMessageV2Extension.message;
    else if (cur.editedMessage && cur.editedMessage.message) cur = cur.editedMessage.message;
    else if (cur.deviceSentMessage && cur.deviceSentMessage.message) cur = cur.deviceSentMessage.message;
    else if (cur.documentWithCaptionMessage && cur.documentWithCaptionMessage.message) cur = cur.documentWithCaptionMessage.message;
    else break;
  }
  return cur;
}

function extractBodyTextOnly(m) {
  if (!m) return '';
  if (m.protocolMessage || m.senderKeyDistributionMessage) return '';
  if (m.conversation) return m.conversation;
  if (m.extendedTextMessage && m.extendedTextMessage.text) return m.extendedTextMessage.text;
  if (m.imageMessage) return m.imageMessage.caption ? `[Foto] ${m.imageMessage.caption}` : '[Foto]';
  if (m.videoMessage) {
    const sec = m.videoMessage.seconds ? ` ${m.videoMessage.seconds}d` : '';
    return m.videoMessage.caption ? `[Video${sec}] ${m.videoMessage.caption}` : `[Video${sec}]`;
  }
  if (m.audioMessage) {
    const sec = m.audioMessage.seconds ? ` ${m.audioMessage.seconds}d` : '';
    return `[VN${sec}]`;
  }
  if (m.documentMessage) return `[File: ${m.documentMessage.fileName || 'dokumen'}]`;
  if (m.stickerMessage) return '[Stiker]';
  if (m.locationMessage) {
    const loc = m.locationMessage.name || m.locationMessage.address || '';
    if (loc) return `[Lokasi: ${loc}]`;
    const lat = m.locationMessage.degreesLatitude;
    const lng = m.locationMessage.degreesLongitude;
    if (typeof lat === 'number' && typeof lng === 'number') {
      return `[Lokasi: ${lat.toFixed(4)},${lng.toFixed(4)}]`;
    }
    return '[Lokasi]';
  }
  if (m.contactMessage) return `[Kontak: ${m.contactMessage.displayName || 'kartu'}]`;
  if (m.reactionMessage) return m.reactionMessage.text ? `[Reaksi ${m.reactionMessage.text}]` : '';
  return '';
}

function extractMessageText(msg) {
  if (!msg || !msg.message) return '';
  const m = unwrapMessage(msg.message);
  if (!m) return '';
  const body = extractBodyTextOnly(m);
  if (!body) return '';

  const ctx = m.extendedTextMessage?.contextInfo ||
    m.imageMessage?.contextInfo ||
    m.videoMessage?.contextInfo ||
    m.audioMessage?.contextInfo ||
    m.stickerMessage?.contextInfo;
  if (ctx && ctx.quotedMessage) {
    const qBody = extractBodyTextOnly(unwrapMessage(ctx.quotedMessage));
    if (qBody) {
      const shortQ = sanitize(qBody, 34);
      return `> ${shortQ} // ${body}`;
    }
  }
  return body;
}

// ============================================================
// Konversi Media untuk Nokia X2-02 (ImageMagick + FFmpeg)
// ============================================================
function runExec(bin, args, timeoutMs = 30000) {
  return new Promise((resolve, reject) => {
    execFile(bin, args, { timeout: timeoutMs }, (err, stdout, stderr) => {
      if (err) return reject(new Error(`${bin} error: ${err.message || stderr}`));
      resolve({ stdout, stderr });
    });
  });
}

function scheduleDeleteMedia(filePath, delayMs) {
  setTimeout(() => {
    try {
      if (fs.existsSync(filePath)) fs.unlinkSync(filePath);
    } catch (_) {}
  }, delayMs);
}

async function compressImageToJpeg(buf, outPath, size = '160x160>', quality = '35') {
  const tmpIn = outPath + '.tmp';
  fs.writeFileSync(tmpIn, buf, { mode: 0o600 });
  try {
    await runExec('convert', [
      `${tmpIn}[0]`, '-auto-orient', '-background', 'white', '-flatten',
      '-resize', size, '-strip', '-interlace', 'none', '-quality', quality, outPath
    ], 15000);
    try { fs.chmodSync(outPath, 0o600); } catch (_) {}
  } finally {
    try { fs.unlinkSync(tmpIn); } catch (_) {}
  }
}

async function convertAudioToMp3(buf, outPath) {
  const tmpIn = outPath + '.in';
  fs.writeFileSync(tmpIn, buf, { mode: 0o600 });
  try {
    // MP3 mono 16kHz 16kbps: 15 detik cuma ~30 KB, jernih & native di Nokia X2-02
    await runExec('ffmpeg', [
      '-y', '-i', tmpIn, '-t', '60', '-vn',
      '-ac', '1', '-ar', '16000', '-c:a', 'libmp3lame', '-b:a', '16k',
      outPath
    ], 25000);
    try { fs.chmodSync(outPath, 0o600); } catch (_) {}
  } finally {
    try { fs.unlinkSync(tmpIn); } catch (_) {}
  }
}

async function convertNokiaAudioToOggOpus(buf, extHint) {
  const stamp = `${Date.now()}_${crypto.randomBytes(4).toString('hex')}`;
  const safeExt = (extHint === 'wav' || extHint === 'mp3' || extHint === 'amr') ? extHint : 'amr';
  const tmpIn = path.join(MEDIA_DIR, `up_${stamp}.${safeExt}`);
  const tmpOut = path.join(MEDIA_DIR, `up_${stamp}.ogg`);
  fs.writeFileSync(tmpIn, buf, { mode: 0o600 });
  try {
    await runExec('ffmpeg', [
      '-y', '-i', tmpIn, '-vn',
      '-ac', '1', '-ar', '16000', '-c:a', 'libopus', '-b:a', '16k', '-application', 'voip',
      tmpOut
    ], 20000);
    return fs.readFileSync(tmpOut);
  } finally {
    try { fs.unlinkSync(tmpIn); } catch (_) {}
    try { fs.unlinkSync(tmpOut); } catch (_) {}
  }
}

async function convertVideoTo3gp(buf, outPath) {
  const tmpIn = outPath + '.in';
  fs.writeFileSync(tmpIn, buf, { mode: 0o600 });
  try {
    // 176x144 (QCIF) MPEG4 + AAC 16k mono, maks 18 detik & ~185 KB -> muat RAM & 2G Nokia X2-02
    await runExec('ffmpeg', [
      '-y', '-i', tmpIn, '-t', '18',
      '-vf', 'scale=176:144:force_original_aspect_ratio=decrease,pad=176:144:(ow-iw)/2:(oh-ih)/2',
      '-r', '10', '-c:v', 'mpeg4', '-b:v', '52k',
      '-c:a', 'aac', '-ac', '1', '-ar', '16000', '-b:a', '16k',
      '-movflags', '+faststart', '-fs', '190000',
      '-f', '3gp', outPath
    ], 45000);
    try { fs.chmodSync(outPath, 0o600); } catch (_) {}
  } finally {
    try { fs.unlinkSync(tmpIn); } catch (_) {}
  }
}

async function extractVideoThumbJpeg(buf, outPath) {
  const tmpIn = outPath + '.vin';
  fs.writeFileSync(tmpIn, buf, { mode: 0o600 });
  try {
    await runExec('ffmpeg', [
      '-y', '-i', tmpIn, '-vframes', '1',
      '-vf', 'scale=160:120:force_original_aspect_ratio=decrease',
      '-q:v', '9', outPath
    ], 20000);
    try { fs.chmodSync(outPath, 0o600); } catch (_) {}
  } finally {
    try { fs.unlinkSync(tmpIn); } catch (_) {}
  }
}

function storeRawMediaRef(mediaId, msg, kind) {
  rawMediaRefs.set(mediaId, { msg, kind, addedAt: Date.now() });
  while (rawMediaRefs.size > MAX_RAW_MEDIA_REFS) {
    const firstKey = rawMediaRefs.keys().next().value;
    if (firstKey) rawMediaRefs.delete(firstKey);
    else break;
  }
}

async function maybePrepareMedia(msg, record) {
  const m = unwrapMessage(msg.message);
  if (!m) return;
  const mediaId = (msg.key.id || String(Date.now())).replace(/[^a-zA-Z0-9_-]/g, '');
  if (!mediaId) return;

  // 1. Foto
  if (m.imageMessage && m.imageMessage.mediaKey && m.imageMessage.mediaKey.length > 0) {
    const outPath = path.join(MEDIA_DIR, `${mediaId}.jpg`);
    record.mediaId = mediaId;
    record.mediaType = 'I';
    if (fs.existsSync(outPath)) return;
    try {
      const buf = await downloadMediaMessage({ ...msg, message: m }, 'buffer', {});
      await compressImageToJpeg(buf, outPath, '160x160>', '35');
      scheduleDeleteMedia(outPath, MEDIA_TTL_MS);
      const sz = fs.statSync(outPath).size;
      console.log(`[MEDIA] Foto dikompres (${sz} bytes), auto-hapus 5 mnt.`);
    } catch (e) {
      console.error('[MEDIA] Gagal kompres foto:', e.message);
    }
    return;
  }

  // 2. Stiker (WebP -> JPEG mini)
  if (m.stickerMessage && m.stickerMessage.mediaKey && m.stickerMessage.mediaKey.length > 0) {
    const outPath = path.join(MEDIA_DIR, `${mediaId}.jpg`);
    record.mediaId = mediaId;
    record.mediaType = 'I';
    if (fs.existsSync(outPath)) return;
    try {
      const buf = await downloadMediaMessage({ ...msg, message: m }, 'buffer', {});
      await compressImageToJpeg(buf, outPath, '128x128>', '45');
      scheduleDeleteMedia(outPath, MEDIA_TTL_MS);
      const sz = fs.statSync(outPath).size;
      console.log(`[MEDIA] Stiker dikonversi (${sz} bytes), auto-hapus 5 mnt.`);
    } catch (e) {
      console.error('[MEDIA] Gagal konversi stiker:', e.message);
    }
    return;
  }

  // 3. Voice Note / Audio (OGG Opus -> MP3 16k mono)
  if (m.audioMessage && m.audioMessage.mediaKey && m.audioMessage.mediaKey.length > 0) {
    const outPath = path.join(MEDIA_DIR, `${mediaId}.mp3`);
    record.mediaId = mediaId;
    record.mediaType = 'A';
    storeRawMediaRef(mediaId, { ...msg, message: m }, 'A');
    if (fs.existsSync(outPath)) return;
    try {
      const buf = await downloadMediaMessage({ ...msg, message: m }, 'buffer', {});
      await convertAudioToMp3(buf, outPath);
      scheduleDeleteMedia(outPath, MEDIA_TTL_MS);
      const sz = fs.statSync(outPath).size;
      console.log(`[MEDIA] VN -> MP3 (${sz} bytes), auto-hapus 5 mnt.`);
    } catch (e) {
      console.error('[MEDIA] Gagal konversi VN:', e.message);
    }
    return;
  }

  // 4. Video (simpan thumbnail cepat + ref on-demand untuk transcode 3GP saat diminta Nokia)
  if (m.videoMessage && m.videoMessage.mediaKey && m.videoMessage.mediaKey.length > 0) {
    const thumbPath = path.join(MEDIA_DIR, `${mediaId}.jpg`);
    record.mediaId = mediaId;
    record.mediaType = 'V';
    storeRawMediaRef(mediaId, { ...msg, message: m }, 'V');
    if (fs.existsSync(thumbPath)) return;
    try {
      if (m.videoMessage.jpegThumbnail && m.videoMessage.jpegThumbnail.length > 0) {
        const tBuf = Buffer.from(m.videoMessage.jpegThumbnail);
        await compressImageToJpeg(tBuf, thumbPath, '160x120>', '45');
        scheduleDeleteMedia(thumbPath, MEDIA_TTL_MS);
        console.log(`[MEDIA] Thumbnail video siap (${fs.statSync(thumbPath).size} bytes).`);
      } else {
        const buf = await downloadMediaMessage({ ...msg, message: m }, 'buffer', {});
        await extractVideoThumbJpeg(buf, thumbPath);
        scheduleDeleteMedia(thumbPath, MEDIA_TTL_MS);
        console.log(`[MEDIA] Frame video diekstrak (${fs.statSync(thumbPath).size} bytes).`);
      }
    } catch (e) {
      console.error('[MEDIA] Gagal buat thumbnail video:', e.message);
    }
  }
}

function normalizeJid(input) {
  let s = String(input || '').trim();
  if (!s) return '';
  if (s.includes('@')) return s;
  s = s.replace(/[^0-9]/g, '');
  if (s.startsWith('0')) s = '62' + s.slice(1);
  return `${s}@s.whatsapp.net`;
}

function upsertMessage(msg, isLive = false) {
  if (!msg || !msg.key || !msg.key.remoteJid) return;
  const jid = msg.key.remoteJid;
  if (jid === 'status@broadcast') return;

  const text = extractMessageText(msg);
  if (!text) return;

  const ts = Number(msg.messageTimestamp || Math.floor(Date.now() / 1000));
  const fromMe = Boolean(msg.key.fromMe);
  const senderJid = msg.key.participant || jid;
  if (!fromMe && msg.pushName && !jid.endsWith('@g.us')) {
    contacts.set(jid, msg.pushName);
    scheduleSaveContacts();
  }
  if (!fromMe && msg.pushName && msg.key.participant) {
    contacts.set(msg.key.participant, msg.pushName);
    scheduleSaveContacts();
  }

  const sender = fromMe ? 'Saya' : (msg.pushName || getDisplayName(senderJid));

  let list = messages.get(jid);
  if (!list) {
    list = [];
    messages.set(jid, list);
  }

  const msgId = msg.key.id || `${ts}_${list.length}`;
  if (list.some((x) => x.id === msgId)) return;

  const cleanText = sanitize(text, MAX_TEXT_LEN);
  const record = {
    id: msgId,
    fromMe,
    sender: sanitize(sender, 40),
    text: cleanText,
    ts,
    mediaId: '',
    mediaType: ''
  };
  list.push(record);
  if (list.length > MAX_MSGS_PER_CHAT) {
    list.splice(0, list.length - MAX_MSGS_PER_CHAT);
  }

  const existingChat = chats.get(jid) || { id: jid, name: getDisplayName(jid), lastMsg: '', lastTs: 0, unread: 0 };
  if (ts >= existingChat.lastTs) {
    const previewPrefix = fromMe ? 'Anda: ' : (jid.endsWith('@g.us') ? `${record.sender}: ` : '');
    existingChat.lastMsg = sanitize(`${previewPrefix}${text}`, 60);
    existingChat.lastTs = ts;
  }
  if (isLive && !fromMe) {
    existingChat.unread = (existingChat.unread || 0) + 1;
  }
  existingChat.name = getDisplayName(jid);
  chats.set(jid, existingChat);

  if (chats.size > MAX_CHATS) {
    const oldest = Array.from(chats.values()).sort((a, b) => (a.lastTs || 0) - (b.lastTs || 0))[0];
    if (oldest) {
      chats.delete(oldest.id);
      messages.delete(oldest.id);
    }
  }

  maybePrepareMedia(msg, record);

  if (isLive && !fromMe) {
    eventSeq++;
    lastEvent = {
      seq: eventSeq,
      jid,
      name: sanitize(getDisplayName(jid), 30),
      preview: sanitize(text, 40)
    };
    notifySyncWaiters();
  }
}

function scheduleReconnect(delayMs = 4000) {
  if (reconnectTimer) return;
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null;
    startWhatsApp().catch((err) => {
      console.error('[WA] Gagal reconnect:', err?.message || err);
      waState = 'disconnected';
      waDetail = String(err?.message || 'reconnect error');
      scheduleReconnect(5000);
    });
  }, delayMs);
}

async function startWhatsApp() {
  ensureSecureDir(AUTH_DIR);
  waState = 'connecting';
  waDetail = 'Menghubungkan...';
  latestQrString = '';
  latestQrPng = null;

  const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR);
  if (!cachedVersion) {
    try {
      const res = await fetchLatestBaileysVersion();
      cachedVersion = res.version;
    } catch (e) {
      console.error('[WA] Gagal ambil versi terbaru, pakai default:', e?.message || e);
    }
  }

  sock = makeWASocket({
    ...(cachedVersion ? { version: cachedVersion } : {}),
    logger: pino({ level: 'silent' }),
    auth: state,
    printQRInTerminal: false,
    syncFullHistory: false
  });

  sock.ev.on('creds.update', async () => {
    await saveCreds();
    try {
      for (const f of fs.readdirSync(AUTH_DIR)) {
        fs.chmodSync(path.join(AUTH_DIR, f), 0o600);
      }
    } catch (_) {}
  });

  sock.ev.on('connection.update', async (update) => {
    const { connection, lastDisconnect, qr } = update;

    if (qr) {
      waState = 'qr';
      waDetail = 'Scan QR di NokiaWA atau pakai Kode 8 Digit';
      latestQrString = qr;
      try {
        latestQrPng = await QRCode.toBuffer(qr, {
          type: 'png',
          width: 200,
          margin: 2,
          errorCorrectionLevel: 'L',
          color: { dark: '#000000', light: '#FFFFFF' }
        });
      } catch (e) {
        console.error('[QR] Gagal render PNG:', e.message);
        latestQrPng = null;
      }
      console.log('\n=== QR WHATSAPP TERSEDIA (bisa di-scan langsung dari NokiaWA.jar) ===');
      qrcodeTerminal.generate(qr, { small: true });
    }

    if (connection === 'close') {
      const statusCode = lastDisconnect?.error?.output?.statusCode;
      const isReplaced = statusCode === DisconnectReason.connectionReplaced || statusCode === 440;
      const isLoggedOut = statusCode === DisconnectReason.loggedOut;
      const shouldReconnect = !isLoggedOut && !isReplaced;
      waState = 'disconnected';
      waDetail = `code ${statusCode || 'unknown'}`;
      latestQrString = '';
      latestQrPng = null;
      console.log('Koneksi WhatsApp terputus. Reconnect:', shouldReconnect, 'Code:', statusCode);
      if (isReplaced) {
        waDetail = 'Code 440: Sesi dipakai di 2 tempat sekaligus';
        console.log('[WA] Code 440 (connectionReplaced): Matikan salah satu server yang memakai auth_info sama!');
      } else if (shouldReconnect) {
        scheduleReconnect(4000);
      } else {
        waDetail = 'loggedOut (login ulang dari NokiaWA)';
        console.log('[WA] Logged out. Silakan login ulang (QR / Pairing Code).');
      }
    } else if (connection === 'open') {
      waState = 'connected';
      waDetail = '';
      latestQrString = '';
      latestQrPng = null;
      waUser = sock.user ? `${sock.user.name || ''} (${sock.user.id.split(':')[0]})` : 'Connected';
      console.log('WhatsApp Terhubung sebagai:', waUser);
      if (!groupsFetched) {
        groupsFetched = true;
        try {
          const groups = await sock.groupFetchAllParticipating();
          for (const [gjid, gmeta] of Object.entries(groups || {})) {
            if (gmeta && gmeta.subject) contacts.set(gjid, gmeta.subject);
          }
          scheduleSaveContacts();
        } catch (e) {
          console.error('[WA] Gagal ambil daftar grup:', e.message);
        }
      }
    }
  });

  sock.ev.on('contacts.upsert', (list) => {
    for (const c of list) {
      const n = c.name || c.notify || c.verifiedName;
      if (c.id && n) contacts.set(c.id, n);
      if (c.lid && n) contacts.set(c.lid, n);
    }
    scheduleSaveContacts();
  });

  sock.ev.on('contacts.update', (list) => {
    for (const c of list) {
      const n = c.name || c.notify || c.verifiedName;
      if (c.id && n) contacts.set(c.id, n);
      if (c.lid && n) contacts.set(c.lid, n);
    }
    scheduleSaveContacts();
  });

  sock.ev.on('chats.upsert', (list) => {
    for (const ch of list) {
      if (!ch.id || ch.id === 'status@broadcast') continue;
      if (ch.name) contacts.set(ch.id, ch.name);
      const existing = chats.get(ch.id) || { id: ch.id, name: '', lastMsg: '', lastTs: 0, unread: 0 };
      existing.name = getDisplayName(ch.id);
      if (ch.conversationTimestamp) {
        existing.lastTs = Math.max(existing.lastTs, Number(ch.conversationTimestamp));
      }
      chats.set(ch.id, existing);
    }
    scheduleSaveContacts();
  });

  sock.ev.on('messaging-history.set', ({ chats: hChats, contacts: hContacts, messages: hMsgs }) => {
    if (hContacts) {
      for (const c of hContacts) {
        const n = c.name || c.notify || c.verifiedName;
        if (c.id && n) contacts.set(c.id, n);
        if (c.lid && n) contacts.set(c.lid, n);
      }
    }
    if (hChats) {
      for (const ch of hChats) {
        if (!ch.id || ch.id === 'status@broadcast') continue;
        if (ch.name) contacts.set(ch.id, ch.name);
        const existing = chats.get(ch.id) || { id: ch.id, name: '', lastMsg: '', lastTs: 0, unread: 0 };
        existing.name = getDisplayName(ch.id);
        if (ch.conversationTimestamp) {
          existing.lastTs = Math.max(existing.lastTs, Number(ch.conversationTimestamp));
        }
        chats.set(ch.id, existing);
      }
    }
    if (hMsgs) {
      for (const m of hMsgs) upsertMessage(m, false);
    }
    scheduleSaveContacts();
  });

  sock.ev.on('messages.upsert', ({ messages: incoming, type }) => {
    const isLive = type === 'notify';
    for (const m of incoming) upsertMessage(m, isLive);
  });
}

// ============================================================
// Middleware HTTP Basic Auth untuk /contacts & /download
// ============================================================
function requireBasicAuth(req, res, next) {
  const ip = getClientIp(req);
  if (isIpBlocked(ip)) {
    return res.status(429).type('text/plain').send('Too many failed attempts. Blocked 15 minutes.');
  }
  const hdr = req.headers.authorization || '';
  if (!hdr.startsWith('Basic ')) {
    res.setHeader('WWW-Authenticate', 'Basic realm="NokiaWA Admin"');
    return res.status(401).type('text/plain').send('Unauthorized');
  }
  const decoded = Buffer.from(hdr.slice(6), 'base64').toString('utf8');
  const idx = decoded.indexOf(':');
  const pass = idx >= 0 ? decoded.slice(idx + 1) : '';
  if (!safePinEqual(pass)) {
    recordAuthFail(ip);
    res.setHeader('WWW-Authenticate', 'Basic realm="NokiaWA Admin"');
    return res.status(401).type('text/plain').send('Unauthorized');
  }
  clearAuthFail(ip);
  next();
}

app.get('/', (req, res) => {
  res.type('text/plain; charset=utf-8').send('OK');
});

app.get('/contacts', requireBasicAuth, (req, res) => {
  if (DISABLE_WEB_CONTACTS) {
    return res.status(403).type('text/plain').send('Web /contacts dimatikan (kelola lewat NokiaWA).');
  }
  const allIds = new Set([...chats.keys(), ...contacts.keys(), ...customContacts.keys()]);
  let rows = '';
  for (const id of allIds) {
    if (!id || id === 'status@broadcast') continue;
    const current = getDisplayName(id);
    const savedAlias = customContacts.get(id) || '';
    const escId = String(id).replace(/"/g, '&quot;');
    const escAlias = String(savedAlias || current).replace(/"/g, '&quot;');
    rows += `<tr>
      <td style="padding:6px;border-bottom:1px solid #ddd;font-family:monospace">${escId}</td>
      <td style="padding:6px;border-bottom:1px solid #ddd">${current}</td>
      <td style="padding:6px;border-bottom:1px solid #ddd">
        <form method="POST" action="/contacts" style="display:flex;gap:6px;margin:0">
          <input type="hidden" name="jid" value="${escId}"/>
          <input type="text" name="name" value="${escAlias}" placeholder="Nama kontak..." style="padding:4px"/>
          <button type="submit">Simpan</button>
        </form>
      </td>
    </tr>`;
  }
  res.type('text/html; charset=utf-8').send(`<!doctype html>
<html><head><meta charset="utf-8"><title>Kontak NokiaWA</title></head>
<body style="font-family:sans-serif;max-width:800px;margin:24px auto">
  <h2>Atur Nama Kontak / Grup (NokiaWA)</h2>
  <p>Tersimpan di <code>contacts.json</code> saja (riwayat chat tidak pernah disimpan ke disk).</p>
  <form method="POST" action="/contacts" style="margin-bottom:16px;padding:10px;background:#f4f4f4">
    <b>Tambah Manual:</b>
    <input type="text" name="jid" placeholder="62812xxx@s.whatsapp.net atau ID" required style="padding:4px;width:240px"/>
    <input type="text" name="name" placeholder="Nama kontak" required style="padding:4px;width:180px"/>
    <button type="submit">Simpan</button>
  </form>
  <table style="width:100%;border-collapse:collapse">
    <tr style="background:#075E54;color:#fff"><th style="padding:8px;text-align:left">JID / ID</th><th style="padding:8px;text-align:left">Tampil Sekarang</th><th style="padding:8px;text-align:left">Ubah Nama</th></tr>
    ${rows}
  </table>
</body></html>`);
});

app.post('/contacts', requireBasicAuth, (req, res) => {
  if (DISABLE_WEB_CONTACTS) {
    return res.status(403).type('text/plain').send('Web /contacts dimatikan.');
  }
  const jid = String(req.body?.jid || '').trim();
  const name = String(req.body?.name || '').trim();
  if (jid && name) {
    customContacts.set(jid, name);
    const ch = chats.get(jid);
    if (ch) ch.name = name;
    scheduleSaveContacts();
  }
  res.redirect('/contacts');
});

app.get('/download', requireBasicAuth, (req, res) => {
  res.type('text/html; charset=utf-8').send(
    '<html><body><h3>NokiaWA Installer</h3>' +
    '<p><a href="/download/NokiaWA.jad">1. Install via JAD</a></p>' +
    '<p><a href="/download/NokiaWA.jar">2. Download JAR</a></p></body></html>'
  );
});

app.get('/download/NokiaWA.jad', requireBasicAuth, (req, res) => {
  const p = path.join(J2ME_DIST_DIR, 'NokiaWA.jad');
  if (!fs.existsSync(p)) return res.status(404).send('Not found');
  res.setHeader('Content-Type', 'text/vnd.sun.j2me.app-descriptor');
  res.sendFile(p);
});

app.get('/download/NokiaWA.jar', requireBasicAuth, (req, res) => {
  const p = path.join(J2ME_DIST_DIR, 'NokiaWA.jar');
  if (!fs.existsSync(p)) return res.status(404).send('Not found');
  res.setHeader('Content-Type', 'application/java-archive');
  res.sendFile(p);
});

// ============================================================
// Endpoint Tunggal Terenkripsi ChaCha20 + HMAC-SHA256
// Mendukung perintah teks & upload biner (SENDVN / SENDIMG)
// ============================================================
async function resolveTargetJid(rawInput) {
  let jid = normalizeJid(rawInput);
  if (!jid) return { error: 'Tujuan kosong' };
  if (jid.endsWith('@s.whatsapp.net') && !chats.has(jid)) {
    const [check] = await sock.onWhatsApp(jid.split('@')[0]);
    if (!check || !check.exists) {
      return { error: 'Nomor tidak terdaftar di WA' };
    }
    jid = check.jid;
  }
  return { jid };
}

async function handleRpcPacket(plainBuf, req) {
  const nlIdx = plainBuf.indexOf(0x0A); // '\n'
  const headerLine = (nlIdx >= 0 ? plainBuf.subarray(0, nlIdx) : plainBuf).toString('utf8').trim();
  const binaryBody = nlIdx >= 0 ? plainBuf.subarray(nlIdx + 1) : Buffer.alloc(0);

  const parts = headerLine.split('|');
  const cmd = (parts[0] || '').trim().toUpperCase();

  if (cmd === 'STATUS') {
    const info = waState === 'connected' ? sanitize(waUser, 60) : sanitize(waDetail || waState, 60);
    return Buffer.from(`OK|${waState}|${info}|${eventSeq}`, 'utf8');
  }

  if (cmd === 'SYNC') {
    const clientSeq = Number(parts[1] || 0);
    const waitSec = Math.max(0, Math.min(25, Number(parts[2] || 20)));
    const buildSyncReply = (hasNew) => {
      const { privUnread, grpUnread } = getUnreadCounts();
      if (hasNew) {
        return Buffer.from(
          `OK|${eventSeq}|1|${lastEvent.jid}|${lastEvent.name}|${privUnread}|${grpUnread}`,
          'utf8'
        );
      }
      return Buffer.from(`OK|${eventSeq}|0|||${privUnread}|${grpUnread}`, 'utf8');
    };

    if (clientSeq <= 0) return buildSyncReply(false);
    if (eventSeq > clientSeq) return buildSyncReply(true);
    if (waitSec === 0) return buildSyncReply(false);

    await new Promise((resolve) => {
      let done = false;
      const finish = () => {
        if (done) return;
        done = true;
        clearTimeout(timer);
        syncWaiters.delete(finish);
        resolve();
      };
      const timer = setTimeout(finish, waitSec * 1000);
      syncWaiters.add(finish);
      if (req) req.once('close', finish);
    });
    return buildSyncReply(eventSeq > clientSeq);
  }

  if (cmd === 'CHATS') {
    const tab = (parts[1] || 'chat').toLowerCase();
    const page = Math.max(1, Number(parts[2] || 1));
    const limit = Math.max(1, Math.min(20, Number(parts[3] || 6)));

    const { privUnread, grpUnread } = getUnreadCounts();
    const all = Array.from(chats.values());
    let filtered = all;
    if (tab === 'chat') filtered = all.filter((ch) => !ch.id.endsWith('@g.us'));
    else if (tab === 'group') filtered = all.filter((ch) => ch.id.endsWith('@g.us'));

    filtered.sort((a, b) => (b.lastTs || 0) - (a.lastTs || 0));
    const totalPages = Math.max(1, Math.ceil(filtered.length / limit));
    const safePage = Math.min(page, totalPages);
    const start = (safePage - 1) * limit;
    const slice = filtered.slice(start, start + limit);

    const lines = [`OK|${slice.length}|${safePage}|${totalPages}|${privUnread}|${grpUnread}|${eventSeq}`];
    for (const ch of slice) {
      const name = sanitize(getDisplayName(ch.id), 30);
      const timeStr = formatTime(ch.lastTs);
      const preview = sanitize(ch.lastMsg || '-', 40);
      const unread = Number(ch.unread || 0);
      lines.push(`${ch.id}|${name}|${timeStr}|${preview}|${unread}`);
    }
    return Buffer.from(lines.join('\n'), 'utf8');
  }

  if (cmd === 'CONTACTS') {
    const allIds = new Set([...customContacts.keys(), ...chats.keys(), ...contacts.keys()]);
    const list = [];
    for (const id of allIds) {
      if (!id || id === 'status@broadcast') continue;
      const bare = id.split('@')[0];
      list.push({ id, name: sanitize(getDisplayName(id), 32), bare: sanitize(bare, 24) });
    }
    list.sort((a, b) => a.name.localeCompare(b.name));
    const sliced = list.slice(0, 80);
    const lines = [`OK|${sliced.length}`];
    for (const item of sliced) lines.push(`${item.id}|${item.name}|${item.bare}`);
    return Buffer.from(lines.join('\n'), 'utf8');
  }

  if (cmd === 'SAVECONTACT') {
    const rawTarget = (parts[1] || '').trim();
    const cleanName = sanitize(parts.slice(2).join('|'), 36);
    if (!rawTarget || !cleanName) {
      return Buffer.from('ERR|Nomor/ID dan nama wajib diisi', 'utf8');
    }
    const jid = rawTarget.includes('@') ? rawTarget : normalizeJid(rawTarget);
    if (!jid) return Buffer.from('ERR|Nomor/ID tidak valid', 'utf8');
    customContacts.set(jid, cleanName);
    const ch = chats.get(jid);
    if (ch) ch.name = cleanName;
    scheduleSaveContacts();
    return Buffer.from(`OK|${jid}|${cleanName}`, 'utf8');
  }

  if (cmd === 'DELCONTACT') {
    const rawTarget = (parts[1] || '').trim();
    if (!rawTarget) return Buffer.from('ERR|ID kosong', 'utf8');
    const jid = rawTarget.includes('@') ? rawTarget : normalizeJid(rawTarget);
    customContacts.delete(rawTarget);
    customContacts.delete(jid);
    customContacts.delete(jid.split('@')[0]);
    const ch = chats.get(jid);
    if (ch) ch.name = getDisplayName(jid);
    scheduleSaveContacts();
    return Buffer.from(`OK|${getDisplayName(jid)}`, 'utf8');
  }

  if (cmd === 'MSGS') {
    const jid = normalizeJid(parts[1] || '');
    const limit = Math.max(1, Math.min(20, Number(parts[2] || 8)));
    const offset = Math.max(0, Number(parts[3] || 0));
    if (!jid) return Buffer.from('ERR|JID kosong', 'utf8');

    const ch = chats.get(jid);
    if (offset === 0 && ch && ch.unread) ch.unread = 0;

    const all = messages.get(jid) || [];
    const end = Math.max(0, all.length - offset);
    const start = Math.max(0, end - limit);
    const list = all.slice(start, end);
    const hasMore = start > 0 ? 1 : 0;

    const lines = [`OK|${list.length}|${hasMore}|${eventSeq}`];
    for (const m of list) {
      const meFlag = m.fromMe ? '1' : '0';
      const mediaId = m.mediaId || '';
      const mediaType = m.mediaType || (mediaId ? 'I' : '');
      const senderName = m.fromMe ? 'Saya' : sanitize(m.sender || getDisplayName(jid), 30);
      lines.push(`${meFlag}|${senderName}|${formatTime(m.ts)}|${m.text}|${mediaId}|${mediaType}`);
    }
    return Buffer.from(lines.join('\n'), 'utf8');
  }

  if (cmd === 'SEND') {
    if (waState !== 'connected' || !sock) {
      return Buffer.from('ERR|WA belum terhubung', 'utf8');
    }
    const rawText = parts.slice(2).join('|').trim();
    if (!rawText) return Buffer.from('ERR|Pesan kosong', 'utf8');
    const target = await resolveTargetJid(parts[1] || '');
    if (target.error) return Buffer.from(`ERR|${target.error}`, 'utf8');
    try {
      const text = nokiaToEmoji(rawText);
      const sent = await sock.sendMessage(target.jid, { text });
      upsertMessage(sent, false);
      return Buffer.from('OK|Terkirim', 'utf8');
    } catch (err) {
      console.error('Gagal kirim pesan:', err?.message || err);
      return Buffer.from(`ERR|${sanitize(err?.message || 'Gagal kirim', 60)}`, 'utf8');
    }
  }

  if (cmd === 'SENDVN') {
    if (waState !== 'connected' || !sock) {
      return Buffer.from('ERR|WA belum terhubung', 'utf8');
    }
    if (!binaryBody || binaryBody.length < 32) {
      return Buffer.from('ERR|Rekaman suara terlalu pendek', 'utf8');
    }
    const target = await resolveTargetJid(parts[1] || '');
    if (target.error) return Buffer.from(`ERR|${target.error}`, 'utf8');
    const extHint = (parts[2] || 'amr').toLowerCase();
    try {
      const oggBuf = await convertNokiaAudioToOggOpus(binaryBody, extHint);
      const sent = await sock.sendMessage(target.jid, {
        audio: oggBuf,
        mimetype: 'audio/ogg; codecs=opus',
        ptt: true
      });
      upsertMessage(sent, false);
      return Buffer.from('OK|VN Terkirim', 'utf8');
    } catch (err) {
      console.error('Gagal kirim VN:', err?.message || err);
      return Buffer.from(`ERR|${sanitize(err?.message || 'Gagal kirim VN', 60)}`, 'utf8');
    }
  }

  if (cmd === 'SENDIMG') {
    if (waState !== 'connected' || !sock) {
      return Buffer.from('ERR|WA belum terhubung', 'utf8');
    }
    if (!binaryBody || binaryBody.length < 100) {
      return Buffer.from('ERR|Data foto kosong', 'utf8');
    }
    const target = await resolveTargetJid(parts[1] || '');
    if (target.error) return Buffer.from(`ERR|${target.error}`, 'utf8');
    const caption = nokiaToEmoji(parts.slice(2).join('|').trim());
    try {
      const payload = caption
        ? { image: binaryBody, mimetype: 'image/jpeg', caption }
        : { image: binaryBody, mimetype: 'image/jpeg' };
      const sent = await sock.sendMessage(target.jid, payload);
      upsertMessage(sent, false);
      return Buffer.from('OK|Foto Terkirim', 'utf8');
    } catch (err) {
      console.error('Gagal kirim foto:', err?.message || err);
      return Buffer.from(`ERR|${sanitize(err?.message || 'Gagal kirim foto', 60)}`, 'utf8');
    }
  }

  if (cmd === 'IMG') {
    const id = String(parts[1] || '').replace(/[^a-zA-Z0-9_-]/g, '');
    const p = path.join(MEDIA_DIR, `${id}.jpg`);
    if (!id || !fs.existsSync(p)) return Buffer.alloc(0);
    const data = fs.readFileSync(p);
    scheduleDeleteMedia(p, 60 * 1000);
    return data;
  }

  if (cmd === 'AUD') {
    const id = String(parts[1] || '').replace(/[^a-zA-Z0-9_-]/g, '');
    if (!id) return Buffer.alloc(0);
    const p = path.join(MEDIA_DIR, `${id}.mp3`);
    if (!fs.existsSync(p)) {
      const ref = rawMediaRefs.get(id);
      if (!ref || ref.kind !== 'A') return Buffer.alloc(0);
      try {
        const buf = await downloadMediaMessage(ref.msg, 'buffer', {});
        await convertAudioToMp3(buf, p);
      } catch (e) {
        console.error('[MEDIA] On-demand VN gagal:', e.message);
        return Buffer.alloc(0);
      }
    }
    const data = fs.readFileSync(p);
    scheduleDeleteMedia(p, 60 * 1000);
    return data;
  }

  if (cmd === 'VID') {
    const id = String(parts[1] || '').replace(/[^a-zA-Z0-9_-]/g, '');
    if (!id) return Buffer.alloc(0);
    const p = path.join(MEDIA_DIR, `${id}.3gp`);
    if (!fs.existsSync(p)) {
      const ref = rawMediaRefs.get(id);
      if (!ref || ref.kind !== 'V') return Buffer.alloc(0);
      try {
        const buf = await downloadMediaMessage(ref.msg, 'buffer', {});
        await convertVideoTo3gp(buf, p);
        console.log(`[MEDIA] Video -> 3GP on-demand (${fs.statSync(p).size} bytes).`);
      } catch (e) {
        console.error('[MEDIA] On-demand 3GP gagal:', e.message);
        return Buffer.alloc(0);
      }
    }
    const data = fs.readFileSync(p);
    scheduleDeleteMedia(p, 60 * 1000);
    return data;
  }

  if (cmd === 'QR') {
    if (waState === 'connected') return Buffer.from('CONNECTED', 'utf8');
    if (latestQrPng && Buffer.isBuffer(latestQrPng)) return latestQrPng;
    return Buffer.alloc(0);
  }

  if (cmd === 'PAIR') {
    if (waState === 'connected') {
      return Buffer.from('ERR|WA sudah terhubung', 'utf8');
    }
    let phone = String(parts[1] || '').replace(/[^0-9]/g, '');
    if (phone.startsWith('0')) phone = '62' + phone.slice(1);
    if (phone.length < 9) {
      return Buffer.from('ERR|Nomor WA tidak valid', 'utf8');
    }
    if (!sock || typeof sock.requestPairingCode !== 'function') {
      return Buffer.from('ERR|Socket WA belum siap, coba lagi', 'utf8');
    }
    try {
      const code = await sock.requestPairingCode(phone);
      const formatted = code.length === 8 ? `${code.slice(0, 4)}-${code.slice(4)}` : code;
      console.log(`[PAIR] Kode pairing untuk ${phone}: ${formatted}`);
      return Buffer.from(`OK|${formatted}`, 'utf8');
    } catch (err) {
      console.error('[PAIR] Gagal requestPairingCode:', err?.message || err);
      return Buffer.from(`ERR|${sanitize(err?.message || 'Gagal buat kode', 60)}`, 'utf8');
    }
  }

  if (cmd === 'LOGOUT') {
    try {
      if (sock) await sock.logout().catch(() => {});
      if (fs.existsSync(AUTH_DIR)) fs.rmSync(AUTH_DIR, { recursive: true, force: true });
      chats.clear();
      messages.clear();
      rawMediaRefs.clear();
      groupsFetched = false;
      scheduleReconnect(1500);
      return Buffer.from('OK|Sesi direset, tunggu QR baru', 'utf8');
    } catch (err) {
      return Buffer.from(`ERR|${sanitize(err?.message || 'Gagal logout', 60)}`, 'utf8');
    }
  }

  return Buffer.from('ERR|Perintah tidak dikenal', 'utf8');
}

app.post('/j2me/rpc', async (req, res) => {
  const ip = getClientIp(req);
  if (isIpBlocked(ip)) {
    return res.status(429).end();
  }
  const plainBuf = decryptPacket(req.body);
  if (!plainBuf) {
    recordAuthFail(ip);
    return res.status(401).end();
  }
  clearAuthFail(ip);

  try {
    const respPlain = await handleRpcPacket(plainBuf, req);
    const respEncrypted = encryptPacket(respPlain);
    if (!res.headersSent) {
      res.status(200).setHeader('Content-Type', 'application/octet-stream');
      res.send(respEncrypted);
    }
  } catch (err) {
    console.error('[RPC] Error:', err?.message || err);
    if (!res.headersSent) {
      const errPkt = encryptPacket(Buffer.from('ERR|Server error', 'utf8'));
      res.status(200).setHeader('Content-Type', 'application/octet-stream');
      res.send(errPkt);
    }
  }
});

// Tolak semua endpoint plaintext lama /j2me/*
app.all('/j2me/*', (req, res) => {
  res.status(403).type('text/plain').send('Forbidden: Gunakan endpoint terenkripsi /j2me/rpc');
});

app.listen(PORT, '0.0.0.0', () => {
  console.log(`Server WA Terenkripsi berjalan di http://0.0.0.0:${PORT}`);
  if (AUTH_PIN === '1234' || AUTH_PIN.length < 6) {
    console.log('[SEC WARNING] AUTH_PIN masih lemah! Disarankan set AUTH_PIN acak panjang (mis. 10-16 karakter).');
  }
  console.log(`Halaman Kontak (Basic Auth, password = AUTH_PIN): http://localhost:${PORT}/contacts`);
  console.log('Mode Zero-Persistence aktif: chat hanya di RAM (TTL ' + Math.round(CHAT_TTL_MS / 3600000) + ' jam), media auto-hapus.');
  startWhatsApp().catch((err) => {
    console.error('Gagal inisialisasi Baileys:', err?.message || err);
    waState = 'disconnected';
    waDetail = String(err?.message || 'init error');
    scheduleReconnect(5000);
  });
});
