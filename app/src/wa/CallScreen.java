package wa;

import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Graphics;

/**
 * WhatsApp-style incoming call screen. WhatsApp call audio can't reach this phone, so the actions are:
 * Decline, Reply (decline + auto text), Call back (normal GSM call), and afterwards Message / Call back / Close.
 */
final class CallScreen extends Screen implements Runnable {
    private static CallScreen current;

    final String callId, from, name, phone;
    private final boolean video;
    private volatile boolean ringing;
    private String state = "ring";
    private final long started = System.currentTimeMillis();
    private Displayable back;
    private int focus = 2;

    static void event(WaMidlet m, String callId, String from, String name, boolean video, String state, String phone) {
        if ("ring".equals(state)) {
            if (current != null && current.callId.equals(callId)) return;
            if (current != null) current.ringing = false;
            current = new CallScreen(m, callId, from, name, video, phone);
            current.show();
        } else if (current != null && current.callId.equals(callId)) {
            current.ended(state);
        } else if ("missed".equals(state)) {
            m.notifyMessage("Missed WhatsApp call from " + name, true);
        }
    }

    private CallScreen(WaMidlet m, String callId, String from, String name, boolean video, String phone) {
        super(m);
        this.callId = callId;
        this.from = from;
        this.name = name;
        this.video = video;
        this.phone = phone;
    }

    private void show() {
        Displayable cur = m.display.getCurrent();
        back = cur == null || cur instanceof CallScreen ? m.home() : cur;
        m.display.setCurrent(this);
        ringing = true;
        if (m.st.getBool("snd", true)) Sound.startRing();
        new Thread(this).start();
    }

    /** Ring + vibrate for up to 45 s, or until the caller gives up / we act. */
    public void run() {
        while (ringing && System.currentTimeMillis() - started < 45000) {
            if (!isShown()) { m.display.setCurrent(this); try { m.resumeRequest(); } catch (Throwable e) { /* ignore */ } }
            if (m.st.getBool("vib", true)) m.display.vibrate(900);
            m.display.flashBacklight(1500);
            if (!Sound.ringing() && m.st.getBool("snd", true)) {
                WaMidlet.tone(79, 180); Util.sleep(220);
                WaMidlet.tone(83, 180); Util.sleep(220);
                WaMidlet.tone(79, 180);
            }
            for (int i = 0; i < 5 && ringing; i++) { repaint(); Util.sleep(400); }
        }
        Sound.stopRing();
        if (ringing) ended("missed");
    }

    private void ended(String st) {
        ringing = false;
        Sound.stopRing();
        state = st;
        focus = 1;
        repaint();
    }

    private boolean live() { return "ring".equals(state); }

    // ------------------------------------------------------------------ drawing
    private String[] labels() { return live() ? new String[] { "Decline", "Reply", "Call back" } : new String[] { "Close", "Message", "Call back" }; }

    void draw(Graphics g, int w, int h) {
        if (UI.COMPACT) { drawCompact(g, w, bottom()); return; }
        g.setColor(UI.TEAL);
        g.fillRect(0, 0, w, h);
        g.setColor(0x0A4A43);
        g.fillRect(0, h * 2 / 3, w, h - h * 2 / 3);
        UI.backArrow(g, 20, 26, 0xFFFFFF);
        g.setFont(UI.SMALL);
        g.setColor(UI.HEADER_SUB);
        g.drawString("WhatsApp " + (video ? "video" : "voice") + " call", w / 2, 18, Graphics.HCENTER | Graphics.TOP);
        g.setFont(UI.TITLE);
        g.setColor(0xFFFFFF);
        g.drawString(UI.fit(name, UI.TITLE, w - 30), w / 2, 46, Graphics.HCENTER | Graphics.TOP);
        g.setFont(UI.TEXTF);
        g.setColor(UI.HEADER_SUB);
        String sub;
        if (live()) {
            int dots = (int) ((System.currentTimeMillis() / 400) % 4);
            sub = "Ringing" + "...".substring(0, dots);
        } else sub = "missed".equals(state) ? "Missed call  " + UI.hm(started / 1000)
                : "rejected".equals(state) ? "Declined" : "accepted".equals(state) ? "Answered on another device" : "Call ended";
        g.drawString(sub, w / 2, 50 + UI.TITLE.getHeight(), Graphics.HCENTER | Graphics.TOP);
        if (phone.length() > 0) g.drawString("+" + phone, w / 2, 54 + UI.TITLE.getHeight() + UI.TEXTF.getHeight(), Graphics.HCENTER | Graphics.TOP);

        int ar = Math.min(70, w / 4), ay = h * 2 / 3 - ar - 40;
        if (live()) { // pulsing ring
            int p = (int) ((System.currentTimeMillis() / 100) % 16);
            g.setColor(UI.TEAL_LIGHT);
            g.drawArc(w / 2 - ar - p, ay - ar - p, (ar + p) * 2, (ar + p) * 2, 0, 360);
        }
        UI.avatar(g, w / 2, ay, ar, name, false);

        if (live()) {
            g.setFont(UI.SMALL);
            g.setColor(UI.HEADER_SUB);
            g.drawString("This phone can't answer WhatsApp calls", w / 2, h * 2 / 3 + 12, Graphics.HCENTER | Graphics.TOP);
        }
        String[] l = labels();
        int by = h - 86;
        for (int i = 0; i < 3; i++) {
            int cx = w * (2 * i + 1) / 6;
            if (i == focus) UI.circle(g, cx, by, 37, 0x2A6F66);
            int col = i == 0 ? (live() ? UI.RED : 0x546E7A) : i == 1 ? 0xFFFFFF : UI.GREEN;
            if (i == 2 && phone.length() == 0) col = 0x546E7A;
            UI.circle(g, cx, by, 31, col);
            if (i == 0) { if (live()) UI.drawIcon(g, "hangup_big", cx, by); else UI.cross(g, cx, by, 0xFFFFFF); }
            else if (i == 1) UI.drawIcon(g, "chat_big", cx, by);
            else UI.drawIcon(g, "phone_big", cx, by);
            g.setFont(UI.SMALL);
            g.setColor(0xFFFFFF);
            g.drawString(l[i], cx, by + 38, Graphics.HCENTER | Graphics.TOP);
        }
    }

    private String subLine() {
        if (live()) return "Ringing" + "...".substring(0, (int) ((System.currentTimeMillis() / 400) % 4));
        return "missed".equals(state) ? "Missed call  " + UI.hm(started / 1000)
            : "rejected".equals(state) ? "Declined" : "accepted".equals(state) ? "Answered on another device" : "Call ended";
    }

    /** E72 (320x240): avatar left, caller details right, three round actions above the softkeys. */
    private void drawCompact(Graphics g, int w, int h) {
        g.setColor(UI.TEAL);
        g.fillRect(0, 0, w, h);
        int split = h * 55 / 100;
        g.setColor(0x0A4A43);
        g.fillRect(0, split, w, h - split);
        int ar = Math.min(36, split / 2 - 12), ax = 14 + ar, ay = split / 2;
        if (live()) {
            int p = (int) ((System.currentTimeMillis() / 100) % 10);
            g.setColor(UI.TEAL_LIGHT);
            g.drawArc(ax - ar - p, ay - ar - p, (ar + p) * 2, (ar + p) * 2, 0, 360);
        }
        UI.avatar(g, ax, ay, ar, name, false);
        int tx = ax + ar + 18, tw = w - tx - 6, y = Math.max(4, ay - (UI.SMALL.getHeight() * 2 + UI.BOLD.getHeight() + UI.TEXTF.getHeight()) / 2);
        g.setFont(UI.SMALL);
        g.setColor(UI.HEADER_SUB);
        g.drawString("WhatsApp " + (video ? "video" : "voice") + " call", tx, y, Graphics.LEFT | Graphics.TOP);
        y += UI.SMALL.getHeight() + 1;
        g.setFont(UI.BOLD);
        g.setColor(0xFFFFFF);
        g.drawString(UI.fit(name, UI.BOLD, tw), tx, y, Graphics.LEFT | Graphics.TOP);
        y += UI.BOLD.getHeight() + 1;
        g.setFont(UI.TEXTF);
        g.setColor(UI.HEADER_SUB);
        g.drawString(UI.fit(subLine(), UI.TEXTF, tw), tx, y, Graphics.LEFT | Graphics.TOP);
        y += UI.TEXTF.getHeight() + 1;
        if (phone.length() > 0) { g.setFont(UI.SMALL); g.drawString("+" + phone, tx, y, Graphics.LEFT | Graphics.TOP); }
        if (live()) {
            g.setFont(UI.SMALL);
            g.setColor(UI.HEADER_SUB);
            g.drawString("Can't answer here - green key: call back", w / 2, split + 3, Graphics.HCENTER | Graphics.TOP);
        }
        String[] l = labels();
        int r = 20, by = h - UI.SMALL.getHeight() - 6 - r;
        for (int i = 0; i < 3; i++) {
            int cx = w * (2 * i + 1) / 6;
            if (i == focus) UI.circle(g, cx, by, r + 5, 0x2A6F66);
            int col = i == 0 ? (live() ? UI.RED : 0x546E7A) : i == 1 ? 0xFFFFFF : UI.GREEN;
            if (i == 2 && phone.length() == 0) col = 0x546E7A;
            UI.circle(g, cx, by, r, col);
            if (i == 0) { if (live()) UI.drawIcon(g, "hangup_big", cx, by); else UI.cross(g, cx, by, 0xFFFFFF); }
            else if (i == 1) UI.drawIcon(g, "chat_big", cx, by);
            else UI.drawIcon(g, "phone_big", cx, by);
            g.setFont(UI.SMALL);
            g.setColor(0xFFFFFF);
            g.drawString(l[i], cx, by + r + 2, Graphics.HCENTER | Graphics.TOP);
        }
    }

    boolean busy() { return true; }

    void callKey() { callBack(); }

    // ------------------------------------------------------------------ actions
    void tap(int x, int y) {
        int w = getWidth(), h = getHeight();
        if (y < 50 && x < 50) { back(); return; }
        if (y > h - 130) act(x * 3 / w);
    }

    boolean navigate(int dir) {
        if (dir == LEFT) focus = Math.max(0, focus - 1);
        else if (dir == RIGHT) focus = Math.min(2, focus + 1);
        return true;
    }

    void fire() { act(focus); }

    String[] menuItems() { return labels(); }

    void menuChosen(String s) {
        String[] l = labels();
        for (int i = 0; i < l.length; i++) if (l[i].equals(s)) act(i);
    }

    private void act(int i) {
        if (live()) {
            if (i == 0) reject(false);
            else if (i == 1) reject(true);
            else callBack();
        } else {
            if (i == 0) back();
            else if (i == 1) { close(); m.openChat(m.chat(from, name)); }
            else callBack();
        }
    }

    private void callBack() {
        if (phone.length() == 0) { toast("Number unknown - send a message instead"); return; }
        if (live()) reject(false);
        close();
        if (!m.dial(phone)) toast("Can't start a call");
    }

    private void reject(final boolean withText) {
        ringing = false;
        final String q = "/v1/reject?call=" + Util.url(callId) + "&from=" + Util.url(from) + (withText ? "&m=1" : "");
        new Thread(new Runnable() {
            public void run() {
                try { m.api.post(q, null); } catch (Exception e) { toast("Couldn't decline: offline"); }
            }
        }).start();
        ended("rejected");
        m.logCall(callId, from, name, phone, video, "rejected");
        if (withText) toast("Declined and sent your auto-reply");
    }

    private void close() {
        ringing = false;
        Sound.stopRing();
        if (current == this) current = null;
    }

    void back() {
        close();
        m.display.setCurrent(back == null ? m.home() : back);
    }
}
