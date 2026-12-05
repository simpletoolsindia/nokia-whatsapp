package wa;

/** SHA-1 and HMAC-SHA1 for CLDC 1.1 (no java.security on the 5800). */
final class Sha1 {
    private final int[] h = { 0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0 };
    private final byte[] buf = new byte[64];
    private final int[] w = new int[80];
    private int bufLen;
    private long total;

    void update(byte[] b) { update(b, 0, b.length); }

    void update(byte[] b, int off, int len) {
        total += len;
        while (len > 0) {
            int n = 64 - bufLen;
            if (n > len) n = len;
            System.arraycopy(b, off, buf, bufLen, n);
            bufLen += n; off += n; len -= n;
            if (bufLen == 64) { block(); bufLen = 0; }
        }
    }

    byte[] digest() {
        long bits = total * 8;
        byte[] pad = new byte[((bufLen < 56) ? 56 - bufLen : 120 - bufLen) + 8];
        pad[0] = (byte) 0x80;
        for (int i = 0; i < 8; i++) pad[pad.length - 1 - i] = (byte) (bits >>> (8 * i));
        long keep = total;
        update(pad, 0, pad.length);
        total = keep;
        byte[] out = new byte[20];
        for (int i = 0; i < 5; i++) {
            out[i * 4] = (byte) (h[i] >>> 24); out[i * 4 + 1] = (byte) (h[i] >>> 16);
            out[i * 4 + 2] = (byte) (h[i] >>> 8); out[i * 4 + 3] = (byte) h[i];
        }
        return out;
    }

    private void block() {
        for (int i = 0; i < 16; i++)
            w[i] = ((buf[i * 4] & 0xff) << 24) | ((buf[i * 4 + 1] & 0xff) << 16) | ((buf[i * 4 + 2] & 0xff) << 8) | (buf[i * 4 + 3] & 0xff);
        for (int i = 16; i < 80; i++) { int x = w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]; w[i] = (x << 1) | (x >>> 31); }
        int a = h[0], b = h[1], c = h[2], d = h[3], e = h[4];
        for (int i = 0; i < 80; i++) {
            int f, k;
            if (i < 20) { f = (b & c) | (~b & d); k = 0x5A827999; }
            else if (i < 40) { f = b ^ c ^ d; k = 0x6ED9EBA1; }
            else if (i < 60) { f = (b & c) | (b & d) | (c & d); k = 0x8F1BBCDC; }
            else { f = b ^ c ^ d; k = 0xCA62C1D6; }
            int t = ((a << 5) | (a >>> 27)) + f + e + k + w[i];
            e = d; d = c; c = (b << 30) | (b >>> 2); b = a; a = t;
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e;
    }

    /** HMAC-SHA1 over the concatenation of parts (null parts are skipped). */
    static byte[] hmac(byte[] key, byte[] p1, byte[] p2) {
        if (key.length > 64) { Sha1 s = new Sha1(); s.update(key); key = s.digest(); }
        byte[] ipad = new byte[64], opad = new byte[64];
        for (int i = 0; i < 64; i++) {
            byte k = i < key.length ? key[i] : 0;
            ipad[i] = (byte) (k ^ 0x36); opad[i] = (byte) (k ^ 0x5c);
        }
        Sha1 in = new Sha1();
        in.update(ipad);
        if (p1 != null) in.update(p1);
        if (p2 != null) in.update(p2);
        byte[] inner = in.digest();
        Sha1 out = new Sha1();
        out.update(opad); out.update(inner);
        return out.digest();
    }
}
