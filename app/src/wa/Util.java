package wa;

import java.util.Calendar;
import java.util.Date;
import java.util.Vector;

/** String helpers missing from CLDC 1.1, plus the bridge's line/tab protocol. */
final class Util {
    private Util() {}

    static String[] split(String s, char sep) {
        Vector v = new Vector();
        int st = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == sep) { v.addElement(s.substring(st, i)); st = i + 1; }
        }
        v.addElement(s.substring(st));
        String[] a = new String[v.size()];
        v.copyInto(a);
        return a;
    }

    static String unesc(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuffer b = new StringBuffer(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n);
            } else b.append(c);
        }
        return b.toString();
    }

    static String esc(String s) {
        StringBuffer b = new StringBuffer(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') b.append("\\\\");
            else if (c == '\t') b.append("\\t");
            else if (c == '\n') b.append("\\n");
            else if (c != '\r') b.append(c);
        }
        return b.toString();
    }

    /** One protocol record: tab-separated, escaped fields. */
    static String[] fields(String line) {
        String[] f = split(line, '\t');
        for (int i = 0; i < f.length; i++) f[i] = unesc(f[i]);
        return f;
    }

    static String[] lines(byte[] b) {
        String s = str(b, 0, b.length);
        Vector v = new Vector();
        int st = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') { if (i > st) v.addElement(s.substring(st, i)); st = i + 1; }
        }
        if (st < s.length()) v.addElement(s.substring(st));
        String[] a = new String[v.size()];
        v.copyInto(a);
        return a;
    }

    static String field(String[] f, int i) { return i < f.length ? f[i] : ""; }

    static byte[] utf8(String s) {
        try { return s.getBytes("UTF-8"); } catch (Exception e) { return s.getBytes(); }
    }

    static String str(byte[] b, int off, int len) {
        try { return new String(b, off, len, "UTF-8"); } catch (Exception e) { return new String(b, off, len); }
    }

    private static final String HEX = "0123456789abcdef";

    static String hex(byte[] b) {
        StringBuffer s = new StringBuffer(b.length * 2);
        for (int i = 0; i < b.length; i++) { s.append(HEX.charAt((b[i] >> 4) & 15)); s.append(HEX.charAt(b[i] & 15)); }
        return s.toString();
    }

    static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++)
            b[i] = (byte) ((HEX.indexOf(Character.toLowerCase(s.charAt(i * 2))) << 4) | HEX.indexOf(Character.toLowerCase(s.charAt(i * 2 + 1))));
        return b;
    }

    /** Percent-encode everything but unreserved characters, so the signed path is byte-identical on the server. */
    static String url(String s) {
        byte[] b = utf8(s);
        StringBuffer o = new StringBuffer(b.length * 3);
        for (int i = 0; i < b.length; i++) {
            int c = b[i] & 0xff;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~')
                o.append((char) c);
            else { o.append('%'); o.append(Character.toUpperCase(HEX.charAt(c >> 4))); o.append(Character.toUpperCase(HEX.charAt(c & 15))); }
        }
        return o.toString();
    }

    static int toInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    static long toLong(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return def; }
    }

    private static String two(int n) { return n < 10 ? "0" + n : String.valueOf(n); }

    /** "14:05" today, "23/11 14:05" otherwise. */
    static String time(long sec) {
        if (sec <= 0) return "";
        Calendar c = Calendar.getInstance();
        c.setTime(new Date(sec * 1000));
        Calendar n = Calendar.getInstance();
        String hm = two(c.get(Calendar.HOUR_OF_DAY)) + ":" + two(c.get(Calendar.MINUTE));
        if (c.get(Calendar.YEAR) == n.get(Calendar.YEAR) && c.get(Calendar.MONTH) == n.get(Calendar.MONTH) && c.get(Calendar.DAY_OF_MONTH) == n.get(Calendar.DAY_OF_MONTH)) return hm;
        return two(c.get(Calendar.DAY_OF_MONTH)) + "/" + two(c.get(Calendar.MONTH) + 1) + " " + hm;
    }

    static String clip(String s, int n) { return s.length() <= n ? s : s.substring(0, n - 2) + ".."; }

    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { /* ignore */ } }
}
