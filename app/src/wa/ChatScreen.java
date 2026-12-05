package wa;

import java.io.ByteArrayInputStream;
import java.util.Hashtable;
import java.util.Vector;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.PlayerListener;

/**
 * WhatsApp-style conversation: teal header (back, avatar, name, call, ⋮), bubbles with tails, date chips, ticks,
 * inline photos and voice notes, and the input bar — tap to type, hold the mic to record (slide left = cancel,
 * slide up = lock), camera button for photos. Photos and videos have a save button (and a long-tap menu) that stores
 * them in the phone's gallery.
 * Keypad phones (E72): type straight into the bar, Enter/Fire sends; Navi up/down selects a message, Fire opens or
 * plays it, long Fire = save menu; left/right pages; green key = phone call; voice notes from Options (Fire sends).
 */
final class ChatScreen extends Screen implements CommandListener, PlayerListener, Saver.Listener {
    static final int MAX_MSGS = 80, PAD = 8, MAX_THUMBS = 8;
    final int INPUT_H = UI.c(UI.TEXTF.getHeight() + 14, 60), THUMB_W = UI.c(150, 220), THUMB_MAXH = UI.c(110, 300);
    final int IMG_PH = UI.c(100, 165), VID_H = UI.c(84, 124);

    final Chat chat;
    private final Vector msgs = new Vector();
    private volatile boolean closed, loading, loaded, noOlder;
    private String loadError;
    private String draft = "";
    private long lastRead;
    private int contentH = 100;

    // media
    private final Hashtable thumbs = new Hashtable();
    private final Vector thumbOrder = new Vector(), thumbQueue = new Vector(), thumbFailed = new Vector();
    private boolean thumbWorker;
    private Player player;
    private Msg playing;
    private boolean paused;
    private String loadingAudio;
    private Msg menuMsg; // target of the long-tap menu
    private int sel = -1; // keypad: selected message index, -1 = none (input bar has focus)

    // recording
    private VoiceRec rec;
    private boolean recLocked;
    private int recX0, recY0;

    private TextBox composer;
    private final Command cSend = new Command("Send", Command.OK, 1);
    private final Command cDone = new Command("Back", Command.BACK, 2);

    ChatScreen(WaMidlet m, Chat chat) {
        super(m);
        this.chat = chat;
    }

    int viewTop() { return UI.HEADER_H; }
    int viewBottom() { return bottom() - INPUT_H; }
    int contentHeight() { return contentH; }
    private boolean atBottom() { return scrollY >= maxScroll() - 8; }

    void close() {
        closed = true;
        stopAudio();
        if (rec != null) { rec.cancel(); rec = null; }
    }

    // ================================================================== loading
    void load() { fetch(0); }

    private void fetch(final long before) {
        if (loading) return;
        loading = true;
        loadError = null;
        repaint();
        new Thread(new Runnable() {
            public void run() {
                try {
                    Api.Resp r = m.api.get("/v1/msgs?chat=" + Util.url(chat.id) + "&n=25" + (before > 0 ? "&before=" + before : ""));
                    if (closed) return;
                    if (!r.ok()) { loadError = "Couldn't load: " + r.error(); return; }
                    String[] ls = r.lines();
                    Vector got = new Vector();
                    for (int i = 1; i < ls.length; i++) {
                        String[] f = Util.fields(ls[i]);
                        Msg x = new Msg();
                        x.id = f[0];
                        x.me = "1".equals(Util.field(f, 1));
                        x.ts = Util.toLong(Util.field(f, 2), 0);
                        x.type = Util.field(f, 3);
                        x.author = Util.field(f, 4);
                        x.text = Util.field(f, 5);
                        x.status = Util.field(f, 6);
                        got.addElement(x);
                    }
                    synchronized (msgs) {
                        if (before == 0) {
                            sel = -1;
                            // keep messages sent from this phone that the server doesn't list yet
                            Vector pend = new Vector();
                            for (int i = 0; i < msgs.size(); i++) { Msg p = (Msg) msgs.elementAt(i); if (p.pending) pend.addElement(p); }
                            msgs.removeAllElements();
                            for (int i = 0; i < got.size(); i++) msgs.addElement(got.elementAt(i));
                            for (int i = 0; i < pend.size(); i++) msgs.addElement(pend.elementAt(i));
                            relayout();
                            scrollY = maxScroll();
                        } else {
                            int oldH = contentH, added = 0;
                            for (int i = got.size() - 1; i >= 0; i--) {
                                Msg x = (Msg) got.elementAt(i);
                                if (find(x.id) != null) continue;
                                msgs.insertElementAt(x, 0);
                                added++;
                            }
                            if (added == 0) noOlder = true;
                            if (sel >= 0) sel += added;
                            relayout();
                            scrollY += contentH - oldH;
                            clampScroll();
                        }
                        if (got.size() < 25) noOlder = true;
                    }
                    loaded = true;
                    markRead();
                } catch (Exception e) {
                    loadError = "Offline - tap to retry";
                } finally {
                    loading = false;
                    repaint();
                }
            }
        }).start();
    }

    private void older() {
        if (noOlder || loading) return;
        long oldest;
        synchronized (msgs) { oldest = msgs.size() > 0 ? ((Msg) msgs.elementAt(0)).ts : 0; }
        if (oldest > 0) fetch(oldest); else fetch(0);
    }

    private void markRead() {
        long t = System.currentTimeMillis();
        if (t - lastRead < 3000) return;
        lastRead = t;
        try { m.api.post("/v1/read?chat=" + Util.url(chat.id), null); } catch (Exception e) { /* not important */ }
    }

    private Msg find(String id) {
        if (id == null || id.length() == 0) return null;
        for (int i = 0; i < msgs.size(); i++) { Msg x = (Msg) msgs.elementAt(i); if (id.equals(x.id)) return x; }
        return null;
    }

    // ================================================================== live updates
    void incoming(Msg x) {
        synchronized (msgs) {
            if (find(x.id) != null) return;
            if (x.me) { // our own send echoing back: adopt its id instead of showing it twice
                for (int i = msgs.size() - 1; i >= 0; i--) {
                    Msg p = (Msg) msgs.elementAt(i);
                    if (p.pending && (p.text.equals(x.text) || (x.hasMedia() && p.hasMedia()))) {
                        p.id = x.id; p.pending = false; p.status = "sent";
                        repaint();
                        return;
                    }
                }
            }
            boolean bottom = atBottom();
            msgs.addElement(x);
            trim();
            relayout();
            if (bottom || x.me) scrollY = maxScroll();
        }
        repaint();
        if (!x.me && isShown()) new Thread(new Runnable() { public void run() { markRead(); } }).start();
    }

    private void trim() {
        while (msgs.size() > MAX_MSGS) { msgs.removeElementAt(0); noOlder = false; if (sel >= 0) sel--; }
    }

    void ack(String id, String status) {
        Msg x = find(id);
        if (x != null && x.me) { x.status = status; repaint(); }
    }

    void deleted(String id) {
        Msg x = find(id);
        if (x != null) { x.type = "revoked"; x.text = ""; x.layoutW = 0; relayoutKeep(); }
    }

    Msg addPending(String type, String text) {
        Msg x = new Msg();
        x.id = "";
        x.me = true;
        x.pending = true;
        x.ts = m.api.now();
        x.type = type;
        x.author = "";
        x.text = text;
        x.status = "";
        synchronized (msgs) { msgs.addElement(x); trim(); relayout(); scrollY = maxScroll(); }
        chat.last = "You: " + (x.hasMedia() ? x.label() : text);
        chat.ts = x.ts;
        repaint();
        return x;
    }

    void sent(Msg x, Api.Resp r) {
        x.pending = false;
        if (r != null && r.ok()) {
            String id = Util.field(r.head(), 1);
            if (find(id) == null) x.id = id;
            if (x.status.length() == 0) x.status = "sent";
        } else {
            x.status = "failed";
            toast(r != null ? "Not sent: " + r.error() : "Not sent - no connection");
        }
        repaint();
    }

    private void sendText(final String text) {
        if (text.trim().length() == 0) return;
        final Msg x = addPending("text", text);
        new Thread(new Runnable() {
            public void run() {
                Api.Resp r = null;
                try { r = m.api.post("/v1/send?chat=" + Util.url(chat.id) + "&rid=" + m.rid(), Util.utf8(text)); }
                catch (Exception e) { /* reported by sent() */ }
                sent(x, r);
            }
        }).start();
    }

    // ================================================================== layout
    void layoutChanged() { synchronized (msgs) { relayout(); } }

    private void relayoutKeep() {
        synchronized (msgs) {
            boolean bottom = atBottom();
            relayout();
            if (bottom) scrollY = maxScroll();
            clampScroll();
        }
        repaint();
    }

    private boolean showAuthor(Msg x) { return chat.group && !x.me && x.firstOfRun && x.author.length() > 0; }

    /** Positions every bubble; must hold the msgs lock. */
    private void relayout() {
        int w = getWidth();
        int y = 48; // room for the "load earlier" chip
        int prevDay = -1;
        Msg prev = null;
        for (int i = 0; i < msgs.size(); i++) {
            Msg x = (Msg) msgs.elementAt(i);
            int day = UI.dayKey(x.ts);
            x.dateChip = day != prevDay;
            if (x.dateChip) { x.chipY = y + 4; y += 38; }
            x.firstOfRun = x.dateChip || prev == null || prev.me != x.me || (chat.group && !x.me && !x.author.equals(prev.author));
            y += x.firstOfRun ? 6 : 2;
            measure(x, w);
            x.y = y;
            y += x.bh;
            prevDay = day;
            prev = x;
        }
        contentH = y + 12;
    }

    private void measure(Msg x, int w) {
        // wrapping text is the expensive part: only redo it when the width, author line, thumbnail or type changed
        boolean author = showAuthor(x), revokedNow = "revoked".equals(x.type);
        int key = w * 8 + (author ? 1 : 0) + (thumbs.containsKey(x.id) ? 2 : 0) + (revokedNow ? 4 : 0);
        if (x.layoutW == key) return;
        x.layoutW = key;
        int maxW = w * 80 / 100, inner = maxW - 2 * PAD, lh = UI.TEXTF.getHeight();
        int authorH = author ? UI.SMALL_BOLD.getHeight() + 2 : 0;
        int authorW = authorH > 0 ? UI.SMALL_BOLD.stringWidth(x.author) + 2 * PAD : 0;
        int metaW = UI.SMALL.stringWidth(UI.hm(x.ts)) + (x.me ? 22 : 0) + 10, metaH = UI.SMALL.getHeight();
        x.lines = null;
        if (x.isAudio()) { x.bw = Math.min(maxW, UI.c(220, 260)); x.bh = authorH + UI.c(52, 62); return; }
        if (x.isDoc()) { x.bw = Math.min(maxW, 250); x.bh = authorH + 66; return; }
        int mediaW = 0, mediaH = 0;
        if (x.isImage() || x.isVideo()) {
            Image t = (Image) thumbs.get(x.id);
            mediaW = t != null ? Math.max(t.getWidth(), UI.c(90, 120)) : THUMB_W;
            mediaH = t != null ? Math.max(t.getHeight(), x.isVideo() ? 60 : 0) : x.isVideo() ? VID_H : IMG_PH;
        }
        boolean revoked = "revoked".equals(x.type);
        String text = revoked ? (x.me ? "You deleted this message" : "This message was deleted") : x.hasMedia() ? x.caption() : x.text;
        Font f = revoked ? UI.ITALIC : UI.TEXTF;
        if (mediaW > 0) {
            x.lines = text.length() > 0 ? UI.wrap(text, f, mediaW - 2 * PAD + 8) : new Vector();
            x.bw = mediaW + 8;
            x.bh = authorH + mediaH + 8 + (x.lines.size() > 0 ? x.lines.size() * lh + metaH + 6 : 0);
            return;
        }
        x.lines = UI.wrap(text, f, inner);
        if (x.lines.size() == 0) x.lines.addElement("");
        int textW = 0;
        for (int i = 0; i < x.lines.size(); i++) textW = Math.max(textW, UI.width((String) x.lines.elementAt(i), f));
        int lastW = UI.width((String) x.lines.lastElement(), f);
        x.metaInline = lastW + metaW <= inner;
        if (x.metaInline) {
            x.bw = Math.max(textW, lastW + metaW) + 2 * PAD;
            x.bh = authorH + x.lines.size() * lh + 2 * PAD - 2;
        } else {
            x.bw = Math.max(textW, metaW) + 2 * PAD;
            x.bh = authorH + x.lines.size() * lh + metaH + 2 * PAD - 2;
        }
        x.bw = Math.max(x.bw, authorW);
    }

    // ================================================================== drawing
    void draw(Graphics g, int w, int h) {
        g.setColor(UI.CHAT_BG);
        g.fillRect(0, 0, w, h);
        int top = viewTop(), bottom = viewBottom();
        g.setClip(0, top, w, bottom - top);
        int oy = top - scrollY;
        String chip = loading ? "Loading..." : loadError != null ? loadError : (loaded && !noOlder ? "Load earlier messages" : "");
        if (chip.length() > 0) chip(g, w, oy + 10, chip, loadError != null ? 0xFFF3C4 : 0xFFFFFF);
        synchronized (msgs) {
            if (loaded && msgs.size() == 0) chip(g, w, oy + 60, "No messages yet. Say hi!", UI.DATE_CHIP);
            for (int i = 0; i < msgs.size(); i++) {
                Msg x = (Msg) msgs.elementAt(i);
                if (x.layoutW != w) { /* width changed (rotation) */ }
                int y = oy + x.y;
                if (x.dateChip && oy + x.chipY < bottom && oy + x.chipY + 30 > top) chip(g, w, oy + x.chipY, UI.dayLabel(x.ts), UI.DATE_CHIP);
                if (y > bottom || y + x.bh < top) continue;
                bubble(g, w, x, y);
                if (i == sel) {
                    int bx = x.me ? w - 10 - x.bw : 10;
                    g.setColor(UI.TEAL_LIGHT);
                    g.drawRoundRect(bx - 2, y - 2, x.bw + 3, x.bh + 3, 16, 16);
                    g.drawRoundRect(bx - 3, y - 3, x.bw + 5, x.bh + 5, 18, 18);
                }
            }
        }
        if (!UI.KEYPAD && !atBottom() && contentH > bottom - top) { // jump-to-latest button (keys: Down past the last message)
            int cx = w - 28, cy = bottom - 28;
            UI.circle(g, cx, cy + 1, 17, UI.SHADOW);
            UI.circle(g, cx, cy, 17, 0xFFFFFF);
            g.setColor(UI.GRAY);
            UI.line2(g, cx - 6, cy - 3, cx, cy + 3);
            UI.line2(g, cx, cy + 3, cx + 6, cy - 3);
        }
        g.setClip(0, 0, w, h);
        header(g, w);
        inputBar(g, w, h);
    }

    private void chip(Graphics g, int w, int y, String text, int color) {
        g.setFont(UI.SMALL);
        int tw = UI.SMALL.stringWidth(text) + 24, th = UI.SMALL.getHeight() + 10;
        g.setColor(UI.SHADOW);
        g.fillRoundRect((w - tw) / 2, y + 1, tw, th, 12, 12);
        g.setColor(color);
        g.fillRoundRect((w - tw) / 2, y, tw, th, 12, 12);
        g.setColor(UI.GRAY);
        g.drawString(text, w / 2, y + 5, Graphics.HCENTER | Graphics.TOP);
    }

    private void bubble(Graphics g, int w, Msg x, int y) {
        int bx = x.me ? w - 10 - x.bw : 10;
        int col = x.me ? UI.BUBBLE_OUT : UI.BUBBLE_IN;
        g.setColor(UI.SHADOW);
        g.fillRoundRect(bx, y + 1, x.bw, x.bh, 14, 14);
        g.setColor(col);
        g.fillRoundRect(bx, y, x.bw, x.bh, 14, 14);
        if (x.firstOfRun) {
            if (x.me) { g.fillRect(bx + x.bw - 12, y, 12, 12); g.fillTriangle(bx + x.bw - 4, y, bx + x.bw + 8, y, bx + x.bw - 4, y + 11); }
            else { g.fillRect(bx, y, 12, 12); g.fillTriangle(bx + 4, y, bx - 8, y, bx + 4, y + 11); }
        }
        int cy = y;
        if (showAuthor(x)) {
            g.setFont(UI.SMALL_BOLD);
            g.setColor(UI.authorColor(x.author));
            g.drawString(UI.fit(x.author, UI.SMALL_BOLD, x.bw - 2 * PAD), bx + PAD, y + 5, Graphics.LEFT | Graphics.TOP);
            cy += UI.SMALL_BOLD.getHeight() + 2;
        }
        int lh = UI.TEXTF.getHeight();
        if (x.isAudio()) { voice(g, x, bx, cy, y); return; }
        if (x.isDoc()) {
            UI.doc(g, bx + PAD, cy + 8, 0xE57373);
            g.setFont(UI.BOLD);
            g.setColor(UI.TEXT);
            String name = x.caption().length() > 0 ? x.caption() : "Document";
            g.drawString(UI.fit(name, UI.BOLD, x.bw - 50), bx + 40, cy + 8, Graphics.LEFT | Graphics.TOP);
            g.setFont(UI.SMALL);
            g.setColor(UI.GRAY);
            g.drawString(UI.KEYPAD ? "Fire: open" : "Tap to open", bx + 40, cy + 10 + UI.BOLD.getHeight(), Graphics.LEFT | Graphics.TOP);
            meta(g, x, bx + x.bw - PAD, y + x.bh - 4, false);
            return;
        }
        if (x.isImage() || x.isVideo()) {
            int ix = bx + 4, iy = cy + 4;
            Image t = (Image) thumbs.get(x.id);
            int mw = x.bw - 8, mh = x.bh - (cy - y) - 8 - (x.lines.size() > 0 ? x.lines.size() * lh + UI.SMALL.getHeight() + 6 : 0);
            if (t != null) {
                g.setColor(0x263238);
                if (t.getHeight() < mh) g.fillRoundRect(ix, iy, mw, mh, 10, 10);
                g.drawImage(t, ix + (mw - t.getWidth()) / 2, iy + (mh - t.getHeight()) / 2, Graphics.LEFT | Graphics.TOP);
                if (x.isVideo()) { UI.circle(g, ix + mw / 2, iy + mh / 2, 20, 0x546E7A); UI.play(g, ix + mw / 2 + 2, iy + mh / 2, 0xFFFFFF); }
            } else {
                if (x.isVideo() && x.id.length() > 0) wantThumb(x);
                g.setColor(x.isVideo() ? 0x263238 : 0xCFD8DC);
                g.fillRoundRect(ix, iy, mw, mh, 10, 10);
                UI.circle(g, ix + mw / 2, iy + mh / 2, 22, x.isVideo() ? 0x546E7A : 0x90A4AE);
                if (x.isVideo()) UI.play(g, ix + mw / 2 + 2, iy + mh / 2, 0xFFFFFF);
                else if (x.id.length() > 0) {
                    wantThumb(x);
                    g.setColor(0xFFFFFF);
                    UI.line2(g, ix + mw / 2, iy + mh / 2 - 9, ix + mw / 2, iy + mh / 2 + 7);
                    UI.line2(g, ix + mw / 2 - 7, iy + mh / 2, ix + mw / 2, iy + mh / 2 + 7);
                    UI.line2(g, ix + mw / 2 + 7, iy + mh / 2, ix + mw / 2, iy + mh / 2 + 7);
                }
                if (x.isVideo()) { g.setFont(UI.SMALL); g.setColor(0xFFFFFF); g.drawString("Video", ix + 8, iy + mh - 4, Graphics.LEFT | Graphics.BOTTOM); }
            }
            if (Saver.canSave(x)) saveButton(g, x, bx + x.bw - 26, cy + 26);
            if (x.lines.size() > 0) {
                g.setFont(UI.TEXTF);
                g.setColor(UI.TEXT);
                for (int i = 0; i < x.lines.size(); i++) g.drawString((String) x.lines.elementAt(i), bx + PAD, iy + mh + 4 + i * lh, Graphics.LEFT | Graphics.TOP);
                meta(g, x, bx + x.bw - PAD, y + x.bh - 4, false);
            } else meta(g, x, bx + x.bw - PAD - 4, iy + mh - 4, true);
            return;
        }
        boolean revoked = "revoked".equals(x.type);
        g.setFont(revoked ? UI.ITALIC : UI.TEXTF);
        g.setColor(revoked ? UI.GRAY : UI.TEXT);
        for (int i = 0; i < x.lines.size(); i++) g.drawString((String) x.lines.elementAt(i), bx + PAD, cy + PAD - 2 + i * lh, Graphics.LEFT | Graphics.TOP);
        meta(g, x, bx + x.bw - PAD, y + x.bh - 4, false);
    }

    /** Round button in the media's top-right corner: download arrow, progress while saving, tick once saved. */
    private void saveButton(Graphics g, Msg x, int cx, int cy) {
        int p = Saver.progress(x);
        boolean done = p == -2 && Saver.isSaved(x);
        UI.circle(g, cx, cy, 16, 0xFFFFFF);
        UI.circle(g, cx, cy, 14, done ? UI.GREEN_DARK : 0x37474F);
        g.setColor(0xFFFFFF);
        if (done) UI.ticks(g, cx - 5, cy + 4, 1, 0xFFFFFF);
        else if (p >= -1) {
            g.setFont(UI.SMALL_BOLD);
            String t = p < 0 ? ".." : String.valueOf(p);
            g.drawString(t, cx, cy - UI.SMALL_BOLD.getHeight() / 2, Graphics.HCENTER | Graphics.TOP);
        } else {
            UI.line2(g, cx, cy - 8, cx, cy + 3);
            UI.line2(g, cx - 5, cy - 2, cx, cy + 3);
            UI.line2(g, cx + 5, cy - 2, cx, cy + 3);
            UI.line2(g, cx - 6, cy + 7, cx + 6, cy + 7);
        }
    }

    /** Is content point (x, cy) on the save button of this bubble? Mirrors the geometry in bubble(). */
    private boolean onSaveButton(Msg mm, int w, int x, int cy) {
        if (!Saver.canSave(mm)) return false;
        int bx = mm.me ? w - 10 - mm.bw : 10;
        int top = mm.y + (showAuthor(mm) ? UI.SMALL_BOLD.getHeight() + 2 : 0);
        int dx = x - (bx + mm.bw - 26), dy = cy - (top + 26);
        return dx * dx + dy * dy <= 28 * 28;
    }

    private void voice(Graphics g, Msg x, int bx, int cy, int y) {
        int mid = cy + UI.c(20, 26);
        boolean isPlaying = playing == x && player != null;
        if (x.id.length() > 0 && x.id.equals(loadingAudio)) {
            g.setColor(UI.GRAY);
            g.drawArc(bx + 14, mid - 11, 22, 22, (int) (System.currentTimeMillis() / 3 % 360), 270);
        } else if (isPlaying && !paused) UI.pause(g, bx + 25, mid, 0x54656F);
        else UI.play(g, bx + 25, mid, 0x54656F);
        int t0 = bx + 48, t1 = bx + x.bw - UI.c(16, 60); // compact: no avatar, the track takes the room
        g.setColor(x.me ? 0xB3D9A5 : 0xD1D7DB);
        g.fillRect(t0, mid - 1, t1 - t0, 3);
        long pos = 0, durMs = x.durMs;
        if (isPlaying) {
            try { pos = player.getMediaTime() / 1000; long d = player.getDuration(); if (d > 0) durMs = d / 1000; } catch (Throwable e) { /* ignore */ }
        }
        int dot = t0 + (durMs > 0 ? (int) ((t1 - t0) * Math.min(pos, durMs) / durMs) : 0);
        UI.circle(g, dot, mid, 7, x.me ? UI.GREEN_DARK : UI.BLUE_TICK);
        g.setFont(UI.SMALL);
        g.setColor(UI.GRAY);
        String d = isPlaying ? UI.dur(pos) : durMs > 0 ? UI.dur(durMs) : (x.pending ? "Sending..." : "Voice message");
        g.drawString(d, t0, mid + 10, Graphics.LEFT | Graphics.TOP);
        if (!UI.COMPACT) {
        int ax = bx + x.bw - 30;
        UI.avatar(g, ax, mid - 2, 19, x.me ? m.myName() : (chat.group ? x.author : chat.name), false);
        UI.circle(g, ax - 14, mid + 12, 9, x.me ? UI.BUBBLE_OUT : UI.BUBBLE_IN);
        UI.drawIcon(g, "mic_g", ax - 14, mid + 12);
        }
        meta(g, x, bx + x.bw - PAD, y + x.bh - 4, false);
    }

    private static int tickState(Msg x) {
        if (x.pending) return 0;
        String s = x.status == null ? "" : x.status.toLowerCase();
        if (s.equals("failed") || s.equals("error")) return -1;
        if (s.indexOf("read") >= 0 || s.indexOf("play") >= 0 || s.equals("4") || s.equals("5")) return 3;
        if (s.indexOf("deliver") >= 0 || s.indexOf("device") >= 0 || s.equals("3")) return 2;
        return 1;
    }

    private void meta(Graphics g, Msg x, int right, int bottom, boolean overlay) {
        int tx = right;
        if (x.me) {
            int st = tickState(x);
            if (st == 0) { UI.clock(g, tx - 6, bottom - 7, overlay ? 0xFFFFFF : UI.GRAY); tx -= 15; }
            else if (st < 0) { g.setFont(UI.SMALL_BOLD); g.setColor(UI.RED); g.drawString("!", tx, bottom, Graphics.RIGHT | Graphics.BOTTOM); tx -= 10; }
            else {
                int n = st >= 2 ? 2 : 1, tw = 9 + (n - 1) * 5;
                UI.ticks(g, tx - tw, bottom - 2, n, st == 3 ? UI.BLUE_TICK : overlay ? 0xFFFFFF : UI.GRAY);
                tx -= tw + 4;
            }
        }
        g.setFont(UI.SMALL);
        String t = UI.hm(x.ts);
        if (overlay) { g.setColor(0x000000); g.drawString(t, tx + 1, bottom + 1, Graphics.RIGHT | Graphics.BOTTOM); }
        g.setColor(overlay ? 0xFFFFFF : UI.GRAY);
        g.drawString(t, tx, bottom, Graphics.RIGHT | Graphics.BOTTOM);
    }

    private void header(Graphics g, int w) {
        UI.header(g, w, UI.HEADER_H);
        boolean keys = UI.KEYPAD, phone = chat.phone().length() > 0;
        int ax = keys ? 20 : 52, tx = keys ? 40 : 80, ty = UI.c(4, 7);
        if (!keys) UI.backArrow(g, 18, UI.HEADER_H / 2, 0xFFFFFF);
        UI.avatar(g, ax, UI.HEADER_H / 2, UI.c(13, 19), chat.name, chat.group);
        int right = keys ? 8 : phone ? 92 : 44;
        g.setFont(UI.BOLD);
        g.setColor(0xFFFFFF);
        g.drawString(UI.fit(chat.name, UI.BOLD, w - tx - right), tx, ty, Graphics.LEFT | Graphics.TOP);
        g.setFont(UI.SMALL);
        g.setColor(UI.HEADER_SUB);
        String sub = m.status().length() > 0 ? "waiting for network..." : chat.group ? (keys ? "group" : "tap here for group options")
            : phone ? "+" + chat.phone() + (keys ? "  (green key = call)" : "") : "";
        g.drawString(UI.fit(sub, UI.SMALL, w - tx - right), tx, ty + 2 + UI.BOLD.getHeight(), Graphics.LEFT | Graphics.TOP);
        if (keys) return;
        if (phone) UI.drawIcon(g, "phone_w", w - 64, UI.HEADER_H / 2);
        UI.dots(g, w - 20, UI.HEADER_H / 2, 0xFFFFFF);
    }

    /** Keypad input bar: the draft as typed (tail shown, with a caret), or the recording state. */
    private void keypadBar(Graphics g, int w) {
        int y0 = viewBottom();
        g.setColor(UI.CHAT_BG);
        g.fillRect(0, y0, w, INPUT_H);
        int ph = INPUT_H - 8, py = y0 + 4, r = ph / 2, bx = w - 4 - r, pw = w - 8 - ph - 6;
        g.setColor(0xFFFFFF);
        g.fillRoundRect(4, py, pw, ph, ph, ph);
        if (sel < 0 && rec == null) { g.setColor(UI.TEAL_LIGHT); g.drawRoundRect(4, py, pw - 1, ph - 1, ph, ph); }
        int ty = py + (ph - UI.TEXTF.getHeight()) / 2;
        g.setFont(UI.TEXTF);
        if (rec != null) {
            long e = rec.elapsed();
            if ((e / 500) % 2 == 0) UI.circle(g, 16, py + ph / 2, 5, UI.RED);
            g.setColor(UI.TEXT);
            g.drawString(UI.dur(e), 26, ty, Graphics.LEFT | Graphics.TOP);
            g.setFont(UI.SMALL);
            g.setColor(UI.GRAY);
            g.drawString("Fire: send  Back: cancel", pw - 6, py + (ph - UI.SMALL.getHeight()) / 2, Graphics.RIGHT | Graphics.TOP);
            UI.circle(g, bx, py + r, r, UI.RED);
            return;
        }
        int avail = pw - 22;
        Msg s = selected();
        if (s != null || draft.length() == 0) {
            g.setColor(UI.GRAY);
            g.drawString(UI.fit(s != null ? fireHint(s) : "Type a message  (Up: pick a message)", UI.TEXTF, avail), 12, ty, Graphics.LEFT | Graphics.TOP);
        } else {
            String t = UI.tail(draft.length() > 300 ? draft.substring(draft.length() - 300) : draft, UI.TEXTF, avail);
            t = t.replace('\n', ' ');
            g.setColor(UI.TEXT);
            g.drawString(t, 12, ty, Graphics.LEFT | Graphics.TOP);
            int cx = 13 + UI.width(t, UI.TEXTF);
            g.setColor(UI.TEAL);
            g.fillRect(cx, ty + 1, 2, UI.TEXTF.getHeight() - 2);
        }
        UI.circle(g, bx, py + r, r, draft.length() > 0 ? UI.GREEN_DARK : 0xB0BEC5);
        UI.sendArrow(g, bx + 1, py + r, 0xFFFFFF);
    }

    private void inputBar(Graphics g, int w, int h) {
        if (UI.KEYPAD) { keypadBar(g, w); return; }
        int y0 = h - INPUT_H;
        g.setColor(UI.CHAT_BG);
        g.fillRect(0, y0, w, INPUT_H);
        int px = 6, py = y0 + 8, pw = w - 6 - 6 - 54, ph = 44, bx = w - 30, by = py + ph / 2;
        g.setColor(UI.SHADOW);
        g.fillRoundRect(px, py + 1, pw, ph, ph, ph);
        g.setColor(0xFFFFFF);
        g.fillRoundRect(px, py, pw, ph, ph, ph);
        int ty = py + (ph - UI.TEXTF.getHeight()) / 2;
        if (rec != null) {
            long e = rec.elapsed();
            if (recLocked) UI.trash(g, px + 24, by, UI.GRAY);
            else if ((e / 500) % 2 == 0) UI.drawIcon(g, "mic_r", px + 24, by);
            g.setFont(UI.TEXTF);
            g.setColor(UI.TEXT);
            g.drawString(UI.dur(e), px + 46, ty, Graphics.LEFT | Graphics.TOP);
            g.setFont(UI.SMALL);
            g.setColor(UI.GRAY);
            g.drawString(recLocked ? "Recording" : "< Slide to cancel", px + pw - 14, py + (ph - UI.SMALL.getHeight()) / 2, Graphics.RIGHT | Graphics.TOP);
            if (!recLocked) { // lock hint above the mic
                g.setColor(0xFFFFFF);
                g.fillRoundRect(bx - 18, y0 - 84, 36, 76, 36, 36);
                g.setColor(UI.GRAY);
                g.drawArc(bx - 6, y0 - 76, 12, 14, 0, 180);
                g.fillRect(bx - 8, y0 - 68, 16, 12);
                UI.line2(g, bx - 6, y0 - 30, bx, y0 - 36);
                UI.line2(g, bx, y0 - 36, bx + 6, y0 - 30);
            }
            UI.circle(g, bx, by, recLocked ? 24 : 30, UI.GREEN_DARK);
            if (recLocked) UI.sendArrow(g, bx + 1, by, 0xFFFFFF); else UI.drawIcon(g, "mic_w", bx, by);
            return;
        }
        g.setFont(UI.TEXTF);
        g.setColor(draft.length() > 0 ? UI.TEXT : UI.GRAY);
        g.drawString(draft.length() > 0 ? UI.fit(draft.replace('\n', ' '), UI.TEXTF, pw - 70) : "Message", px + 18, ty, Graphics.LEFT | Graphics.TOP);
        UI.camera(g, px + pw - 26, by, UI.GRAY);
        UI.circle(g, bx, by, 24, UI.GREEN_DARK);
        if (draft.length() > 0) UI.sendArrow(g, bx + 1, by, 0xFFFFFF); else UI.drawIcon(g, "mic_w", bx, by);
    }

    // ================================================================== touch
    void tap(int x, int y) {
        int w = getWidth(), h = getHeight();
        if (y < UI.HEADER_H) {
            if (x < 40) back();
            else if (x > w - 42) openMenu();
            else if (x > w - 88 && chat.phone().length() > 0) phoneCall();
            else if (chat.group) openMenu();
            return;
        }
        if (y >= h - INPUT_H) {
            int pw = w - 6 - 6 - 54;
            if (rec != null) {
                if (recLocked && x > w - 60) stopAndSend();
                else if (recLocked && x < 60) cancelRec("Voice note discarded");
                return;
            }
            if (x > w - 60) { if (draft.length() > 0) { String t = draft; draft = ""; sendText(t); } return; }
            if (x > 6 + pw - 50 && x < 6 + pw) { camera(); return; }
            openComposer();
            return;
        }
        int bottom = viewBottom();
        if (!atBottom() && x > w - 50 && y > bottom - 50) { scrollY = maxScroll(); repaint(); return; }
        int cy = y - viewTop() + scrollY;
        if (cy < 44) { if (loadError != null && !loaded) fetch(0); else older(); return; }
        Msg hit = hitAt(x, cy);
        if (hit == null) return;
        if (onSaveButton(hit, w, x, cy)) save(hit);
        else bubbleTap(hit);
    }

    private Msg hitAt(int x, int cy) {
        int w = getWidth();
        synchronized (msgs) {
            for (int i = 0; i < msgs.size(); i++) {
                Msg mm = (Msg) msgs.elementAt(i);
                int bx = mm.me ? w - 10 - mm.bw : 10;
                if (cy >= mm.y && cy <= mm.y + mm.bh && x >= bx && x <= bx + mm.bw) return mm;
            }
        }
        return null;
    }

    boolean longTap(int x, int y) {
        if (rec != null || y < viewTop() || y >= viewBottom()) return false;
        Msg hit = hitAt(x, y - viewTop() + scrollY);
        if (hit == null || !Saver.canSave(hit)) return false;
        menuMsg = hit;
        openMenu(new String[] { hit.isVideo() ? "Play video" : "Open photo", SAVE_CARD, SAVE_PHONE });
        return true;
    }

    boolean holdStart(int x, int y) {
        int w = getWidth(), h = getHeight();
        if (y >= h - INPUT_H && x > w - 60 && draft.length() == 0 && rec == null) {
            recX0 = x;
            recY0 = y;
            startRec(false);
            return rec != null;
        }
        return false;
    }

    void holdMove(int x, int y) {
        if (rec == null || recLocked) return;
        if (x < recX0 - 100) cancelRec("Cancelled");
        else if (y < recY0 - 70) { recLocked = true; repaint(); }
    }

    void holdEnd(int x, int y) {
        if (rec == null || recLocked) return;
        if (rec.elapsed() < 700) { cancelRec(null); toast("Hold to record, release to send"); }
        else stopAndSend();
    }

    // ================================================================== keypad (E72)
    /** Footer text while a message is selected: what Fire will do. */
    private static String fireHint(Msg x) {
        if (x.isAudio()) return "Fire: play voice note";
        if (x.isVideo()) return "Fire: play video  (hold: save)";
        if (x.isImage()) return "Fire: open photo  (hold: save)";
        if (x.isDoc()) return "Fire: open document";
        return "Down: back to typing";
    }

    /** Something the new-message popup shouldn't interrupt. */
    boolean busy() { return draft.length() > 0 || rec != null || menuOpen() || player != null; }

    private Msg selected() {
        synchronized (msgs) { return sel >= 0 && sel < msgs.size() ? (Msg) msgs.elementAt(sel) : null; }
    }

    boolean navigate(int dir) {
        if (rec != null) return true;
        int vh = viewBottom() - viewTop();
        if (dir == LEFT || dir == RIGHT) { // page through the conversation
            sel = -1;
            scrollY += (dir == RIGHT ? 1 : -1) * vh * 4 / 5;
            clampScroll();
            if (scrollY == 0 && dir == LEFT) older();
            return true;
        }
        synchronized (msgs) {
            int n = msgs.size();
            if (n == 0) return false;
            if (dir == UP) {
                if (sel < 0) sel = n - 1;
                else if (sel > 0) sel--;
                else { older(); return true; }
            } else {
                if (sel < 0) return false;
                if (++sel >= n) { sel = -1; scrollY = maxScroll(); return true; }
            }
            Msg x = (Msg) msgs.elementAt(sel);
            int top = x.y - (x.dateChip ? 38 : 0);
            if (x.bh > vh) scrollY = dir == UP ? x.y + x.bh - vh : top;
            else if (top < scrollY) scrollY = top - 4;
            else if (x.y + x.bh > scrollY + vh) scrollY = x.y + x.bh - vh + 4;
            clampScroll();
        }
        return true;
    }

    void fire() {
        if (rec != null) { stopAndSend(); return; }
        Msg x = selected();
        if (x != null) { bubbleTap(x); return; }
        if (draft.length() > 0) { String t = draft; draft = ""; sendText(t); return; }
        openComposer();
    }

    /** Long Fire on a photo/video = the long-tap menu (open / save to card / save to phone). */
    void longFire() {
        Msg x = selected();
        if (x == null || !Saver.canSave(x)) { fire(); return; }
        menuMsg = x;
        openMenu(new String[] { x.isVideo() ? "Play video" : "Open photo", SAVE_CARD, SAVE_PHONE });
    }

    boolean typed(int ch) {
        if (rec != null) {
            if (ch == BACKSPACE) cancelRec("Voice note discarded");
            else if (ch == 10 || ch == 13) stopAndSend();
            return true;
        }
        if (ch == 10 || ch == 13) {
            if (draft.length() > 0) { String t = draft; draft = ""; sendText(t); }
            else if (selected() != null) bubbleTap(selected());
            return true;
        }
        if (ch == BACKSPACE) {
            if (draft.length() > 0) { draft = draft.substring(0, draft.length() - 1); return true; }
            if (sel >= 0) { sel = -1; scrollY = maxScroll(); return true; }
            return false;
        }
        if (ch < 32 || draft.length() >= 2000) return ch >= 32;
        sel = -1;
        draft += (char) ch;
        scrollY = maxScroll();
        return true;
    }

    void callKey() { if (chat.phone().length() > 0) phoneCall(); else toast("No phone number for this chat"); }

    String leftLabel() { return rec != null ? "Send" : "Options"; }
    String rightLabel() { return rec != null ? "Cancel" : "Back"; }
    void leftSoft() { if (rec != null) stopAndSend(); else openMenu(); }

    void back() {
        if (rec != null) { cancelRec("Voice note discarded"); return; }
        m.backToList();
    }

    String[] menuItems() {
        menuMsg = null;
        Vector v = new Vector();
        if (MsgPopup.count() > 0) v.addElement(NEW_MSGS + " (" + MsgPopup.count() + ")");
        if (UI.KEYPAD) {
            if (draft.length() > 0) v.addElement("Send");
            Msg x = selected();
            if (x != null && x.id.length() > 0) {
                menuMsg = x;
                v.addElement(x.isAudio() ? "Play voice note" : x.isVideo() ? "Play video" : x.isImage() ? "Open photo" : x.isDoc() ? "Open document" : "Back to typing");
                if (Saver.canSave(x)) { v.addElement(SAVE_CARD); v.addElement(SAVE_PHONE); }
            }
            v.addElement("Write message");
        }
        if (chat.phone().length() > 0) v.addElement("Phone call");
        v.addElement(UI.KEYPAD ? "Record voice note" : "Voice note");
        v.addElement("Take photo");
        v.addElement("Earlier messages");
        v.addElement("Refresh");
        v.addElement("Back to chats");
        String[] a = new String[v.size()];
        v.copyInto(a);
        return a;
    }

    void menuChosen(String s) {
        Msg target = menuMsg;
        menuMsg = null;
        if (target != null && ("Play video".equals(s) || "Open photo".equals(s) || "Play voice note".equals(s) || "Open document".equals(s))) bubbleTap(target);
        else if ("Back to typing".equals(s)) { sel = -1; scrollY = maxScroll(); repaint(); }
        else if (s.startsWith(NEW_MSGS)) MsgPopup.popUp(m);
        else if ("Send".equals(s)) { String t = draft; draft = ""; sendText(t); }
        else if ("Write message".equals(s)) openComposer();
        else if ("Record voice note".equals(s)) startRec(true);
        else if (target != null && SAVE_CARD.equals(s)) save(target, Saver.CARD);
        else if (target != null && SAVE_PHONE.equals(s)) save(target, Saver.PHONE);
        else if ("Phone call".equals(s)) phoneCall();
        else if ("Voice note".equals(s)) startRec(true);
        else if ("Take photo".equals(s)) camera();
        else if ("Earlier messages".equals(s)) older();
        else if ("Refresh".equals(s)) fetch(0);
        else if ("Back to chats".equals(s)) back();
    }

    private void phoneCall() {
        toast("Normal phone call (WhatsApp calls aren't possible here)");
        if (!m.dial(chat.phone())) toast("Can't start a call");
    }

    private void camera() {
        stopAudio();
        new CameraScreen(m, this).start();
    }

    // ================================================================== composer
    private void openComposer() {
        composer = new TextBox(chat.name, draft, 2000, TextField.ANY);
        composer.addCommand(cSend);
        composer.addCommand(cDone);
        composer.setCommandListener(this);
        m.display.setCurrent(composer);
    }

    public void commandAction(Command c, Displayable d) {
        String t = composer.getString();
        m.display.setCurrent(this);
        if (c == cSend) { draft = ""; sendText(t); }
        else { draft = t; repaint(); }
    }

    // ================================================================== voice recording
    private void startRec(boolean locked) {
        if (rec != null) return;
        stopAudio();
        VoiceRec r = new VoiceRec();
        if (!r.start()) { toast("Microphone not available: " + r.error); return; }
        rec = r;
        recLocked = locked;
        try { m.display.vibrate(40); } catch (Throwable e) { /* ignore */ }
        new Thread(new Runnable() {
            public void run() {
                VoiceRec me = rec;
                while (rec == me && me != null) {
                    if (me.elapsed() > 120000) { stopAndSend(); break; }
                    repaint();
                    Util.sleep(250);
                }
            }
        }).start();
        repaint();
    }

    private void cancelRec(String msg) {
        VoiceRec r = rec;
        rec = null;
        if (r != null) r.cancel();
        if (msg != null) toast(msg);
        repaint();
    }

    private void stopAndSend() {
        VoiceRec r = rec;
        rec = null;
        if (r == null) return;
        long ms = r.elapsed();
        final byte[] b = r.stop();
        repaint();
        if (b == null || b.length < 600) { toast("Too short - not sent"); return; }
        final Msg x = addPending("ptt", "");
        x.durMs = ms;
        new Thread(new Runnable() {
            public void run() {
                Api.Resp resp = null;
                try { resp = m.api.post("/v1/voice?chat=" + Util.url(chat.id) + "&rid=" + m.rid(), b); }
                catch (Exception e) { /* reported by sent() */ }
                sent(x, resp);
            }
        }).start();
    }

    // ================================================================== media
    private String mediaQuery(Msg x) { return "/v1/media?chat=" + Util.url(chat.id) + "&id=" + Util.url(x.id); }

    private void bubbleTap(final Msg x) {
        if (x.id.length() == 0) { toast("Still sending..."); return; }
        if (x.isAudio()) toggleAudio(x);
        else if (x.isVideo()) { stopAudio(); new VideoScreen(m, this, chat, x).start(); }
        else if (x.isDoc()) { toast("Opening..."); if (!m.openUrl(m.api.signedLink(mediaQuery(x) + "&k=raw"))) toast("Can't open the browser"); }
        else if (x.isImage()) {
            toast("Opening photo...");
            new Thread(new Runnable() {
                public void run() {
                    try {
                        Api.Resp r = m.api.get(mediaQuery(x) + "&k=img&w=" + Math.max(240, getWidth()));
                        if (r.code != 200 || r.body.length < 100) { toast("Photo not available"); return; }
                        Image img = Image.createImage(r.body, 0, r.body.length);
                        new Viewer(m, ChatScreen.this, img, x.caption(), chat.id, x).show();
                    } catch (Throwable e) { toast("Couldn't open photo"); }
                }
            }).start();
        }
    }

    static final String SAVE_CARD = "Save to memory card", SAVE_PHONE = "Save to phone memory";
    /** Options item that brings up the unread-message popup. */
    static final String NEW_MSGS = "New messages";

    /** Save button: the default place from Settings, or ask. */
    private void save(Msg x) {
        if (x.id.length() == 0) { toast("Still sending..."); return; }
        if (Saver.pref(m) == Saver.ASK) { menuMsg = x; openMenu(new String[] { SAVE_CARD, SAVE_PHONE }); return; }
        Saver.save(m, chat.id, x, this);
        repaint();
    }

    private void save(Msg x, int drive) {
        if (x.id.length() == 0) { toast("Still sending..."); return; }
        Saver.save(m, chat.id, x, this, drive);
        repaint();
    }

    public void saveUpdate(String text, boolean important) {
        if (closed) return;
        if (important && text.length() > 0) toast(text); else repaint();
    }

    private void wantThumb(Msg x) {
        synchronized (thumbQueue) {
            if (thumbs.containsKey(x.id) || thumbQueue.contains(x.id) || thumbFailed.contains(x.id)) return;
            thumbQueue.addElement(x.id);
            if (thumbWorker) return;
            thumbWorker = true;
        }
        new Thread(new Runnable() {
            public void run() {
                while (!closed) {
                    String id;
                    synchronized (thumbQueue) {
                        if (thumbQueue.size() == 0) { thumbWorker = false; return; }
                        id = (String) thumbQueue.elementAt(0);
                        thumbQueue.removeElementAt(0);
                    }
                    try {
                        Api.Resp r = m.api.get("/v1/media?chat=" + Util.url(chat.id) + "&id=" + Util.url(id) + "&k=img&w=" + THUMB_W); // videos: first frame
                        if (r.code == 200 && r.body.length > 100) {
                            Image img = Viewer.fit(Image.createImage(r.body, 0, r.body.length), THUMB_W, THUMB_MAXH);
                            thumbs.put(id, img);
                            thumbOrder.addElement(id);
                            while (thumbOrder.size() > MAX_THUMBS) { thumbs.remove(thumbOrder.elementAt(0)); thumbOrder.removeElementAt(0); }
                            relayoutKeep();
                        } else thumbFailed.addElement(id);
                    } catch (Throwable e) {
                        thumbFailed.addElement(id);
                    }
                }
                synchronized (thumbQueue) { thumbWorker = false; }
            }
        }).start();
    }

    private void toggleAudio(final Msg x) {
        if (playing == x && player != null) {
            try { if (paused) { player.start(); paused = false; } else { player.stop(); paused = true; } } catch (Throwable e) { /* ignore */ }
            repaint();
            return;
        }
        stopAudio();
        loadingAudio = x.id;
        repaint();
        new Thread(new Runnable() {
            public void run() {
                try {
                    Api.Resp r = m.api.get(mediaQuery(x) + "&k=aud");
                    if (r.code != 200 || r.body.length < 100) { toast("Voice note not available"); return; }
                    String type = r.type == null ? "audio/mpeg" : r.type;
                    if (type.indexOf(';') > 0) type = type.substring(0, type.indexOf(';'));
                    Player p = Manager.createPlayer(new ByteArrayInputStream(r.body), type);
                    p.addPlayerListener(ChatScreen.this);
                    p.realize();
                    p.prefetch();
                    long d = p.getDuration();
                    if (d > 0) x.durMs = d / 1000;
                    if (closed || !x.id.equals(loadingAudio)) { p.close(); return; }
                    player = p;
                    playing = x;
                    paused = false;
                    p.start();
                    while (player == p) { repaint(); Util.sleep(300); }
                } catch (Throwable e) {
                    toast("Can't play: " + e.getMessage());
                } finally {
                    if (x.id.equals(loadingAudio)) loadingAudio = null;
                    repaint();
                }
            }
        }).start();
        // spinner animation while downloading
        new Thread(new Runnable() { public void run() { while (x.id.equals(loadingAudio)) { repaint(); Util.sleep(120); } } }).start();
    }

    private void stopAudio() {
        Player p = player;
        player = null;
        playing = null;
        paused = false;
        loadingAudio = null;
        try { if (p != null) p.close(); } catch (Throwable e) { /* ignore */ }
    }

    public void playerUpdate(Player p, String event, Object data) {
        if (PlayerListener.END_OF_MEDIA.equals(event) && p == player) { stopAudio(); repaint(); }
    }
}
