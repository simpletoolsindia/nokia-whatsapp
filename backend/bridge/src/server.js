// nokia-bridge — a phone-friendly gateway between a Nokia S60v5 J2ME client and OpenWA.
//
// Phone protocol: plain HTTP (the 5800 can't do modern TLS/SNI), every request HMAC-SHA1 signed with a per-device
// secret obtained once by pairing. Responses are UTF-8 text: first line "OK[\t…]" or "ERR\t<msg>", then one record
// per line, fields tab-separated, with \\ \t \n escaped. Media endpoints return raw bytes.
import http from 'node:http';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import {
  cfg, db, openwa, session, sid, ensureSessionAndWebhook, hookSecret, refreshContacts,
  rememberName, nameOf, phoneFor, phoneOf, phoneText, preview, line, newPairCode,
} from './lib.js';
import { smsCfg, smsEnabled, sendText as smsText, sendWake, smsStats } from './sms.js';
import { helpPage, pairPage } from './help.js';

const log = (...a) => console.log(new Date().toISOString(), ...a);
const now = () => Math.floor(Date.now() / 1000);

// ============================================================ events + long-poll
const waiters = new Set();
let lastSeq = db.prepare('SELECT COALESCE(MAX(seq),0) s FROM events').get().s;

function pushEvent(kind, ref, fields, meta = {}) {
  // kind: M message, K ack, C call, S session, D deleted. ref dedupes (e.g. message.received + message.sent for one id)
  // meta.notify marks events the phone must confirm (incoming messages, calls) — the delivery watchdog escalates them
  try {
    const r = db.prepare('INSERT INTO events(ts,kind,ref,line,notify,chat,summary) VALUES(?,?,?,?,?,?,?)')
      .run(now(), kind, ref, line(kind, ...fields), meta.notify ? 1 : 0, meta.chat || null, meta.summary || null);
    lastSeq = Number(r.lastInsertRowid);
  } catch (e) {
    if (!/UNIQUE/.test(e.message)) throw e;
    return; // duplicate
  }
  for (const w of waiters) w();
  if (lastSeq % 200 === 0) db.prepare('DELETE FROM events WHERE seq < ?').run(lastSeq - 5000);
}

async function poll(cursor, waitSec) {
  const minSeq = db.prepare('SELECT COALESCE(MIN(seq),0) s FROM events').get().s;
  if (cursor < 0) return ['OK\t' + lastSeq]; // fresh client (c=-1): start from now
  if (cursor < minSeq - 1) return ['RESET\t' + lastSeq]; // too far behind: phone reloads its chat list
  const read = () => db.prepare('SELECT seq,line FROM events WHERE seq>? ORDER BY seq LIMIT 60').all(cursor);
  let rows = read();
  if (!rows.length && waitSec > 0) {
    await new Promise((resolve) => {
      const done = () => { clearTimeout(t); waiters.delete(done); resolve(); };
      const t = setTimeout(done, waitSec * 1000);
      waiters.add(done);
    });
    rows = read();
  }
  const top = rows.length ? rows[rows.length - 1].seq : cursor;
  return ['OK\t' + top, ...rows.map((r) => r.seq + '\t' + r.line)];
}

// ============================================================ OpenWA webhook → events
function chatOf(d) { return d.chatId || (d.fromMe ? d.to : d.from) || ''; }
const SKIP_CHAT = /@broadcast$|@newsletter$|^status@/;

function onHook(p) {
  const ev = p.event || '';
  const d = p.data || {};
  if (ev === 'message.received' || ev === 'message.sent') {
    const chatId = chatOf(d);
    if (!chatId || SKIP_CHAT.test(chatId) || d.isStatusBroadcast) return;
    const isGroup = chatId.endsWith('@g.us');
    const fromMe = ev === 'message.sent' || !!d.fromMe;
    const push = d.contact?.pushName || d.contact?.name || d.pushName || d.notifyName || '';
    const sender = isGroup ? d.author || d.participant || '' : chatId;
    if (!fromMe && push) rememberName(sender, push, d.senderPhone || '');
    if (!fromMe && !isGroup && d.senderPhone) rememberName(chatId, '', String(d.senderPhone).replace(/\D/g, ''));
    const type = d.type || 'text';
    if (['reaction', 'protocol', 'unknown'].includes(type)) return;
    if (type === 'revoked') { pushEvent('D', d.id || '', [chatId, d.id || '']); return; }
    const msgId = d.id || p.idempotencyKey || '';
    const chatName = isGroup ? (d.chatName || d.groupName || nameOf(chatId)) : nameOf(chatId);
    const author = isGroup && !fromMe ? (push || nameOf(sender)) : '';
    const pv = preview(type, d.body || d.caption || '').slice(0, 500);
    const fresh = !d.timestamp || now() - d.timestamp < 3600; // don't alert on old history syncing in
    pushEvent('M', msgId, [chatId, chatName, msgId, fromMe ? 1 : 0, d.timestamp || now(), type, author, pv],
      { notify: !fromMe && fresh, chat: chatId, summary: (isGroup ? `${author || '?'} @ ${chatName}` : chatName) + ': ' + (pv || '[message]') });
  } else if (ev === 'message.ack') {
    const id = d.id || d.messageId || '';
    const st = d.ack ?? d.status ?? '';
    if (id) pushEvent('K', id + ':' + st, [id, st]);
  } else if (ev === 'message.revoked') {
    const id = d.id || d.messageId || '';
    pushEvent('D', id, [chatOf(d), id]);
  } else if (ev.startsWith('call.')) {
    logCall(p);
    const callId = d.id || d.callId || '';
    const from = d.from || d.peerJid || d.chatId || d.callerId || '';
    const state = { 'call.received': 'ring', 'call.missed': 'missed', 'call.rejected': 'rejected', 'call.accepted': 'accepted' }[ev];
    const phone = phoneFor(from) || String(d.senderPhone || d.phone || '').replace(/\D/g, '');
    const video = d.isVideo || d.video;
    pushEvent('C', callId + ':' + state, [callId, from, nameOf(from), video ? 1 : 0, state, phone],
      { notify: state === 'ring' || state === 'missed', chat: from,
        summary: `${state === 'missed' ? 'Missed' : 'Incoming'} WhatsApp ${video ? 'video' : 'voice'} call from ${nameOf(from)}${phone ? ' (+' + phone + ')' : ''}` });
  } else if (ev === 'session.status') {
    pushEvent('S', 'st:' + Date.now(), [d.status || '']);
  }
}

// Call payloads aren't documented in detail; keep the first few raw ones to check field names.
function logCall(p) {
  const f = path.join(cfg.dataDir, 'call-events.log');
  try { if (!fs.existsSync(f) || fs.statSync(f).size < 20000) fs.appendFileSync(f, JSON.stringify(p) + '\n'); } catch { /* ignore */ }
}

function verifyHook(raw, sig) {
  if (!sig) return false;
  const want = 'sha256=' + crypto.createHmac('sha256', hookSecret()).update(raw).digest('hex');
  if (sig.length === want.length && crypto.timingSafeEqual(Buffer.from(sig), Buffer.from(want))) return true;
  // fall back to the re-serialised form (what bizbot verifies against)
  try {
    const alt = 'sha256=' + crypto.createHmac('sha256', hookSecret()).update(JSON.stringify(JSON.parse(raw))).digest('hex');
    return sig.length === alt.length && crypto.timingSafeEqual(Buffer.from(sig), Buffer.from(alt));
  } catch { return false; }
}

// ============================================================ device auth
const seenSigs = new Map(); // sig -> expiry, blocks replays inside the clock window
function auth(req, method, pathQuery, body) {
  let id = req.headers['x-d'], ts = +req.headers['x-t'], sig = String(req.headers['x-s'] || '');
  // Signed links (…&_d=&_t=&_s= appended last) let the phone's own browser/player open media; read-only, valid 1 h.
  const link = !id && method === 'GET' && pathQuery.startsWith('/v1/media?') ? pathQuery.indexOf('&_d=') : -1;
  if (link > 0) {
    const p = new URLSearchParams(pathQuery.slice(link + 1));
    id = p.get('_d'); ts = +p.get('_t'); sig = p.get('_s') || '';
    pathQuery = pathQuery.slice(0, link);
  }
  if (!id || !ts || !sig) return null;
  if (link > 0 ? (now() - ts > 3600 || ts - now() > 300) : Math.abs(now() - ts) > 300) throw Object.assign(new Error('clock'), { status: 401 });
  const dev = db.prepare('SELECT * FROM devices WHERE id=?').get(String(id));
  if (!dev) return null;
  const h = crypto.createHmac('sha1', Buffer.from(dev.secret, 'hex'));
  h.update(`${ts}\n${method}\n${pathQuery}\n`); h.update(body);
  const want = h.digest('hex');
  if (sig.length !== want.length || !crypto.timingSafeEqual(Buffer.from(sig), Buffer.from(want))) return null;
  const t = Date.now();
  if (link > 0) return dev; // the browser may re-request a link (range requests), so no replay check
  if (seenSigs.has(sig)) throw Object.assign(new Error('replay'), { status: 401 });
  seenSigs.set(sig, t + 650000);
  if (seenSigs.size > 5000) for (const [k, exp] of seenSigs) if (exp < t) seenSigs.delete(k);
  db.prepare('UPDATE devices SET last_seen=? WHERE id=?').run(now(), dev.id);
  return dev;
}

function viaCloudflare(req) { return !!(req.headers['cf-ray'] || req.headers['cf-connecting-ip']); }

// ============================================================ media (ffmpeg)
function ffmpeg(args, input) {
  return new Promise((resolve, reject) => {
    const p = spawn('ffmpeg', ['-hide_banner', '-loglevel', 'error', ...args]);
    const out = [], err = [];
    p.stdout.on('data', (c) => out.push(c));
    p.stderr.on('data', (c) => err.push(c));
    p.on('error', reject);
    p.on('close', (code) => code === 0 ? resolve(Buffer.concat(out)) : reject(new Error('ffmpeg: ' + Buffer.concat(err).toString().slice(0, 300))));
    if (input) p.stdin.end(input); else p.stdin.end();
  });
}
async function withTemp(buf, ext, fn) {
  const f = path.join(os.tmpdir(), `nb-${crypto.randomBytes(6).toString('hex')}.${ext}`);
  fs.writeFileSync(f, buf);
  try { return await fn(f); } finally { fs.rmSync(f, { force: true }); }
}
const extFor = (type) => /png/.test(type) ? 'png' : /jpe?g/.test(type) ? 'jpg' : /webp/.test(type) ? 'webp' : /ogg|opus/.test(type) ? 'ogg'
  : /mpeg|mp3/.test(type) ? 'mp3' : /mp4/.test(type) ? 'mp4' : /amr/.test(type) ? 'amr' : /wav/.test(type) ? 'wav' : 'bin';

const toJpeg = (f, w) => ffmpeg(['-i', f, '-frames:v', '1', '-vf', `scale='min(${w},iw)':-2`, '-q:v', '6', '-f', 'mjpeg', 'pipe:1']);
const toMp3 = (f) => ffmpeg(['-i', f, '-t', '900', '-vn', '-ar', '22050', '-ac', '1', '-c:a', 'libmp3lame', '-b:a', '48k', '-f', 'mp3', 'pipe:1']);
// "Save to phone" copies: full-size JPEG, and an MP4 the 5800's player handles (MPEG-4 Simple Profile, long side
// ≤ 640 / short side ≤ 360 so it fills the nHD screen in either orientation, AAC stereo, moov up front).
const toFullJpeg = (f) => ffmpeg(['-i', f, '-frames:v', '1', '-vf', "scale='min(2048,iw)':'min(2048,ih)':force_original_aspect_ratio=decrease",
  '-pix_fmt', 'yuvj420p', '-q:v', '3', '-f', 'mjpeg', 'pipe:1']);
const toMp4 = (f, out) => ffmpeg(['-y', '-i', f, '-t', '900', '-threads', '0', '-map', '0:v:0', '-map', '0:a:0?',
  '-vf', "scale='if(gte(iw,ih),min(640,iw),min(360,iw))':'if(gte(iw,ih),min(360,ih),min(640,ih))':force_original_aspect_ratio=decrease:force_divisible_by=2",
  '-fpsmax', '25',
  '-pix_fmt', 'yuv420p', '-c:v', 'mpeg4', '-bf', '0', '-b:v', '700k', '-maxrate', '1000k', '-bufsize', '1500k',
  '-c:a', 'aac', '-ar', '44100', '-ac', '2', '-b:a', '96k', '-movflags', '+faststart', '-f', 'mp4', out]);
const to3gp = (f, out) => ffmpeg(['-y', '-i', f, '-t', '180', '-vf', 'scale=176:144', '-r', '15', '-c:v', 'h263', '-b:v', '150k',
  '-ar', '22050', '-ac', '1', '-c:a', 'aac', '-b:a', '32k', '-f', '3gp', out]);

const inflight = new Map();
async function media(chatId, msgId, kind, w) {
  const key = crypto.createHash('sha1').update([chatId, msgId, kind, w].join('|')).digest('hex');
  const file = path.join(cfg.dataDir, 'cache', key);
  if (fs.existsSync(file)) return { buf: fs.readFileSync(file), type: fs.readFileSync(file + '.t', 'utf8') };
  if (inflight.has(key)) return inflight.get(key);
  const job = (async () => {
    const src = await openwa('GET', `/api/sessions/${await sid()}/messages/${encodeURIComponent(chatId)}/${encodeURIComponent(msgId)}/media`, null, { raw: true, timeout: 60000 });
    let out;
    await withTemp(src.buf, extFor(src.type), async (f) => {
      if (kind === 'img') out = { buf: await toJpeg(f, w), type: 'image/jpeg' };
      else if (kind === 'aud') {
        out = { buf: await toMp3(f), type: 'audio/mpeg' }; // Debian's ffmpeg has no AMR encoder; the 5800 plays MP3 fine
      } else if (kind === 'vid') {
        const o = f + '.3gp';
        try { await to3gp(f, o); out = { buf: fs.readFileSync(o), type: 'video/3gpp' }; } finally { fs.rmSync(o, { force: true }); }
      } else if (kind === 'full') out = { buf: await toFullJpeg(f), type: 'image/jpeg' };
      else if (kind === 'mp4') {
        const o = f + '.mp4';
        try { await toMp4(f, o); out = { buf: fs.readFileSync(o), type: 'video/mp4' }; } finally { fs.rmSync(o, { force: true }); }
      } else out = { buf: src.buf, type: src.type || 'application/octet-stream' };
    });
    fs.writeFileSync(file, out.buf); fs.writeFileSync(file + '.t', out.type);
    return out;
  })();
  inflight.set(key, job);
  try { return await job; } finally { inflight.delete(key); }
}
// prune the cache (>3 days)
setInterval(() => {
  const dir = path.join(cfg.dataDir, 'cache'), cut = Date.now() - 3 * 864e5;
  for (const f of fs.readdirSync(dir)) { const p = path.join(dir, f); try { if (fs.statSync(p).mtimeMs < cut) fs.rmSync(p); } catch { /* ignore */ } }
}, 3600e3).unref();

// ============================================================ phone API
const contactsCache = { at: 0, rows: null };
async function sendText(chatId, text, rid, quoted) {
  const r = await openwa('POST', `/api/sessions/${await sid()}/messages/send-text`,
    { chatId, text, ...(quoted ? { quotedMessageId: quoted } : {}) }, { headers: rid ? { 'Idempotency-Key': rid } : {} });
  return r;
}

const routes = {
  // unsigned
  'GET /v1/time': async () => ['OK\t' + now()],
  'POST /v1/pair': async ({ req, body }) => {
    if (viaCloudflare(req) && !cfg.allowRemotePair) return ['ERR\tPair on home Wi-Fi'];
    const [code, name] = body.toString('utf8').trim().split('\t');
    const row = db.prepare('SELECT * FROM pair_codes WHERE code=? AND expires>?').get(String(code || '').toUpperCase().replace(/[^A-Z0-9]/g, ''), Date.now());
    if (!row) { await new Promise((r) => setTimeout(r, 1500)); return ['ERR\tWrong or expired code']; }
    db.prepare('DELETE FROM pair_codes WHERE code=?').run(row.code);
    const id = crypto.randomBytes(4).toString('hex'), secret = crypto.randomBytes(20).toString('hex');
    db.prepare('INSERT INTO devices(id,secret,name,created_at,last_seen) VALUES(?,?,?,?,?)').run(id, secret, (name || 'nokia').slice(0, 40), now(), now());
    log('paired device', id, name, viaCloudflare(req) ? '(via cloudflare)' : '(lan)');
    return ['OK\t' + id + '\t' + secret];
  },

  // signed
  'GET /v1/status': async () => {
    const s = await session(true);
    return ['OK\t' + (s ? s.status : 'unlinked') + '\t' + (s?.phone || '') + '\t' + (s?.pushName || '') + '\t' + now() + '\t' + (smsCfg.wakePort || 0)];
  },
  'GET /v1/chats': async ({ q }) => {
    const n = Math.min(+q.get('n') || 40, 200);
    const list = await openwa('GET', `/api/sessions/${await sid()}/chats?limit=1000`, null, { timeout: 30000 });
    const rows = (Array.isArray(list) ? list : [])
      .filter((c) => !['status', 'broadcast', 'channel'].includes(c.kind) && !/@broadcast$|@newsletter$/.test(c.id))
      .sort((a, b) => (b.timestamp || 0) - (a.timestamp || 0))
      .slice(+q.get('o') || 0).slice(0, n);
    return ['OK\t' + rows.length, ...rows.map((c) => {
      if (!c.isGroup && c.phone) rememberName(c.id, '', c.phone);
      const name = c.isGroup ? phoneText(c.name || 'Group') : (c.name ? phoneText(c.name) : nameOf(c.id));
      return line(c.id, name, c.unreadCount || 0, c.timestamp || 0, c.isGroup ? 1 : 0, preview(c.lastMessageType, c.lastMessage).slice(0, 80));
    })];
  },
  'GET /v1/msgs': async ({ q }) => {
    const chatId = q.get('chat');
    const n = Math.min(+q.get('n') || 20, 50);
    const before = +q.get('before') || 0;
    const qs = new URLSearchParams({ chatId, limit: String(n), orderBy: 'timestamp', inlineMedia: 'false' });
    if (before) qs.set('until', String(before * 1000));
    const r = await openwa('GET', `/api/sessions/${await sid()}/messages?${qs}`, null, { timeout: 30000 });
    const msgs = (r.messages || r.data?.messages || []).filter((m) => !['reaction', 'protocol', 'unknown'].includes(m.type)).reverse();
    const isGroup = chatId.endsWith('@g.us');
    return ['OK\t' + msgs.length, ...msgs.map((m) => {
      const fromMe = m.direction === 'outgoing';
      const author = isGroup && !fromMe ? phoneText(m.chatName || nameOf(m.author || m.from)) : '';
      return line(m.waMessageId || m.id, fromMe ? 1 : 0, m.timestamp || 0, m.type || 'text', author,
        phoneText(m.body || m.metadata?.caption || ''), m.status || '');
    })];
  },
  'POST /v1/send': async ({ q, body }) => {
    const r = await sendText(q.get('chat'), body.toString('utf8'), q.get('rid'), q.get('quote'));
    return ['OK\t' + (r.messageId || '') + '\t' + (r.timestamp || now())];
  },
  'POST /v1/voice': async ({ q, body }) => {
    const ogg = await withTemp(body, 'amr', (f) => ffmpeg(['-i', f, '-vn', '-ac', '1', '-ar', '16000', '-c:a', 'libopus', '-b:a', '24k', '-application', 'voip', '-f', 'ogg', 'pipe:1']));
    const r = await openwa('POST', `/api/sessions/${await sid()}/messages/send-audio`,
      { chatId: q.get('chat'), base64: ogg.toString('base64'), mimetype: 'audio/ogg; codecs=opus', ptt: true },
      { timeout: 60000, headers: q.get('rid') ? { 'Idempotency-Key': q.get('rid') } : {} });
    return ['OK\t' + (r.messageId || '') + '\t' + (r.timestamp || now())];
  },
  'POST /v1/img': async ({ q, body }) => {
    const jpg = await withTemp(body, 'jpg', (f) => toJpeg(f, 1280));
    const r = await openwa('POST', `/api/sessions/${await sid()}/messages/send-image`,
      { chatId: q.get('chat'), base64: jpg.toString('base64'), mimetype: 'image/jpeg', ...(q.get('cap') ? { caption: q.get('cap') } : {}) },
      { timeout: 60000, headers: q.get('rid') ? { 'Idempotency-Key': q.get('rid') } : {} });
    return ['OK\t' + (r.messageId || '') + '\t' + (r.timestamp || now())];
  },
  'GET /v1/media': async ({ q, res }) => {
    const kind = ['img', 'aud', 'vid', 'raw', 'full', 'mp4'].includes(q.get('k')) ? q.get('k') : 'img';
    const w = Math.max(64, Math.min(+q.get('w') || 320, 1024));
    const m = await media(q.get('chat'), q.get('id'), kind, w);
    const ext = { 'image/jpeg': 'jpg', 'audio/mpeg': 'mp3', 'video/3gpp': '3gp', 'video/mp4': 'mp4' }[m.type] || extFor(m.type);
    res.writeHead(200, { 'Content-Type': m.type, 'Content-Length': m.buf.length, 'Content-Disposition': `inline; filename="wa-media.${ext}"` });
    res.end(m.buf);
    return null;
  },
  'POST /v1/read': async ({ q }) => {
    await openwa('POST', `/api/sessions/${await sid()}/chats/read`, { chatId: q.get('chat') }).catch((e) => log('read', e.message));
    return ['OK'];
  },
  'POST /v1/reject': async ({ q }) => {
    await openwa('POST', `/api/sessions/${await sid()}/calls/${encodeURIComponent(q.get('call'))}/reject`).catch((e) => log('reject', e.message));
    if (q.get('m') === '1' && q.get('from')) await sendText(q.get('from'), cfg.rejectReply).catch((e) => log('reject reply', e.message));
    return ['OK'];
  },
  'GET /v1/contacts': async () => {
    // saved address-book contacts (cached 10 min), A→Z: jid \t name \t phone
    if (!contactsCache.rows || Date.now() - contactsCache.at > 600000) {
      const list = await openwa('GET', `/api/sessions/${await sid()}/contacts?limit=1000`, null, { timeout: 30000 });
      const seen = new Set();
      contactsCache.rows = (Array.isArray(list) ? list : [])
        .filter((c) => /@c\.us$/.test(c.id || '') && (c.isMyContact || c.name) && !c.isBlocked)
        .map((c) => ({ id: c.id, phone: c.number || phoneOf(c.id), name: phoneText(c.name || c.pushName || '').replace(/^[^\p{L}\p{N}]+/u, '').trim() }))
        .map((c) => ({ ...c, name: c.name || (c.phone ? '+' + c.phone : '') }))
        .filter((c) => c.name && !seen.has(c.id) && seen.add(c.id))
        .sort((a, b) => a.name.localeCompare(b.name, 'en', { sensitivity: 'base' }));
      contactsCache.at = Date.now();
    }
    return ['OK\t' + contactsCache.rows.length, ...contactsCache.rows.map((c) => line(c.id, c.name, c.phone))];
  },
  'GET /v1/check': async ({ q }) => {
    // start a chat by number: returns the chat id if the number is on WhatsApp
    const num = String(q.get('num') || '').replace(/\D/g, '');
    const r = await openwa('GET', `/api/sessions/${await sid()}/contacts/check/${num}`);
    const ok = r.exists ?? r.isRegistered ?? r.numberExists ?? r.registered;
    return ok === false ? ['ERR\tNot on WhatsApp'] : ['OK\t' + (r.chatId || r.jid || r.id || `${num}@c.us`)];
  },
};

// ============================================================ help page + app download (unsigned, read-only)
// The JAR/JAD live in DATA_DIR/public (host: ~/services/nokia-wa/data/bridge/public), so a new build is published by
// copying the two files there — no rebuild.
const publicDir = path.join(cfg.dataDir, 'public');
function appInfo() {
  try {
    const jad = fs.readFileSync(path.join(publicDir, 'NokiaWA.jad'), 'utf8');
    const size = fs.statSync(path.join(publicDir, 'NokiaWA.jar')).size;
    return { version: (jad.match(/^MIDlet-Version:\s*(.+)$/m) || [])[1]?.trim() || '?', size };
  } catch { return null; }
}
// Login for the web pages (help + admin): WEB_USER / WEB_PASS from ~/services/nokia-wa/.env (never in the repo).
// The phone API (/v1/*) keeps its own HMAC auth — the J2ME app can't send a login. Unset = pages are open.
const webUser = process.env.WEB_USER || '', webPass = process.env.WEB_PASS || '';
function webAuthed(req) {
  if (!webUser) return false;
  const m = /^Basic\s+(.+)$/i.exec(req.headers.authorization || '');
  if (!m) return false;
  const given = Buffer.from(m[1], 'base64').toString('utf8'), want = webUser + ':' + webPass;
  return given.length === want.length && crypto.timingSafeEqual(Buffer.from(given), Buffer.from(want));
}
function askLogin(res) {
  const b = Buffer.from('<!DOCTYPE html><html><body><h3>NokiaWA</h3><p>Login required.</p></body></html>', 'utf8');
  res.writeHead(401, { 'WWW-Authenticate': 'Basic realm="NokiaWA", charset="UTF-8"', 'Content-Type': 'text/html; charset=utf-8', 'Content-Length': b.length, 'Cache-Control': 'no-store' });
  res.end(b);
}

async function serveHelp(req, res) {
  if (webUser && !webAuthed(req)) return askLogin(res);
  const lan = !viaCloudflare(req) || webAuthed(req); // admin section: home network, or logged in
  let wa = null, devices = [];
  if (lan) {
    try { wa = await session(true); } catch { wa = { status: 'gateway unreachable' }; }
    devices = db.prepare('SELECT id,name,last_seen FROM devices ORDER BY last_seen DESC').all();
  }
  const b = Buffer.from(helpPage({ host: req.headers.host, lan, app: appInfo(), wa, devices }), 'utf8');
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Content-Length': b.length, 'Cache-Control': 'no-store' });
  res.end(b);
}
// Admin actions: allowed after the web login, or from the home network when no login is configured.
const adminOK = (req) => (webUser ? webAuthed(req) : !viaCloudflare(req));

/** "Get pairing code" button → a fresh 8-letter, single-use code valid 10 minutes, shown big. */
function servePair(req, res) {
  if (!adminOK(req)) return webUser ? askLogin(res) : send403(res);
  const code = newPairCode(10);
  log('pairing code issued from the web page', viaCloudflare(req) ? '(via cloudflare)' : '(lan)');
  const until = new Date(Date.now() + 600000).toLocaleTimeString('en-IN', { timeZone: 'Asia/Kolkata', hour: '2-digit', minute: '2-digit', hour12: false });
  const b = Buffer.from(pairPage({ host: req.headers.host, code, until }), 'utf8');
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Content-Length': b.length, 'Cache-Control': 'no-store' });
  res.end(b);
}
function send403(res) { res.writeHead(403, { 'Content-Type': 'text/plain' }); res.end('Only from the home network\n'); }

function serveApp(res, name) {
  const f = path.join(publicDir, name);
  if (!fs.existsSync(f)) return false;
  const b = fs.readFileSync(f);
  res.writeHead(200, {
    'Content-Type': name.endsWith('.jad') ? 'text/vnd.sun.j2me.app-descriptor' : 'application/java-archive',
    'Content-Length': b.length, 'Cache-Control': 'no-cache', 'Content-Disposition': `attachment; filename="${name}"`,
  });
  res.end(b);
  return true;
}

// ============================================================ http server
const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://x');
  const chunks = [];
  let size = 0;
  req.on('data', (c) => { size += c.length; if (size > 8e6) req.destroy(); else chunks.push(c); });
  await new Promise((r) => req.on('end', r));
  const body = Buffer.concat(chunks);
  const send = (status, lines) => {
    const b = Buffer.from(lines.join('\n') + '\n', 'utf8');
    res.writeHead(status, { 'Content-Type': 'text/plain; charset=utf-8', 'Content-Length': b.length, 'Cache-Control': 'no-store' });
    res.end(b);
  };
  try {
    if (req.method === 'POST' && url.pathname === '/hook') {
      if (viaCloudflare(req) || !verifyHook(body.toString('utf8'), req.headers['x-openwa-signature'])) return send(403, ['ERR\tsignature']);
      send(200, ['OK']);
      try { onHook(JSON.parse(body.toString('utf8'))); } catch (e) { log('hook error', e.message); }
      return;
    }
    if (url.pathname === '/ping') return send(200, ['OK\tnokia-bridge']);
    if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/help')) return await serveHelp(req, res);
    if (url.pathname === '/admin/pair') { if (req.method === 'POST') return servePair(req, res); res.writeHead(302, { Location: '/#paircode' }); return res.end(); }
    if (req.method === 'GET' && (url.pathname === '/NokiaWA.jad' || url.pathname === '/NokiaWA.jar') && serveApp(res, url.pathname.slice(1))) return;
    const key = `${req.method} ${url.pathname}`;
    if (key === 'GET /v1/poll') {
      const dev = auth(req, req.method, url.pathname + url.search, body);
      if (!dev) return send(401, ['ERR\tauth']);
      const c = url.searchParams.has('c') ? +url.searchParams.get('c') : -1;
      // the cursor the phone sends = everything up to it was received and alerted on the phone → delivery receipt
      db.prepare('UPDATE devices SET acked=MAX(acked,?), last_poll=? WHERE id=?').run(c < 0 ? lastSeq : c, now(), dev.id);
      activePolls.set(dev.id, (activePolls.get(dev.id) || 0) + 1);
      try {
        return send(200, await poll(c, Math.min(+url.searchParams.get('w') || 45, 80)));
      } finally {
        activePolls.set(dev.id, activePolls.get(dev.id) - 1);
        db.prepare('UPDATE devices SET last_poll=? WHERE id=?').run(now(), dev.id);
      }
    }
    const fn = routes[key];
    if (!fn) return send(404, ['ERR\tnot found']);
    if (!['GET /v1/time', 'POST /v1/pair'].includes(key) && !auth(req, req.method, url.pathname + url.search, body)) return send(401, ['ERR\tauth']);
    const out = await fn({ req, res, q: url.searchParams, body });
    if (out) send(200, out);
  } catch (e) {
    log('error', key_(req), e.message);
    if (!res.headersSent) send(e.status === 401 ? 401 : e.status === 503 ? 503 : 500, ['ERR\t' + String(e.message).slice(0, 120)]);
  }
});
const key_ = (req) => `${req.method} ${req.url.split('?')[0]}`;
server.requestTimeout = 0; // long-polls
server.headersTimeout = 30000;
server.keepAliveTimeout = 5000;
server.listen(cfg.port, () => log(`nokia-bridge on :${cfg.port} → ${cfg.openwaUrl} (session "${cfg.sessionName}")`));

// keep webhook wired and names fresh
async function upkeep() {
  try {
    const s = await ensureSessionAndWebhook();
    if (s && s.status === 'ready') { const n = await refreshContacts(); log(`upkeep: session ${s.status}, ${n} contacts`); }
    else log('upkeep: session', s ? s.status : 'not created yet (run: docker exec -it nokia-bridge node src/cli.js link <phone>)');
  } catch (e) { log('upkeep failed', e.message); }
}
setTimeout(upkeep, 5000);
setInterval(upkeep, 6 * 3600e3).unref();

// ============================================================ delivery watchdog (guaranteed notification)
// Every incoming message / call is an event the phone must confirm by polling past it. If it doesn't in time —
// app closed, crashed, killed, stuck connection, no data, phone rebooted — escalate over plain SMS, which the
// 5800 always rings for. Calls escalate fast; messages are batched into one summary SMS.
const activePolls = new Map();
const WD = {
  callAfter: +(process.env.ACK_CALL_SEC || 8),
  msgOnline: +(process.env.ACK_MSG_SEC || 30),      // app connected but didn't confirm
  msgOffline: +(process.env.ACK_OFFLINE_SEC || 8),  // app not connected at all
  minGap: +(process.env.SMS_MIN_GAP_SEC || 120),    // between message-summary SMS
  wakeGap: 600,
};
let lastMsgSms = 0, lastWake = 0;
let mutedChats = new Set(), mutedAt = 0;

async function refreshMuted() {
  if (Date.now() - mutedAt < 600000) return;
  mutedAt = Date.now();
  try {
    const list = await openwa('GET', `/api/sessions/${await sid()}/chats?limit=1000`, null, { timeout: 30000 });
    mutedChats = new Set((Array.isArray(list) ? list : []).filter((c) => c.muted).map((c) => c.id));
  } catch { /* keep the old set */ }
}

function deviceOnline(d) { return (activePolls.get(d.id) || 0) > 0 || now() - (d.last_poll || 0) < 60; }

async function watchdog() {
  if (!smsEnabled()) return;
  await refreshMuted();
  const t = now();
  for (const d of db.prepare('SELECT id,acked,last_poll FROM devices').all()) {
    const online = deviceOnline(d);
    const pending = db.prepare(`SELECT e.seq,e.ts,e.kind,e.chat,e.summary FROM events e
      WHERE e.seq>? AND e.notify=1 AND e.ts>? AND NOT EXISTS (SELECT 1 FROM escalated x WHERE x.dev=? AND x.seq=e.seq)
      ORDER BY e.seq`).all(d.acked || 0, t - 7200, d.id);
    if (!pending.length) continue;
    const mark = (seq) => db.prepare('INSERT OR IGNORE INTO escalated(dev,seq,at) VALUES(?,?,?)').run(d.id, seq, t);
    let woke = false;
    const wake = async () => { if (!woke && !online && t - lastWake > WD.wakeGap) { woke = true; lastWake = t; await sendWake('WA'); } };
    // calls: one SMS each, quickly
    for (const e of pending.filter((x) => x.kind === 'C' && t - x.ts >= WD.callAfter)) {
      mark(e.seq);
      await smsText('call', `WhatsApp: ${e.summary}`);
      await wake();
    }
    // messages: one summary SMS for everything unconfirmed, at most every minGap seconds
    const msgs = pending.filter((x) => x.kind === 'M' && !mutedChats.has(x.chat));
    const due = msgs.some((x) => t - x.ts >= (online ? WD.msgOnline : WD.msgOffline));
    if (due && t - lastMsgSms >= WD.minGap) {
      lastMsgSms = t;
      const chats = new Set(msgs.map((x) => x.chat));
      let text = `WhatsApp: ${msgs.length} new message${msgs.length > 1 ? 's' : ''}${chats.size > 1 ? ` in ${chats.size} chats` : ''}. `;
      for (const x of msgs.slice(-4)) text += x.summary.replace(/\s+/g, ' ').slice(0, 70) + ' | ';
      text = text.replace(/ \| $/, '') + (msgs.length > 4 ? ` (+${msgs.length - 4} more)` : '');
      for (const x of msgs) mark(x.seq);
      log(`watchdog: device ${d.id} ${online ? 'online but silent' : 'offline'} → SMS for ${msgs.length} message(s)`);
      await smsText('messages', text);
      await wake();
    }
    // muted chats never escalate; mark them so they don't pile up
    for (const x of pending.filter((p) => p.kind === 'M' && mutedChats.has(p.chat))) mark(x.seq);
  }
  db.prepare('DELETE FROM escalated WHERE at<?').run(t - 3 * 86400);
}
setInterval(() => watchdog().catch((e) => log('watchdog', e.message)), 5000).unref();

// WhatsApp link health: SMS once when the session has been down for 5 minutes, and again when it recovers.
let downSince = 0, downAlerted = false;
setInterval(async () => {
  let st = 'unknown';
  try { const s = await session(true); st = s ? s.status : 'unlinked'; } catch (e) { st = 'gateway unreachable'; }
  if (st === 'ready') {
    if (downAlerted) await smsText('health', 'WhatsApp link to your Nokia is working again.', { force: true });
    downSince = 0; downAlerted = false;
  } else {
    downSince ||= Date.now();
    if (!downAlerted && Date.now() - downSince > 300000) {
      downAlerted = true;
      log('health: WhatsApp session', st);
      await smsText('health', `WhatsApp link DOWN (${st}). Messages won't reach the Nokia. Open WhatsApp on your main phone, or relink: node src/cli.js qr`, { force: true });
    }
  }
}, 60000).unref();

export { smsStats };
