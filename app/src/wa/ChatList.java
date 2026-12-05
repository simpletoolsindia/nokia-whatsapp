package wa;

import java.util.Vector;
import javax.microedition.lcdui.Graphics;

/**
 * Home screen: teal header, CHATS / CALLS tabs, chat rows with avatars and unread badges, green new-chat button.
 * Keypad phones: Navi up/down picks a row, left/right switches tab, Fire opens, typing jumps to a name, green key calls.
 */
final class ChatList extends Screen {
    final int TABS_H, ROW_H, AX, AR, TX;  // tab bar, row height, avatar centre-x / radius, text x

    int tab;           // 0 chats, 1 calls
    private int focus = -1;
    private String jump = "";
    private long jumpAt;

    ChatList(WaMidlet m) {
        super(m);
        TABS_H = UI.c(UI.SMALL_BOLD.getHeight() + 10, 44);
        ROW_H = UI.c(Math.max(UI.BOLD.getHeight() + UI.TEXTF.getHeight() + 12, 44), 72);
        AX = UI.c(24, 40);
        AR = UI.c(ROW_H / 2 - 6, 25);
        TX = UI.c(48, 80);
        if (UI.KEYPAD) focus = 0;
    }

    int viewTop() { return UI.HEADER_H + TABS_H; }
    int contentHeight() { return rows() * ROW_H + 80; }
    private int rows() { return tab == 0 ? m.chats.size() : m.calls.size(); }

    void draw(Graphics g, int w, int h) {
        g.setColor(0xFFFFFF);
        g.fillRect(0, 0, w, h);
        int top = viewTop();
        g.setClip(0, top, w, h - top);
        if (tab == 0) drawChats(g, w, h, top); else drawCalls(g, w, h, top);
        g.setClip(0, 0, w, h);
        drawHeader(g, w);
        if (UI.KEYPAD) return;
        // floating new-chat button
        UI.circle(g, w - 44 + 1, h - 44 + 2, 28, 0xCCCCCC);
        UI.circle(g, w - 44, h - 44, 28, UI.GREEN_DARK);
        UI.drawIcon(g, "chat_w", w - 44, h - 44);
    }

    private void drawHeader(Graphics g, int w) {
        UI.header(g, w, UI.HEADER_H + TABS_H);
        g.setColor(0xFFFFFF);
        javax.microedition.lcdui.Font tf = UI.COMPACT ? UI.BOLD : UI.TITLE;
        g.setFont(tf);
        String status = m.status();
        int tx = UI.c(8, 16);
        if (status.length() > 0) {
            g.drawString("WhatsApp", tx, UI.c(3, 6), Graphics.LEFT | Graphics.TOP);
            g.setFont(UI.SMALL);
            g.setColor(UI.HEADER_SUB);
            g.drawString(UI.fit(status, UI.SMALL, w - 70), tx, UI.c(4, 8) + tf.getHeight(), Graphics.LEFT | Graphics.TOP);
        } else {
            g.drawString("WhatsApp", tx, (UI.HEADER_H - tf.getHeight()) / 2, Graphics.LEFT | Graphics.TOP);
        }
        if (jump.length() > 0 && System.currentTimeMillis() - jumpAt < 1500) {
            g.setFont(UI.SMALL_BOLD);
            g.setColor(UI.HEADER_SUB);
            g.drawString("> " + jump, w - 10, (UI.HEADER_H - UI.SMALL_BOLD.getHeight()) / 2, Graphics.RIGHT | Graphics.TOP);
        }
        if (!UI.KEYPAD) UI.dots(g, w - 20, UI.HEADER_H / 2, 0xFFFFFF);
        // tabs
        int ty = UI.HEADER_H, half = w / 2;
        g.setFont(UI.SMALL_BOLD);
        int unreadChats = 0, missed = m.missedCalls;
        synchronized (m.chats) {
            for (int i = 0; i < m.chats.size(); i++) if (((Chat) m.chats.elementAt(i)).unread > 0) unreadChats++;
        }
        tabLabel(g, "CHATS", half / 2, ty, tab == 0, unreadChats);
        tabLabel(g, "CALLS", half + half / 2, ty, tab == 1, missed);
        g.setColor(0xFFFFFF);
        g.fillRect(tab * half + 12, ty + TABS_H - 6, half - 24, 4); // indicator sits on teal, clear of the white list
    }

    private void tabLabel(Graphics g, String s, int cx, int ty, boolean on, int badge) {
        int tw = UI.SMALL_BOLD.stringWidth(s), bw = badge > 0 ? 24 : 0;
        int x = cx - (tw + bw) / 2;
        g.setColor(on ? 0xFFFFFF : UI.HEADER_SUB);
        g.drawString(s, x, ty + (TABS_H - UI.SMALL_BOLD.getHeight()) / 2, Graphics.LEFT | Graphics.TOP);
        if (badge > 0) {
            UI.circle(g, x + tw + 13, ty + TABS_H / 2, 9, on ? 0xFFFFFF : UI.HEADER_SUB);
            g.setColor(UI.TEAL);
            g.drawString(badge > 99 ? "99" : String.valueOf(badge), x + tw + 13, ty + TABS_H / 2 - UI.SMALL_BOLD.getHeight() / 2, Graphics.HCENTER | Graphics.TOP);
        }
    }

    private void drawChats(Graphics g, int w, int h, int top) {
        Vector list = m.chats;
        synchronized (list) {
            if (list.size() == 0) { empty(g, w, top, m.status().length() > 0 ? m.status() : UI.KEYPAD ? "No chats yet.\nOptions > Contacts to start one." : "No chats yet.\nTap the green button to pick a contact."); return; }
            for (int i = 0; i < list.size(); i++) {
                int y = top + i * ROW_H - scrollY;
                if (y + ROW_H < top || y > h) continue;
                Chat c = (Chat) list.elementAt(i);
                if (i == focus) { g.setColor(UI.focusBg()); g.fillRect(0, y, w, ROW_H); }
                UI.avatar(g, AX, y + ROW_H / 2, AR, c.name, c.group);
                int ny = y + UI.c(5, 12), ly = ny + UI.BOLD.getHeight() + UI.c(2, 14);
                String time = UI.listTime(c.ts);
                g.setFont(UI.SMALL);
                g.setColor(c.unread > 0 ? UI.GREEN_DARK : UI.GRAY);
                g.drawString(time, w - UI.c(8, 14), ny + 2, Graphics.RIGHT | Graphics.TOP);
                int tw = UI.SMALL.stringWidth(time);
                g.setFont(UI.BOLD);
                g.setColor(UI.TEXT);
                g.drawString(UI.fit(c.name, UI.BOLD, w - TX - tw - 24), TX, ny, Graphics.LEFT | Graphics.TOP);
                String last = c.last.replace('\n', ' ');
                int lx = TX;
                if (last.startsWith("You: ")) {
                    last = last.substring(5);
                    lx += UI.ticks(g, TX, ly + UI.TEXTF.getHeight() - 4, 2, UI.GRAY) + 4;
                }
                g.setFont(UI.TEXTF);
                g.setColor(UI.GRAY);
                g.drawString(UI.fit(last, UI.TEXTF, w - lx - (c.unread > 0 ? 40 : 12)), lx, ly, Graphics.LEFT | Graphics.TOP);
                if (c.unread > 0) {
                    int bcx = w - UI.c(18, 26), bcy = ly + UI.TEXTF.getHeight() / 2;
                    UI.circle(g, bcx, bcy, UI.c(9, 11), UI.GREEN);
                    g.setFont(UI.SMALL_BOLD);
                    g.setColor(0xFFFFFF);
                    g.drawString(c.unread > 99 ? "99" : String.valueOf(c.unread), bcx, bcy - UI.SMALL_BOLD.getHeight() / 2, Graphics.HCENTER | Graphics.TOP);
                }
                g.setColor(UI.LIGHT_GRAY);
                g.drawLine(TX, y + ROW_H - 1, w, y + ROW_H - 1);
            }
        }
    }

    private void drawCalls(Graphics g, int w, int h, int top) {
        Vector list = m.calls;
        synchronized (list) {
            if (list.size() == 0) { empty(g, w, top, UI.KEYPAD ? "No WhatsApp calls yet.\nIncoming calls show up here;\npress the green key to call back." : "No WhatsApp calls yet.\nIncoming calls show up here;\ntap the phone icon to call back."); return; }
            for (int i = 0; i < list.size(); i++) {
                int y = top + i * ROW_H - scrollY;
                if (y + ROW_H < top || y > h) continue;
                CallEntry c = (CallEntry) list.elementAt(i);
                if (i == focus) { g.setColor(UI.focusBg()); g.fillRect(0, y, w, ROW_H); }
                UI.avatar(g, AX, y + ROW_H / 2, AR, c.name, false);
                int ny = y + UI.c(5, 12), ly = ny + UI.BOLD.getHeight() + UI.c(2, 14);
                boolean missed = c.missed();
                g.setFont(UI.BOLD);
                g.setColor(missed ? UI.RED : UI.TEXT);
                g.drawString(UI.fit(c.name, UI.BOLD, w - TX - 60), TX, ny, Graphics.LEFT | Graphics.TOP);
                UI.callArrow(g, TX, ly + 4, true, missed ? UI.RED : UI.GREEN_DARK);
                g.setFont(UI.SMALL);
                g.setColor(UI.GRAY);
                String when = UI.listTime(c.ts);
                if (when.indexOf(':') < 0) when += ", " + UI.hm(c.ts);
                g.drawString((c.video ? "Video  " : "") + when + ("rejected".equals(c.state) ? "  (declined)" : ""), TX + 18, ly + 2, Graphics.LEFT | Graphics.TOP);
                if (c.phone.length() > 0) UI.drawIcon(g, "phone_g", w - UI.c(20, 32), y + ROW_H / 2);
                g.setColor(UI.LIGHT_GRAY);
                g.drawLine(TX, y + ROW_H - 1, w, y + ROW_H - 1);
            }
        }
    }

    private void empty(Graphics g, int w, int top, String text) {
        g.setFont(UI.TEXTF);
        g.setColor(UI.GRAY);
        Vector lines = UI.wrap(text, UI.TEXTF, w - 60);
        for (int i = 0; i < lines.size(); i++)
            g.drawString((String) lines.elementAt(i), w / 2, top + UI.c(20, 60) + i * (UI.TEXTF.getHeight() + 2), Graphics.HCENTER | Graphics.TOP);
    }

    // ------------------------------------------------------------------ input
    void tap(int x, int y) {
        int w = getWidth(), h = getHeight();
        if (y < UI.HEADER_H) { if (x > w - 50) openMenu(); return; }
        if (y < UI.HEADER_H + TABS_H) { setTab(x < w / 2 ? 0 : 1); return; }
        int dx = x - (w - 44), dy = y - (h - 44);
        if (dx * dx + dy * dy <= 32 * 32) { m.newChat(); return; }
        int i = (y - viewTop() + scrollY) / ROW_H;
        if (i < 0 || i >= rows()) return;
        focus = i;
        repaint();
        open(i, x > w - 64);
    }

    private void open(int i, boolean phoneIcon) {
        if (tab == 0) {
            Chat c;
            synchronized (m.chats) { if (i >= m.chats.size()) return; c = (Chat) m.chats.elementAt(i); }
            m.openChat(c);
        } else {
            CallEntry c;
            synchronized (m.calls) { if (i >= m.calls.size()) return; c = (CallEntry) m.calls.elementAt(i); }
            if (phoneIcon && c.phone.length() > 0) { if (!m.dial(c.phone)) toast("Can't start a call"); }
            else m.openChat(m.chat(c.from, c.name));
        }
    }

    void setTab(int t) {
        if (t == tab) return;
        tab = t;
        scrollY = 0;
        focus = UI.KEYPAD ? 0 : -1;
        if (t == 1 && m.missedCalls > 0) { m.missedCalls = 0; m.saveCalls(); }
        repaint();
    }

    boolean navigate(int dir) {
        if (dir == LEFT || dir == RIGHT) { setTab(dir == LEFT ? 0 : 1); return true; }
        int n = rows();
        if (n == 0) return false;
        focus = dir == UP ? Math.max(0, focus - 1) : Math.min(n - 1, focus + 1);
        reveal();
        return true;
    }

    private void reveal() {
        int y = focus * ROW_H, vh = viewBottom() - viewTop();
        if (y < scrollY) scrollY = y;
        if (y + ROW_H > scrollY + vh) scrollY = y + ROW_H - vh;
    }

    void fire() { if (focus >= 0) open(focus, false); }

    /** Green key: call back the focused call, or phone the focused chat's number. */
    void callKey() {
        if (focus < 0) return;
        String phone = "";
        if (tab == 1) { synchronized (m.calls) { if (focus < m.calls.size()) phone = ((CallEntry) m.calls.elementAt(focus)).phone; } }
        else { synchronized (m.chats) { if (focus < m.chats.size()) phone = ((Chat) m.chats.elementAt(focus)).phone(); } }
        if (phone.length() == 0) toast("No phone number for this one");
        else if (!m.dial(phone)) toast("Can't start a call");
    }

    /** Typing on the QWERTY keyboard jumps to the first chat whose name starts with what was typed. */
    boolean typed(int ch) {
        if (tab != 0 || ch < 32) return false;
        long t = System.currentTimeMillis();
        jump = (t - jumpAt < 1500 ? jump : "") + (char) ch;
        jumpAt = t;
        String q = jump.toLowerCase();
        synchronized (m.chats) {
            for (int i = 0; i < m.chats.size(); i++) {
                if (((Chat) m.chats.elementAt(i)).name.toLowerCase().startsWith(q)) { focus = i; reveal(); break; }
            }
        }
        new Thread(new Runnable() { public void run() { Util.sleep(1600); repaint(); } }).start();
        return true;
    }

    void back() { m.hide(); }

    void keysOn() { if (focus < 0) focus = 0; }

    String[] menuItems() {
        java.util.Vector v = new java.util.Vector();
        if (MsgPopup.count() > 0) v.addElement(ChatScreen.NEW_MSGS + " (" + MsgPopup.count() + ")");
        if (focus >= 0 && focus < rows()) v.addElement(tab == 0 ? "Open chat" : "Open");
        v.addElement("New chat");
        v.addElement("New chat by number");
        v.addElement(tab == 0 ? "Calls" : "Chats");
        v.addElement("Refresh");
        v.addElement("Settings");
        v.addElement("Run in background");
        v.addElement("Exit");
        String[] a = new String[v.size()];
        v.copyInto(a);
        return a;
    }

    void menuChosen(String s) {
        if (s.startsWith(ChatScreen.NEW_MSGS)) MsgPopup.popUp(m);
        else if (s.startsWith("Open")) fire();
        else if ("Calls".equals(s)) setTab(1);
        else if ("Chats".equals(s)) setTab(0);
        else if ("New chat".equals(s)) m.newChat();
        else if ("New chat by number".equals(s)) m.newChatByNumber();
        else if ("Refresh".equals(s)) m.refresh();
        else if ("Settings".equals(s)) m.showSettings();
        else if ("Run in background".equals(s)) m.hide();
        else if ("Exit".equals(s)) m.exit();
    }
}
