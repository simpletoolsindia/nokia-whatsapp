package wa;

import java.util.Vector;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;

/** WhatsApp's "Select contact": search, "New chat by number", then contacts A→Z. Tap one to open the chat. */
final class ContactsScreen extends Screen implements CommandListener {
    static final int ROW_H = 64;

    private Vector shown = new Vector();
    private String query = "";
    private int focus = -1;
    private TextBox searchBox;
    private final Command cFind = new Command("Search", Command.OK, 1);
    private final Command cCancel = new Command("Cancel", Command.BACK, 2);

    ContactsScreen(WaMidlet m) {
        super(m);
        filter();
    }

    void show() {
        m.display.setCurrent(this);
        if (m.contacts.size() == 0) reload();
    }

    void reload() {
        new Thread(new Runnable() {
            public void run() {
                m.loadContacts();
                filter();
                repaint();
            }
        }).start();
        repaint();
    }

    private void filter() {
        Vector out = new Vector();
        String q = query.toLowerCase();
        synchronized (m.contacts) {
            for (int i = 0; i < m.contacts.size(); i++) {
                Contact c = (Contact) m.contacts.elementAt(i);
                if (q.length() == 0 || c.lower.indexOf(q) >= 0 || c.phone.indexOf(q) >= 0) out.addElement(c);
            }
        }
        shown = out;
        scrollY = 0;
        focus = -1;
    }

    int viewTop() { return UI.HEADER_H; }
    int contentHeight() { return (shown.size() + 1) * ROW_H + 20; }

    void draw(Graphics g, int w, int h) {
        g.setColor(0xFFFFFF);
        g.fillRect(0, 0, w, h);
        int top = viewTop();
        g.setClip(0, top, w, h - top);
        // row 0: new chat by number
        int y = top - scrollY;
        if (focus == 0) { g.setColor(UI.PRESSED); g.fillRect(0, y, w, ROW_H); }
        UI.circle(g, 38, y + ROW_H / 2, 22, UI.GREEN_DARK);
        UI.drawIcon(g, "phone_w", 38, y + ROW_H / 2);
        g.setFont(UI.BOLD);
        g.setColor(UI.TEXT);
        g.drawString("New chat by number", 76, y + (ROW_H - UI.BOLD.getHeight()) / 2, Graphics.LEFT | Graphics.TOP);
        Vector list = shown;
        if (list.size() == 0) {
            g.setFont(UI.TEXTF);
            g.setColor(UI.GRAY);
            String msg = m.contactsLoading ? "Loading contacts..." : query.length() > 0 ? "No contacts match \"" + query + "\"" : "No contacts - use Refresh";
            g.drawString(msg, w / 2, y + ROW_H + 40, Graphics.HCENTER | Graphics.TOP);
        }
        for (int i = 0; i < list.size(); i++) {
            int ry = top + (i + 1) * ROW_H - scrollY;
            if (ry + ROW_H < top || ry > h) continue;
            Contact c = (Contact) list.elementAt(i);
            if (focus == i + 1) { g.setColor(UI.PRESSED); g.fillRect(0, ry, w, ROW_H); }
            UI.avatar(g, 38, ry + ROW_H / 2, 22, c.name, false);
            g.setFont(UI.BOLD);
            g.setColor(UI.TEXT);
            g.drawString(UI.fit(c.name, UI.BOLD, w - 90), 76, ry + 10, Graphics.LEFT | Graphics.TOP);
            g.setFont(UI.SMALL);
            g.setColor(UI.GRAY);
            g.drawString(c.phone.length() > 0 ? "+" + c.phone : "", 76, ry + 14 + UI.BOLD.getHeight(), Graphics.LEFT | Graphics.TOP);
            g.setColor(UI.LIGHT_GRAY);
            g.drawLine(76, ry + ROW_H - 1, w, ry + ROW_H - 1);
        }
        g.setClip(0, 0, w, h);
        // header
        UI.header(g, w, UI.HEADER_H);
        UI.backArrow(g, 18, UI.HEADER_H / 2, 0xFFFFFF);
        g.setFont(UI.BOLD);
        g.setColor(0xFFFFFF);
        g.drawString(query.length() > 0 ? UI.fit("\"" + query + "\"", UI.BOLD, w - 130) : "Select contact", 44, 7, Graphics.LEFT | Graphics.TOP);
        g.setFont(UI.SMALL);
        g.setColor(UI.HEADER_SUB);
        String sub = m.contactsLoading ? "loading..." : list.size() + " contact" + (list.size() == 1 ? "" : "s") + (query.length() > 0 ? " - tap X to clear" : "");
        g.drawString(sub, 44, 9 + UI.BOLD.getHeight(), Graphics.LEFT | Graphics.TOP);
        if (query.length() > 0) UI.cross(g, w - 64, UI.HEADER_H / 2, 0xFFFFFF);
        // magnifier
        g.setColor(0xFFFFFF);
        g.drawArc(w - 31, UI.HEADER_H / 2 - 10, 14, 14, 0, 360);
        g.drawArc(w - 30, UI.HEADER_H / 2 - 9, 12, 12, 0, 360);
        UI.line2(g, w - 19, UI.HEADER_H / 2 + 2, w - 13, UI.HEADER_H / 2 + 8);
    }

    void tap(int x, int y) {
        int w = getWidth();
        if (y < UI.HEADER_H) {
            if (x < 40) back();
            else if (x > w - 44) search();
            else if (query.length() > 0 && x > w - 84) { query = ""; filter(); repaint(); }
            else search();
            return;
        }
        open((y - viewTop() + scrollY) / ROW_H);
    }

    private void open(int row) {
        if (row == 0) { m.newChatByNumber(); return; }
        Vector list = shown;
        if (row - 1 < 0 || row - 1 >= list.size()) return;
        Contact c = (Contact) list.elementAt(row - 1);
        focus = row;
        repaint();
        m.openChat(m.chat(c.id, c.name));
    }

    private void search() {
        searchBox = new TextBox("Search contacts", query, 40, TextField.ANY);
        searchBox.addCommand(cFind);
        searchBox.addCommand(cCancel);
        searchBox.setCommandListener(this);
        m.display.setCurrent(searchBox);
    }

    public void commandAction(Command c, Displayable d) {
        if (c == cFind) { query = searchBox.getString().trim(); filter(); }
        m.display.setCurrent(this);
        repaint();
    }

    boolean navigate(int dir) {
        int n = shown.size() + 1;
        if (dir == UP) focus = Math.max(0, focus - 1);
        else if (dir == DOWN) focus = Math.min(n - 1, focus + 1);
        else return false;
        int y = focus * ROW_H, vh = viewBottom() - viewTop();
        if (y < scrollY) scrollY = y;
        if (y + ROW_H > scrollY + vh) scrollY = y + ROW_H - vh;
        return true;
    }

    void fire() { if (focus >= 0) open(focus); else search(); }

    void back() { m.backToList(); }

    String[] menuItems() { return new String[] { "Search", "New chat by number", "Refresh contacts", "Back" }; }

    void menuChosen(String s) {
        if ("Search".equals(s)) search();
        else if ("New chat by number".equals(s)) m.newChatByNumber();
        else if ("Refresh contacts".equals(s)) reload();
        else back();
    }
}
