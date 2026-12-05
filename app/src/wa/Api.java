package wa;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;

/** HTTP client for nokia-bridge. Every request is HMAC-SHA1 signed: ts \n method \n path?query \n body. */
final class Api {
    String base;      // e.g. http://wa.simpletools.in
    String dev;       // device id from pairing
    byte[] secret;    // device secret from pairing
    long skew;        // server time - phone time, seconds

    // the in-flight long-poll, so a watchdog can abort it when a mobile network silently drops it
    private volatile HttpConnection pollConn;
    private volatile InputStream pollIn;
    volatile long pollStarted;

    static final class Resp {
        int code;
        byte[] body;
        String type;
        String[] lines() { return Util.lines(body); }
        String[] head() { String[] l = lines(); return l.length > 0 ? Util.fields(l[0]) : new String[] { "ERR", "empty reply" }; }
        boolean ok() { return code == 200 && "OK".equals(head()[0]); }
        String error() { String[] h = head(); return code + " " + Util.field(h, 1); }
    }

    Api(String base, String dev, String secretHex, long skew) {
        setBase(base);
        this.dev = dev;
        this.secret = secretHex == null || secretHex.length() == 0 ? null : Util.unhex(secretHex);
        this.skew = skew;
    }

    void setBase(String b) {
        b = b.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (!b.startsWith("http://") && !b.startsWith("https://")) b = "http://" + b;
        base = b;
    }

    long now() { return System.currentTimeMillis() / 1000 + skew; }

    private String sig(long ts, String method, String pq, byte[] body) {
        return Util.hex(Sha1.hmac(secret, Util.utf8(ts + "\n" + method + "\n" + pq + "\n"), body));
    }

    /** A URL the phone's browser/player can open on its own (valid ~1 h). pq must already contain a '?'. */
    String signedLink(String pq) {
        long ts = now();
        return base + pq + "&_d=" + dev + "&_t=" + ts + "&_s=" + sig(ts, "GET", pq, null);
    }

    Resp get(String pq) throws IOException { return call("GET", pq, null, true); }
    Resp post(String pq, byte[] body) throws IOException { return call("POST", pq, body, true); }

    Resp call(String method, String pq, byte[] body, boolean signed) throws IOException {
        HttpConnection c = null;
        InputStream in = null;
        OutputStream os = null;
        try {
            c = (HttpConnection) Connector.open(base + pq, Connector.READ_WRITE, true);
            boolean isPoll = pq.startsWith("/v1/poll");
            if (isPoll) { pollConn = c; pollStarted = System.currentTimeMillis(); }
            c.setRequestMethod("POST".equals(method) ? HttpConnection.POST : HttpConnection.GET);
            c.setRequestProperty("User-Agent", "NokiaWA/0.1 (S60v5)");
            if (signed && secret != null) {
                long ts = now();
                c.setRequestProperty("X-D", dev);
                c.setRequestProperty("X-T", String.valueOf(ts));
                c.setRequestProperty("X-S", sig(ts, method, pq, body));
            }
            if ("POST".equals(method)) {
                byte[] b = body == null ? new byte[0] : body;
                c.setRequestProperty("Content-Type", "application/octet-stream");
                c.setRequestProperty("Content-Length", String.valueOf(b.length));
                os = c.openOutputStream();
                os.write(b);
                os.flush();
            }
            Resp r = new Resp();
            r.code = c.getResponseCode();
            r.type = c.getType();
            in = c.openInputStream();
            if (isPoll) pollIn = in;
            r.body = readAll(in, (int) c.getLength());
            return r;
        } finally {
            if (c != null && c == pollConn) { pollConn = null; pollIn = null; pollStarted = 0; }
            try { if (os != null) os.close(); } catch (IOException e) { /* ignore */ }
            try { if (in != null) in.close(); } catch (IOException e) { /* ignore */ }
            try { if (c != null) c.close(); } catch (IOException e) { /* ignore */ }
        }
    }

    interface Progress { void progress(long done, long total); }

    /**
     * Signed GET streamed straight into out in small chunks, so a multi-MB video never has to fit in the heap.
     * Returns the byte count; throws with the server's error text on a non-media reply.
     */
    long download(String pq, OutputStream out, Progress p) throws IOException {
        HttpConnection c = null;
        InputStream in = null;
        try {
            c = (HttpConnection) Connector.open(base + pq, Connector.READ, true);
            c.setRequestMethod(HttpConnection.GET);
            c.setRequestProperty("User-Agent", "NokiaWA/0.1 (S60v5)");
            long ts = now();
            c.setRequestProperty("X-D", dev);
            c.setRequestProperty("X-T", String.valueOf(ts));
            c.setRequestProperty("X-S", sig(ts, "GET", pq, null));
            int code = c.getResponseCode();
            String type = c.getType();
            long total = c.getLength();
            in = c.openInputStream();
            if (code != 200 || (type != null && type.startsWith("text/"))) {
                Resp r = new Resp();
                r.code = code;
                r.body = readAll(in, (int) total);
                throw new IOException(r.error());
            }
            byte[] buf = new byte[8192];
            long done = 0, shown = -1;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                if (p != null && done - shown >= 32768) { shown = done; p.progress(done, total); }
            }
            out.flush();
            if (total > 0 && done < total) throw new IOException("connection dropped");
            if (p != null) p.progress(done, total);
            return done;
        } finally {
            try { if (in != null) in.close(); } catch (IOException e) { /* ignore */ }
            try { if (c != null) c.close(); } catch (IOException e) { /* ignore */ }
        }
    }

    /** Unblocks a hung long-poll (closing the stream/connection makes the blocked read throw). */
    void abortPoll() {
        InputStream in = pollIn;
        HttpConnection c = pollConn;
        pollIn = null;
        pollConn = null;
        pollStarted = 0;
        try { if (in != null) in.close(); } catch (Throwable e) { /* ignore */ }
        try { if (c != null) c.close(); } catch (Throwable e) { /* ignore */ }
    }

    static byte[] readAll(InputStream in, int len) throws IOException {
        if (len > 0) {
            byte[] b = new byte[len];
            int off = 0;
            while (off < len) {
                int n = in.read(b, off, len - off);
                if (n < 0) break;
                off += n;
            }
            if (off == len) return b;
            byte[] t = new byte[off];
            System.arraycopy(b, 0, t, 0, off);
            return t;
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream(4096);
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        return o.toByteArray();
    }

    /** Align the signing clock with the server (the phone's clock is often minutes off). */
    void syncClock() throws IOException {
        long t0 = System.currentTimeMillis() / 1000;
        Resp r = call("GET", "/v1/time", null, false);
        if (r.ok()) skew = Util.toLong(Util.field(r.head(), 1), t0) - t0;
    }
}
