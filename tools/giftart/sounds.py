"""Original sound effects for the gifts, synthesised here (no samples), written as small Ogg Vorbis files."""
import os
import subprocess
import tempfile

import numpy as np
import soundfile as sf

SR = 44100


def t_axis(sec):
    return np.arange(int(SR * sec)) / SR


def env_adsr(n, a=0.01, d=0.1, s=0.6, r=0.2):
    e = np.ones(n) * s
    A, D, R = int(a * SR), int(d * SR), int(r * SR)
    A = min(A, n); e[:A] = np.linspace(0, 1, A)
    D2 = min(D, n - A); e[A:A + D2] = np.linspace(1, s, D2)
    if R < n:
        e[-R:] *= np.linspace(1, 0, R)
    return e


def bell(freq, sec, decay=3.0, partials=((1, 1), (2.76, 0.4), (5.4, 0.2), (8.93, 0.1))):
    t = t_axis(sec)
    out = sum(a * np.sin(2 * np.pi * freq * m * t) * np.exp(-t * decay * m ** 0.5) for m, a in partials)
    return out * np.minimum(1, t / 0.004)


def pluck(freq, sec, damp=0.996):
    """Karplus-Strong plucked string."""
    n = int(SR * sec); p = max(2, int(SR / freq))
    rng = np.random.default_rng(int(freq))
    buf = rng.uniform(-1, 1, p); out = np.zeros(n)
    for i in range(n):
        out[i] = buf[i % p]
        buf[i % p] = damp * 0.5 * (buf[i % p] + buf[(i + 1) % p])
    return out


def saw(freq_curve, t):
    phase = np.cumsum(freq_curve) / SR
    return 2 * (phase % 1) - 1


def lowpass(x, cutoff):
    """One-pole low-pass; cutoff may be an array."""
    cutoff = np.broadcast_to(np.asarray(cutoff, float), x.shape)
    a = np.exp(-2 * np.pi * cutoff / SR)
    y = np.zeros_like(x); prev = 0.0
    for i in range(len(x)):
        prev = (1 - a[i]) * x[i] + a[i] * prev
        y[i] = prev
    return y


def noise(sec, seed=1):
    return np.random.default_rng(seed).uniform(-1, 1, int(SR * sec))


def place(track, clip, at):
    i = int(at * SR)
    j = min(len(track), i + len(clip))
    track[i:j] += clip[:j - i]


def note(n):
    return 440 * 2 ** ((n - 69) / 12)


def sparkle_run(track, start, notes, step=0.07, level=0.25, decay=5):
    for k, n in enumerate(notes):
        place(track, level * bell(note(n), 1.2, decay), start + k * step)


# ---------------------------------------------------------------------------------- per gift

def little_heart():
    tr = np.zeros(int(SR * 1.8)); t = t_axis(0.25)
    thump = np.sin(2 * np.pi * (70 - 30 * t / 0.25) * t) * np.exp(-t * 18)
    place(tr, 0.9 * thump, 0.0); place(tr, 0.7 * thump, 0.22)
    sparkle_run(tr, 0.5, [84, 88, 91], step=0.09, level=0.2)
    return tr


def butterfly():
    tr = np.zeros(int(SR * 1.8))
    for k in range(10):
        place(tr, 0.12 * bell(note(86 + (k % 3) * 3), 0.4, 9), 0.05 + k * 0.11)
    flutter = noise(1.6, 3) * (0.5 + 0.5 * np.sin(2 * np.pi * 14 * t_axis(1.6))) * 0.05
    place(tr, lowpass(flutter, 3000) * env_adsr(len(flutter), 0.2, 0.2, 1, 0.6), 0.0)
    return tr


def blooming_rose():
    tr = np.zeros(int(SR * 2.6))
    for k, n in enumerate([60, 64, 67, 71, 74, 76, 79]):
        place(tr, 0.32 * pluck(note(n), 1.8), k * 0.12)
    sparkle_run(tr, 0.95, [88, 91], step=0.12, level=0.12)
    return tr


def balloons():
    tr = np.zeros(int(SR * 1.8)); t = t_axis(0.6)
    whoop = np.sin(2 * np.pi * np.cumsum(300 + 900 * (t / 0.6) ** 2) / SR) * env_adsr(len(t), 0.02, 0.1, 0.8, 0.2)
    place(tr, 0.25 * whoop, 0.0); place(tr, 0.2 * whoop, 0.25)
    sparkle_run(tr, 0.7, [79, 83, 86, 91], step=0.08, level=0.22)
    return tr


def party_cake():
    tr = np.zeros(int(SR * 2.4))
    for k, n in enumerate([72, 76, 79, 84, 79, 84]):
        place(tr, 0.28 * bell(note(n), 0.9, 4), k * 0.13 if k < 4 else 0.62 + (k - 4) * 0.18)
    pop = noise(0.15, 9) * np.exp(-t_axis(0.15) * 40)
    place(tr, 0.4 * lowpass(pop, 4000), 0.95)
    crackle = noise(1.0, 4) * (np.random.default_rng(5).random(SR) > 0.985)
    place(tr, 0.3 * crackle, 1.0)
    return tr


def royal_crown():
    tr = np.zeros(int(SR * 2.6))
    for at, notes, dur in [(0.0, [60, 64, 67], 0.25), (0.3, [60, 64, 67], 0.15), (0.48, [65, 69, 72], 0.3),
                           (0.85, [67, 72, 76], 1.4)]:
        t = t_axis(dur)
        brass = sum(saw(np.full(len(t), note(n)), t) for n in notes) / 3
        brass = lowpass(brass, 1200 + 1800 * np.minimum(1, t / 0.05)) * env_adsr(len(t), 0.03, 0.08, 0.8, min(0.3, dur / 2))
        place(tr, 0.3 * brass, at)
    sparkle_run(tr, 1.0, [91, 95, 98], step=0.09, level=0.12)
    return tr


def milky_way():
    sec = 4.0; t = t_axis(sec); tr = np.zeros(len(t))
    pad = sum(np.sin(2 * np.pi * note(n) * t + 0.3 * np.sin(2 * np.pi * 0.2 * t * (i + 1)))
              for i, n in enumerate([48, 55, 62, 67, 71]))
    tr += 0.09 * pad * env_adsr(len(t), 1.0, 0.5, 0.9, 1.5)
    rng = np.random.default_rng(11)
    for k in range(14):
        place(tr, 0.08 * bell(note(rng.choice([79, 83, 86, 88, 91, 95])), 1.0, 6), 0.3 + k * 0.22)
    return tr


def diamond_ring():
    tr = np.zeros(int(SR * 2.2))
    glass = ((1, 1), (2.32, 0.5), (4.25, 0.3), (6.63, 0.15))
    for k, n in enumerate([88, 95, 91, 100]):
        place(tr, 0.24 * bell(note(n), 1.6, 3.5, glass), k * 0.16)
    sparkle_run(tr, 0.8, [96, 100, 103, 108], step=0.06, level=0.1, decay=8)
    return tr


def crown_jewels():
    """A low royal chord, then a cascade of glassy chimes as the diamond turns in its ring of light."""
    sec = 4.4; t = t_axis(sec); tr = np.zeros(len(t))
    chord = sum(np.sin(2 * np.pi * note(n) * t) for n in (43, 50, 55, 59, 62))
    tr += 0.08 * chord * env_adsr(len(t), 0.4, 0.6, 0.7, 1.6)
    glass = ((1, 1), (2.32, 0.5), (4.25, 0.3), (6.63, 0.15))
    for k, n in enumerate([84, 88, 91, 96, 100, 103, 108]):
        place(tr, 0.2 * bell(note(n), 1.8, 3.0, glass), 0.35 + k * 0.13)
    sparkle_run(tr, 1.6, [103, 107, 110, 115, 110, 107, 103], step=0.08, level=0.08, decay=7)
    return tr


def sports_car():
    sec = 2.6; t = t_axis(sec)
    rpm = np.interp(t, [0, 0.3, 0.9, 1.2, 2.0, 2.6], [45, 40, 150, 110, 180, 60])
    eng = saw(rpm, t) * 0.6 + saw(rpm * 2.01, t) * 0.3
    eng = lowpass(eng, 300 + rpm * 6) * env_adsr(len(t), 0.05, 0.1, 1, 0.5)
    roar = lowpass(noise(sec, 6), 800) * (rpm / 180) * 0.3
    return 0.55 * eng + roar


def moon_rocket():
    sec = 5.0; t = t_axis(sec); tr = np.zeros(len(t))
    for k in range(3):
        place(tr, 0.25 * np.sin(2 * np.pi * 880 * t_axis(0.12)) * env_adsr(int(0.12 * SR), 0.005, 0.02, 1, 0.03), k * 0.45)
    ign = np.clip((t - 1.4) / 0.5, 0, 1)
    rumble = lowpass(noise(sec, 8), 120 + 500 * ign) * ign * env_adsr(len(t), 0.01, 0.1, 1, 1.2) * 1.8
    whoosh = lowpass(noise(sec, 12), 1500 + 3000 * np.clip((t - 2.2) / 2, 0, 1)) * np.clip((t - 2.0) / 1.5, 0, 1) * 0.25
    tr += rumble + whoosh * env_adsr(len(t), 0.01, 0.1, 1, 1.0)
    return tr


ALL = [little_heart, butterfly, blooming_rose, balloons, party_cake, royal_crown, milky_way, diamond_ring,
       sports_car, moon_rocket]


def write_ogg(x, path, peak=0.7):
    x = x / max(1e-9, np.max(np.abs(x))) * peak
    fade = min(len(x), int(0.05 * SR)); x[-fade:] *= np.linspace(1, 0, fade)
    with tempfile.TemporaryDirectory() as d:
        wav = os.path.join(d, "a.wav")
        sf.write(wav, x.astype(np.float32), SR)
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", wav, "-ac", "1", "-c:a", "libvorbis", "-q:a", "3", path],
                       check=True)


if __name__ == "__main__":
    import sys
    out = sys.argv[1] if len(sys.argv) > 1 else "/tmp/g3/sounds"
    os.makedirs(out, exist_ok=True)
    for fn in ALL:
        p = os.path.join(out, fn.__name__ + ".ogg")
        write_ogg(fn(), p)
        print(fn.__name__, os.path.getsize(p))
