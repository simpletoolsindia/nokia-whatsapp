# NokiaWA — WhatsApp on a Nokia 5800 XpressMusic and Nokia E72

```
Nokia 5800 (app/ → NokiaWA.jar)  --plain HTTP, HMAC-signed-->  Cloudflare tunnel (wa.simpletools.in)
   --> homelab.local:8260  nokia-bridge (backend/bridge)  --> nokia-openwa (OpenWA 0.31.0, Baileys, your personal number)
```

The phone can't do modern TLS, so it uses plain HTTP. Every request is signed with a per-device secret, so nobody else
can use the API. **Message text is not encrypted in transit.**

## Help page + install link
`http://wa.simpletools.in/` (also `/help`) is a setup guide for phone users — install, permissions, pairing, features,
troubleshooting — that renders in the 5800's own browser, with an **Install NokiaWA** button (`/NokiaWA.jad`, OTA) and
`/NokiaWA.jar`. On the home network (not via Cloudflare) it adds a *Server admin* section: WhatsApp link status, paired
phones, and the Pi commands. Page source: `backend/bridge/src/help.js`.
The help/admin pages ask for a login when `WEB_USER` / `WEB_PASS` are set in `~/services/nokia-wa/.env` (they are;
not stored in this repo). The phone API (`/v1/*`, HMAC-signed), `/ping` and the app download (`/NokiaWA.jad|jar`) stay
open so the app and the phone's installer keep working.
Publish a new app build: `scp app/dist/NokiaWA.jar app/dist/NokiaWA.jad homelab.local:services/nokia-wa/data/bridge/public/`.

## Backend (Pi: `~/services/nokia-wa`, separate from `~/bizbot`)
Deploy changes: `rsync -a --exclude data backend/ homelab.local:services/nokia-wa/ && ssh homelab.local 'cd ~/services/nokia-wa && docker compose up -d --build'`

| Task | Command (on the Pi) |
|---|---|
| Link WhatsApp (once) | `docker exec -it nokia-bridge node src/cli.js link 91XXXXXXXXXX`, then on your main phone: WhatsApp → Linked devices → Link a device → *Link with phone number instead* → enter the code |
| Code for the Nokia app | **Get pairing code** button on http://wa.simpletools.in/ (admin login), or `docker exec -it nokia-bridge node src/cli.js pair` (8 letters, 10 min, single use) |
| Status / devices / revoke | `docker exec nokia-bridge node src/cli.js status` · `devices` · `revoke <id>` |
| OpenWA dashboard | `ssh -L 2786:127.0.0.1:2786 homelab.local` → http://localhost:2786 |

Public access (live 2026-12-05): `http://wa.simpletools.in` → Cloudflare tunnel → Nginx Proxy Manager → `172.18.0.1:8260`.
The route is a server block in NPM's `/data/nginx/custom/http.conf` (edit with `docker exec npm …`, then
`docker exec npm nginx -t && docker exec npm nginx -s reload`; backup `http.conf.bak-wa`). It's plain HTTP on purpose —
keep "Always Use HTTPS" off and no Access/Bot Fight challenges in front of it. Cloudflare cuts requests at 100 s, so a
very long video may fail to "save to phone" when away from home (fine on home Wi-Fi).

## App
Build on the Mac: `app/build.sh` → `app/dist/NokiaWA.jar` (+ `.jad`). It needs `tools/jdk8` (Zulu 8) and `tools/lib`
(CLDC/MIDP/MMAPI stubs from Maven Central + ProGuard 7.6.1).

Install: copy `NokiaWA.jar` to the phone (USB Mass storage or Bluetooth), open it from File manager.
Then: Menu → Applications → NokiaWA → Options → App. settings → Network access: *Ask first time* (or best allowed),
Auto-start: allowed, Multimedia: allowed, Read user data + Edit user data: *Ask first time* (needed to save media).

**One JAR for both phones.** `UI.init()` picks the layout from the first canvas: touch phones (5800, 360×640) get
the touch UI below; phones without a touchscreen (E72 and other S60 3rd QWERTY, 320×240) get a compact layout with a
softkey bar (left = Options, right = Back), Navi-key focus (rows, chat messages), Fire = open/send, long Fire = the
long-tap menu, type straight into the chat bar (Enter sends, backspace deletes), type-to-jump on the chat list,
type-to-search in Contacts, green key = phone call, voice notes from Options, and a softkey-driven message popup
(Fire/typing = reply, left/right = previous/next). Key table: the help page's "E72 keys" section.

WhatsApp-style UI (full-screen touch canvases, `UI.java` palette/icons; icons rendered by `app/tools/make_icons.py`):
- **Home**: teal header, CHATS / CALLS tabs with badges, avatars, unread counts, green new-chat button, ⋮ menu.
- **Chat**: bubbles with tails, date chips, grey/blue ticks, group author colours, inline photo thumbnails (tap = full
  view), voice-note bubbles that play inline with a progress dot, videos/documents open in the phone's player/browser.
  Input bar: tap to type (native editor), camera button, **hold the mic to record — release sends, slide left cancels,
  slide up locks**. Header call button = normal phone call.
- **Save photos & videos**: tap the round ↓ button on a photo/video bubble to save to your default place, or
  long-tap the bubble → *Save to memory card* / *Save to phone memory* (the full-screen photo view has both in
  Options). Default is set in ⋮ → Settings → *Save photos & videos to*: Memory card (E:), Phone memory (C:), or
  Ask every time. It shows % while downloading, then a green tick. Files go to `E:\Images\WhatsApp\` /
  `E:\Videos\WhatsApp\` on the card or `C:\Data\Images\WhatsApp\` / `C:\Data\Videos\WhatsApp\` in phone memory
  (if the card is missing it falls back to phone memory and says so) and appear in Photos.
  Photos are saved full-size (JPEG, up to 2048 px); videos are converted by the bridge to MP4 the 5800 plays
  (MPEG-4 SP, fits 640×360 / 360×640, 25 fps, AAC stereo) — better than the 176×144 stream used for quick playback.
  Names are `WA_<date>_<time>_<id>.jpg|mp4`, so saving the same message twice to the same place says "Already saved".
- **Calls**: WhatsApp-style incoming call screen (Decline / Reply with auto-text / Call back over GSM), call log tab
  with missed calls in red and call-back buttons.
- **SMS-style message alerts**: when WhatsApp is in the background a new message pops up over whatever you're doing
  (like an SMS note) with the sender, time and full text, a "3 new messages" count and ◀ 2 of 3 ▶ arrows, and
  **Reply** (type and send without opening the app — it returns you to where you were), **Open**, **Mark read**
  (⋮ also has *Mark all read*). ✕ / right softkey closes it and keeps the messages unread. The status-area
  notification mirrors it ("Name: text" / "3 new messages from 2 chats"); tapping it reopens the popup.
  Settings: *Message popup with quick reply* on/off, *Remind about unread messages* every 2/5/15 min (3 times).
- Live updates (long-poll), vibrate/sound alerts, optional "check when closed" alarm (15/30/60 min).
  Red key = keeps running in background; ⋮ → Exit closes. Softkeys: left = menu, right = back.

Not possible: answering or making WhatsApp voice/video calls.
