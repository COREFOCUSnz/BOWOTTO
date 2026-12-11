#!/usr/bin/env python3
"""Trim Otto's Fender Twin IR to the cab response and drop the mains-hum tail.

Reads  ir-compare/source/otto-twin-ir-ORIGINAL.wav  (write-protected copy; never edited)
Writes ir-compare/otto-twin-trimmed.wav             (32-bit float mono, same rate)

The capture's tail (after ~75 ms) is a flat 50 Hz hum floor, not cab or room.
Keep 0..FADE_START untouched, raised-cosine fade FADE_START..FADE_END, cut the rest.
"""
import struct, sys, math, os

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "source", "otto-twin-ir-ORIGINAL.wav")
DST = os.path.join(HERE, "otto-twin-trimmed.wav")
FADE_START_MS, FADE_END_MS = 40.0, 80.0   # response is +12 dB over the hum floor at 50 ms, at the floor by ~75 ms

def read_float_wav(path):
    b = open(path, "rb").read()
    assert b[:4] == b"RIFF" and b[8:12] == b"WAVE"
    pos, fmt, data = 12, None, None
    while pos + 8 <= len(b):
        cid, size = b[pos:pos+4], struct.unpack("<I", b[pos+4:pos+8])[0]
        body = b[pos+8:pos+8+size]
        if cid == b"fmt ": fmt = struct.unpack("<HHIIHH", body[:16])
        if cid == b"data": data = body
        pos += 8 + size + (size & 1)
    tag, ch, sr, _, _, bits = fmt
    assert tag == 3 and bits == 32 and ch == 1, fmt
    n = len(data) // 4
    return sr, list(struct.unpack("<%df" % n, data[:n*4]))

def write_float_wav(path, sr, x):
    data = struct.pack("<%df" % len(x), *x)
    fmt = struct.pack("<HHIIHH", 3, 1, sr, sr*4, 4, 32)
    fact = struct.pack("<I", len(x))
    body = b"WAVE" + b"fmt " + struct.pack("<I", 16) + fmt + b"fact" + struct.pack("<I", 4) + fact \
           + b"data" + struct.pack("<I", len(data)) + data
    open(path, "wb").write(b"RIFF" + struct.pack("<I", len(body)) + body)

def db(v): return 20*math.log10(max(v, 1e-12))

sr, x = read_float_wav(SRC)
print("source: %d samples @ %d Hz, peak %.4f at %d" % (len(x), sr, max(abs(v) for v in x), max(range(len(x)), key=lambda i: abs(x[i]))))

# decay curve, 5 ms windows -- where does the cab stop and the floor start?
w = int(sr*0.005)
floor = math.sqrt(sum(v*v for v in x[int(sr*0.3):])/len(x[int(sr*0.3):]))
print("hum floor (300 ms..end): %.1f dBFS rms" % db(floor))
for k in range(0, 24):
    seg = x[k*w:(k+1)*w]
    r = math.sqrt(sum(v*v for v in seg)/len(seg))
    print("  %3d-%3d ms  %6.1f dB  (%+5.1f vs floor)" % (k*5, k*5+5, db(r), db(r)-db(floor)))

a, b_ = int(sr*FADE_START_MS/1000), int(sr*FADE_END_MS/1000)
y = []
for i in range(b_):
    g = 1.0 if i < a else 0.5*(1+math.cos(math.pi*(i-a)/(b_-a)))
    y.append(x[i]*g)
write_float_wav(DST, sr, y)

e_all = sum(v*v for v in x); e_keep = sum(v*v for v in y); e_cut = e_all - e_keep
print("wrote %s: %d samples (%.1f ms)" % (os.path.basename(DST), len(y), 1000*len(y)/sr))
print("energy kept %.2f dB of original (removed part is %.1f dB below the total)" % (10*math.log10(e_keep/e_all), 10*math.log10(e_all/max(e_cut,1e-30))))
