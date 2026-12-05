package wa;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.microedition.lcdui.Graphics;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.PlayerListener;
import javax.microedition.media.control.VideoControl;

/**
 * Plays a chat video inside the app: downloads the phone-sized 3GP the bridge makes (176x144, showing %), then plays it
 * with MMAPI on this canvas. Fire / tap = pause or play, Back = close, Options = play again / phone's player / save.
 * If the phone can't play it here, the phone's own player (browser download) is opened instead, as before.
 */
final class VideoScreen extends Screen implements PlayerListener {
    private static final int MAX_BYTES = 6 * 1024 * 1024;

    private final ChatScreen chatScreen;
    private final Chat chat;
    private final Msg x;
    private volatile Player player;
    private VideoControl vc;
    private volatile boolean closed, ended, paused;
    private volatile String status = "Getting the video ready...";
    private volatile int pct = -1;
    private int vx, vy, vw, vh;

    VideoScreen(WaMidlet m, ChatScreen chatScreen, Chat chat, Msg x) {
        super(m);
        this.chatScreen = chatScreen;
        this.chat = chat;
        this.x = x;
    }

    private String pq() { return "/v1/media?chat=" + Util.url(chat.id) + "&id=" + Util.url(x.id) + "&k=vid"; }

    void start() {
        m.display.setCurrent(this);
        new Thread(new Runnable() { public void run() { load(); } }).start();
        new Thread(new Runnable() { // progress / position ticker
            public void run() { while (!closed) { repaint(); Util.sleep(player != null && !paused ? 500 : 250); } }
        }).start();
    }

    private void load() {
        byte[] b;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
            m.api.download(pq(), out, new Api.Progress() {
                public void progress(long done, long total) {
                    if (closed) throw new RuntimeException("closed");
                    if (done > MAX_BYTES || total > MAX_BYTES) throw new RuntimeException("too big");
                    pct = total > 0 ? (int) (done * 100 / total) : -1;
                    status = "Downloading video " + (total > 0 ? pct + "%" : done / 1024 + " KB");
                }
            });
            b = out.toByteArray();
        } catch (Throwable e) {
            if (closed) return;
            if ("too big".equals(e.getMessage())) { external("Long video - opening the phone's player..."); return; }
            status = "Couldn't download the video. Options > Try again";
            return;
        }
        if (closed) return;
        if (b.length < 200) { status = "Video not available"; return; }
        status = "Starting...";
        try {
            Player p = Manager.createPlayer(new ByteArrayInputStream(b), "video/3gpp");
            p.addPlayerListener(this);
            p.realize();
            VideoControl c = (VideoControl) p.getControl("VideoControl");
            if (c == null) throw new IllegalStateException("no video control");
            c.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, this);
            vc = c;
            place();
            c.setVisible(true);
            p.prefetch();
            if (closed) { p.close(); return; }
            player = p;
            p.start();
            status = "";
        } catch (Throwable e) {
            if (!closed) external("This phone can't play it here - opening the phone's player...");
        }
    }

    /** Hand the video to the phone (browser download -> RealPlayer), like older versions did. */
    private void external(String why) {
        status = why;
        repaint();
        if (!m.openUrl(m.api.signedLink(pq()))) status = "Can't open the phone's player";
    }

    /** Fit the picture between the header and the progress bar, keeping its shape. */
    private void place() {
        if (vc == null) return;
        int w = getWidth(), top = UI.HEADER_H, avail = viewBottom() - top;
        int sw = 176, sh = 144;
        try { if (vc.getSourceWidth() > 0) { sw = vc.getSourceWidth(); sh = vc.getSourceHeight(); } } catch (Throwable e) { /* keep defaults */ }
        int dw = w, dh = sh * w / sw;
        if (dh > avail) { dh = avail; dw = sw * avail / sh; }
        vw = dw; vh = dh; vx = (w - dw) / 2; vy = top + (avail - dh) / 2;
        try { vc.setDisplayLocation(vx, vy); vc.setDisplaySize(dw, dh); } catch (Throwable e) { /* some phones only play at source size */ }
    }

    int viewBottom() { return bottom() - UI.SMALL.getHeight() - 10; }

    void draw(Graphics g, int w, int h) {
        g.setColor(0x000000);
        g.fillRect(0, 0, w, h);
        UI.header(g, w, UI.HEADER_H);
        int tx = UI.KEYPAD ? 10 : 44;
        if (!UI.KEYPAD) UI.backArrow(g, 18, UI.HEADER_H / 2, 0xFFFFFF);
        g.setFont(UI.BOLD);
        g.setColor(0xFFFFFF);
        g.drawString(UI.fit(chat.name, UI.BOLD, w - tx - 10), tx, UI.c(4, 7), Graphics.LEFT | Graphics.TOP);
        g.setFont(UI.SMALL);
        g.setColor(UI.HEADER_SUB);
        String cap = x.caption();
        g.drawString(UI.fit(cap.length() > 0 ? cap : "Video", UI.SMALL, w - tx - 10), tx, UI.c(4, 7) + 2 + UI.BOLD.getHeight(), Graphics.LEFT | Graphics.TOP);
        int mid = UI.HEADER_H + (viewBottom() - UI.HEADER_H) / 2;
        if (status.length() > 0) {
            g.setFont(UI.TEXTF);
            g.setColor(0xFFFFFF);
            java.util.Vector ls = UI.wrap(status, UI.TEXTF, w - 30);
            int lh = UI.TEXTF.getHeight(), y = mid - ls.size() * lh / 2;
            for (int i = 0; i < ls.size(); i++) g.drawString((String) ls.elementAt(i), w / 2, y + i * lh, Graphics.HCENTER | Graphics.TOP);
            if (pct >= 0) { // download bar
                int bw = w * 2 / 3, bx = (w - bw) / 2, by = y + ls.size() * lh + 8;
                g.setColor(0x37474F);
                g.fillRect(bx, by, bw, 4);
                g.setColor(UI.GREEN_DARK);
                g.fillRect(bx, by, bw * pct / 100, 4);
            }
        } else if (paused || ended) {
            UI.circle(g, w / 2, mid, 26, 0x546E7A);
            UI.play(g, w / 2 + 3, mid, 0xFFFFFF);
        }
        // position line
        Player p = player;
        long pos = 0, dur = 0;
        if (p != null) try { pos = p.getMediaTime() / 1000; dur = p.getDuration() / 1000; } catch (Throwable e) { /* ignore */ }
        int by = viewBottom() + 4, lx = 8, rx = w - 8;
        g.setFont(UI.SMALL);
        g.setColor(0xFFFFFF);
        String hint = ended ? "Fire: play again" : paused ? "Paused - Fire: play" : p != null ? "Fire: pause" : "";
        if (!UI.KEYPAD && hint.startsWith("Fire")) hint = "Tap: " + hint.substring(6);
        g.drawString(UI.dur(pos) + (dur > 0 ? " / " + UI.dur(dur) : ""), lx, by, Graphics.LEFT | Graphics.TOP);
        g.drawString(hint, rx, by, Graphics.RIGHT | Graphics.TOP);
        if (dur > 0) {
            g.setColor(0x37474F);
            g.fillRect(lx, by - 4, rx - lx, 2);
            g.setColor(UI.GREEN_DARK);
            g.fillRect(lx, by - 4, (int) ((rx - lx) * Math.min(pos, dur) / dur), 2);
        }
    }

    void fire() {
        Player p = player;
        if (p == null) { if (status.startsWith("Couldn't")) retry(); return; }
        try {
            if (ended) { p.setMediaTime(0); p.start(); ended = false; paused = false; }
            else if (paused) { p.start(); paused = false; }
            else { p.stop(); paused = true; }
        } catch (Throwable e) { /* ignore */ }
        repaint();
    }

    void tap(int px, int py) {
        if (py < UI.HEADER_H && px < 50) back();
        else fire();
    }

    private void retry() {
        status = "Getting the video ready...";
        pct = -1;
        new Thread(new Runnable() { public void run() { load(); } }).start();
    }

    boolean busy() { return true; }

    String rightLabel() { return "Close"; }

    String[] menuItems() {
        return player == null && status.startsWith("Couldn't")
            ? new String[] { "Try again", "Open in phone's player", ChatScreen.SAVE_CARD, ChatScreen.SAVE_PHONE, "Close" }
            : new String[] { paused || ended ? "Play" : "Pause", "Play from start", "Open in phone's player", ChatScreen.SAVE_CARD, ChatScreen.SAVE_PHONE, "Close" };
    }

    void menuChosen(String s) {
        Player p = player;
        if ("Play".equals(s) || "Pause".equals(s)) fire();
        else if ("Play from start".equals(s) && p != null) { try { p.stop(); p.setMediaTime(0); p.start(); ended = false; paused = false; } catch (Throwable e) { /* ignore */ } }
        else if ("Try again".equals(s)) retry();
        else if ("Open in phone's player".equals(s)) { stop(); external("Opening the phone's player..."); }
        else if (ChatScreen.SAVE_CARD.equals(s)) Saver.save(m, chat.id, x, saver, Saver.CARD);
        else if (ChatScreen.SAVE_PHONE.equals(s)) Saver.save(m, chat.id, x, saver, Saver.PHONE);
        else if ("Close".equals(s)) back();
    }

    private final Saver.Listener saver = new Saver.Listener() {
        public void saveUpdate(String text, boolean important) { if (important && text.length() > 0) toast(text); else repaint(); }
    };

    private void stop() {
        Player p = player;
        player = null;
        vc = null;
        try { if (p != null) p.close(); } catch (Throwable e) { /* ignore */ }
    }

    void back() {
        closed = true;
        stop();
        m.display.setCurrent(chatScreen);
    }

    protected void hideNotify() { // phone call, popup, or another app: pause rather than play into the void
        Player p = player;
        if (p != null && !paused && !ended) { try { p.stop(); paused = true; } catch (Throwable e) { /* ignore */ } }
    }

    protected void sizeChanged(int w, int h) { super.sizeChanged(w, h); place(); }

    public void playerUpdate(Player p, String event, Object data) {
        if (PlayerListener.END_OF_MEDIA.equals(event)) { ended = true; paused = false; }
        else if (PlayerListener.ERROR.equals(event) && !closed) { stop(); external("Playback failed - opening the phone's player..."); }
        repaint();
    }
}
