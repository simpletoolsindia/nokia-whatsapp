package wa;

import java.io.InputStream;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;

/** Notification chime and call ringtone from bundled WAVs; S60 keeps playing them while the app is in the background. */
final class Sound {
    private Sound() {}

    private static Player ring;

    private static Player load(String res) throws Exception {
        InputStream in = Sound.class.getResourceAsStream("/" + res);
        if (in == null) throw new Exception("missing " + res);
        Player p = Manager.createPlayer(in, "audio/x-wav");
        p.realize();
        p.prefetch();
        return p;
    }

    /** Short chime; falls back to synthesized tones. */
    static void chime() {
        new Thread(new Runnable() {
            public void run() {
                Player p = null;
                try {
                    p = load("notify.wav");
                    p.start();
                    Util.sleep(900);
                } catch (Throwable e) {
                    WaMidlet.tone(83, 110);
                    Util.sleep(150);
                    WaMidlet.tone(88, 230);
                } finally {
                    try { if (p != null) p.close(); } catch (Throwable e) { /* ignore */ }
                }
            }
        }).start();
    }

    static synchronized void startRing() {
        stopRing();
        try {
            ring = load("ring.wav");
            ring.setLoopCount(-1);
            ring.start();
        } catch (Throwable e) {
            ring = null;
        }
    }

    static synchronized boolean ringing() { return ring != null; }

    static synchronized void stopRing() {
        try { if (ring != null) ring.close(); } catch (Throwable e) { /* ignore */ }
        ring = null;
    }
}
