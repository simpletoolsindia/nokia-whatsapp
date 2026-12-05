package wa;

import java.util.Timer;
import java.util.TimerTask;
import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Graphics;

/**
 * Full-screen touch canvas: drag to scroll, tap detection, long-tap, press-and-hold hooks, a ⋮ overflow menu and toasts.
 * Softkeys: left = menu, right = back. Arrow keys scroll / move focus.
 */
abstract class Screen extends Canvas {
    static final int SOFT_LEFT = -6, SOFT_RIGHT = -7, LONG_TAP_MS = 600;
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

    Screen(WaMidlet m) {
        this.m = m;
        setFullScreenMode(true);
    }

    // -------- for subclasses
    abstract void draw(Graphics g, int w, int h);
    int viewTop() { return 0; }
    int viewBottom() { return getHeight(); }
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
    /** Arrow keys: return true if handled (focus moves), otherwise the view scrolls. */
    boolean navigate(int dir) { return false; }
    void layoutChanged() {}

    // -------- helpers
    int maxScroll() { return Math.max(0, contentHeight() - (viewBottom() - viewTop())); }
    void clampScroll() { scrollY = Math.max(0, Math.min(scrollY, maxScroll())); }
    boolean menuOpen() { return menu != null; }

    void openMenu() { openMenu(menuItems()); }

    void openMenu(String[] items) {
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
        if (menu != null) UI.menu(g, w, menu, menuSel);
        if (toastText != null && System.currentTimeMillis() < toastUntil) UI.toast(g, w, viewBottom() - 16, toastText);
    }

    protected void sizeChanged(int w, int h) {
        layoutChanged();
        clampScroll();
        repaint();
    }

    protected void pointerPressed(int x, int y) {
        if (menu != null) {
            int i = UI.menuHit(getWidth(), menu, x, y);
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

    protected void keyPressed(int key) { key(key); }
    protected void keyRepeated(int key) { key(key); }

    private void key(int key) {
        int ga = 0;
        try { ga = getGameAction(key); } catch (Exception e) { /* softkeys have no game action */ }
        if (menu != null) {
            if (ga == UP) menuSel = (menuSel + menu.length - 1) % menu.length;
            else if (ga == DOWN) menuSel = (menuSel + 1) % menu.length;
            else if (ga == FIRE || key == SOFT_LEFT) { String s = menu[menuSel]; menu = null; repaint(); menuChosen(s); return; }
            else menu = null;
            repaint();
            return;
        }
        if (key == SOFT_LEFT) openMenu();
        else if (key == SOFT_RIGHT) back();
        else if (ga == FIRE) fire();
        else if (ga == UP || ga == DOWN || ga == LEFT || ga == RIGHT) {
            if (!navigate(ga)) {
                if (ga == UP) scrollY -= 60;
                if (ga == DOWN) scrollY += 60;
                clampScroll();
            }
            repaint();
        }
    }
}
