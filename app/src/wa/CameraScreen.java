package wa;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.VideoControl;

/** Viewfinder → tap to take a photo → Send. */
final class CameraScreen extends Canvas implements CommandListener {
    private final WaMidlet m;
    private final ChatScreen chat;
    private Player p;
    private VideoControl vc;
    private byte[] jpeg;
    private Image preview;
    private String msg = "Starting camera...";
    private final Command cSnap = new Command("Take photo", Command.OK, 1);
    private final Command cSend = new Command("Send", Command.OK, 1);
    private final Command cRetake = new Command("Retake", Command.SCREEN, 2);
    private final Command cCancel = new Command("Cancel", Command.BACK, 3);

    CameraScreen(WaMidlet m, ChatScreen chat) {
        this.m = m;
        this.chat = chat;
        setTitle("Photo to " + chat.chat.name);
        addCommand(cCancel);
        setCommandListener(this);
    }

    void start() {
        m.display.setCurrent(this);
        new Thread(new Runnable() { public void run() { openCamera(); } }).start();
    }

    private void openCamera() {
        try {
            try { p = Manager.createPlayer("capture://image"); }
            catch (Exception e) { p = Manager.createPlayer("capture://video"); }
            p.realize();
            vc = (VideoControl) p.getControl("VideoControl");
            vc.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, this);
            try {
                vc.setDisplayLocation(0, 0);
                vc.setDisplaySize(getWidth(), getHeight() - 40);
            } catch (Exception e) { /* keep the default size */ }
            vc.setVisible(true);
            p.start();
            msg = !UI.KEYPAD ? "Tap the screen to take the photo" : "Press Fire to take the photo";
            addCommand(cSnap);
        } catch (Throwable e) {
            msg = "Camera not available: " + e.toString();
        }
        repaint();
    }

    private void snap() {
        if (vc == null || jpeg != null) return;
        msg = "Taking photo...";
        repaint();
        new Thread(new Runnable() {
            public void run() {
                byte[] b = null;
                try { b = vc.getSnapshot("encoding=jpeg&width=640&height=480"); }
                catch (Throwable e) {
                    try { b = vc.getSnapshot(null); } catch (Throwable e2) { msg = "Snapshot failed: " + e2.toString(); }
                }
                closeCamera();
                if (b != null) {
                    jpeg = b;
                    try { preview = Viewer.fit(Image.createImage(b, 0, b.length), getWidth(), getHeight() - 40); }
                    catch (Throwable e) { preview = null; }
                    msg = (b.length / 1024) + " KB - Send or Retake";
                    removeCommand(cSnap);
                    addCommand(cSend);
                    addCommand(cRetake);
                }
                repaint();
            }
        }).start();
    }

    private void closeCamera() {
        try { if (vc != null) vc.setVisible(false); } catch (Throwable e) { /* ignore */ }
        try { if (p != null) p.close(); } catch (Throwable e) { /* ignore */ }
        p = null;
        vc = null;
    }

    protected void paint(Graphics g) {
        int w = getWidth(), h = getHeight();
        g.setColor(0x000000);
        g.fillRect(0, 0, w, h);
        if (preview != null) g.drawImage(preview, w / 2, (h - 40) / 2, Graphics.HCENTER | Graphics.VCENTER);
        g.setColor(0xffffff);
        g.drawString(msg, w / 2, h - 4, Graphics.HCENTER | Graphics.BOTTOM);
    }

    protected void pointerPressed(int x, int y) { if (jpeg == null) snap(); }

    protected void keyPressed(int key) {
        if (jpeg == null && (getGameAction(key) == FIRE || key == KEY_NUM5)) snap();
    }

    public void commandAction(Command c, Displayable d) {
        if (c == cSnap) snap();
        else if (c == cCancel) { closeCamera(); m.display.setCurrent(chat); }
        else if (c == cRetake) {
            jpeg = null;
            preview = null;
            removeCommand(cSend);
            removeCommand(cRetake);
            msg = "Starting camera...";
            repaint();
            new Thread(new Runnable() { public void run() { openCamera(); } }).start();
        } else if (c == cSend) {
            final byte[] b = jpeg;
            m.display.setCurrent(chat);
            final Msg x = chat.addPending("image", "");
            new Thread(new Runnable() {
                public void run() {
                    Api.Resp r = null;
                    try { r = m.api.post("/v1/img?chat=" + Util.url(chat.chat.id) + "&rid=" + m.rid(), b); }
                    catch (Exception e) { m.info("Photo not sent: " + e.getMessage()); }
                    chat.sent(x, r);
                }
            }).start();
        }
    }
}
