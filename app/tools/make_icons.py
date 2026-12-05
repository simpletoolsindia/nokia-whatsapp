"""Renders the app's small icons as anti-aliased PNGs (no PIL): python3 make_icons.py <res dir>.
Shapes are described in a 24x24 design box and supersampled."""
import math, struct, sys, zlib, os

def png(path, size, color, shapes, rot=0.0, ss=4):
    r, g, b = color
    cx = cy = 12.0
    ca, sa = math.cos(math.radians(rot)), math.sin(math.radians(rot))
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            hit = 0
            for sy in range(ss):
                for sx in range(ss):
                    # sample point in 24-box coordinates, un-rotated around the centre
                    px = (x + (sx + .5) / ss) * 24.0 / size
                    py = (y + (sy + .5) / ss) * 24.0 / size
                    dx, dy = px - cx, py - cy
                    ux, uy = cx + dx * ca + dy * sa, cy - dx * sa + dy * ca
                    if any(s(ux, uy) for s in shapes): hit += 1
            row += bytes((r, g, b, int(255 * hit / (ss * ss))))
        rows.append(bytes(row))
    raw = b''.join(rows)
    def chunk(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    data = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')
    open(path, 'wb').write(data)

def capsule(ax, ay, bx, by, rad):
    def f(x, y):
        vx, vy, wx, wy = bx - ax, by - ay, x - ax, y - ay
        t = max(0, min(1, (wx * vx + wy * vy) / (vx * vx + vy * vy or 1)))
        return math.hypot(x - (ax + t * vx), y - (ay + t * vy)) <= rad
    return f

def circle(cx, cy, rad): return lambda x, y: math.hypot(x - cx, y - cy) <= rad

def arc(cx, cy, rad, thick, a0, a1):
    def f(x, y):
        d = math.hypot(x - cx, y - cy)
        if abs(d - rad) > thick / 2: return False
        a = math.degrees(math.atan2(y - cy, x - cx)) % 360
        return a0 <= a <= a1 if a0 <= a1 else (a >= a0 or a <= a1)
    return f

def poly(pts):
    def f(x, y):
        inside = False
        for i in range(len(pts)):
            (x1, y1), (x2, y2) = pts[i], pts[(i + 1) % len(pts)]
            if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1: inside = not inside
        return inside
    return f

# classic handset: earpiece top-left, mouthpiece bottom-right, band bowing to the bottom-left
C = (16.3, 8.0)
R = 10.0
HANDSET = [
    arc(C[0], C[1], R, 3.8, 90, 180),
    capsule(C[0] - R - 0.6, C[1] + 1.0, C[0] - R - 0.6, C[1] - 4.6, 2.9),   # earpiece (top-left)
    capsule(C[0] - 1.0, C[1] + R + 0.6, C[0] + 4.6, C[1] + R + 0.6, 2.9),   # mouthpiece (bottom-right)
]
MIC = [capsule(12, 5, 12, 11.5, 3.6), arc(12, 11, 6.6, 1.9, 0, 180), capsule(12, 17.6, 12, 20.5, 1.0), capsule(8.5, 20.8, 15.5, 20.8, 1.0)]
CHAT = [circle(12, 11, 8.4), poly([(5.2, 15.5), (4, 21.5), (10, 18.5)])]
CHAT_HOLE = None

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
W, G, R, T, GR = (255, 255, 255), (37, 211, 102), (234, 0, 56), (7, 94, 84), (134, 150, 160)
png(f'{out}/phone_w.png', 22, W, HANDSET)
png(f'{out}/phone_g.png', 22, (0, 168, 132), HANDSET)
png(f'{out}/phone_big.png', 34, W, HANDSET)
png(f'{out}/hangup_big.png', 34, W, HANDSET, rot=135)
png(f'{out}/mic_w.png', 24, W, MIC)
png(f'{out}/mic_g.png', 18, GR, MIC)
png(f'{out}/mic_r.png', 20, R, MIC)
png(f'{out}/chat_w.png', 26, W, CHAT)
png(f'{out}/chat_big.png', 30, T, CHAT)
print('icons written to', out)
