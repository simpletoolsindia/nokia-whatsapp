package wa;

import java.util.Enumeration;
import java.util.Hashtable;
import javax.microedition.rms.RecordStore;

/** Key/value settings kept in a single RMS record. */
final class Settings {
    private final Hashtable h = new Hashtable();
    private final String store;

    Settings() { this("wa"); }
    Settings(String store) { this.store = store; }

    void load() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(store, true);
            if (rs.getNumRecords() > 0) {
                byte[] b = rs.getRecord(1);
                String[] ls = Util.split(Util.str(b, 0, b.length), '\n');
                for (int i = 0; i < ls.length; i++) {
                    int eq = ls[i].indexOf('=');
                    if (eq > 0) h.put(ls[i].substring(0, eq), Util.unesc(ls[i].substring(eq + 1)));
                }
            }
        } catch (Exception e) {
            // first run or corrupt store: start empty
        } finally {
            try { if (rs != null) rs.closeRecordStore(); } catch (Exception e) { /* ignore */ }
        }
    }

    synchronized void save() {
        StringBuffer sb = new StringBuffer();
        for (Enumeration e = h.keys(); e.hasMoreElements();) {
            String k = (String) e.nextElement();
            sb.append(k).append('=').append(Util.esc((String) h.get(k))).append('\n');
        }
        byte[] b = Util.utf8(sb.toString());
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(store, true);
            if (rs.getNumRecords() == 0) rs.addRecord(b, 0, b.length);
            else rs.setRecord(1, b, 0, b.length);
        } catch (Exception e) {
            // storage full: nothing sensible to do
        } finally {
            try { if (rs != null) rs.closeRecordStore(); } catch (Exception e) { /* ignore */ }
        }
    }

    String get(String k, String def) { String v = (String) h.get(k); return v == null ? def : v; }
    int getInt(String k, int def) { return Util.toInt(get(k, ""), def); }
    long getLong(String k, long def) { return Util.toLong(get(k, ""), def); }
    boolean getBool(String k, boolean def) { String v = get(k, null); return v == null ? def : "1".equals(v); }
    void put(String k, String v) { if (v == null) h.remove(k); else h.put(k, v); }
    void put(String k, long v) { h.put(k, String.valueOf(v)); }
    void clear() { h.clear(); }
    void putBool(String k, boolean v) { h.put(k, v ? "1" : "0"); }
}
