package wa;

import java.util.Calendar;
import java.util.Date;
import java.util.Hashtable;
import java.util.Vector;
import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

/** WhatsApp-style look: palette, fonts, icons and small drawing helpers shared by the canvases. */
final class UI {
    private UI() {}

    static final int TEAL = 0x075E54, TEAL_LIGHT = 0x128C7E, GREEN = 0x25D366, GREEN_DARK = 0x00A884;
    static final int BUBBLE_OUT = 0xDCF8C6, BUBBLE_IN = 0xFFFFFF, CHAT_BG = 0xECE5DD, DATE_CHIP = 0xE1F3FB;
    static final int TEXT = 0x111B21, GRAY = 0x667781, LIGHT_GRAY = 0xE9EDEF, BLUE_TICK = 0x34B7F1, RED = 0xEA0038;
    static final int HEADER_SUB = 0xCFE9E5, PRESSED = 0xF0F2F5, SHADOW = 0xD1C7BC;

    static final Font TITLE = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_LARGE);
    static final Font BOLD = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
    static final Font TEXTF = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_MEDIUM);
    static final Font SMALL = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_PLAIN, Font.SIZE_SMALL);
    static final Font SMALL_BOLD = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_BOLD, Font.SIZE_SMALL);
    static final Font ITALIC = Font.getFont(Font.FACE_PROPORTIONAL, Font.STYLE_ITALIC, Font.SIZE_MEDIUM);

    static final int HEADER_H = 56;

    private static final int[] AVATAR = { 0x6BCBEF, 0xF4A261, 0x9B8AFB, 0x53BDEB, 0xFF8FA3, 0x2EC4B6, 0xE9C46A, 0x8AB17D, 0xC77DFF, 0x5FA8D3 };
    private static final int[] AUTHOR = { 0x1F7AEC, 0xD62976, 0x029D00, 0xC7581A, 0x7B3FE4, 0x008069, 0xB4245D, 0x3B6ABA };

    static int hash(String s) {
        int h = 7;
        for (int i = 0; i < s.length(); i++) h = h * 31 + s.charAt(i);
        return h < 0 ? -h : h;
    }

    static int authorColor(String name) { return AUTHOR[hash(name) % AUTHOR.length]; }

    // ------------------------------------------------------------------ icons (PNG in the jar)
    private static final Hashtable icons = new Hashtable();

    static Image icon(String name) {
        Image i = (Image) icons.get(name);
        if (i == null) {
            try { i = Image.createImage("/" + name + ".png"); icons.put(name, i); } catch (Exception e) { return null; }
        }
        return i;
    }

    static void drawIcon(Graphics g, String name, int cx, int cy) {
        Image i = icon(name);
        if (i != null) g.drawImage(i, cx, cy, Graphics.HCENTER | Graphics.VCENTER);
    }

    // ------------------------------------------------------------------ shapes
    static void circle(Graphics g, int cx, int cy, int r, int color) {
        g.setColor(color);
        g.fillArc(cx - r, cy - r, r * 2, r * 2, 0, 360);
    }

    static void avatar(Graphics g, int cx, int cy, int r, String name, boolean group) {
        circle(g, cx, cy, r, group ? 0xB0BEC5 : AVATAR[hash(name) % AVATAR.length]);
        String ini = initial(name);
        Font f = r >= 30 ? TITLE : BOLD;
        g.setFont(f);
        g.setColor(0xFFFFFF);
        if (group) { // two little heads
            circle(g, cx - r / 4, cy - r / 6, r / 5, 0xFFFFFF);
            circle(g, cx + r / 4, cy - r / 6, r / 5, 0xFFFFFF);
            g.fillArc(cx - r / 2, cy + r / 8, r / 2, r / 2, 0, 180);
            g.fillArc(cx, cy + r / 8, r / 2, r / 2, 0, 180);
        } else {
            g.drawString(ini, cx, cy - f.getHeight() / 2, Graphics.HCENTER | Graphics.TOP);
        }
    }

    static String initial(String name) {
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c > 0x7f) return String.valueOf(c).toUpperCase();
        }
        return "#";
    }

    /** Thick line (2px). */
    static void line2(Graphics g, int x1, int y1, int x2, int y2) {
        g.drawLine(x1, y1, x2, y2);
        g.drawLine(x1 + 1, y1, x2 + 1, y2);
    }

    /** One or two check marks ending at (x, y-baseline). Returns width. */
    static int ticks(Graphics g, int x, int y, int n, int color) {
        g.setColor(color);
        for (int i = 0; i < n; i++) {
            int ox = x + i * 5;
            if (i == 0 || n == 1) line2(g, ox, y - 4, ox + 3, y - 1);
            line2(g, ox + 3, y - 1, ox + 9, y - 8);
        }
        return 9 + (n - 1) * 5;
    }

    static void clock(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        g.drawArc(cx - 5, cy - 5, 10, 10, 0, 360);
        g.drawLine(cx, cy, cx, cy - 3);
        g.drawLine(cx, cy, cx + 2, cy);
    }

    static void backArrow(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        line2(g, cx - 8, cy, cx + 8, cy);
        line2(g, cx - 8, cy, cx - 2, cy - 6);
        line2(g, cx - 8, cy, cx - 2, cy + 6);
        g.drawLine(cx - 8, cy + 1, cx + 8, cy + 1);
    }

    static void dots(Graphics g, int cx, int cy, int color) {
        for (int i = -1; i <= 1; i++) circle(g, cx, cy + i * 6, 2, color);
    }

    static void play(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        g.fillTriangle(cx - 6, cy - 9, cx - 6, cy + 9, cx + 9, cy);
    }

    static void pause(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        g.fillRect(cx - 7, cy - 8, 5, 16);
        g.fillRect(cx + 2, cy - 8, 5, 16);
    }

    static void sendArrow(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        g.fillTriangle(cx - 9, cy - 9, cx + 10, cy, cx - 9, cy + 9);
        g.setColor(GREEN_DARK);
        g.fillTriangle(cx - 9, cy - 2, cx - 1, cy, cx - 9, cy + 2);
    }

    static void camera(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        g.fillRoundRect(cx - 10, cy - 6, 20, 14, 5, 5);
        g.fillRect(cx - 4, cy - 9, 8, 4);
        circle(g, cx, cy + 1, 4, 0xFFFFFF);
        circle(g, cx, cy + 1, 2, color);
    }

    static void plus(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        g.fillRect(cx - 9, cy - 1, 18, 3);
        g.fillRect(cx - 1, cy - 9, 3, 18);
    }

    static void cross(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        line2(g, cx - 6, cy - 6, cx + 6, cy + 6);
        line2(g, cx - 6, cy + 6, cx + 6, cy - 6);
    }

    /** Diagonal call-direction arrow: incoming points down-left, outgoing up-right. */
    static void callArrow(Graphics g, int x, int y, boolean incoming, int color) {
        g.setColor(color);
        line2(g, x, y + 10, x + 10, y);
        if (incoming) { line2(g, x, y + 10, x, y + 4); line2(g, x, y + 10, x + 6, y + 10); }
        else { line2(g, x + 10, y, x + 4, y); line2(g, x + 10, y, x + 10, y + 6); }
    }

    static void trash(Graphics g, int cx, int cy, int color) {
        g.setColor(color);
        g.fillRect(cx - 7, cy - 7, 14, 2);
        g.fillRect(cx - 2, cy - 9, 4, 2);
        g.fillRoundRect(cx - 5, cy - 4, 10, 13, 3, 3);
    }

    static void doc(Graphics g, int x, int y, int color) {
        g.setColor(color);
        g.fillRect(x, y, 22, 28);
        g.setColor(0xFFFFFF);
        for (int i = 0; i < 4; i++) g.fillRect(x + 4, y + 7 + i * 5, 14, 2);
    }

    // ------------------------------------------------------------------ text
    /** Word-wrap honouring \n; very long words are broken by character. */
    static Vector wrap(String text, Font f, int width) {
        Vector out = new Vector();
        if (text == null) return out;
        String[] paras = Util.split(text, '\n');
        for (int p = 0; p < paras.length; p++) {
            String s = paras[p];
            if (s.length() == 0) { out.addElement(""); continue; }
            int start = 0;
            while (start < s.length()) {
                int end = start, lastSpace = -1;
                while (end < s.length() && f.substringWidth(s, start, end - start + 1) <= width) {
                    if (s.charAt(end) == ' ') lastSpace = end;
                    end++;
                }
                if (end >= s.length()) { out.addElement(s.substring(start)); break; }
                int cut = lastSpace > start ? lastSpace : Math.max(end, start + 1);
                out.addElement(s.substring(start, cut));
                start = cut;
                while (start < s.length() && s.charAt(start) == ' ') start++;
            }
        }
        return out;
    }

    static String fit(String s, Font f, int width) {
        if (f.stringWidth(s) <= width) return s;
        int n = s.length();
        while (n > 0 && f.stringWidth(s.substring(0, n)) + f.stringWidth("..") > width) n--;
        return s.substring(0, n) + "..";
    }

    // ------------------------------------------------------------------ dates
    static int dayKey(long sec) {
        Calendar c = Calendar.getInstance();
        c.setTime(new Date(sec * 1000));
        return c.get(Calendar.YEAR) * 400 + c.get(Calendar.MONTH) * 32 + c.get(Calendar.DAY_OF_MONTH);
    }

    static String dayLabel(long sec) {
        int k = dayKey(sec), today = dayKey(System.currentTimeMillis() / 1000);
        if (k == today) return "TODAY";
        if (k == dayKey(System.currentTimeMillis() / 1000 - 86400)) return "YESTERDAY";
        Calendar c = Calendar.getInstance();
        c.setTime(new Date(sec * 1000));
        String[] mon = { "JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC" };
        return c.get(Calendar.DAY_OF_MONTH) + " " + mon[c.get(Calendar.MONTH)] + " " + c.get(Calendar.YEAR);
    }

    static String hm(long sec) {
        Calendar c = Calendar.getInstance();
        c.setTime(new Date(sec * 1000));
        int h = c.get(Calendar.HOUR_OF_DAY), m = c.get(Calendar.MINUTE);
        return (h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m;
    }

    /** Chat-list time: "14:05" today, "Yesterday", or "23/11/26". */
    static String listTime(long sec) {
        if (sec <= 0) return "";
        int k = dayKey(sec);
        if (k == dayKey(System.currentTimeMillis() / 1000)) return hm(sec);
        if (k == dayKey(System.currentTimeMillis() / 1000 - 86400)) return "Yesterday";
        Calendar c = Calendar.getInstance();
        c.setTime(new Date(sec * 1000));
        int d = c.get(Calendar.DAY_OF_MONTH), mo = c.get(Calendar.MONTH) + 1, y = c.get(Calendar.YEAR) % 100;
        return d + "/" + mo + "/" + (y < 10 ? "0" : "") + y;
    }

    static String dur(long ms) {
        long s = ms / 1000;
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
    }

    // ------------------------------------------------------------------ header + popup menu + toast
    static void header(Graphics g, int w, int h) {
        g.setColor(TEAL);
        g.fillRect(0, 0, w, h);
    }

    /** A WhatsApp-like overflow menu drawn top-right. Returns item rects via menuHit. */
    static final int MENU_ROW = 44, MENU_W = 200;

    /** Menu width: at least MENU_W, wide enough for the longest item, never wider than the screen. */
    static int menuW(int w, String[] items) {
        int mw = MENU_W;
        for (int i = 0; i < items.length; i++) mw = Math.max(mw, TEXTF.stringWidth(items[i]) + 32);
        return Math.min(mw, w - 12);
    }

    static void menu(Graphics g, int w, String[] items, int sel) {
        int mw = menuW(w, items), x = w - mw - 6, y = 6, h = items.length * MENU_ROW;
        g.setColor(SHADOW);
        g.fillRect(x + 2, y + 2, mw, h);
        g.setColor(0xFFFFFF);
        g.fillRect(x, y, mw, h);
        g.setFont(TEXTF);
        for (int i = 0; i < items.length; i++) {
            if (i == sel) { g.setColor(PRESSED); g.fillRect(x, y + i * MENU_ROW, mw, MENU_ROW); }
            g.setColor(TEXT);
            g.drawString(items[i], x + 16, y + i * MENU_ROW + (MENU_ROW - TEXTF.getHeight()) / 2, Graphics.LEFT | Graphics.TOP);
        }
    }

    static int menuHit(int w, String[] items, int px, int py) {
        int mw = menuW(w, items), x = w - mw - 6, y = 6;
        if (px < x || px > x + mw || py < y || py > y + items.length * MENU_ROW) return -1;
        return (py - y) / MENU_ROW;
    }

    static void toast(Graphics g, int w, int y, String text) {
        g.setFont(SMALL);
        int tw = Math.min(w - 40, SMALL.stringWidth(text) + 28), th = SMALL.getHeight() + 16;
        g.setColor(0x3B4A54);
        g.fillRoundRect((w - tw) / 2, y - th, tw, th, th, th);
        g.setColor(0xFFFFFF);
        g.drawString(fit(text, SMALL, tw - 20), w / 2, y - th + 8, Graphics.HCENTER | Graphics.TOP);
    }
}
