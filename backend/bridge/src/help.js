// Setup / help page served at / and /help. Plain HTML + tiny inline CSS, no JavaScript, so it renders in the
// Nokia 5800's own S60 browser as well as on a computer. The "Server admin" part is only included for home-network
// visitors (requests that didn't come through Cloudflare).

const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

export function helpPage({ host, lan, app, wa, devices }) {
  const base = 'http://' + (host || 'wa.simpletools.in');
  const dl = app
    ? `<p class="dl"><a class="btn" href="/NokiaWA.jad">Install NokiaWA ${esc(app.version)}</a></p>
       <p class="small">Open this page on the Nokia and tap the button. On a computer, download
       <a href="/NokiaWA.jar">NokiaWA.jar</a> (${Math.round(app.size / 1024)} KB) and copy it to the phone instead.</p>`
    : `<p class="warn">The app file isn't on the server yet. Ask whoever runs the server for <b>NokiaWA.jar</b>.</p>`;

  return `<!DOCTYPE html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>NokiaWA - WhatsApp for Nokia 5800 and E72 - Setup help</title>
<style>
body{margin:0;font-family:sans-serif;background:#ece5dd;color:#111b21;font-size:15px;line-height:1.45}
.top{background:#075e54;color:#fff;padding:12px 14px}.top h1{margin:0;font-size:20px}.top p{margin:2px 0 0;color:#cfe9e5;font-size:13px}
.box{background:#fff;margin:10px;padding:10px 14px;border-radius:8px}
h2{color:#075e54;font-size:17px;margin:4px 0 8px}h3{font-size:15px;margin:12px 0 4px}
ol,ul{padding-left:22px;margin:6px 0}li{margin:4px 0}
.btn{display:inline-block;background:#00a884;color:#fff;padding:10px 18px;border-radius:20px;text-decoration:none;font-weight:bold}
.dl{margin:8px 0}.small{font-size:13px;color:#667781}.warn{color:#b3261e}
code,.k{background:#f0f2f5;padding:1px 4px;border-radius:3px;font-family:monospace;font-size:13px}
pre{background:#f0f2f5;padding:8px;border-radius:6px;overflow:auto;font-size:12px;white-space:pre-wrap}
table{border-collapse:collapse;width:100%}td{border-top:1px solid #e9edef;padding:5px 4px;vertical-align:top}
.toc a{color:#075e54}.ok{color:#008069;font-weight:bold}.bad{color:#b3261e;font-weight:bold}
</style></head><body>
<div class="top"><h1>NokiaWA</h1><p>WhatsApp on the Nokia 5800 XpressMusic and Nokia E72 - setup and help</p></div>

${lan ? pairButtonBox() : ''}
<div class="box toc"><b>Contents:</b>
<a href="#need">1 What you need</a> &middot; <a href="#install">2 Install</a> &middot; <a href="#perm">3 Permissions</a> &middot;
<a href="#pair">4 Pair</a> &middot; <a href="#use">5 Using it</a> &middot; <a href="#alerts">6 Alerts</a> &middot;
<a href="#e72">E72 keys</a> &middot; <a href="#save">7 Saving media</a> &middot; <a href="#settings">8 Settings</a> &middot; <a href="#trouble">9 Problems</a>${lan ? ' &middot; <a href="#admin">Server admin</a>' : ''}
</div>

<div class="box" id="need"><h2>1. What you need</h2>
<ul>
<li>A Nokia 5800 XpressMusic (or another S60 5th edition touch Nokia), or a Nokia E72 (or E71/E63 and other S60 3rd
edition QWERTY Nokias). It's the same app: it switches to a keyboard layout by itself on phones without a touchscreen.</li>
<li>Mobile data (GPRS/3G) or Wi-Fi on the phone. The app uses very little data.</li>
<li>A memory card if you want to save photos and videos (recommended).</li>
<li>An 8-letter <b>pairing code</b> from whoever runs this server. It works once and expires after 10 minutes.</li>
</ul>
<p class="small">WhatsApp itself runs on the server, linked to your main WhatsApp account as a "linked device". The Nokia
talks to the server over plain HTTP (the 5800 can't do modern HTTPS). Every request is signed with a key only your
phone has, but message text is not encrypted on the way.</p>
</div>

<div class="box" id="install"><h2>2. Install the app</h2>
${dl}
<h3>From the phone's browser (easiest)</h3>
<ol>
<li>Open the browser (5800: Menu &gt; Web, E72: Menu &gt; Web or the Web key) and go to <b>${esc(base)}</b></li>
<li>Tap <b>Install NokiaWA</b> and accept the questions (it's an unsigned app, that's normal).</li>
<li>Install to the <b>memory card</b> if asked.</li>
</ol>
<h3>From a computer</h3>
<ol>
<li>Download <a href="/NokiaWA.jar">NokiaWA.jar</a>.</li>
<li>Connect the phone by USB in <i>Mass storage</i> mode (or send the file by Bluetooth).</li>
<li>Copy the .jar to the phone, then open it from the File manager (5800: Menu &gt; Applications &gt; File mgr.,
E72: Menu &gt; Office &gt; File mgr.) and install.</li>
</ol>
<p class="small">Updating later: install the new version over the old one and keep the app's data when asked; you won't need to pair again.</p>
</div>

<div class="box" id="perm"><h2>3. Give it permissions</h2>
<p>5800: go to <b>Menu &gt; Applications &gt; NokiaWA</b>, then <b>Options &gt; App. settings</b>.
E72: go to <b>Menu &gt; Control panel &gt; App. mgr. &gt; Installed apps.</b>, select NokiaWA, then <b>Options &gt; Open</b>
(on some phones: Options &gt; Suite settings). Set:</p>
<table>
<tr><td><b>Network access</b></td><td>Ask first time (or Always allowed if offered)</td></tr>
<tr><td><b>Messaging</b></td><td>Ask first time - lets the server wake the app by SMS</td></tr>
<tr><td><b>Auto-start</b></td><td>Allowed (Ask first time)</td></tr>
<tr><td><b>Multimedia</b></td><td>Ask first time - voice notes and camera</td></tr>
<tr><td><b>Read user data</b></td><td>Ask first time - saving photos/videos</td></tr>
<tr><td><b>Edit user data</b></td><td>Ask first time - saving photos/videos</td></tr>
</table>
<p class="small">If a setting is set to "Ask every time" the phone will keep asking. "Not allowed" turns that feature off.</p>
</div>

<div class="box" id="pair"><h2>4. Pair the phone</h2>
<ol>
<li>Open NokiaWA. The <b>WhatsApp setup</b> screen appears.</li>
<li><b>Server:</b> leave <code>${esc(base)}</code> (at home on Wi-Fi the admin may give you a local address instead - both work).</li>
<li><b>Pairing code:</b> type the 8 letters you were given. ${lan ? 'Get one with the <b>Get pairing code</b> button at the top of this page.' : 'The server admin gets one from this page after logging in.'}</li>
<li><b>This phone:</b> any name, e.g. <i>Nokia 5800</i>.</li>
<li>Choose <b>Pair</b>. Your chats load in a few seconds.</li>
</ol>
<p class="small">"Wrong or expired code": codes last 10 minutes and work once - get a new one. Each phone needs its own code.</p>
</div>

<div class="box" id="use"><h2>5. Using it</h2>
<ul>
<li><b>Chats / Calls tabs</b> on the home screen. Green button = new chat (contacts or a number).</li>
<li><b>Type:</b> tap the message bar. <b>Send photo:</b> camera button.</li>
<li><b>Voice note:</b> hold the mic, release to send. Slide left to cancel, slide up to lock and record hands-free.</li>
<li><b>Photos</b> show in the chat; tap for full screen. <b>Videos</b> and documents open in the phone's player/browser.</li>
<li><b>Calls:</b> WhatsApp calls ring on the Nokia, but can't be answered there. You can Decline, Decline with a text, or
call back over a normal phone call. The phone icon in a chat makes a normal call.</li>
<li><b>Keep it running:</b> press the red key (or Back, or ⋮ &gt; Run in background) - messages keep coming.
<b>⋮ &gt; Exit</b> stops it and you won't get alerts.</li>
<li>Softkeys: left = menu, right = back.</li>
</ul>
</div>

<div class="box" id="e72"><h2>Nokia E72 keys (no touchscreen)</h2>
<table>
<tr><td><b>Left / right softkey</b></td><td>Options menu / Back (shown at the bottom of the screen)</td></tr>
<tr><td><b>Navi key up/down</b></td><td>Move through chats, contacts, or messages in a chat</td></tr>
<tr><td><b>Navi key left/right</b></td><td>Chats / Calls tab on the home screen; page up/down in a chat; previous/next in the message popup</td></tr>
<tr><td><b>Navi key centre (Fire)</b></td><td>Open the chat, play the voice note or video, open the photo, or send what you typed.
In a chat press <b>up</b> to pick a message - the bar at the bottom says what Fire will do.</td></tr>
<tr><td><b>Hold Fire</b></td><td>On a photo or video: Open / Save to memory card / Save to phone memory</td></tr>
<tr><td><b>Keyboard</b></td><td>In a chat just type - text goes straight into the message bar. <b>Enter</b> sends,
<b>backspace</b> deletes. On the chat list, typing jumps to a name; on Contacts it searches.
For symbols or long text use Options &gt; Write message (the phone's own editor).</td></tr>
<tr><td><b>Green key</b></td><td>Normal phone call to the chat / contact / caller</td></tr>
<tr><td><b>Voice note</b></td><td>Options &gt; Record voice note, then Fire (or left softkey) sends, Back cancels</td></tr>
<tr><td><b>Message popup</b></td><td>Fire = open the chat, start typing = reply, left/right = previous/next, Options = Reply / Mark read.
It also pops up inside the app (not while you're typing - then use Options &gt; New messages).</td></tr>
<tr><td><b>New chat</b></td><td>Options &gt; New chat (pick a contact, type to search) or New chat by number</td></tr>
<tr><td><b>Wrong layout?</b></td><td>If you see touch buttons instead of the Options/Back bar, press any Navi key, or set
Options &gt; Settings &gt; Screen layout to "Keyboard".</td></tr>
<tr><td><b>Photo</b></td><td>Options &gt; Take photo, then Fire takes it</td></tr>
</table>
</div>

<div class="box" id="alerts"><h2>6. New message alerts (SMS style)</h2>
<p>When NokiaWA is in the background, a new message pops up over whatever you're doing, like an SMS:</p>
<ul>
<li>Shows who sent it, the time and the full text, and how many are unread ("3 new messages").
Use the arrows (or left/right keys) to go through them.</li>
<li><b>Reply</b> - type an answer and send it without opening the app; you go back to what you were doing.
On the E72 just start typing, or press Fire.</li>
<li><b>Open</b> - opens the chat. <b>Mark read</b> - marks it read on WhatsApp too. Menu &gt; <b>Mark all read</b>.</li>
<li><b>✕</b> or the right softkey closes it but keeps the messages unread.</li>
<li>The status area shows "Name: message" or "3 new messages"; tap it to reopen the popup.</li>
</ul>
<p class="small">If the app was closed or lost its connection, the server can still alert you with a normal SMS (when the admin has set that up).</p>
</div>

<div class="box" id="save"><h2>7. Saving photos and videos</h2>
<ul>
<li>Tap the round <b>&darr;</b> button on a photo or video in a chat. It shows % and then a green tick.
On the E72: select the photo/video with the Navi key and hold Fire (or Options &gt; Save to ...).</li>
<li>Or long-tap the photo/video and choose <b>Save to memory card</b> or <b>Save to phone memory</b>.
In the full-screen photo view: Options &gt; Save.</li>
<li>Files go to <code>E:\\Images\\WhatsApp</code> / <code>E:\\Videos\\WhatsApp</code> (card) or
<code>C:\\Data\\Images\\WhatsApp</code> / <code>C:\\Data\\Videos\\WhatsApp</code> (phone) and show in Photos.</li>
<li>Photos are saved full size. Videos are converted to a 640&times;360 MP4 the 5800 plays well.</li>
</ul>
</div>

<div class="box" id="settings"><h2>8. Settings (⋮ &gt; Settings)</h2>
<table>
<tr><td><b>New message alert</b></td><td>Vibrate, Sound, Message popup with quick reply</td></tr>
<tr><td><b>Remind about unread</b></td><td>Off / every 2, 5 or 15 min (3 times)</td></tr>
<tr><td><b>Check when app is closed</b></td><td>Starts the app every 15/30/60 min to look for messages after Exit</td></tr>
<tr><td><b>Save photos &amp; videos to</b></td><td>Memory card / Phone memory / Ask every time</td></tr>
<tr><td><b>Server</b></td><td><code>${esc(base)}</code></td></tr>
</table>
</div>

<div class="box" id="trouble"><h2>9. Problems?</h2>
<table>
<tr><td><b>"Offline" / "waiting for network"</b></td><td>Check mobile data or Wi-Fi, and that Network access is allowed. Open <a href="/ping">${esc(base)}/ping</a> in the phone browser - it should say <i>OK nokia-bridge</i>.</td></tr>
<tr><td><b>No alerts in the background</b></td><td>Leave the app with the red key, not Exit. Turn on Sound and the message popup in Settings. Allow Auto-start.</td></tr>
<tr><td><b>Phone keeps asking permission</b></td><td>Set the item to "Ask first time" in App. settings (step 3).</td></tr>
<tr><td><b>Can't save photo/video</b></td><td>Allow Read/Edit user data. Check the memory card has space, or pick Phone memory.</td></tr>
<tr><td><b>Long video won't save away from home</b></td><td>Very long videos can take over 100 s to convert, which the internet route cuts off. Try again (it continues on the server) or save on home Wi-Fi.</td></tr>
<tr><td><b>"auth" errors</b></td><td>The phone was unpaired on the server. ⋮ &gt; Settings &gt; Unpair phone, then pair again with a new code.</td></tr>
<tr><td><b>Chats are empty / "WhatsApp: ..." in red</b></td><td>The server lost its link to WhatsApp. Open WhatsApp on your main phone; if it continues, the admin needs to relink.</td></tr>
</table>
</div>
${lan ? adminBox({ base, app, wa, devices }) : ''}
<p class="small" style="text-align:center;margin:14px">NokiaWA &middot; ${esc(base)}</p>
</body></html>`;
}

function pairButtonBox() {
  return `<div class="box" id="paircode" style="text-align:center"><h2>Pair a phone</h2>
<form method="post" action="/admin/pair" style="margin:6px 0"><input type="submit" class="btn" value="Get pairing code" style="border:0;font-size:16px"></form>
<p class="small">Makes a one-time 8-letter code (valid 10 minutes) to type into NokiaWA's setup screen.</p></div>`;
}

/** Result of "Get pairing code": the code, big and spaced for reading off a computer screen. */
export function pairPage({ host, code, until }) {
  const base = 'http://' + (host || 'wa.simpletools.in');
  return `<!DOCTYPE html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>NokiaWA pairing code</title>
<style>
body{margin:0;font-family:sans-serif;background:#ece5dd;color:#111b21;font-size:15px;line-height:1.45}
.top{background:#075e54;color:#fff;padding:12px 14px}.top h1{margin:0;font-size:20px}
.box{background:#fff;margin:10px;padding:14px;border-radius:8px;text-align:center}
.code{font-family:monospace;font-size:40px;font-weight:bold;letter-spacing:6px;color:#075e54;margin:10px 0;word-break:break-all}
.small{font-size:13px;color:#667781}ol{text-align:left;display:inline-block;margin:8px 0;padding-left:22px}
.btn{display:inline-block;background:#00a884;color:#fff;padding:10px 18px;border-radius:20px;border:0;font-weight:bold;font-size:15px;text-decoration:none}
a{color:#075e54}
</style></head><body>
<div class="top"><h1>NokiaWA pairing code</h1></div>
<div class="box">
<div class="code">${esc(code.slice(0, 4))} ${esc(code.slice(4))}</div>
<p>Valid until <b>${esc(until)}</b> (10 minutes) &middot; works once &middot; one phone</p>
<ol>
<li>Open <b>NokiaWA</b> on the Nokia.</li>
<li>Server: <b>${esc(base)}</b></li>
<li>Pairing code: <b>${esc(code)}</b> (no space)</li>
<li>Choose <b>Pair</b>.</li>
</ol>
<form method="post" action="/admin/pair" style="margin:10px 0"><input type="submit" class="btn" value="Get another code"></form>
<p class="small"><a href="/">Back to the help page</a></p>
</div></body></html>`;
}

function adminBox({ base, app, wa, devices }) {
  const st = wa?.status === 'ready'
    ? `<span class="ok">linked</span> as +${esc(wa.phone)} ${esc(wa.pushName || '')}`
    : `<span class="bad">${esc(wa?.status || 'not linked')}</span>`;
  return `<div class="box" id="admin"><h2>Server admin (shown after login, or on the home network)</h2>
<p>WhatsApp: ${st} &middot; paired phones: ${devices.length} &middot; app on server: ${app ? esc(app.version) : '<span class="bad">missing</span>'}</p>
${devices.length ? `<table>${devices.map((d) => `<tr><td><code>${esc(d.id)}</code></td><td>${esc(d.name)}</td><td class="small">last seen ${d.last_seen ? new Date(d.last_seen * 1000).toLocaleString('en-IN', { timeZone: 'Asia/Kolkata' }) : '-'}</td></tr>`).join('')}</table>` : ''}
<h3>Run on the Pi (ssh homelab.local)</h3>
<table>
<tr><td>Link WhatsApp (once)</td><td><pre>docker exec -it nokia-bridge node src/cli.js link 91XXXXXXXXXX</pre>Then on the main phone: WhatsApp &gt; Linked devices &gt; Link a device &gt; <i>Link with phone number instead</i> &gt; enter the code.</td></tr>
<tr><td>Pairing code for a Nokia</td><td>Use the <b>Get pairing code</b> button at the top of this page, or on the Pi:<pre>docker exec -it nokia-bridge node src/cli.js pair</pre>8 letters, valid 10 minutes, single use.</td></tr>
<tr><td>Status / phones / remove one</td><td><pre>docker exec nokia-bridge node src/cli.js status
docker exec nokia-bridge node src/cli.js devices
docker exec nokia-bridge node src/cli.js revoke &lt;id&gt;</pre></td></tr>
<tr><td>Publish a new app build</td><td><pre>scp NokiaWA.jar NokiaWA.jad homelab.local:services/nokia-wa/data/bridge/public/</pre>No restart needed; the install button picks it up.</td></tr>
<tr><td>Update the bridge</td><td><pre>rsync -a --exclude data backend/ homelab.local:services/nokia-wa/
ssh homelab.local 'cd ~/services/nokia-wa &amp;&amp; docker compose up -d --build bridge'</pre></td></tr>
<tr><td>OpenWA dashboard</td><td><pre>ssh -L 2786:127.0.0.1:2786 homelab.local</pre>then http://localhost:2786</td></tr>
</table>
<h3>Internet access</h3>
<p class="small">${esc(base)} &rarr; Cloudflare tunnel &rarr; Nginx Proxy Manager (<code>/data/nginx/custom/http.conf</code>, server block <i>wa.simpletools.in</i>) &rarr; <code>172.18.0.1:8260</code>.
Keep it plain HTTP: no "Always Use HTTPS", Access or Bot Fight challenges on this hostname. Remote pairing is
${process.env.ALLOW_REMOTE_PAIR === '0' ? 'off (pair on home Wi-Fi)' : 'on (ALLOW_REMOTE_PAIR=1 in docker-compose.yml)'}.
SMS fallback: set SMS_* in <code>~/services/nokia-wa/.env</code> (see README).</p>
</div>`;
}
