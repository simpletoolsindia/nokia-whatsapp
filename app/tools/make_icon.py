"""Writes res/icon.png: a 48x48 green chat bubble (no PIL needed)."""
import struct, zlib, sys, math
S = 48
def px(x, y):
    cx, cy, r = 24, 22, 19
    d = math.hypot(x + .5 - cx, y + .5 - cy)
    tail = (x >= 8 and x <= 18 and y >= 32 and y <= 45 and (y - 32) <= (18 - x) * 1.3)
    if d <= r or tail:
        # white dots inside the bubble
        for dx in (-8, 0, 8):
            if math.hypot(x + .5 - (cx + dx), y + .5 - cy) <= 3.2: return (255, 255, 255, 255)
        a = 255 if d <= r - .5 or tail else int(255 * (r + .5 - d))
        return (37, 211, 102, max(0, min(255, a)))
    return (0, 0, 0, 0)
raw = b''.join(b'\x00' + b''.join(bytes(px(x, y)) for x in range(S)) for y in range(S))
def chunk(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', S, S, 8, 6, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')
open(sys.argv[1], 'wb').write(png)
