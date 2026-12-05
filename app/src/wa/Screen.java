package wa;

import java.util.Timer;
import java.util.TimerTask;
import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Graphics;

/**
 * Full-screen canvas for touch phones (5800: drag to scroll, tap, long-tap, press-and-hold, ⋮ menu) and keypad phones
 * (E72: softkey bar, Navi key moves focus, Fire = open, long Fire = context menu, QWERTY typing, green key = call).
 * Softkeys: left = Options, right = Back.
 */
abstract class Screen extends Canvas {
    static final int SOFT_LEFT = -6, SOFT_RIGHT = -7, FIRE_KEY = -5, CLEAR = -8, GREEN_KEY = -10, BACKSPACE = 8, LONG_TAP_MS = 600;
    private static final Timer timer = new Timer();

    final WaMidlet m;
    int scrollY;
    private int pressX, pressY, lastY;
    private volatile boolean pressed, dragging, holding;
    private volatile int pressSeq;
    private String[] menu;
    private int menuSel;
    private String toastText;
    private long toastUntil;
    private boolean fireDown, fireLong;
    private long fireAt;

    Screen(WaMidlet m) {
        this.m = m;
        setFullScreenMode(true);
        UI.init(hasPointerEvents(), getWidth(), getHeight(), m.st.getInt("layout", UI.AUTO));
    }

    // -------- for subclasses
    abstract void draw(Graphics g, int w, int h);
    int viewTop() { return 0; }
    int viewBottom() { return bottom(); }
    /** Bottom of the drawable area (above the softkey bar on keypad phones). */
    int bottom() { return getHeight() - UI.SOFT_H; }
    int contentHeight() { return 0; }
    void tap(int x, int y) {}
    /** Finger held still on (x, y): return true if handled (e.g. opened a context menu), so no tap follows. */
    boolean longTap(int x, int y) { return false; }
    void back() {}
    String[] menuItems() { return null; }
    void menuChosen(String item) {}
    /** Return true to take over this press (press-and-hold controls); drag/release then go to the hooks. */
    boolean holdStart(int x, int y) { return false; }
    void holdMove(int x, int y) {}
    void holdEnd(int x, int y) {}
    void fire() {}
    /** Fire held down (keypad phones' long-tap); defaults to a normal Fire. */
    void longFire() { fire(); }
    /** A character from the keyboard (QWERTY letters, Enter = 10, backspace/clear = 8). Return true if used. */
    boolean typed(int ch) { return false; }
    /** Green call key. */
    void callKey() {}
    String leftLabel() { return "Options"; }
    String rightLabel() { return "Back"; }
    /** Left softkey: opens the options menu. */
    void leftSoft() { openMenu(); }
    /** Arrow keys: return true if handled (focus moves), otherwise the view scrolls. */
    boolean navigate(int dir) { return false; }
    void layoutChanged() {}
    /** The layout just switched to keyboard mode (give focus to something). */
    void keysOn() {}
    /** The user is in the middle of something (typing, recording, a menu): new messages only toast, no popup. */
    boolean busy() { return menuOpen(); }

    // -------- helpers
    int maxScroll() { return Math.max(0, contentHeight() - (viewBottom() - viewTop())); }
    void clampScroll() { scrollY = Math.max(0, Math.min(scrollY, maxScroll())); }
    boolean menuOpen() { return menu != null; }

    void openMenu() { openMenu(menuItems()); }

    void openMenu(String[] items) {
        if (items == null || items.length == 0) return;
        menu = items;
        menuSel = 0;
        repaint();
    }

    void toast(String text) {
        toastText = text;
        toastUntil = System.currentTimeMillis() + 2300;
        repaint();
        new Thread(new Runnable() { public void run() { Util.sleep(2400); repaint(); } }).start();
    }

    protected void paint(Graphics g) {
        int w = getWidth(), h = getHeight();
        g.setClip(0, 0, w, h);
        draw(g, w, h);
        g.setClip(0, 0, w, h);
        if (menu != null) UI.menu(g, w, h, menu, menuSel);
        UI.softkeys(g, w, h, menu != null ? "Select" : leftLabel(), menu != null ? "Cancel" : rightLabel());
        if (toastText != null && System.currentTimeMillis() < toastUntil) UI.toast(g, w, viewBottom() - 16, toastText);
    }

    protected void sizeChanged(int w, int h) {
        layoutChanged();
        clampScroll();
        repaint();
    }

    protected void pointerPressed(int x, int y) {
        if (menu != null) {
            int i = UI.menuHit(getWidth(), getHeight(), menu, menuSel, x, y);
            String[] items = menu;
            menu = null;
            repaint();
            if (i >= 0 && i < items.length) menuChosen(items[i]);
            return;
        }
        if (holdStart(x, y)) { holding = true; return; }
        pressed = true;
        dragging = false;
        pressX = x;
        pressY = lastY = y;
        final int seq = ++pressSeq;
        timer.schedule(new TimerTask() {
            public void run() {
                if (!pressed || dragging || seq != pressSeq || menu != null) return;
                if (longTap(pressX, pressY)) { pressed = false; try { m.display.vibrate(30); } catch (Throwable e) { /* ignore */ } repaint(); }
            }
        }, LONG_TAP_MS);
    }

    protected void pointerDragged(int x, int y) {
        if (holding) { holdMove(x, y); return; }
        if (!pressed) return;
        if (!dragging && (Math.abs(y - pressY) > 10 || Math.abs(x - pressX) > 14)) dragging = true;
        if (dragging) {
            scrollY += lastY - y;
            clampScroll();
            lastY = y;
            repaint();
        }
    }

    protected void pointerReleased(int x, int y) {
        if (holding) { holding = false; holdEnd(x, y); return; }
        pressSeq++;
        if (pressed && !dragging) tap(pressX, pressY);
        pressed = false;
        dragging = false;
    }

    protected void keyPressed(int key) {
        if (isFire(key) && menu == null) { fireDown = true; fireLong = false; fireAt = System.currentTimeMillis(); return; }
        key(key, false);
    }

    protected void keyRepeated(int key) {
        if (isFire(key) && menu == null) {
            // a repeat with no press first (the press went to the previous screen, or the phone skipped it): start here
            if (!fireDown) { fireDown = true; fireLong = false; fireAt = System.currentTimeMillis(); return; }
            if (!fireLong) { fireLong = true; longFire(); repaint(); }
            return;
        }
        key(key, true);
    }

    protected void keyReleased(int key) {
        if (isFire(key) && fireDown) {
            fireDown = false;
            // long press by duration too: some phones send no repeat events for the Navi key's centre
            if (!fireLong) { if (System.currentTimeMillis() - fireAt >= LONG_TAP_MS) longFire(); else fire(); repaint(); }
        }
    }

    private boolean isFire(int key) {
        if (key == FIRE_KEY) return true;
        if (key > 0) return false; // QWERTY letters may map to game actions; only the Navi key's centre is Fire
        try { return getGameAction(key) == FIRE; } catch (Exception e) { return false; }
    }

    private void key(int key, boolean repeat) {
        if (!UI.KEYPAD && key <= -1 && key >= -7 && m.st.getInt("layout", UI.AUTO) != UI.FORCE_TOUCH) {
            // a Navi key or softkey on the touch layout: this phone has keys after all - switch to the keyboard layout
            UI.setKeypad(true);
            keysOn();
            repaint();
        }
        int ga = 0;
        try { ga = getGameAction(key); } catch (Exception e) { /* softkeys have no game action */ }
        boolean nav = key < 0 || !UI.KEYPAD; // on QWERTY phones letters are text, not directions
        if (menu != null) {
            if (nav && ga == UP) menuSel = (menuSel + menu.length - 1) % menu.length;
            else if (nav && ga == DOWN) menuSel = (menuSel + 1) % menu.length;
            else if ((nav && ga == FIRE) || key == SOFT_LEFT || key == 10 || key == 13) { String s = menu[menuSel]; menu = null; repaint(); menuChosen(s); return; }
            else if (repeat) return;
            else menu = null;
            repaint();
            return;
        }
        if (key == SOFT_LEFT) { if (!repeat) leftSoft(); repaint(); return; }
        if (key == SOFT_RIGHT) { if (!repeat) back(); return; }
        if (key == GREEN_KEY) { if (!repeat) callKey(); return; }
        if (key == CLEAR || key == BACKSPACE) { if (typed(BACKSPACE)) repaint(); return; }
        if (key > 0 && !(repeat && key != BACKSPACE) && typed(key)) { repaint(); return; }
        // QWERTY Enter (code 10/13, not the Navi key's -5) that the screen didn't take as text: same as Fire
        if (key == 10 || key == 13) { if (!repeat) fire(); repaint(); return; }
        if (ga == UP || ga == DOWN || ga == LEFT || ga == RIGHT) {
            if (!nav && key > 0 && UI.KEYPAD) return;
            if (!navigate(ga)) {
                int step = Math.max(40, (viewBottom() - viewTop()) / 3);
                if (ga == UP) scrollY -= step;
                if (ga == DOWN) scrollY += step;
                clampScroll();
            }
            repaint();
        }
    }
}
