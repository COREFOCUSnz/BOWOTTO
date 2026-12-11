#!/usr/bin/env python3
"""Measure the IR A/B renders: level, 1/3-octave balance, mains-hum lines.
Also writes level-matched listening copies (file gain only, same for L/R)."""
import numpy as np, struct, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
RAW, OUT = os.path.join(HERE, "raw-renders"), os.path.join(HERE, "listen")
os.makedirs(OUT, exist_ok=True)

def read24(path):
    b = open(path, "rb").read(); pos = 12
    while pos + 8 <= len(b):
        cid, size = b[pos:pos+4], struct.unpack("<I", b[pos+4:pos+8])[0]
        if cid == b"fmt ": tag, ch, sr, _, _, bits = struct.unpack("<HHIIHH", b[pos+8:pos+24])
        if cid == b"data": d = b[pos+8:pos+8+size]
        pos += 8 + size + (size & 1)
    assert bits == 24, bits
    a = np.frombuffer(d, dtype=np.uint8).reshape(-1, 3).astype(np.int32)
    v = a[:, 0] | (a[:, 1] << 8) | (a[:, 2] << 16)
    v = np.where(v >= 1 << 23, v - (1 << 24), v).astype(np.float64) / (1 << 23)
    return sr, v.reshape(-1, ch)

def write24(path, sr, x):
    v = np.clip(np.round(x * (1 << 23)), -(1 << 23), (1 << 23) - 1).astype(np.int32).reshape(-1)
    d = np.stack([v & 255, (v >> 8) & 255, (v >> 16) & 255], axis=1).astype(np.uint8).tobytes()
    ch = x.shape[1]
    fmt = struct.pack("<HHIIHH", 1, ch, sr, sr*ch*3, ch*3, 24)
    body = b"WAVE" + b"fmt " + struct.pack("<I", 16) + fmt + b"data" + struct.pack("<I", len(d)) + d
    open(path, "wb").write(b"RIFF" + struct.pack("<I", len(body)) + body)

db = lambda v: 20*np.log10(np.maximum(v, 1e-12))
BANDS = [63, 80, 100, 125, 160, 200, 250, 315, 400, 500, 630, 800, 1000, 1250, 1600, 2000, 2500, 3150, 4000, 5000, 6300, 8000, 10000]

def spectrum(m, sr):
    n = 1 << 16; hop = n // 2; w = np.hanning(n); acc = 0; k = 0
    for s in range(0, len(m) - n, hop):
        acc = acc + np.abs(np.fft.rfft(m[s:s+n] * w))**2; k += 1
    return np.fft.rfftfreq(n, 1/sr), acc / k

def bands(f, p):
    return np.array([10*np.log10(p[(f >= c/2**(1/6)) & (f < c*2**(1/6))].sum() + 1e-30) for c in BANDS])

def line(f, p, hz):          # narrow line vs the median of its neighbourhood: is there a hum tone?
    i = np.argmin(np.abs(f - hz)); pk = p[i-1:i+2].max()
    nb = np.concatenate([p[i-14:i-4], p[i+5:i+15]])
    return 10*np.log10(pk / np.median(nb))

res = {}
for chan in ("muff", "clean"):
    print("\n=== %s ===" % chan.upper())
    for tag in ("A-synthetic", "B-otto-raw", "C-otto-trimmed"):
        sr, x = read24(os.path.join(RAW, "%s-%s.wav" % (chan, tag)))
        m = x.mean(axis=1); f, p = spectrum(m, sr)
        res[(chan, tag)] = dict(sr=sr, x=x, rms=db(np.sqrt((x**2).mean())), peak=db(np.abs(x).max()), b=bands(f, p),
                                h50=line(f, p, 50), h100=line(f, p, 100), h150=line(f, p, 150))
        r = res[(chan, tag)]
        print("%-16s rms %6.2f dB  peak %6.2f dB   hum line over neighbours: 50 Hz %+5.1f  100 Hz %+5.1f  150 Hz %+5.1f"
              % (tag, r["rms"], r["peak"], r["h50"], r["h100"], r["h150"]))
    A, B, C = (res[(chan, t)] for t in ("A-synthetic", "B-otto-raw", "C-otto-trimmed"))
    d = lambda u, v: db(np.sqrt(((u["x"] - v["x"])**2).mean())) - v["rms"]
    print("difference signal rel. level:  B vs A %+.1f dB   C vs A %+.1f dB   C vs B %+.1f dB" % (d(B, A), d(C, A), d(C, B)))
    print("1/3-oct, each normalised to its own 1 kHz band (dB):")
    print("   Hz    synthetic  otto-trim   otto minus synthetic")
    i1k = BANDS.index(1000)
    for i, c in enumerate(BANDS):
        a, c_ = A["b"][i] - A["b"][i1k], C["b"][i] - C["b"][i1k]
        print(" %5d   %7.1f   %7.1f     %+6.1f" % (c, a, c_, c_ - a))
    # level-matched listening copies: every file to the same RMS, guard nowhere near (file gain only)
    target = -20.0
    for t, r in (("A-synthetic", A), ("B-otto-raw", B), ("C-otto-trimmed", C)):
        g = 10**((target - r["rms"]) / 20); y = r["x"] * g
        assert np.abs(y).max() < 0.99, (chan, t, np.abs(y).max())
        write24(os.path.join(OUT, "%s-%s.wav" % (chan, t)), r["sr"], y)
        print("listen/%s-%s.wav  gain %+.2f dB -> rms %.1f, peak %.1f dBFS" % (chan, t, db(g), target, db(np.abs(y).max())))
