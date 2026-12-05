"""Writes res/notify.wav (short two-note chime) and res/ring.wav (one ring cycle, looped by the app). 8 kHz 16-bit mono."""
import math, struct, sys
RATE = 8000
def tone(freqs, ms, vol=0.55):
    n = int(RATE * ms / 1000); out = []
    for i in range(n):
        t = i / RATE
        env = min(1, i / 80) * min(1, (n - i) / 400)          # quick attack, soft release
        s = sum(math.sin(2 * math.pi * f * t) for f in freqs) / len(freqs)
        out.append(int(32767 * vol * env * s))
    return out
def silence(ms): return [0] * int(RATE * ms / 1000)
def wav(path, samples):
    data = b''.join(struct.pack('<h', max(-32768, min(32767, s))) for s in samples)
    hdr = b'RIFF' + struct.pack('<I', 36 + len(data)) + b'WAVEfmt ' + struct.pack('<IHHIIHH', 16, 1, 1, RATE, RATE * 2, 2, 16) + b'data' + struct.pack('<I', len(data))
    open(path, 'wb').write(hdr + data)
out = sys.argv[1]
wav(f'{out}/notify.wav', tone([988, 1976], 110) + silence(40) + tone([1319, 2637], 230))
ring = []
for _ in range(2):
    ring += tone([784, 1568], 140) + silence(30) + tone([988, 1976], 140) + silence(30) + tone([1175, 2349], 220) + silence(120)
wav(f'{out}/ring.wav', ring + silence(900))
print('sounds written')
