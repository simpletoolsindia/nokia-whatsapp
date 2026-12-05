// SMS fallback through "SMS Gateway for Android" (capcom6 / sms-gate.app) running on an Android phone with a SIM.
//   SMS_URL   local:   http://<android-ip>:8080/message
//             cloud:   https://api.sms-gate.app/3rdparty/v1/messages
//             private: https://<host>/api/3rdparty/v1/messages
//   SMS_USER / SMS_PASS   Basic-auth credentials shown in the Android app
//   SMS_TO               the Nokia's number, E.164 (+91…)
//   SMS_WAKE_PORT        optional: also send a port-addressed data SMS that launches/wakes the Nokia app
//   SMS_MAX_PER_DAY      safety cap (default 60)
import { db } from './lib.js';

export const smsCfg = {
  url: process.env.SMS_URL || '',
  user: process.env.SMS_USER || '',
  pass: process.env.SMS_PASS || '',
  to: (process.env.SMS_TO || '').replace(/[^\d+]/g, ''),
  wakePort: +(process.env.SMS_WAKE_PORT || 0),
  sim: +(process.env.SMS_SIM || 0),
  maxPerDay: +(process.env.SMS_MAX_PER_DAY || 60),
};
export const smsEnabled = () => !!(smsCfg.url && smsCfg.to);

function sentToday() {
  const since = Math.floor(Date.now() / 1000) - 86400;
  return db.prepare("SELECT COUNT(*) n FROM sms_log WHERE at>? AND ok=1 AND kind!='wake'").get(since).n;
}

function log(kind, text, ok, info) {
  db.prepare('INSERT INTO sms_log(at,kind,text,ok,info) VALUES(?,?,?,?,?)').run(Math.floor(Date.now() / 1000), kind, text, ok ? 1 : 0, String(info || '').slice(0, 300));
  db.prepare('DELETE FROM sms_log WHERE at<?').run(Math.floor(Date.now() / 1000) - 30 * 86400);
}

async function post(body) {
  const headers = { 'Content-Type': 'application/json' };
  if (smsCfg.user) headers.Authorization = 'Basic ' + Buffer.from(`${smsCfg.user}:${smsCfg.pass}`).toString('base64');
  const r = await fetch(smsCfg.url, { method: 'POST', headers, body: JSON.stringify(body), signal: AbortSignal.timeout(20000) });
  const txt = await r.text();
  if (!r.ok) throw new Error(`gateway ${r.status}: ${txt.slice(0, 200)}`);
  return txt;
}

/** Plain SMS to the Nokia's inbox — rings with the phone's own message tone even if the app is closed. */
export async function sendText(kind, text, { force = false } = {}) {
  text = String(text).replace(/\s+/g, ' ').trim();
  if (text.length > 300) text = text.slice(0, 297) + '...';
  if (!smsEnabled()) { log(kind, text, 0, 'SMS not configured'); return false; }
  if (!force && sentToday() >= smsCfg.maxPerDay) { log(kind, text, 0, 'daily cap reached'); return false; }
  try {
    const info = await post({ textMessage: { text }, phoneNumbers: [smsCfg.to], ttl: 3600, priority: 100, withDeliveryReport: true, ...(smsCfg.sim ? { simNumber: smsCfg.sim } : {}) });
    log(kind, text, 1, info);
    return true;
  } catch (e) {
    log(kind, text, 0, e.message);
    return false;
  }
}

/** Port-addressed data SMS: launches the Nokia app via PushRegistry (needs gateway app v1.40+). */
export async function sendWake(payload = 'WA') {
  if (!smsEnabled() || !smsCfg.wakePort) return false;
  try {
    const info = await post({ dataMessage: { data: Buffer.from(payload).toString('base64'), port: smsCfg.wakePort }, phoneNumbers: [smsCfg.to], ttl: 600, priority: 100 });
    log('wake', payload, 1, info);
    return true;
  } catch (e) {
    log('wake', payload, 0, e.message);
    return false;
  }
}

export function smsStats() {
  const since = Math.floor(Date.now() / 1000) - 86400;
  const last = db.prepare('SELECT at,kind,ok,info FROM sms_log ORDER BY id DESC LIMIT 1').get();
  return { enabled: smsEnabled(), today: sentToday(), cap: smsCfg.maxPerDay, failedToday: db.prepare('SELECT COUNT(*) n FROM sms_log WHERE at>? AND ok=0').get(since).n, last };
}
