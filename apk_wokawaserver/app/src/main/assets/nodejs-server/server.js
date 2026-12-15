import express from 'express';
import pino from 'pino';
import { Boom } from '@hapi/boom';
import crypto from 'crypto';
import dns from 'dns';
import fs from 'fs';
import http from 'http';
import path from 'path';
import { fileURLToPath } from 'url';
import makeWASocket, {
  Browsers,
  DisconnectReason,
  downloadMediaMessage,
  fetchLatestBaileysVersion,
  makeCacheableSignalKeyStore,
  useMultiFileAuthState
} from '@whiskeysockets/baileys';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const HOST = String(process.env.HOST || '127.0.0.1');
const PORT = Number(process.env.PORT || 3000);
const APP_VERSION = String(process.env.APP_VERSION || '1.2.0');
const NOKIA_PIN = String(process.env.NOKIA_PIN || '1234').trim() || '1234';
const FILES_DIR = process.env.FILES_DIR || path.resolve(__dirname, '..');
const AUTH_DIR = process.env.AUTH_DIR || path.join(FILES_DIR, 'auth_info');
const MEDIA_BRIDGE_HOST = process.env.MEDIA_BRIDGE_HOST || '127.0.0.1';
const MEDIA_BRIDGE_PORT = Number(process.env.MEDIA_BRIDGE_PORT || 3001);

const MAX_CHATS = 20;
const MAX_CHATS_API = 15;
const MAX_MSGS_PER_CHAT = 20;
const MAX_STORIES = 30;
const MAX_RAW_MEDIA = 15;
const CALL_TTL_MS = 90_000;

// Kunci enkripsi ChaCha20 + HMAC-SHA256 kompatibel dengan CryptoUtil.java (NokiaWA.jar)
const ENC_KEY = crypto.createHash('sha256').update('NOKIAWA-ENC-V1:' + NOKIA_PIN, 'utf8').digest();
const MAC_KEY = crypto.createHash('sha256').update('NOKIAWA-MAC-V1:' + NOKIA_PIN, 'utf8').digest();

// Ensure fallback DNS servers for c-ares when /etc/resolv.conf is absent on Android
try {
  dns.setServers(['1.1.1.1', '8.8.8.8']);
} catch (_) {
  // Ignore if unsupported
}

function log(msg) {
  const ts = new Date().toISOString().slice(11, 19);
  console.log(`[${ts}] ${msg}`);
}

function ensureAuthDir() {
  if (!fs.existsSync(AUTH_DIR)) {
    fs.mkdirSync(AUTH_DIR, { recursive: true, mode: 0o700 });
  }
}

function clearAuthDir() {
  try {
    fs.rmSync(AUTH_DIR, { recursive: true, force: true });
  } catch (err) {
    log(`Gagal hapus auth_info: ${err.message}`);
  }
}

function hasSavedCreds() {
  return fs.existsSync(path.join(AUTH_DIR, 'creds.json'));
}

// ============================================================
// RFC 8439 ChaCha20 + HMAC-SHA256 (Kompatibel 100% NokiaWA.jar)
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
// Penerjemah Emoji 2-Arah (WA <-> Nokia J2ME ASCII)
// ============================================================
const EMOJI_TO_ASCII = [
  ['😂', '[ngakak]'], ['🤣', '[ngakak]'], ['😭', '[nangis]'], ['😢', ':('], ['😔', ':('],
  ['😀', ':D'], ['😃', ':D'], ['😄', ':D'], ['😁', ':D'], ['😆', 'xD'], ['😅', ':)'],
  ['😊', ':)'], ['🙂', ':)'], ['😉', ';)'], ['😜', ';P'], ['😛', ':P'],
  ['😍', '<3'], ['🥰', '<3'], ['😘', ':*'], ['😎', 'B)'], ['🤔', '[mikir]'],
  ['😐', ':|'], ['😑', '-_-'], ['😮', ':O'], ['😱', ':O'], ['😴', '[ngantuk]'],
  ['😡', '>:('], ['😠', '>:('], ['🙏', '(pray)'], ['🤲', '(doa)'], ['🙌', '[hore]'],
  ['👍', '(y)'], ['👎', '(n)'], ['👌', '[ok]'], ['❤️', '<3'], ['❤', '<3'],
  ['💔', '</3'], ['🔥', '[api]'], ['💯', '[100]'], ['🎉', '[selamat]'],
  ['✅', '[v]'], ['❌', '[x]'], ['⚠️', '[!]'], ['⭐', '[*]']
];

const ASCII_TO_EMOJI = [
  ['(pray)', '🙏'], [':pray:', '🙏'], ['(doa)', '🤲'], [':doa:', '🤲'],
  ['(y)', '👍'], ['(Y)', '👍'], ['(n)', '👎'], ['(N)', '👎'],
  ['</3', '💔'], ['<3', '❤️'], ['>:(' , '😡'], ['O:)', '😇'],
  [':D', '😄'], ['xD', '😆'], [':)', '😊'], [';)', '😉'],
  [':P', '😛'], [';P', '😜'], [':(', '😢'], [':*', '😘'],
  [':O', '😮'], [':|', '😐'], ['B)', '😎'], ['-_-', '😑'],
  ['[ngakak]', '😂'], ['[nangis]', '😭'], ['[ok]', '👌'],
  ['[api]', '🔥'], ['[selamat]', '🎉'], ['[hore]', '🙌']
];

function emojiToNokia(text) {
  let s = String(text || '');
  for (const [emoji, ascii] of EMOJI_TO_ASCII) {
    if (s.includes(emoji)) s = s.split(emoji).join(ascii);
  }
  return s.replace(/[\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\uFE0F\u200D]/gu, '');
}

function nokiaToEmoji(text) {
  let s = String(text || '');
  for (const [ascii, emoji] of ASCII_TO_EMOJI) {
    if (s.includes(ascii)) s = s.split(ascii).join(emoji);
  }
  return s;
}

function sanitizeRpc(str, maxLen = 120) {
  return emojiToNokia(String(str || ''))
    .replace(/[\r\n|]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, maxLen);
}

function formatTimeHHMM(tsMs) {
  const d = new Date(tsMs || Date.now());
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  return `${hh}:${mm}`;
}

// ============================================================
// RAM-Only State (Tidak pernah ditulis ke storage untuk privasi)
// ============================================================
const chatsMap = new Map();        // jid -> { jid, name, phone, lastMessage, lastTimestamp, unreadCount, isGroup }
const messagesMap = new Map();     // jid -> Array<{ id, fromMe, sender, senderName, text, type, hasMedia, timestamp }>
const contactsMap = new Map();     // jid -> displayName
const customContactsMap = new Map(); // jid -> user-saved displayName (RAM-only)
const storiesMap = new Map();      // id  -> { id, sender, senderName, text, type, timestamp }
const activeCallsMap = new Map();  // callId -> { id, from, chatId, callerName, isVideo, isGroup, status, timestamp }
const rawMediaMap = new Map();     // msgId -> WAMessage (bounded RAM ref for on-demand resize)
const resizedMediaCache = new Map(); // msgId -> Buffer (pre-cached JPEG <= 220x240 di RAM saja)
const pendingMediaLoads = new Map(); // msgId -> Promise<Buffer> (hindari download ganda)

let sock = null;
let waStatus = 'disconnected'; // 'connected' | 'connecting' | 'disconnected'
let waUser = null;
let lastError = null;
let lastPairingCode = null;
let reconnectTimer = null;
let reconnectAttempt = 0;
let isShuttingDown = false;
let isPairingInProgress = false;
let socketGeneration = 0;

// Long-poll SYNC state untuk NokiaWA.jar & WokaBBWA
let eventSeq = 1;
let lastEvent = { jid: '', name: '', kind: 'msg' }; // 'msg' | 'ack'
const syncWaiters = new Set();

function notifySyncWaiters(jid = '', name = '', kind = 'msg') {
  eventSeq += 1;
  if (jid) {
    lastEvent = { jid, name: sanitizeRpc(name || resolveDisplayName(jid), 30), kind };
  } else {
    lastEvent = { jid: '', name: '', kind };
  }
  for (const fn of [...syncWaiters]) {
    try { fn(); } catch (_) {}
  }
}

function normalizeAckStatus(rawStatus) {
  if (typeof rawStatus === 'number') {
    if (rawStatus >= 4) return 4; // READ / PLAYED -> centang 2 biru
    if (rawStatus === 3) return 3; // DELIVERY_ACK -> centang 2 abu-abu
    if (rawStatus === 2) return 2; // SERVER_ACK -> centang 1 abu-abu
    if (rawStatus === 1) return 1; // PENDING
    return 0;
  }
  const s = String(rawStatus || '').toUpperCase();
  if (s === 'READ' || s === 'PLAYED') return 4;
  if (s === 'DELIVERY_ACK') return 3;
  if (s === 'SERVER_ACK') return 2;
  if (s === 'PENDING') return 1;
  return 0;
}

function updateMessageAck(remoteJid, msgId, nextAck) {
  if (!remoteJid || !msgId || nextAck <= 0) return false;
  const list = messagesMap.get(remoteJid);
  if (!list) return false;
  let changed = false;
  for (const m of list) {
    if (m.id === msgId && m.fromMe) {
      const cur = m.ack || 0;
      if (nextAck > cur) {
        m.ack = nextAck;
        changed = true;
      }
      break;
    }
  }
  if (changed) {
    notifySyncWaiters(remoteJid, resolveDisplayName(remoteJid), 'ack');
  }
  return changed;
}

function getUnreadCounts() {
  let privUnread = 0;
  let grpUnread = 0;
  for (const ch of chatsMap.values()) {
    const u = Number(ch.unreadCount || 0);
    if (u > 0) {
      if (ch.isGroup || ch.jid.endsWith('@g.us')) grpUnread += u;
      else privUnread += u;
    }
  }
  return { privUnread, grpUnread };
}

function clearRamData() {
  chatsMap.clear();
  messagesMap.clear();
  contactsMap.clear();
  customContactsMap.clear();
  storiesMap.clear();
  activeCallsMap.clear();
  rawMediaMap.clear();
  resizedMediaCache.clear();
  pendingMediaLoads.clear();
  notifySyncWaiters();
}

function pruneChats() {
  if (chatsMap.size <= MAX_CHATS) return;
  const sorted = [...chatsMap.entries()].sort((a, b) => (b[1].lastTimestamp || 0) - (a[1].lastTimestamp || 0));
  const toKeep = new Set(sorted.slice(0, MAX_CHATS).map(([jid]) => jid));
  for (const jid of chatsMap.keys()) {
    if (!toKeep.has(jid)) {
      chatsMap.delete(jid);
      messagesMap.delete(jid);
    }
  }
}

function pruneStories() {
  if (storiesMap.size <= MAX_STORIES) return;
  const sorted = [...storiesMap.entries()].sort((a, b) => (b[1].timestamp || 0) - (a[1].timestamp || 0));
  const toKeep = new Set(sorted.slice(0, MAX_STORIES).map(([id]) => id));
  for (const id of storiesMap.keys()) {
    if (!toKeep.has(id)) storiesMap.delete(id);
  }
}

function storeRawMedia(id, msg) {
  if (!id || !msg) return;
  if (rawMediaMap.has(id)) rawMediaMap.delete(id);
  rawMediaMap.set(id, msg);
  while (rawMediaMap.size > MAX_RAW_MEDIA) {
    const oldestKey = rawMediaMap.keys().next().value;
    rawMediaMap.delete(oldestKey);
    resizedMediaCache.delete(oldestKey);
  }
}

function storeResizedMedia(id, buf) {
  if (!id || !buf || !buf.length) return;
  if (resizedMediaCache.has(id)) resizedMediaCache.delete(id);
  resizedMediaCache.set(id, buf);
  while (resizedMediaCache.size > MAX_RAW_MEDIA) {
    const oldestKey = resizedMediaCache.keys().next().value;
    resizedMediaCache.delete(oldestKey);
  }
}

async function getOrResizeMediaJpeg(id, maxWidth = 220, maxHeight = 240, quality = 72) {
  if (!id) return null;
  const cached = resizedMediaCache.get(id);
  if (cached) return cached;

  const inflight = pendingMediaLoads.get(id);
  if (inflight) return inflight;

  const waMsg = rawMediaMap.get(id);
  if (!waMsg) return null;

  const job = (async () => {
    const rawBuf = await downloadMediaMessage(
      waMsg,
      'buffer',
      {},
      { logger: pino({ level: 'silent' }), reuploadRequest: sock?.updateMediaMessage }
    );
    const resized = await resizeImageViaNativeBridge(rawBuf, 'jpeg', maxWidth, maxHeight, quality);
    storeResizedMedia(id, resized.buffer);
    return resized.buffer;
  })();

  pendingMediaLoads.set(id, job);
  try {
    return await job;
  } finally {
    if (pendingMediaLoads.get(id) === job) {
      pendingMediaLoads.delete(id);
    }
  }
}

function preloadMediaInBackground(id) {
  if (!id || resizedMediaCache.has(id) || pendingMediaLoads.has(id)) return;
  setImmediate(() => {
    getOrResizeMediaJpeg(id, 220, 240, 72)
      .then((buf) => {
        if (buf) log(`[MEDIA] Pre-cache RAM siap: ${id} (${buf.length} byte)`);
      })
      .catch((err) => {
        log(`[MEDIA] Pre-cache ${id} dilewati: ${err.message}`);
      });
  });
}

function pruneExpiredCalls() {
  const now = Date.now();
  for (const [id, c] of activeCallsMap.entries()) {
    if (now - c.timestamp > CALL_TTL_MS) {
      activeCallsMap.delete(id);
    }
  }
}

function jidToPhone(jid) {
  if (!jid) return '';
  return String(jid).split('@')[0].split(':')[0];
}

function normalizeTargetJid(input) {
  const raw = String(input || '').trim();
  if (!raw) return '';
  if (raw.includes('@')) return raw;
  let digits = raw.replace(/\D/g, '');
  if (!digits) return '';
  if (digits.startsWith('0')) {
    digits = '62' + digits.slice(1);
  }
  return `${digits}@s.whatsapp.net`;
}

function normalizePairingPhone(input) {
  let digits = String(input || '').replace(/\D/g, '');
  if (digits.startsWith('0')) {
    digits = '62' + digits.slice(1);
  }
  return digits;
}

function resolveDisplayName(jid, fallbackName) {
  if (!jid) return fallbackName || 'Unknown';
  const custom = customContactsMap.get(jid) || customContactsMap.get(jidToPhone(jid));
  if (custom) return custom;
  const known = contactsMap.get(jid);
  if (known) return known;
  if (fallbackName && fallbackName.trim()) return fallbackName.trim();
  return jidToPhone(jid) || jid;
}

function unwrapMessageContent(message) {
  if (!message || typeof message !== 'object') return null;
  let m = message;
  for (let i = 0; i < 4; i++) {
    if (m.ephemeralMessage?.message) m = m.ephemeralMessage.message;
    else if (m.viewOnceMessage?.message) m = m.viewOnceMessage.message;
    else if (m.viewOnceMessageV2?.message) m = m.viewOnceMessageV2.message;
    else if (m.viewOnceMessageV2Extension?.message) m = m.viewOnceMessageV2Extension.message;
    else if (m.documentWithCaptionMessage?.message) m = m.documentWithCaptionMessage.message;
    else break;
  }
  return m;
}

function extractMessageInfo(waMsg) {
  const content = unwrapMessageContent(waMsg?.message);
  if (!content) return null;

  let type = 'unknown';
  let text = '';
  let hasMedia = false;

  if (typeof content.conversation === 'string') {
    type = 'text';
    text = content.conversation;
  } else if (content.extendedTextMessage?.text) {
    type = 'text';
    text = content.extendedTextMessage.text;
  } else if (content.imageMessage) {
    type = 'image';
    hasMedia = true;
    text = content.imageMessage.caption ? `[Foto] ${content.imageMessage.caption}` : '[Foto]';
  } else if (content.stickerMessage) {
    type = 'sticker';
    hasMedia = true;
    text = '[Stiker]';
  } else if (content.videoMessage) {
    type = 'video';
    text = content.videoMessage.caption ? `[Video] ${content.videoMessage.caption}` : '[Video]';
  } else if (content.audioMessage) {
    type = 'audio';
    text = content.audioMessage.ptt ? '[Pesan Suara]' : '[Audio]';
  } else if (content.documentMessage) {
    type = 'document';
    const fname = content.documentMessage.fileName || 'Dokumen';
    text = content.documentMessage.caption
      ? `[Dokumen: ${fname}] ${content.documentMessage.caption}`
      : `[Dokumen: ${fname}]`;
  } else if (content.locationMessage) {
    type = 'location';
    text = `[Lokasi] ${content.locationMessage.name || ''}`.trim();
  } else if (content.contactMessage) {
    type = 'contact';
    text = `[Kontak] ${content.contactMessage.displayName || ''}`.trim();
  } else if (content.reactionMessage) {
    type = 'reaction';
    text = `[Reaksi] ${content.reactionMessage.text || ''}`.trim();
  } else if (content.protocolMessage || content.senderKeyDistributionMessage) {
    return null;
  } else {
    type = 'other';
    text = '[Pesan tidak didukung]';
  }

  return { type, text: text.slice(0, 500), hasMedia };
}

function toTimestampMs(rawTs) {
  if (!rawTs) return Date.now();
  const n = typeof rawTs === 'object' && typeof rawTs.toNumber === 'function'
    ? rawTs.toNumber()
    : Number(rawTs);
  if (!Number.isFinite(n) || n <= 0) return Date.now();
  return n < 1e12 ? n * 1000 : n;
}

function recordIncomingMessage(waMsg, isRealtime = true) {
  const key = waMsg?.key;
  if (!key?.remoteJid) return;

  const remoteJid = key.remoteJid;
  const info = extractMessageInfo(waMsg);
  if (!info) return;

  const msgId = key.id || `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
  const timestamp = toTimestampMs(waMsg.messageTimestamp);
  const fromMe = Boolean(key.fromMe);
  const senderJid = fromMe ? (waUser?.id || 'me') : (key.participant || remoteJid);

  if (!fromMe && waMsg.pushName && !remoteJid.endsWith('@g.us')) {
    contactsMap.set(remoteJid, waMsg.pushName);
  }
  if (!fromMe && waMsg.pushName && key.participant) {
    contactsMap.set(key.participant, waMsg.pushName);
  }

  const senderName = fromMe
    ? 'Saya'
    : resolveDisplayName(senderJid, waMsg.pushName);

  // Route status/story updates
  if (remoteJid === 'status@broadcast') {
    if (info.text && info.text !== '[Pesan tidak didukung]') {
      storiesMap.set(msgId, {
        id: msgId,
        sender: senderJid,
        senderName,
        text: info.text,
        type: info.type,
        timestamp
      });
      pruneStories();
    }
    return;
  }

  // Skip newsletters / broadcast noise
  if (remoteJid.endsWith('@newsletter') || remoteJid.endsWith('@broadcast')) {
    return;
  }

  if (info.hasMedia) {
    storeRawMedia(msgId, waMsg);
    if (isRealtime) {
      preloadMediaInBackground(msgId);
    }
  }

  const initialAck = fromMe
    ? (normalizeAckStatus(waMsg.status) || 2)
    : 0;

  const entry = {
    id: msgId,
    fromMe,
    sender: senderJid,
    senderName,
    text: info.text,
    type: info.type,
    hasMedia: info.hasMedia,
    ack: initialAck,
    timestamp
  };

  let list = messagesMap.get(remoteJid);
  if (!list) {
    list = [];
    messagesMap.set(remoteJid, list);
  }
  let added = false;
  if (!list.some((m) => m.id === msgId)) {
    list.push(entry);
    list.sort((a, b) => a.timestamp - b.timestamp);
    while (list.length > MAX_MSGS_PER_CHAT) {
      list.shift();
    }
    added = true;
  }

  const existingChat = chatsMap.get(remoteJid);
  const isGroup = remoteJid.endsWith('@g.us');
  const chatName = existingChat?.name && existingChat.name !== jidToPhone(remoteJid)
    ? existingChat.name
    : resolveDisplayName(remoteJid, !isGroup && !fromMe ? waMsg.pushName : undefined);

  const prevTs = existingChat?.lastTimestamp || 0;
  const shouldUpdatePreview = timestamp >= prevTs;

  chatsMap.set(remoteJid, {
    jid: remoteJid,
    name: chatName,
    phone: jidToPhone(remoteJid),
    lastMessage: shouldUpdatePreview ? info.text : (existingChat?.lastMessage || info.text),
    lastTimestamp: Math.max(prevTs, timestamp),
    unreadCount: fromMe
      ? 0
      : (isRealtime && added ? (existingChat?.unreadCount || 0) + 1 : (existingChat?.unreadCount || 0)),
    isGroup
  });
  pruneChats();

  if (isRealtime && added) {
    notifySyncWaiters(remoteJid, chatName, fromMe ? 'ack' : 'msg');
  }
}

// ============================================================
// Native Kotlin Media Bridge Helper (127.0.0.1:3001)
// ============================================================
function resizeImageViaNativeBridge(buffer, format = 'jpeg', maxWidth = 240, maxHeight = 320, quality = 78) {
  return new Promise((resolve, reject) => {
    const req = http.request(
      {
        hostname: MEDIA_BRIDGE_HOST,
        port: MEDIA_BRIDGE_PORT,
        path: `/native/resize-image?format=${encodeURIComponent(format)}&maxWidth=${maxWidth}&maxHeight=${maxHeight}&quality=${quality}`,
        method: 'POST',
        headers: {
          'Content-Type': 'application/octet-stream',
          'Content-Length': buffer.length
        },
        timeout: 15_000
      },
      (res) => {
        const chunks = [];
        res.on('data', (chunk) => chunks.push(chunk));
        res.on('end', () => {
          const out = Buffer.concat(chunks);
          if (res.statusCode && res.statusCode >= 200 && res.statusCode < 300) {
            resolve({
              buffer: out,
              contentType: res.headers['content-type'] || (format === 'png' ? 'image/png' : 'image/jpeg')
            });
          } else {
            reject(new Error(`Native media bridge HTTP ${res.statusCode}: ${out.toString('utf8')}`));
          }
        });
      }
    );
    req.on('timeout', () => {
      req.destroy(new Error('Native media bridge timeout'));
    });
    req.on('error', reject);
    req.write(buffer);
    req.end();
  });
}

// ============================================================
// Baileys Socket Lifecycle
// ============================================================
function cancelReconnect() {
  if (reconnectTimer) {
    clearTimeout(reconnectTimer);
    reconnectTimer = null;
  }
}

function closeCurrentSocket() {
  cancelReconnect();
  socketGeneration += 1;
  if (sock) {
    try {
      sock.ev.removeAllListeners();
      sock.end(new Error('Socket replaced'));
    } catch (_) {
      // Ignore cleanup errors
    }
    sock = null;
  }
}

async function createBaileysSocket({ waitForReadyForPairing = false } = {}) {
  ensureAuthDir();
  closeCurrentSocket();

  const gen = socketGeneration;
  const waLogger = pino({ level: 'silent' });
  const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR);

  let version;
  try {
    const fetched = await fetchLatestBaileysVersion();
    version = fetched.version;
    log(`Menggunakan WhatsApp Web v${version.join('.')}`);
  } catch (err) {
    log(`Info: gagal fetch versi Baileys terbaru (${err.message}), pakai default bawaan.`);
  }

  waStatus = 'connecting';
  lastError = null;

  const newSock = makeWASocket({
    ...(version ? { version } : {}),
    logger: waLogger,
    auth: {
      creds: state.creds,
      keys: makeCacheableSignalKeyStore(state.keys, waLogger)
    },
    browser: Browsers.ubuntu('Chrome'),
    printQRInTerminal: false,
    markOnlineOnConnect: false,
    syncFullHistory: false,
    connectTimeoutMs: 30_000,
    defaultQueryTimeoutMs: 30_000,
    generateHighQualityLinkPreview: false
  });

  sock = newSock;

  let readyResolve = null;
  let readyReject = null;
  const readyPromise = waitForReadyForPairing
    ? new Promise((resolve, reject) => {
        readyResolve = resolve;
        readyReject = reject;
      })
    : Promise.resolve();

  newSock.ev.on('creds.update', async () => {
    if (gen !== socketGeneration) return;
    try {
      await saveCreds();
    } catch (err) {
      log(`Gagal simpan creds: ${err.message}`);
    }
  });

  newSock.ev.on('connection.update', (update) => {
    if (gen !== socketGeneration) return;
    const { connection, lastDisconnect, qr } = update;

    if (qr && readyResolve) {
      const fn = readyResolve;
      readyResolve = null;
      readyReject = null;
      fn();
    }

    if (connection === 'connecting') {
      waStatus = 'connecting';
      log('WhatsApp sedang menghubungkan...');
    } else if (connection === 'open') {
      waStatus = 'connected';
      reconnectAttempt = 0;
      lastError = null;
      lastPairingCode = null;
      isPairingInProgress = false;
      waUser = {
        id: newSock.user?.id || '',
        name: newSock.user?.name || jidToPhone(newSock.user?.id)
      };
      log(`WhatsApp TERHUBUNG sebagai ${waUser.name} (${jidToPhone(waUser.id)})`);
      notifySyncWaiters();
      if (readyResolve) {
        const fn = readyResolve;
        readyResolve = null;
        readyReject = null;
        fn();
      }
    } else if (connection === 'close') {
      const boomErr = lastDisconnect?.error ? new Boom(lastDisconnect.error) : null;
      const statusCode = boomErr?.output?.statusCode;
      const reasonMsg = lastDisconnect?.error?.message || `code=${statusCode || 'unknown'}`;
      log(`Koneksi WhatsApp terputus (${reasonMsg})`);

      if (readyReject) {
        const fn = readyReject;
        readyResolve = null;
        readyReject = null;
        fn(new Error(`Koneksi terputus sebelum pairing (${reasonMsg})`));
      }

      if (isShuttingDown) {
        waStatus = 'disconnected';
        return;
      }

      if (statusCode === DisconnectReason.loggedOut) {
        log('Sesi WhatsApp logout dari perangkat utama. Membersihkan auth_info...');
        waStatus = 'disconnected';
        waUser = null;
        lastPairingCode = null;
        isPairingInProgress = false;
        lastError = 'Sesi keluar (logged out). Silakan pairing ulang.';
        clearAuthDir();
        clearRamData();
        return;
      }

      if (statusCode === DisconnectReason.restartRequired) {
        log('WhatsApp meminta restart koneksi (515). Menghubungkan ulang segera...');
        waStatus = 'connecting';
        cancelReconnect();
        reconnectTimer = setTimeout(() => {
          createBaileysSocket().catch((e) => log(`Reconnect gagal: ${e.message}`));
        }, 1200);
        return;
      }

      if (state.creds.registered || hasSavedCreds()) {
        waStatus = 'connecting';
        lastError = reasonMsg;
        reconnectAttempt += 1;
        const delayMs = Math.min(30_000, 3000 * Math.pow(1.5, Math.min(reconnectAttempt - 1, 5)));
        log(`Menjadwalkan reconnect dalam ${Math.round(delayMs / 1000)} detik...`);
        cancelReconnect();
        reconnectTimer = setTimeout(() => {
          createBaileysSocket().catch((e) => log(`Reconnect gagal: ${e.message}`));
        }, delayMs);
      } else {
        waStatus = 'disconnected';
        lastError = reasonMsg;
        isPairingInProgress = false;
      }
    }
  });

  newSock.ev.on('contacts.upsert', (contacts) => {
    if (gen !== socketGeneration) return;
    for (const c of contacts || []) {
      const name = c.name || c.notify || c.verifiedName;
      if (c.id && name) {
        contactsMap.set(c.id, name);
        const existing = chatsMap.get(c.id);
        if (existing) existing.name = resolveDisplayName(c.id, name);
      }
    }
  });

  newSock.ev.on('contacts.update', (updates) => {
    if (gen !== socketGeneration) return;
    for (const c of updates || []) {
      const name = c.name || c.notify || c.verifiedName;
      if (c.id && name) {
        contactsMap.set(c.id, name);
        const existing = chatsMap.get(c.id);
        if (existing) existing.name = resolveDisplayName(c.id, name);
      }
    }
  });

  newSock.ev.on('chats.upsert', (chats) => {
    if (gen !== socketGeneration) return;
    for (const ch of chats || []) {
      if (!ch.id || ch.id === 'status@broadcast' || ch.id.endsWith('@newsletter')) continue;
      const existing = chatsMap.get(ch.id);
      const ts = toTimestampMs(ch.conversationTimestamp || existing?.lastTimestamp);
      const isGroup = ch.id.endsWith('@g.us');
      const name = ch.name || existing?.name || resolveDisplayName(ch.id);
      if (ch.name) contactsMap.set(ch.id, ch.name);
      chatsMap.set(ch.id, {
        jid: ch.id,
        name: resolveDisplayName(ch.id, name),
        phone: jidToPhone(ch.id),
        lastMessage: existing?.lastMessage || '',
        lastTimestamp: ts,
        unreadCount: typeof ch.unreadCount === 'number' ? ch.unreadCount : (existing?.unreadCount || 0),
        isGroup
      });
    }
    pruneChats();
    notifySyncWaiters();
  });

  newSock.ev.on('messaging-history.set', ({ chats, contacts, messages }) => {
    if (gen !== socketGeneration) return;
    for (const c of contacts || []) {
      const name = c.name || c.notify || c.verifiedName;
      if (c.id && name) contactsMap.set(c.id, name);
    }
    for (const ch of (chats || []).slice(0, MAX_CHATS)) {
      if (!ch.id || ch.id === 'status@broadcast' || ch.id.endsWith('@newsletter')) continue;
      if (ch.name) contactsMap.set(ch.id, ch.name);
      const existing = chatsMap.get(ch.id);
      chatsMap.set(ch.id, {
        jid: ch.id,
        name: resolveDisplayName(ch.id, ch.name),
        phone: jidToPhone(ch.id),
        lastMessage: existing?.lastMessage || '',
        lastTimestamp: toTimestampMs(ch.conversationTimestamp || existing?.lastTimestamp),
        unreadCount: typeof ch.unreadCount === 'number' ? ch.unreadCount : 0,
        isGroup: ch.id.endsWith('@g.us')
      });
    }
    for (const m of (messages || []).slice(-MAX_CHATS * MAX_MSGS_PER_CHAT)) {
      recordIncomingMessage(m, false);
    }
    pruneChats();
    notifySyncWaiters();
  });

  newSock.ev.on('messages.upsert', ({ messages, type }) => {
    if (gen !== socketGeneration) return;
    const isRealtime = type === 'notify';
    for (const m of messages || []) {
      recordIncomingMessage(m, isRealtime);
    }
  });

  newSock.ev.on('messages.update', (updates) => {
    if (gen !== socketGeneration) return;
    for (const item of updates || []) {
      const jid = item?.key?.remoteJid;
      const id = item?.key?.id;
      const st = item?.update?.status;
      if (jid && id && st !== undefined && st !== null) {
        const ack = normalizeAckStatus(st);
        if (ack > 0) updateMessageAck(jid, id, ack);
      }
    }
  });

  newSock.ev.on('message-receipt.update', (receipts) => {
    if (gen !== socketGeneration) return;
    for (const item of receipts || []) {
      const jid = item?.key?.remoteJid;
      const id = item?.key?.id;
      const rc = item?.receipt;
      if (!jid || !id || !rc) continue;
      if (rc.playedTimestamp || rc.readTimestamp) {
        updateMessageAck(jid, id, 4);
      } else if (rc.receiptTimestamp) {
        updateMessageAck(jid, id, 3);
      }
    }
  });

  newSock.ev.on('call', (calls) => {
    if (gen !== socketGeneration) return;
    pruneExpiredCalls();
    for (const call of calls || []) {
      if (!call?.id) continue;
      if (call.status === 'offer' || call.status === 'ringing') {
        const callerName = resolveDisplayName(call.from);
        activeCallsMap.set(call.id, {
          id: call.id,
          from: call.from,
          chatId: call.chatId || call.from,
          callerName,
          isVideo: Boolean(call.isVideo),
          isGroup: Boolean(call.isGroup),
          status: call.status,
          timestamp: Date.now()
        });
        log(`Panggilan WA masuk dari ${callerName} (id=${call.id})`);
      } else {
        activeCallsMap.delete(call.id);
        log(`Panggilan WA selesai/ditolak (id=${call.id}, status=${call.status})`);
      }
    }
  });

  if (waitForReadyForPairing) {
    await Promise.race([
      readyPromise,
      new Promise((_, reject) => setTimeout(() => reject(new Error('Timeout menunggu koneksi pairing WhatsApp')), 20_000))
    ]);
  }

  return newSock;
}

async function requestPairingForPhone(rawPhone) {
  const cleanPhone = normalizePairingPhone(rawPhone);
  if (!cleanPhone || cleanPhone.length < 8 || cleanPhone.length > 15) {
    throw Object.assign(
      new Error('Nomor WhatsApp tidak valid. Gunakan format internasional seperti 6281234567890.'),
      { httpStatus: 400 }
    );
  }
  if (waStatus === 'connected') {
    throw Object.assign(
      new Error('WhatsApp sudah terhubung. Putuskan sesi terlebih dahulu sebelum pairing baru.'),
      { httpStatus: 409 }
    );
  }
  if (isPairingInProgress) {
    throw Object.assign(
      new Error('Permintaan pairing code sedang diproses, tunggu beberapa detik.'),
      { httpStatus: 429 }
    );
  }

  isPairingInProgress = true;
  try {
    log(`Meminta pairing code untuk ${cleanPhone}...`);
    clearAuthDir();
    clearRamData();

    const activeSock = await createBaileysSocket({ waitForReadyForPairing: true });
    await new Promise((r) => setTimeout(r, 800));

    const code = await activeSock.requestPairingCode(cleanPhone);
    const rawCode = String(code || '').replace(/[^A-Za-z0-9]/g, '').toUpperCase();
    const formattedCode = rawCode.length === 8
      ? `${rawCode.slice(0, 4)}-${rawCode.slice(4)}`
      : rawCode;

    lastPairingCode = formattedCode;
    log(`Pairing code berhasil dibuat untuk ${cleanPhone}: ${formattedCode}`);
    return { phoneNumber: cleanPhone, pairingCode: formattedCode, rawCode };
  } finally {
    isPairingInProgress = false;
  }
}

async function performLogout() {
  log('Memutuskan sesi WhatsApp dan menghapus auth_info...');
  if (sock && waStatus === 'connected') {
    try {
      await sock.logout();
    } catch (err) {
      log(`Info logout remote: ${err.message}`);
    }
  }
  closeCurrentSocket();
  clearAuthDir();
  clearRamData();
  waStatus = 'disconnected';
  waUser = null;
  lastPairingCode = null;
  lastError = null;
  isPairingInProgress = false;
}

// ============================================================
// Handler RPC Terenkripsi NokiaWA.jar (POST /j2me/rpc)
// ============================================================
async function resolveRpcTargetJid(rawInput) {
  let jid = normalizeTargetJid(rawInput);
  if (!jid) return { error: 'Tujuan kosong' };
  if (jid.endsWith('@s.whatsapp.net') && !chatsMap.has(jid) && sock) {
    try {
      const [check] = await sock.onWhatsApp(jidToPhone(jid));
      if (!check || !check.exists) {
        return { error: 'Nomor tidak terdaftar di WA' };
      }
      jid = check.jid;
    } catch (_) {
      // Fallback gunakan jid langsung jika onWhatsApp gagal sementara
    }
  }
  return { jid };
}

async function handleJ2meRpcPacket(plainBuf, req) {
  const nlIdx = plainBuf.indexOf(0x0A); // '\n'
  const headerLine = (nlIdx >= 0 ? plainBuf.subarray(0, nlIdx) : plainBuf).toString('utf8').trim();
  const binaryBody = nlIdx >= 0 ? plainBuf.subarray(nlIdx + 1) : Buffer.alloc(0);

  const parts = headerLine.split('|');
  const cmd = (parts[0] || '').trim().toUpperCase();

  if (cmd === 'STATUS') {
    const info = waStatus === 'connected'
      ? sanitizeRpc(waUser?.name || jidToPhone(waUser?.id) || 'Connected', 60)
      : sanitizeRpc(lastError || waStatus, 60);
    return Buffer.from(`OK|${waStatus}|${info}|${eventSeq}`, 'utf8');
  }

  if (cmd === 'SYNC') {
    const clientSeq = Number(parts[1] || 0);
    const waitSec = Math.max(0, Math.min(25, Number(parts[2] || 20)));
    const buildSyncReply = (hasEvent) => {
      const { privUnread, grpUnread } = getUnreadCounts();
      if (hasEvent) {
        const flag = lastEvent.kind === 'ack' ? '2' : '1';
        return Buffer.from(
          `OK|${eventSeq}|${flag}|${lastEvent.jid}|${lastEvent.name}|${privUnread}|${grpUnread}`,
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
    let filtered = [...chatsMap.values()];
    if (tab === 'chat') filtered = filtered.filter((ch) => !ch.jid.endsWith('@g.us'));
    else if (tab === 'group') filtered = filtered.filter((ch) => ch.jid.endsWith('@g.us'));

    filtered.sort((a, b) => (b.lastTimestamp || 0) - (a.lastTimestamp || 0));
    const totalPages = Math.max(1, Math.ceil(filtered.length / limit));
    const safePage = Math.min(page, totalPages);
    const start = (safePage - 1) * limit;
    const slice = filtered.slice(start, start + limit);

    const lines = [`OK|${slice.length}|${safePage}|${totalPages}|${privUnread}|${grpUnread}|${eventSeq}`];
    for (const ch of slice) {
      const name = sanitizeRpc(resolveDisplayName(ch.jid, ch.name), 30);
      const timeStr = formatTimeHHMM(ch.lastTimestamp);
      const preview = sanitizeRpc(ch.lastMessage || '-', 40);
      const unread = Number(ch.unreadCount || 0);
      lines.push(`${ch.jid}|${name}|${timeStr}|${preview}|${unread}`);
    }
    return Buffer.from(lines.join('\n'), 'utf8');
  }

  if (cmd === 'CONTACTS') {
    const allIds = new Set([...customContactsMap.keys(), ...chatsMap.keys(), ...contactsMap.keys()]);
    const list = [];
    for (const id of allIds) {
      if (!id || id === 'status@broadcast' || id.endsWith('@newsletter')) continue;
      const bare = jidToPhone(id);
      list.push({ id, name: sanitizeRpc(resolveDisplayName(id), 32), bare: sanitizeRpc(bare, 24) });
    }
    list.sort((a, b) => a.name.localeCompare(b.name));
    const sliced = list.slice(0, 80);
    const lines = [`OK|${sliced.length}`];
    for (const item of sliced) lines.push(`${item.id}|${item.name}|${item.bare}`);
    return Buffer.from(lines.join('\n'), 'utf8');
  }

  if (cmd === 'SAVECONTACT') {
    const rawTarget = (parts[1] || '').trim();
    const cleanName = sanitizeRpc(parts.slice(2).join('|'), 36);
    if (!rawTarget || !cleanName) {
      return Buffer.from('ERR|Nomor/ID dan nama wajib diisi', 'utf8');
    }
    const jid = normalizeTargetJid(rawTarget);
    if (!jid) return Buffer.from('ERR|Nomor/ID tidak valid', 'utf8');
    customContactsMap.set(jid, cleanName);
    const ch = chatsMap.get(jid);
    if (ch) ch.name = cleanName;
    return Buffer.from(`OK|${jid}|${cleanName}`, 'utf8');
  }

  if (cmd === 'DELCONTACT') {
    const rawTarget = (parts[1] || '').trim();
    if (!rawTarget) return Buffer.from('ERR|ID kosong', 'utf8');
    const jid = normalizeTargetJid(rawTarget);
    customContactsMap.delete(rawTarget);
    customContactsMap.delete(jid);
    customContactsMap.delete(jidToPhone(jid));
    const ch = chatsMap.get(jid);
    if (ch) ch.name = resolveDisplayName(jid);
    return Buffer.from(`OK|${sanitizeRpc(resolveDisplayName(jid), 32)}`, 'utf8');
  }

  if (cmd === 'MSGS') {
    const jid = normalizeTargetJid(parts[1] || '');
    const limit = Math.max(1, Math.min(20, Number(parts[2] || 8)));
    const offset = Math.max(0, Number(parts[3] || 0));
    if (!jid) return Buffer.from('ERR|JID kosong', 'utf8');

    const ch = chatsMap.get(jid);
    if (offset === 0 && ch && ch.unreadCount) ch.unreadCount = 0;

    const all = messagesMap.get(jid) || [];
    const end = Math.max(0, all.length - offset);
    const start = Math.max(0, end - limit);
    const list = all.slice(start, end);
    const hasMore = start > 0 ? 1 : 0;

    const lines = [`OK|${list.length}|${hasMore}|${eventSeq}`];
    for (const m of list) {
      const meFlag = m.fromMe ? '1' : '0';
      const mediaId = m.hasMedia ? m.id : '';
      const mediaType = m.hasMedia ? 'I' : '';
      const senderName = m.fromMe ? 'Saya' : sanitizeRpc(m.senderName || resolveDisplayName(jid), 30);
      const safeText = sanitizeRpc(m.text, 280);
      const ackCode = m.fromMe ? (m.ack || 2) : 0;
      lines.push(`${meFlag}|${senderName}|${formatTimeHHMM(m.timestamp)}|${safeText}|${mediaId}|${mediaType}|${ackCode}`);
    }
    return Buffer.from(lines.join('\n'), 'utf8');
  }

  if (cmd === 'SEND') {
    if (waStatus !== 'connected' || !sock) {
      return Buffer.from('ERR|WA belum terhubung', 'utf8');
    }
    const rawText = parts.slice(2).join('|').trim();
    if (!rawText) return Buffer.from('ERR|Pesan kosong', 'utf8');
    const target = await resolveRpcTargetJid(parts[1] || '');
    if (target.error) return Buffer.from(`ERR|${target.error}`, 'utf8');
    try {
      const text = nokiaToEmoji(rawText);
      const sent = await sock.sendMessage(target.jid, { text });
      recordIncomingMessage(
        {
          key: { remoteJid: target.jid, fromMe: true, id: sent?.key?.id || `out-${Date.now()}` },
          message: { conversation: text },
          messageTimestamp: Math.floor(Date.now() / 1000)
        },
        true
      );
      log(`[J2ME] Pesan terkirim ke ${jidToPhone(target.jid)}`);
      return Buffer.from('OK|Terkirim', 'utf8');
    } catch (err) {
      return Buffer.from(`ERR|${sanitizeRpc(err?.message || 'Gagal kirim', 60)}`, 'utf8');
    }
  }

  if (cmd === 'SENDIMG') {
    if (waStatus !== 'connected' || !sock) {
      return Buffer.from('ERR|WA belum terhubung', 'utf8');
    }
    if (!binaryBody || binaryBody.length < 100) {
      return Buffer.from('ERR|Data foto kosong', 'utf8');
    }
    const target = await resolveRpcTargetJid(parts[1] || '');
    if (target.error) return Buffer.from(`ERR|${target.error}`, 'utf8');
    const caption = nokiaToEmoji(parts.slice(2).join('|').trim());
    try {
      const payload = caption
        ? { image: binaryBody, mimetype: 'image/jpeg', caption }
        : { image: binaryBody, mimetype: 'image/jpeg' };
      const sent = await sock.sendMessage(target.jid, payload);
      recordIncomingMessage(
        {
          key: { remoteJid: target.jid, fromMe: true, id: sent?.key?.id || `img-${Date.now()}` },
          message: { imageMessage: { caption } },
          messageTimestamp: Math.floor(Date.now() / 1000)
        },
        true
      );
      log(`[J2ME] Foto terkirim ke ${jidToPhone(target.jid)}`);
      return Buffer.from('OK|Foto Terkirim', 'utf8');
    } catch (err) {
      return Buffer.from(`ERR|${sanitizeRpc(err?.message || 'Gagal kirim foto', 60)}`, 'utf8');
    }
  }

  if (cmd === 'IMG') {
    const id = String(parts[1] || '').trim();
    if (!id) return Buffer.alloc(0);
    try {
      const jpegBuf = await getOrResizeMediaJpeg(id, 220, 240, 72);
      return jpegBuf || Buffer.alloc(0);
    } catch (err) {
      log(`[J2ME] Gagal proses IMG ${id}: ${err.message}`);
      return Buffer.alloc(0);
    }
  }

  if (cmd === 'SENDVN') {
    return Buffer.from('ERR|VN tidak aktif di mode ringan Android (tanpa FFmpeg)', 'utf8');
  }

  if (cmd === 'AUD' || cmd === 'VID') {
    return Buffer.alloc(0);
  }

  if (cmd === 'QR') {
    if (waStatus === 'connected') return Buffer.from('CONNECTED', 'utf8');
    return Buffer.alloc(0);
  }

  if (cmd === 'PAIR') {
    try {
      const result = await requestPairingForPhone(parts[1] || '');
      return Buffer.from(`OK|${result.pairingCode}`, 'utf8');
    } catch (err) {
      return Buffer.from(`ERR|${sanitizeRpc(err?.message || 'Gagal buat kode', 60)}`, 'utf8');
    }
  }

  if (cmd === 'LOGOUT') {
    try {
      await performLogout();
      return Buffer.from('OK|Sesi direset', 'utf8');
    } catch (err) {
      return Buffer.from(`ERR|${sanitizeRpc(err?.message || 'Gagal logout', 60)}`, 'utf8');
    }
  }

  return Buffer.from('ERR|Perintah tidak dikenal', 'utf8');
}

// ============================================================
// Express HTTP Server (127.0.0.1:3000)
// ============================================================
const app = express();
app.disable('x-powered-by');

// Normalisasi slash ganda jika user mengetik trailing slash di URL Nokia (mis. http://domain//j2me/rpc)
app.use((req, _res, next) => {
  if (req.url.startsWith('//')) {
    req.url = req.url.replace(/^\/+/, '/');
  }
  next();
});

// Body parser biner khusus endpoint terenkripsi NokiaWA.jar
app.use('/j2me/rpc', express.raw({ type: '*/*', limit: '1024kb' }));
app.use(express.json({ limit: '256kb' }));
app.use(express.urlencoded({ extended: false, limit: '256kb' }));

function verifyPin(candidate) {
  if (typeof candidate !== 'string' || !candidate.length) return false;
  const a = Buffer.from(candidate, 'utf8');
  const b = Buffer.from(NOKIA_PIN, 'utf8');
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
}

function pinAuthMiddleware(req, res, next) {
  const headerPin =
    req.get('x-nokia-pin') ||
    req.get('x-pin') ||
    req.get('pin') ||
    (req.get('authorization')?.startsWith('Bearer ') ? req.get('authorization').slice(7).trim() : '');
  const queryPin = typeof req.query.pin === 'string' ? req.query.pin : '';
  const bodyPin = req.body && typeof req.body.pin === 'string' ? req.body.pin : '';
  const provided = String(headerPin || queryPin || bodyPin || '').trim();

  if (!verifyPin(provided)) {
    return res.status(401).json({
      ok: false,
      error: 'Akses ditolak: PIN tidak valid atau tidak ditemukan.'
    });
  }
  return next();
}

app.get('/', (_req, res) => {
  res.json({
    service: 'Woka WA Mini-Server',
    version: APP_VERSION,
    status: 'running',
    protocols: ['POST /j2me/rpc (ChaCha20+HMAC NokiaWA.jar)', '/api/* (REST JSON + PIN)']
  });
});

// Endpoint utama untuk NokiaWA.jar asli (terenkripsi ChaCha20 + HMAC-SHA256)
app.post('/j2me/rpc', async (req, res) => {
  const plainBuf = decryptPacket(req.body);
  if (!plainBuf) {
    log('[J2ME] Paket ditolak (401): PIN tidak cocok atau paket rusak.');
    return res.status(401).end();
  }
  try {
    const respPlain = await handleJ2meRpcPacket(plainBuf, req);
    const respEncrypted = encryptPacket(respPlain);
    if (!res.headersSent) {
      res.status(200);
      res.setHeader('Content-Type', 'application/octet-stream');
      res.setHeader('Content-Length', respEncrypted.length);
      res.send(respEncrypted);
    }
  } catch (err) {
    log(`[J2ME] RPC error: ${err.message}`);
    if (!res.headersSent) {
      const errPkt = encryptPacket(Buffer.from('ERR|Server error', 'utf8'));
      res.status(200).setHeader('Content-Type', 'application/octet-stream');
      res.send(errPkt);
    }
  }
});

// Endpoint REST JSON /api/* (dilindungi PIN)
app.use('/api', pinAuthMiddleware);

// 1. GET /api/health
app.get('/api/health', (_req, res) => {
  const mem = process.memoryUsage();
  res.json({
    ok: true,
    status: 'running',
    version: APP_VERSION,
    nodeVersion: process.version,
    waStatus,
    uptimeSec: Math.floor(process.uptime()),
    memoryMb: Math.round((mem.rss / 1024 / 1024) * 10) / 10
  });
});

// 2. POST /api/pair
app.post('/api/pair', async (req, res) => {
  try {
    const rawPhone = req.body?.phoneNumber || req.body?.phone || req.body?.number || req.query?.phoneNumber;
    const result = await requestPairingForPhone(rawPhone);
    return res.json({ ok: true, ...result });
  } catch (err) {
    lastError = err.message;
    log(`Error /api/pair: ${err.message}`);
    return res.status(err.httpStatus || 500).json({
      ok: false,
      error: err.message
    });
  }
});

// 3. GET /api/wa-status
app.get('/api/wa-status', (_req, res) => {
  pruneExpiredCalls();
  res.json({
    ok: true,
    status: waStatus,
    paired: waStatus === 'connected',
    user: waUser,
    pairingCode: waStatus === 'connected' ? null : lastPairingCode,
    activeCalls: [...activeCallsMap.values()],
    lastError
  });
});

// 4. GET /api/chats
app.get('/api/chats', (_req, res) => {
  const chats = [...chatsMap.values()]
    .sort((a, b) => (b.lastTimestamp || 0) - (a.lastTimestamp || 0))
    .slice(0, MAX_CHATS_API);
  res.json({
    ok: true,
    count: chats.length,
    chats
  });
});

// 5. GET /api/messages?jid=...
app.get('/api/messages', (req, res) => {
  const jid = normalizeTargetJid(req.query.jid);
  if (!jid) {
    return res.status(400).json({
      ok: false,
      error: 'Parameter query jid wajib diisi.'
    });
  }
  const chat = chatsMap.get(jid);
  if (chat) chat.unreadCount = 0;

  const list = messagesMap.get(jid) || [];
  return res.json({
    ok: true,
    jid,
    name: chat?.name || resolveDisplayName(jid),
    count: list.length,
    messages: list
  });
});

// 6. POST /api/send
app.post('/api/send', async (req, res) => {
  try {
    if (!sock || waStatus !== 'connected') {
      return res.status(503).json({
        ok: false,
        error: 'WhatsApp belum terhubung.'
      });
    }

    const target = normalizeTargetJid(req.body?.jid || req.body?.to || req.body?.number);
    const text = String(req.body?.text ?? req.body?.message ?? '').trim();

    if (!target) {
      return res.status(400).json({
        ok: false,
        error: 'Nomor tujuan atau JID wajib diisi.'
      });
    }
    if (!text) {
      return res.status(400).json({
        ok: false,
        error: 'Isi pesan teks tidak boleh kosong.'
      });
    }

    const sent = await sock.sendMessage(target, { text });
    const msgId = sent?.key?.id || `out-${Date.now()}`;
    const timestamp = Date.now();

    recordIncomingMessage(
      {
        key: { remoteJid: target, fromMe: true, id: msgId },
        message: { conversation: text },
        messageTimestamp: Math.floor(timestamp / 1000)
      },
      true
    );

    log(`Pesan terkirim ke ${jidToPhone(target)}`);
    return res.json({
      ok: true,
      id: msgId,
      jid: target,
      timestamp
    });
  } catch (err) {
    log(`Error /api/send: ${err.message}`);
    return res.status(500).json({
      ok: false,
      error: `Gagal mengirim pesan: ${err.message}`
    });
  }
});

// 7. GET /api/stories
app.get('/api/stories', (_req, res) => {
  const stories = [...storiesMap.values()]
    .sort((a, b) => (b.timestamp || 0) - (a.timestamp || 0));
  res.json({
    ok: true,
    count: stories.length,
    stories
  });
});

// 8. POST /api/call/reject
app.post('/api/call/reject', async (req, res) => {
  try {
    if (!sock || waStatus !== 'connected') {
      return res.status(503).json({
        ok: false,
        error: 'WhatsApp belum terhubung.'
      });
    }

    const callId = String(req.body?.callId || req.query?.callId || '').trim();
    if (!callId) {
      return res.status(400).json({
        ok: false,
        error: 'Parameter callId wajib diisi.'
      });
    }

    const tracked = activeCallsMap.get(callId);
    const callFrom = String(req.body?.callFrom || tracked?.from || '').trim();
    if (!callFrom) {
      return res.status(404).json({
        ok: false,
        error: 'Panggilan aktif tidak ditemukan atau parameter callFrom diperlukan.'
      });
    }

    await sock.rejectCall(callId, callFrom);
    activeCallsMap.delete(callId);
    log(`Panggilan ${callId} dari ${jidToPhone(callFrom)} ditolak.`);

    return res.json({
      ok: true,
      callId,
      rejected: true
    });
  } catch (err) {
    log(`Error /api/call/reject: ${err.message}`);
    return res.status(500).json({
      ok: false,
      error: `Gagal menolak panggilan: ${err.message}`
    });
  }
});

// 9. POST /api/logout
app.post('/api/logout', async (_req, res) => {
  try {
    await performLogout();
    return res.json({
      ok: true,
      status: 'disconnected',
      message: 'Sesi WhatsApp berhasil diputus dan auth_info dihapus.'
    });
  } catch (err) {
    log(`Error /api/logout: ${err.message}`);
    return res.status(500).json({
      ok: false,
      error: `Gagal logout: ${err.message}`
    });
  }
});

// Bonus: GET /api/media/:id -> resize image/sticker via Kotlin Native Media Bridge (127.0.0.1:3001)
app.get('/api/media/:id', async (req, res) => {
  try {
    const fmt = req.query.format === 'png' ? 'png' : 'jpeg';
    if (fmt === 'jpeg') {
      const cachedOrNew = await getOrResizeMediaJpeg(req.params.id, 240, 320, 78);
      if (!cachedOrNew) {
        return res.status(404).json({ ok: false, error: 'Media tidak ditemukan di memori.' });
      }
      res.setHeader('Content-Type', 'image/jpeg');
      res.setHeader('Cache-Control', 'no-store');
      return res.send(cachedOrNew);
    }
    const waMsg = rawMediaMap.get(req.params.id);
    if (!waMsg) {
      return res.status(404).json({ ok: false, error: 'Media tidak ditemukan di memori.' });
    }
    const rawBuffer = await downloadMediaMessage(
      waMsg,
      'buffer',
      {},
      { logger: pino({ level: 'silent' }), reuploadRequest: sock?.updateMediaMessage }
    );
    const resized = await resizeImageViaNativeBridge(rawBuffer, 'png', 240, 320);
    res.setHeader('Content-Type', resized.contentType);
    res.setHeader('Cache-Control', 'no-store');
    return res.send(resized.buffer);
  } catch (err) {
    log(`Error /api/media/${req.params.id}: ${err.message}`);
    return res.status(500).json({ ok: false, error: `Gagal memproses media: ${err.message}` });
  }
});

const httpServer = app.listen(PORT, HOST, () => {
  log(`Woka WA Bridge aktif di http://${HOST}:${PORT} (Node ${process.version})`);
  log(`Kompatibel penuh: /j2me/rpc (ChaCha20+HMAC NokiaWA.jar) & /api/* (REST JSON).`);
  log(`Mode privasi RAM-only aktif (maks ${MAX_CHATS} chat, ${MAX_MSGS_PER_CHAT} pesan/chat).`);

  if (hasSavedCreds()) {
    log('Sesi WhatsApp tersimpan ditemukan, menghubungkan otomatis...');
    createBaileysSocket().catch((err) => {
      log(`Gagal auto-connect WhatsApp: ${err.message}`);
      waStatus = 'disconnected';
      lastError = err.message;
    });
  } else {
    log('Belum ada sesi WhatsApp. Gunakan tombol Minta Kode Pairing untuk menautkan akun.');
  }
});
httpServer.keepAliveTimeout = 65_000;
httpServer.headersTimeout = 66_000;

function gracefulShutdown(signal) {
  if (isShuttingDown) return;
  isShuttingDown = true;
  log(`Menerima sinyal ${signal}, menghentikan server...`);
  closeCurrentSocket();
  httpServer.close(() => {
    process.exit(0);
  });
  setTimeout(() => process.exit(0), 2500).unref();
}

process.on('SIGTERM', () => gracefulShutdown('SIGTERM'));
process.on('SIGINT', () => gracefulShutdown('SIGINT'));
process.on('uncaughtException', (err) => {
  log(`UncaughtException: ${err.stack || err.message}`);
});
process.on('unhandledRejection', (reason) => {
  log(`UnhandledRejection: ${reason instanceof Error ? reason.message : String(reason)}`);
});
