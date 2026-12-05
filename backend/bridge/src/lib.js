// Shared bits for the Nokia bridge: config, SQLite store, OpenWA client, text helpers.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';

export const cfg = {
  port: +(process.env.PORT || 8260),
  dataDir: process.env.DATA_DIR || '/app/data',
  openwaUrl: (process.env.OPENWA_URL || 'http://openwa:2785').replace(/\/$/, ''),
  openwaKey: process.env.OPENWA_API_KEY || '',
  sessionName: process.env.SESSION_NAME || 'personal',
  hookUrl: process.env.HOOK_URL || 'http://bridge:8260/hook',
  rejectReply: process.env.REJECT_REPLY || "Sorry, I can't take WhatsApp calls on this phone right now. Please message me or call my normal number.",
  allowRemotePair: process.env.ALLOW_REMOTE_PAIR !== '0',
};
fs.mkdirSync(path.join(cfg.dataDir, 'cache'), { recursive: true });

// ---------------------------------------------------------------- store
export const db = new DatabaseSync(path.join(cfg.dataDir, 'bridge.sqlite'));
db.exec(`
PRAGMA journal_mode=WAL;
PRAGMA busy_timeout=5000;
CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT);
CREATE TABLE IF NOT EXISTS devices (id TEXT PRIMARY KEY, secret TEXT NOT NULL, name TEXT, created_at INTEGER, last_seen INTEGER);
CREATE TABLE IF NOT EXISTS pair_codes (code TEXT PRIMARY KEY, expires INTEGER);
CREATE TABLE IF NOT EXISTS events (seq INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, kind TEXT, ref TEXT, line TEXT);
CREATE UNIQUE INDEX IF NOT EXISTS events_ref ON events(kind, ref);
CREATE TABLE IF NOT EXISTS names (jid TEXT PRIMARY KEY, name TEXT, phone TEXT);
CREATE TABLE IF NOT EXISTS escalated (dev TEXT, seq INTEGER, at INTEGER, PRIMARY KEY (dev, seq));
CREATE TABLE IF NOT EXISTS sms_log (id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER, kind TEXT, text TEXT, ok INTEGER, info TEXT);
`);
// delivery tracking columns (added after v0.1)
for (const [t, c] of [['devices', 'acked INTEGER DEFAULT 0'], ['devices', 'last_poll INTEGER DEFAULT 0'],
  ['events', 'notify INTEGER DEFAULT 0'], ['events', 'chat TEXT'], ['events', 'summary TEXT']]) {
  try { db.exec(`ALTER TABLE ${t} ADD COLUMN ${c}`); } catch { /* already there */ }
}

export function kvGet(k) { return db.prepare('SELECT v FROM kv WHERE k=?').get(k)?.v ?? null; }
export function kvSet(k, v) { db.prepare('INSERT INTO kv(k,v) VALUES(?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v').run(k, String(v)); }

export function hookSecret() {
  let s = kvGet('hook_secret');
  if (!s) { s = crypto.randomBytes(24).toString('hex'); kvSet('hook_secret', s); }
  return s;
}

export function newPairCode(ttlMin = 10) {
  const alphabet = '23456789ABCDEFGHJKMNPQRSTUVWXYZ'; // no 0/O/1/I/L: easy to type on a phone keypad
  let code = '';
  for (const b of crypto.randomBytes(8)) code += alphabet[b % alphabet.length];
  db.prepare('DELETE FROM pair_codes WHERE expires<?').run(Date.now());
  db.prepare('INSERT INTO pair_codes(code,expires) VALUES(?,?)').run(code, Date.now() + ttlMin * 60000);
  return code;
}

// ---------------------------------------------------------------- OpenWA client
export async function openwa(method, p, body, { raw = false, timeout = 20000, headers = {} } = {}) {
  const r = await fetch(cfg.openwaUrl + p, {
    method,
    headers: { 'Content-Type': 'application/json', 'X-API-Key': cfg.openwaKey, ...headers },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(timeout),
  });
  if (raw) {
    if (!r.ok) throw Object.assign(new Error(`OpenWA ${r.status}`), { status: r.status });
    return { buf: Buffer.from(await r.arrayBuffer()), type: r.headers.get('content-type') || '' };
  }
  const txt = await r.text();
  let data; try { data = JSON.parse(txt); } catch { data = txt; }
  if (!r.ok) throw Object.assign(new Error(`OpenWA ${r.status}: ${typeof data === 'string' ? data : JSON.stringify(data)}`.slice(0, 300)), { status: r.status, data });
  return data;
}

let sessionCache = { at: 0, s: null };
export async function session(force = false) {
  if (!force && sessionCache.s && Date.now() - sessionCache.at < 15000) return sessionCache.s;
  const list = await openwa('GET', '/api/sessions', null, { timeout: 5000 });
  const s = (Array.isArray(list) ? list : []).find((x) => x.name === cfg.sessionName) || null;
  sessionCache = { at: Date.now(), s };
  return s;
}
export async function sid() {
  const s = await session();
  if (!s) throw Object.assign(new Error('WhatsApp not linked yet (run: link)'), { status: 503 });
  return encodeURIComponent(s.id);
}

export const HOOK_EVENTS = ['message.received', 'message.sent', 'message.ack', 'message.revoked', 'session.status',
  'call.received', 'call.missed', 'call.rejected', 'call.accepted'];

export async function ensureSessionAndWebhook({ create = false } = {}) {
  let s = await session(true);
  if (!s && create) {
    s = await openwa('POST', '/api/sessions', { name: cfg.sessionName, config: { autoRejectCalls: false } });
    s = s.data || s;
    sessionCache.at = 0;
  }
  if (!s) return null;
  const hooks = await openwa('GET', `/api/sessions/${s.id}/webhooks`).catch(() => []);
  const list = Array.isArray(hooks) ? hooks : hooks.data || [];
  const want = { url: cfg.hookUrl, events: HOOK_EVENTS, secret: hookSecret(), retryCount: 3 };
  const existing = list.find((h) => h.url === cfg.hookUrl);
  if (!existing) await openwa('POST', `/api/sessions/${s.id}/webhooks`, want);
  else await openwa('PUT', `/api/sessions/${s.id}/webhooks/${existing.id}`, want);
  return s;
}

// ---------------------------------------------------------------- names
export function phoneOf(jid) {
  const m = /^(\d{6,})@(c\.us|s\.whatsapp\.net)$/.exec(jid || '');
  return m ? m[1] : '';
}
export function rememberName(jid, name, phone) {
  if (!jid || (!name && !phone)) return;
  db.prepare(`INSERT INTO names(jid,name,phone) VALUES(?,?,?)
    ON CONFLICT(jid) DO UPDATE SET name=COALESCE(NULLIF(excluded.name,''),names.name), phone=COALESCE(NULLIF(excluded.phone,''),names.phone)`)
    .run(jid, name || '', phone || '');
}
export function nameOf(jid) {
  const r = db.prepare('SELECT name,phone FROM names WHERE jid=?').get(jid);
  return (r && r.name) || (r && r.phone ? '+' + r.phone : '') || (phoneOf(jid) ? '+' + phoneOf(jid) : jid.split('@')[0]);
}
export function phoneFor(jid) {
  return phoneOf(jid) || db.prepare('SELECT phone FROM names WHERE jid=?').get(jid)?.phone || '';
}

export async function refreshContacts() {
  const s = await session();
  if (!s || s.status !== 'ready') return 0;
  const list = await openwa('GET', `/api/sessions/${encodeURIComponent(s.id)}/contacts?limit=1000`, null, { timeout: 30000 });
  let n = 0;
  for (const c of Array.isArray(list) ? list : []) { rememberName(c.id, c.name || c.pushName || '', c.number || ''); n++; }
  return n;
}

// ---------------------------------------------------------------- text for an S60v5 font
// The 5800's fonts have no emoji glyphs; map common ones to text, drop the rest.
const EMOJI = {
  '😀': ':D', '😃': ':D', '😄': ':D', '😁': ':D', '😆': 'XD', '😂': ":')", '🤣': 'XD', '🙂': ':)', '😊': ':)', '☺': ':)',
  '😉': ';)', '😍': '<3', '🥰': '<3', '😘': ':*', '😗': ':*', '😋': ':P', '😛': ':P', '😜': ';P', '😎': 'B)', '🤔': '(hmm)',
  '😐': ':|', '😑': ':|', '🙄': '(eyeroll)', '😏': ':]', '😢': ":'(", '😭': ":'(", '😞': ':(', '🙁': ':(', '☹': ':(', '😡': '>:(',
  '😠': '>:(', '😮': ':O', '😲': ':O', '😱': ':O', '😴': '(zzz)', '🥺': '(pls)', '😅': '^^;', '🤗': '(hug)', '🤦': '(facepalm)',
  '❤': '<3', '💕': '<3', '💖': '<3', '💔': '</3', '👍': '(y)', '👎': '(n)', '👌': '(ok)', '🙏': '(pray)', '👏': '(clap)',
  '💪': '(strong)', '🤝': '(deal)', '✌': '(v)', '👋': '(wave)', '🔥': '(fire)', '🎉': '(party)', '🎂': '(cake)', '🌹': '@}->--',
  '💯': '(100)', '✅': '[v]', '❌': '[x]', '⭐': '*', '☀': '(sun)', '🌙': '(moon)', '📞': '(call)', '📷': '(photo)',
};
export function phoneText(s) {
  if (!s) return '';
  let out = String(s).replace(/[\u{1F3FB}-\u{1F3FF}️‍]/gu, '');
  for (const [k, v] of Object.entries(EMOJI)) if (out.includes(k)) out = out.split(k).join(v);
  return out.replace(/\p{Extended_Pictographic}/gu, '*').replace(/[\u{10000}-\u{10FFFF}]/gu, '');
}
export function esc(v) {
  return String(v ?? '').replace(/\\/g, '\\\\').replace(/\t/g, '\\t').replace(/\r?\n/g, '\\n').replace(/\r/g, '');
}
export const line = (...f) => f.map(esc).join('\t');

export const TYPE_LABEL = {
  image: '[Photo]', video: '[Video]', audio: '[Audio]', voice: '[Voice note]', ptt: '[Voice note]', document: '[Document]',
  sticker: '[Sticker]', location: '[Location]', contact: '[Contact]', poll: '[Poll]', call: '[Call]', revoked: '[Deleted]',
};
export function preview(type, body) {
  const t = phoneText(body || '').trim();
  const label = TYPE_LABEL[type];
  return label ? (t ? `${label} ${t}` : label) : t;
}
