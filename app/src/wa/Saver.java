package wa;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Calendar;
import java.util.Date;
import java.util.Hashtable;
import javax.microedition.io.Connector;
import javax.microedition.io.file.FileConnection;

/**
 * Saves WhatsApp photos and videos into the phone's own gallery folders (JSR-75), on the memory card
 * (E:/Images/WhatsApp/, E:/Videos/WhatsApp/) or in phone memory (C:/Data/Images/WhatsApp/, ...) — the user picks
 * a default in Settings (or "ask every time"), and the long-tap menu / photo view offer both. Photos come as full-size JPEG, videos as an MP4
 * the 5800's player handles (the bridge converts them). The download streams straight to the file.
 */
final class Saver {
    interface Listener {
        /** text is a status line; important = show it to the user now (start/finish/error), otherwise just repaint. */
        void saveUpdate(String text, boolean important);
    }

    static final int CARD = 0, PHONE = 1, ASK = 2;
    static final String[] PLACES = { "memory card", "phone memory" };

    /** msg id → saved file URL (this run); msg id → Integer percent while saving (-1 = waiting for the server). */
    private static final Hashtable saved = new Hashtable(), busy = new Hashtable();
    /** resolved folders: [drive][0 = photos, 1 = videos] */
    private static final String[][] dirs = new String[2][2];

    /** The user's default: CARD, PHONE or ASK (Settings). */
    static int pref(WaMidlet m) { int p = m.st.getInt("saveTo", CARD); return p < CARD || p > ASK ? CARD : p; }

    static boolean supported() { return System.getProperty("microedition.io.file.FileConnection.version") != null; }
    static boolean canSave(Msg x) { return x.id != null && x.id.length() > 0 && ("image".equals(x.type) || x.isVideo()); }
    static boolean isSaved(Msg x) { return saved.containsKey(x.id); }
    /** -2 = not saving, -1 = preparing, 0..100 = downloading. */
    static int progress(Msg x) { Integer i = (Integer) busy.get(x.id); return i == null ? -2 : i.intValue(); }

    /** Save to the user's default place (CARD/PHONE; ASK is resolved by the caller with a menu). */
    static void save(WaMidlet m, String chatId, Msg x, Listener l) {
        int p = pref(m);
        save(m, chatId, x, l, p == PHONE ? PHONE : CARD);
    }

    static void save(final WaMidlet m, final String chatId, final Msg x, final Listener l, final int drive) {
        if (!canSave(x)) { l.saveUpdate("Can't save this yet", true); return; }
        if (!supported()) { l.saveUpdate("This phone can't save files", true); return; }
        synchronized (busy) {
            if (busy.containsKey(x.id)) { l.saveUpdate("Already saving...", true); return; }
            busy.put(x.id, new Integer(-1));
        }
        final boolean video = x.isVideo();
        final String what = video ? "video" : "photo";
        l.saveUpdate(video ? "Preparing video for your phone..." : "Saving photo...", true);
        new Thread(new Runnable() {
            public void run() {
                FileConnection fc = null;
                OutputStream os = null;
                boolean keep = false;
                String dir = null;
                try {
                    int where = drive;
                    dir = folder(where, video);
                    if (dir == null && where == CARD) {
                        where = PHONE;
                        dir = folder(where, video);
                        if (dir != null) l.saveUpdate("No memory card - saving to phone memory", true);
                    }
                    if (dir == null) { l.saveUpdate("Can't open the " + PLACES[drive] + " folder", true); return; }
                    String url = dir + fileName(x, video);
                    fc = (FileConnection) Connector.open(url, Connector.READ_WRITE);
                    if (fc.exists() && fc.fileSize() > 0) {
                        keep = true;
                        saved.put(x.id, url);
                        l.saveUpdate("Already saved in " + pretty(dir), true);
                        return;
                    }
                    if (!fc.exists()) fc.create();
                    os = fc.openOutputStream();
                    final int[] last = { -10 };
                    m.api.download("/v1/media?chat=" + Util.url(chatId) + "&id=" + Util.url(x.id) + (video ? "&k=mp4" : "&k=full"), os,
                        new Api.Progress() {
                            public void progress(long done, long total) {
                                int pct = total > 0 ? (int) (done * 100 / total) : (int) Math.min(99, done / 20480);
                                busy.put(x.id, new Integer(pct));
                                if (pct - last[0] >= 5 || pct == 100) {
                                    last[0] = pct;
                                    l.saveUpdate("Saving " + what + " " + pct + "%" + (total > 0 ? " of " + kb(total) : ""), false);
                                }
                            }
                        });
                    os.close();
                    os = null;
                    keep = true;
                    saved.put(x.id, url);
                    try { m.display.vibrate(60); } catch (Throwable e) { /* ignore */ }
                    l.saveUpdate("Saved to " + (url.startsWith("file:///C:") ? "phone memory" : "memory card") + ": " + pretty(dir), true);
                } catch (SecurityException e) {
                    l.saveUpdate("Not allowed: set App. settings > Edit user data to Ask first time", true);
                } catch (Throwable e) {
                    String why = e.getMessage() == null ? e.toString() : e.getMessage();
                    try { if (fc != null && fc.availableSize() < 512 * 1024) why = "storage full"; } catch (Throwable t) { /* ignore */ }
                    forget(dir); // card removed / folder gone: look it up again next time
                    l.saveUpdate("Couldn't save " + what + ": " + why, true);
                } finally {
                    try { if (os != null) os.close(); } catch (Throwable e) { /* ignore */ }
                    try { if (!keep && fc != null && fc.exists()) fc.delete(); } catch (Throwable e) { /* ignore */ }
                    try { if (fc != null) fc.close(); } catch (Throwable e) { /* ignore */ }
                    busy.remove(x.id);
                    l.saveUpdate("", false);
                }
            }
        }).start();
    }

    // ------------------------------------------------------------------ folders + names

    private static synchronized String folder(int drive, boolean video) {
        int k = video ? 1 : 0;
        if (dirs[drive][k] != null) return dirs[drive][k];
        String sub = video ? "Videos/" : "Images/";
        String card = System.getProperty("fileconn.dir.memorycard");
        String sys = System.getProperty(video ? "fileconn.dir.videos" : "fileconn.dir.photos");
        boolean sysOnPhone = sys != null && sys.toUpperCase().indexOf("/C:/") >= 0;
        String[] bases = drive == CARD
            ? new String[] { card == null ? null : slash(card) + sub, sys != null && !sysOnPhone ? sys : null, "file:///E:/" + sub }
            : new String[] { sysOnPhone ? sys : null, "file:///C:/Data/" + sub };
        for (int i = 0; i < bases.length; i++) {
            if (bases[i] == null) continue;
            String b = slash(bases[i]);
            if (!ensureDir(b)) continue;
            String d = ensureDir(b + "WhatsApp/") ? b + "WhatsApp/" : b;
            dirs[drive][k] = d;
            return d;
        }
        return null;
    }

    private static synchronized void forget(String dir) {
        if (dir == null) return;
        for (int d = 0; d < 2; d++) for (int k = 0; k < 2; k++) if (dir.equals(dirs[d][k])) dirs[d][k] = null;
    }

    private static boolean ensureDir(String url) {
        FileConnection fc = null;
        try {
            fc = (FileConnection) Connector.open(url, Connector.READ_WRITE);
            if (!fc.exists()) fc.mkdir();
            return fc.exists() && fc.isDirectory();
        } catch (SecurityException e) {
            throw e; // the user said no: report it rather than trying other drives
        } catch (Throwable e) {
            return false;
        } finally {
            try { if (fc != null) fc.close(); } catch (Throwable e) { /* ignore */ }
        }
    }

    /** WA_20261205_143012_AB12.jpg — the message time plus the tail of its id, so saving twice finds the same file. */
    static String fileName(Msg x, boolean video) {
        Calendar c = Calendar.getInstance();
        c.setTime(new Date((x.ts > 0 ? x.ts : System.currentTimeMillis() / 1000) * 1000));
        StringBuffer tail = new StringBuffer();
        for (int i = x.id.length() - 1; i >= 0 && tail.length() < 4; i--) {
            char ch = x.id.charAt(i);
            if ((ch >= '0' && ch <= '9') || (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) tail.insert(0, ch);
        }
        return "WA_" + c.get(Calendar.YEAR) + two(c.get(Calendar.MONTH) + 1) + two(c.get(Calendar.DAY_OF_MONTH))
            + "_" + two(c.get(Calendar.HOUR_OF_DAY)) + two(c.get(Calendar.MINUTE)) + two(c.get(Calendar.SECOND))
            + "_" + tail.toString().toUpperCase() + (video ? ".mp4" : ".jpg");
    }

    private static String two(int n) { return n < 10 ? "0" + n : String.valueOf(n); }
    private static String slash(String s) { return s.endsWith("/") ? s : s + "/"; }
    private static String kb(long b) { return b >= 1048576 ? (b * 10 / 1048576) / 10 + "." + (b * 10 / 1048576) % 10 + " MB" : b / 1024 + " KB"; }

    /** file:///E:/Images/WhatsApp/ → E:\Images\WhatsApp */
    static String pretty(String url) {
        String s = url.startsWith("file:///") ? url.substring(8) : url;
        if (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.replace('/', '\\');
    }
}
