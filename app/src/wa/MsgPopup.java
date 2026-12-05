package wa;

import java.util.Timer;
import java.util.TimerTask;
import java.util.Vector;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;

/**
 * SMS-style "new message" popup: comes up over other apps when WhatsApp is in the background, shows the whole
 * message, counts unread ones ("3 new messages", ◀ 2 of 3 ▶), and lets you Reply without opening the app, Open the
 * chat, or Mark read. Close keeps them unread (like Exit on an SMS note) and returns to what you were doing.
 * Optional reminders re-alert while messages stay unread.
 * Keypad phones (E72): Fire = Reply (or just start typing), Navi left/right = previous/next, Options = Open / Mark
 * read / Mark all read, right softkey = Close, green key = phone the sender.
 */
final class MsgPopup extends Screen implements CommandListener {
    static final int MAX = 30, MAX_REMINDERS = 3;
    /** Sender row and footer heights: touch layout has big buttons; keypad uses softkeys and a "2 of 3" line. */
    private final int SENDER_H = UI.c(UI.BOLD.getHeight() + UI.SMALL.getHeight() + 12, 74);
    private int footH() { return UI.KEYPAD ? UI.SMALL_BOLD.getHeight() + 10 : 128; }

    private static final class Note {
        Chat chat;
        String id, author, text;
        long ts;
    }

    private static final Vector notes = new Vector();
    private static MsgPopup inst;
    private static final Timer timer = new Timer();
    private static TimerTask reminder;
    private static int reminded;

    private int cur;
    private boolean wasHidden;
    private Displayable back;
    private TextBox replyBox;
    private Note replyTo;
    private String draft = "";
    private Vector lines;
    private Note linesFor;
    private int linesW;
    private final Command cSend = new Command("Send", Command.OK, 1);
    private final Command cCancel = new Command("Cancel", Command.BACK, 2);

    private MsgPopup(WaMidlet m) { super(m); }

    private static MsgPopup get(WaMidlet m) { if (inst == null) inst = new MsgPopup(m); return inst; }

    // ------------------------------------------------------------------ queue (called from the poll thread)

    /** An incoming message nobody is looking at. */
    static void add(WaMidlet m, Chat c, Msg x) {
        Note n = new Note();
        n.chat = c;
        n.id = x.id;
        n.author = c.group ? x.author : "";
        n.text = x.text == null ? "" : x.text;
        n.ts = x.ts;
        synchronized (notes) {
            for (int i = 0; i < notes.size(); i++) if (((Note) notes.elementAt(i)).id.equals(n.id) && n.id.length() > 0) return;
            notes.addElement(n);
            while (notes.size() > MAX) notes.removeElementAt(0);
        }
        MsgPopup p = get(m);
        if (p.replyBox == null) p.cur = count() - 1; // jump to the newest unless a reply is being typed
        p.repaint();
    }

    static int count() { synchronized (notes) { return notes.size(); } }

    /** The chat was opened or read elsewhere: its notes are done. */
    static void clearChat(WaMidlet m, Chat c) {
        synchronized (notes) {
            for (int i = notes.size() - 1; i >= 0; i--) if (((Note) notes.elementAt(i)).chat == c) notes.removeElementAt(i);
        }
        if (inst != null) { inst.cur = Math.max(0, Math.min(inst.cur, count() - 1)); inst.repaint(); }
        if (count() == 0) { cancelReminder(); if (inst != null && inst.isShown()) inst.close(); }
        m.updateNotification();
    }

    /** One line for the status-area notification: "Name: text" or "3 new messages from 2 chats". */
    static String summary() {
        synchronized (notes) {
            int n = notes.size();
            if (n == 0) return null;
            Note last = (Note) notes.lastElement();
            if (n == 1) return who(last) + ": " + Util.clip(last.text.replace('\n', ' '), 60);
            Vector chats = new Vector();
            for (int i = 0; i < n; i++) { Chat c = ((Note) notes.elementAt(i)).chat; if (!chats.contains(c)) chats.addElement(c); }
            return n + " new messages" + (chats.size() > 1 ? " from " + chats.size() + " chats" : " from " + last.chat.name);
        }
    }

    private static String who(Note n) { return n.author.length() > 0 ? n.author + " @ " + n.chat.name : n.chat.name; }

    // ------------------------------------------------------------------ showing

    /** Bring the popup up (over other apps if we're in the background). */
    static void popUp(WaMidlet m) {
        if (count() == 0) return;
        MsgPopup p = get(m);
        if (p.replyBox != null && p.replyBox.isShown()) return; // don't yank the user out of typing
        if (!p.isShown()) {
            Displayable c = m.display.getCurrent();
            p.wasHidden = c == null || !c.isShown();
            p.back = c != null && c != p && !(c instanceof CallScreen) ? c : null;
            m.display.setCurrent(p);
        }
        try { m.resumeRequest(); } catch (Throwable e) { /* ignore */ }
        p.repaint();
    }

    static boolean showing() { return inst != null && (inst.isShown() || (inst.replyBox != null && inst.replyBox.isShown())); }

    private void close() {
        replyBox = null;
        Displayable to = back != null ? back : m.home();
        back = null;
        if (wasHidden) { m.display.setCurrent(to); m.hide(); }
        else m.display.setCurrent(to);
    }

    // ------------------------------------------------------------------ reminders

    static void scheduleReminder(final WaMidlet m, boolean fresh) {
        int mins = m.st.getInt("remind", 0);
        cancelReminder();
        if (fresh) reminded = 0;
        if (mins <= 0 || reminded >= MAX_REMINDERS || count() == 0) return;
        reminder = new TimerTask() {
            public void run() {
                if (count() == 0) return;
                reminded++;
                m.remind();
                scheduleReminder(m, false);
            }
        };
        timer.schedule(reminder, mins * 60000L);
    }

    static void cancelReminder() { if (reminder != null) reminder.cancel(); reminder = null; }

    // ------------------------------------------------------------------ drawing

    private Note note() {
        synchronized (notes) {
            if (notes.size() == 0) return null;
            cur = Math.max(0, Math.min(cur, notes.size() - 1));
            return (Note) notes.elementAt(cur);
        }
    }

    int viewTop() { return UI.HEADER_H + SENDER_H; }
    int viewBottom() { return bottom() - footH(); }
    int contentHeight() { return lines == null ? 0 : lines.size() * UI.TEXTF.getHeight() + 28; }

    void draw(Graphics g, int w, int h) {
        Note n = note();
        int total = count();
        g.setColor(UI.CHAT_BG);
        g.fillRect(0, 0, w, h);
        // header
        UI.header(g, w, UI.HEADER_H);
        g.setFont(UI.BOLD);
        g.setColor(0xFFFFFF);
        int hx = UI.c(8, 16), hy = UI.c(4, 7);
        g.drawString("WhatsApp", hx, hy, Graphics.LEFT | Graphics.TOP);
        g.setFont(UI.SMALL);
        g.setColor(UI.HEADER_SUB);
        g.drawString(total == 1 ? "1 new message" : total + " new messages", hx, hy + 2 + UI.BOLD.getHeight(), Graphics.LEFT | Graphics.TOP);
        if (!UI.KEYPAD) UI.cross(g, w - 24, UI.HEADER_H / 2, 0xFFFFFF);
        if (n == null) return;

        // sender
        int sy = UI.HEADER_H + UI.c(4, 10), ar = UI.c(SENDER_H / 2 - 5, 26), ax = UI.c(8 + ar, 40), nx = UI.c(ax + ar + 10, 78);
        UI.avatar(g, ax, sy + UI.c(SENDER_H / 2 - 4, 26), ar, n.author.length() > 0 ? n.author : n.chat.name, n.chat.group && n.author.length() == 0);
        g.setFont(UI.BOLD);
        g.setColor(UI.TEXT);
        String time = UI.hm(n.ts);
        int tw = UI.SMALL.stringWidth(time) + 16;
        g.drawString(UI.fit(n.author.length() > 0 ? n.author : n.chat.name, UI.BOLD, w - nx - tw), nx, sy + UI.c(2, 6), Graphics.LEFT | Graphics.TOP);
        g.setFont(UI.SMALL);
        g.setColor(UI.GRAY);
        g.drawString(time, w - 12, sy + 8, Graphics.RIGHT | Graphics.TOP);
        String sub = n.author.length() > 0 ? "in " + n.chat.name : n.chat.phone().length() > 0 ? "+" + n.chat.phone() : "";
        g.drawString(UI.fit(sub, UI.SMALL, w - nx - 12), nx, sy + UI.c(4, 10) + UI.BOLD.getHeight(), Graphics.LEFT | Graphics.TOP);

        // message bubble (scrolls when long)
        int top = viewTop(), bottom = viewBottom();
        if (linesFor != n || linesW != w) { lines = UI.wrap(n.text, UI.TEXTF, w - 56); linesFor = n; linesW = w; clampScroll(); }
        int lh = UI.TEXTF.getHeight();
        int bh = Math.min(contentHeight(), bottom - top - 8);
        g.setColor(UI.SHADOW);
        g.fillRoundRect(12, top + 1, w - 24, bh, 14, 14);
        g.setColor(0xFFFFFF);
        g.fillRoundRect(12, top, w - 24, bh, 14, 14);
        g.setClip(12, top + 6, w - 24, bh - 12);
        g.setFont(UI.TEXTF);
        g.setColor(UI.TEXT);
        for (int i = 0; i < lines.size(); i++) {
            int ly = top + 14 + i * lh - scrollY;
            if (ly + lh < top || ly > bottom) continue;
            g.drawString((String) lines.elementAt(i), 28, ly, Graphics.LEFT | Graphics.TOP);
        }
        g.setClip(0, 0, w, h);
        if (maxScroll() > 0) { // scroll hint
            g.setFont(UI.SMALL);
            g.setColor(UI.GRAY);
            g.drawString(scrollY < maxScroll() ? "more v" : "", w - 22, top + bh - 4, Graphics.RIGHT | Graphics.BOTTOM);
        }

        if (UI.KEYPAD) { // footer: "< 2 of 3 >  Fire: open  Type: reply"
            int fy = viewBottom() + 4;
            g.setFont(UI.SMALL_BOLD);
            g.setColor(UI.GRAY);
            if (total > 1) g.drawString((cur > 0 ? "< " : "  ") + (cur + 1) + " of " + total + (cur < total - 1 ? " >" : "  "), 10, fy, Graphics.LEFT | Graphics.TOP);
            g.setColor(UI.TEAL);
            g.drawString("Fire: open   Type: reply", w - 10, fy, Graphics.RIGHT | Graphics.TOP);
            return;
        }
        // footer: ◀ 2 of 3 ▶, then Reply / Open / Mark read
        int fy = h - footH();
        if (total > 1) {
            g.setFont(UI.SMALL_BOLD);
            g.setColor(UI.GRAY);
            g.drawString((cur + 1) + " of " + total, w / 2, fy + 12, Graphics.HCENTER | Graphics.TOP);
            arrow(g, 40, fy + 20, true, cur > 0);
            arrow(g, w - 40, fy + 20, false, cur < total - 1);
        }
        String[] b = buttons();
        int bw = (w - 16) / 3, by = h - 70;
        for (int i = 0; i < 3; i++) {
            int bx = 8 + i * bw;
            g.setColor(i == 0 ? UI.GREEN_DARK : 0xFFFFFF);
            g.fillRoundRect(bx + 4, by, bw - 8, 56, 28, 28);
            g.setFont(UI.BOLD);
            g.setColor(i == 0 ? 0xFFFFFF : UI.TEAL);
            g.drawString(b[i], bx + bw / 2, by + (56 - UI.BOLD.getHeight()) / 2, Graphics.HCENTER | Graphics.TOP);
        }
    }

    private static void arrow(Graphics g, int cx, int cy, boolean left, boolean on) {
        UI.circle(g, cx, cy, 18, on ? 0xFFFFFF : UI.CHAT_BG);
        int d = left ? -1 : 1;
        g.setColor(on ? UI.TEAL : UI.SHADOW);
        UI.line2(g, cx - 3 * d, cy - 7, cx + 4 * d, cy);
        UI.line2(g, cx + 4 * d, cy, cx - 3 * d, cy + 7);
    }

    private static String[] buttons() { return new String[] { "Reply", "Open", "Mark read" }; }

    // ------------------------------------------------------------------ input

    void tap(int x, int y) {
        int w = getWidth(), h = getHeight();
        if (y < UI.HEADER_H) { if (x > w - 60) close(); return; }
        if (y >= h - 76) { act(Math.min(2, Math.max(0, (x - 8) * 3 / (w - 16)))); return; }
        if (y >= h - footH() && y < h - 76) {
            if (x < w / 3) step(-1); else if (x > w * 2 / 3) step(1);
        }
    }

    boolean navigate(int dir) {
        if (dir == LEFT) { step(-1); return true; }
        if (dir == RIGHT) { step(1); return true; }
        return false;
    }

    private void step(int d) {
        int n = count();
        int to = Math.max(0, Math.min(n - 1, cur + d));
        if (to != cur) { cur = to; scrollY = 0; repaint(); }
    }

    /** Fire = open the chat (like "Show" on an SMS); typing or Enter starts a reply. */
    void fire() { act(1); }
    boolean busy() { return true; }
    void back() { close(); }
    String leftLabel() { return "Options"; }
    String rightLabel() { return "Close"; }

    /** QWERTY: typing a letter starts the reply with it, like answering an SMS. */
    boolean typed(int ch) {
        Note n = note();
        if (n == null || ch < 32) return false;
        if (replyTo != n) draft = "";
        replyTo = n;
        draft += (char) ch;
        reply(n);
        return true;
    }

    void callKey() {
        Note n = note();
        if (n == null) return;
        String ph = n.chat.phone();
        if (ph.length() == 0) toast("No phone number - type to reply");
        else if (!m.dial(ph)) toast("Can't start a call");
    }

    String[] menuItems() { return new String[] { "Open chat", "Reply", "Mark as read", "Mark all read", "Close" }; }

    void menuChosen(String s) {
        if ("Reply".equals(s)) act(0);
        else if ("Open chat".equals(s)) act(1);
        else if ("Mark as read".equals(s)) act(2);
        else if ("Mark all read".equals(s)) markAllRead();
        else if ("Close".equals(s)) close();
    }

    private void act(int i) {
        Note n = note();
        if (n == null) { close(); return; }
        if (i == 0) reply(n);
        else if (i == 1) { back = null; wasHidden = false; replyBox = null; m.openChat(n.chat); }
        else markRead(n.chat);
    }

    private void markRead(final Chat c) {
        c.unread = 0;
        new Thread(new Runnable() {
            public void run() { try { m.api.post("/v1/read?chat=" + Util.url(c.id), null); } catch (Exception e) { /* not important */ } }
        }).start();
        m.refreshList();
        clearChat(m, c); // closes the popup when nothing is left
        if (count() > 0) toast("Marked as read");
    }

    private void markAllRead() {
        Vector chats = new Vector();
        synchronized (notes) {
            for (int i = 0; i < notes.size(); i++) { Chat c = ((Note) notes.elementAt(i)).chat; if (!chats.contains(c)) chats.addElement(c); }
        }
        for (int i = 0; i < chats.size(); i++) markRead((Chat) chats.elementAt(i));
    }

    // ------------------------------------------------------------------ quick reply

    private void reply(Note n) {
        if (replyTo != n) draft = "";
        replyTo = n;
        replyBox = new TextBox("Reply to " + Util.clip(n.chat.name, 24), draft, 2000, TextField.ANY);
        replyBox.addCommand(cSend);
        replyBox.addCommand(cCancel);
        replyBox.setCommandListener(this);
        m.display.setCurrent(replyBox);
    }

    public void commandAction(Command c, Displayable d) {
        final String text = replyBox == null ? "" : replyBox.getString();
        final Note n = replyTo;
        replyBox = null;
        m.display.setCurrent(this);
        if (c != cSend || n == null) { draft = text; repaint(); return; }
        if (text.trim().length() == 0) { toast("Nothing to send"); return; }
        draft = "";
        toast("Sending...");
        new Thread(new Runnable() {
            public void run() {
                Api.Resp r = null;
                try { r = m.api.post("/v1/send?chat=" + Util.url(n.chat.id) + "&rid=" + m.rid(), Util.utf8(text)); }
                catch (Exception e) { /* reported below */ }
                if (r != null && r.ok()) {
                    n.chat.last = "You: " + text;
                    markRead(n.chat); // replying reads the chat, like SMS
                    if (count() > 0) toast("Sent"); // otherwise markRead closed the popup
                } else {
                    draft = text; // keep it for another try
                    toast(r != null ? "Not sent: " + r.error() + " - tap Reply to retry" : "Not sent - no connection. Tap Reply to retry");
                }
            }
        }).start();
    }
}
