package wa;

import java.io.ByteArrayOutputStream;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.RecordControl;

/** Microphone recorder (AMR on the 5800); the bridge turns it into a WhatsApp Opus voice note. */
final class VoiceRec {
    private Player p;
    private RecordControl rc;
    private ByteArrayOutputStream out;
    private long t0;
    String error;

    boolean start() {
        try {
            try { p = Manager.createPlayer("capture://audio?encoding=amr"); }
            catch (Exception e) { p = Manager.createPlayer("capture://audio"); }
            p.realize();
            rc = (RecordControl) p.getControl("RecordControl");
            out = new ByteArrayOutputStream(32 * 1024);
            rc.setRecordStream(out);
            rc.startRecord();
            p.start();
            t0 = System.currentTimeMillis();
            return true;
        } catch (Throwable e) {
            error = e.toString();
            release();
            return false;
        }
    }

    long elapsed() { return t0 == 0 ? 0 : System.currentTimeMillis() - t0; }

    /** Stops and returns the recording (null if nothing usable). */
    synchronized byte[] stop() {
        byte[] b = null;
        try { rc.stopRecord(); rc.commit(); b = out.toByteArray(); } catch (Throwable e) { /* nothing recorded */ }
        release();
        return b;
    }

    synchronized void cancel() {
        try { rc.stopRecord(); } catch (Throwable e) { /* ignore */ }
        release();
    }

    private void release() {
        try { if (p != null) p.close(); } catch (Throwable e) { /* ignore */ }
        p = null;
        t0 = 0;
    }
}
