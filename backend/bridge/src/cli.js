// Admin commands — run on the Pi:
//   docker exec -it nokia-bridge node src/cli.js link 91XXXXXXXXXX   link your WhatsApp (pairing code, no QR needed)
//   docker exec -it nokia-bridge node src/cli.js pair                 one-time code to pair the Nokia app
//   docker exec -it nokia-bridge node src/cli.js status | devices | revoke <id> | logout
import { cfg, db, openwa, session, ensureSessionAndWebhook, newPairCode } from './lib.js';
import { smsCfg, smsStats, sendText, sendWake } from './sms.js';

const [cmd, arg] = process.argv.slice(2);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
  switch (cmd) {
    case 'link': {
      const phone = String(arg || '').replace(/\D/g, '');
      if (phone.length < 10) throw new Error('usage: link <phone with country code, e.g. 919876543210>');
      let s = await ensureSessionAndWebhook({ create: true });
      if (s.status === 'ready') { console.log(`Already linked: +${s.phone} (${s.pushName}).`); return; }
      await openwa('PATCH', `/api/sessions/${s.id}/config`, { maxReconnectAttempts: null, reconnectBaseDelay: 5000 }).catch(() => {});
      await openwa('POST', `/api/sessions/${s.id}/start`).catch((e) => { if (!/already|start|running/i.test(e.message)) throw e; });
      for (let i = 0; i < 30; i++) { s = await session(true); if (['qr_ready', 'ready'].includes(s.status)) break; await sleep(1000); }
      const r = await openwa('POST', `/api/sessions/${s.id}/pairing-code`, { phoneNumber: phone });
      const code = r.pairingCode || r.data?.pairingCode;
      console.log(`\n  On the phone that has WhatsApp for +${phone}:`);
      console.log('  WhatsApp → Settings → Linked devices → Link a device → "Link with phone number instead"');
      console.log(`\n      Enter code:  ${code.slice(0, 4)}-${code.slice(4)}\n`);
      console.log('  Waiting for the link (2 min)…');
      for (let i = 0; i < 120; i++) {
        await sleep(1000);
        s = await session(true);
        if (s.status === 'ready') { console.log(`  ✓ Linked as +${s.phone} (${s.pushName}).`); return; }
      }
      console.log(`  Still "${s.status}". If the code expired, run the command again.`);
      return;
    }
    case 'qr': {
      // prints the current QR as a data: URL (or "READY <phone>" once linked)
      let s = await ensureSessionAndWebhook({ create: true });
      if (s.status === 'ready') { console.log(`READY ${s.phone}`); return; }
      if (!['qr_ready', 'initializing', 'authenticating'].includes(s.status)) {
        await openwa('PATCH', `/api/sessions/${s.id}/config`, { maxReconnectAttempts: null, reconnectBaseDelay: 5000 }).catch(() => {});
        await openwa('POST', `/api/sessions/${s.id}/start`).catch((e) => { if (!/already|start|running/i.test(e.message)) throw e; });
      }
      for (let i = 0; i < 30; i++) {
        s = await session(true);
        if (s.status === 'ready') { console.log(`READY ${s.phone}`); return; }
        if (s.status === 'qr_ready') break;
        await sleep(1000);
      }
      const r = await openwa('GET', `/api/sessions/${s.id}/qr`);
      console.log((r.data || r).qrCode || `STATUS ${s.status}`);
      return;
    }
    case 'pair': {
      const code = newPairCode(10);
      console.log(`\n  Nokia pairing code (valid 10 min, single use):   ${code}\n`);
      return;
    }
    case 'status': {
      const s = await session(true);
      console.log(s ? `${s.name}: ${s.status} +${s.phone || '?'} ${s.pushName || ''}` : 'not linked');
      const n = db.prepare('SELECT COUNT(*) n FROM devices').get().n;
      const ev = db.prepare('SELECT COUNT(*) n, MAX(seq) m FROM events').get();
      console.log(`devices: ${n} · events stored: ${ev.n} (last #${ev.m || 0}) · openwa: ${cfg.openwaUrl}`);
      const t = Math.floor(Date.now() / 1000);
      for (const d of db.prepare('SELECT id,name,acked,last_poll FROM devices').all()) {
        const unconfirmed = db.prepare('SELECT COUNT(*) n FROM events WHERE seq>? AND notify=1').get(d.acked || 0).n;
        console.log(`  phone ${d.id} (${d.name}): last poll ${d.last_poll ? t - d.last_poll + 's ago' : 'never'}, confirmed up to #${d.acked}, unconfirmed alerts: ${unconfirmed}`);
      }
      const st = smsStats();
      console.log(`SMS fallback: ${st.enabled ? `ON → ${smsCfg.to}${smsCfg.wakePort ? ' (+wake port ' + smsCfg.wakePort + ')' : ''}` : 'OFF (set SMS_URL/SMS_TO in .env)'} · sent today ${st.today}/${st.cap}, failed ${st.failedToday}`);
      if (st.last) console.log(`  last SMS: ${new Date(st.last.at * 1000).toISOString()} ${st.last.kind} ${st.last.ok ? 'ok' : 'FAILED: ' + st.last.info}`);
      return;
    }
    case 'sms-test': {
      const ok = await sendText('test', 'NokiaWA test: SMS fallback works. You will get an SMS like this when a WhatsApp message or call does not reach the app.', { force: true });
      console.log(ok ? 'sent ✓' : 'FAILED — ' + (smsStats().last?.info || ''));
      if (smsCfg.wakePort) console.log('wake data SMS:', (await sendWake('TEST')) ? 'sent ✓' : 'FAILED — ' + (smsStats().last?.info || ''));
      return;
    }
    case 'devices':
      for (const d of db.prepare('SELECT id,name,created_at,last_seen FROM devices').all())
        console.log(d.id, d.name, 'paired', new Date(d.created_at * 1000).toISOString(), 'seen', new Date(d.last_seen * 1000).toISOString());
      return;
    case 'revoke':
      console.log(db.prepare('DELETE FROM devices WHERE id=?').run(String(arg)).changes ? 'revoked' : 'no such device');
      return;
    case 'logout': {
      const s = await session(true);
      if (s) await openwa('POST', `/api/sessions/${s.id}/logout`);
      console.log('logged out of WhatsApp');
      return;
    }
    default:
      console.log('commands: qr | link <phone> | pair | status | sms-test | devices | revoke <id> | logout');
  }
}
main().catch((e) => { console.error('error:', e.message); process.exit(1); });
