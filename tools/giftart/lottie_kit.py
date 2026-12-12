"""
A small kit for writing Lottie (bodymovin 5.7) animations by hand in Python.

Every gift in Relay is drawn with this kit as original vector art: shapes are bezier paths
with gradient fills, and everything that moves is keyframed. No emoji, fonts or bitmaps
are used, so the files are small, sharp at any size, and ours to ship.
"""
import math
import re

FPS = 30
SIZE = 512


# ---------------------------------------------------------------- values

def hexc(h, a=1.0):
    """'#RRGGBB' -> [r, g, b, a] in 0..1."""
    h = h.lstrip('#')
    return [int(h[0:2], 16) / 255, int(h[2:4], 16) / 255, int(h[4:6], 16) / 255, a]


def static(v):
    return {"a": 0, "k": v}


def _ease(kind):
    # Bezier handles for the curve *leaving* a keyframe (o) and *arriving* at the next (i).
    return {
        "linear": ([0.333], [0.333], [0.667], [0.667]),
        "ease": ([0.42], [0], [0.58], [1]),
        "out": ([0.17], [0.67], [0.3], [1]),
        "in": ([0.6], [0], [0.83], [0.83]),
        "back": ([0.34], [1.56], [0.64], [1]),
    }[kind]


def anim(*frames, ease="ease"):
    """anim((t, value), (t, value), ...) -> animated property. Values are numbers or lists."""
    out = []
    for i, (t, v) in enumerate(frames):
        v = v if isinstance(v, list) else [v]
        k = {"t": t, "s": v}
        if i < len(frames) - 1:
            ox, oy, ix, iy = _ease(ease)
            n = len(v)
            k["o"] = {"x": ox * n, "y": oy * n}
            k["i"] = {"x": ix * n, "y": iy * n}
        out.append(k)
    return {"a": 1, "k": out}


def loop(period, values, t0=0, end=None, ease="ease"):
    """Repeat values every `period` frames from t0 up to end (inclusive), ending on values[0]."""
    end = end if end is not None else period
    step = period / len(values)
    frames, t, i = [], t0, 0
    while t <= end + 1e-6:
        frames.append((round(t, 3), values[i % len(values)]))
        t += step
        i += 1
    if frames[-1][0] < end:
        frames.append((end, values[i % len(values)]))
    return anim(*frames, ease=ease)


def prop(v):
    """Pass animated dicts through, wrap plain values."""
    return v if isinstance(v, dict) else static(v)


# ---------------------------------------------------------------- paths

_TOKEN = re.compile(r"[MmLlHhVvCcSsQqZz]|-?\d*\.?\d+(?:e-?\d+)?")


def svg_path(d):
    """Parse an SVG path string (M L H V C S Q Z, absolute or relative) into Lottie bezier shapes.
    Returns a list of shapes, one per subpath."""
    toks = _TOKEN.findall(d)
    i, cmd = 0, None
    x = y = 0.0
    subs = []
    cur = None  # dict(v=[], i=[], o=[])
    last_ctrl = None

    def num():
        nonlocal i
        v = float(toks[i]); i += 1
        return v

    def start(px, py):
        nonlocal cur
        cur = {"v": [[px, py]], "i": [[0, 0]], "o": [[0, 0]], "c": False}
        subs.append(cur)

    def add(px, py, c1=None, c2=None):
        # c1: out handle of previous vertex (absolute), c2: in handle of new vertex (absolute)
        pv = cur["v"][-1]
        if c1 is not None:
            cur["o"][-1] = [c1[0] - pv[0], c1[1] - pv[1]]
        cur["v"].append([px, py])
        cur["i"].append([c2[0] - px, c2[1] - py] if c2 is not None else [0, 0])
        cur["o"].append([0, 0])

    while i < len(toks):
        t = toks[i]
        if re.match(r"[A-Za-z]", t):
            cmd = t; i += 1
            if cmd in "Zz":
                if cur:
                    # Merge a closing vertex that lands on the start.
                    if len(cur["v"]) > 1 and abs(cur["v"][-1][0] - cur["v"][0][0]) < 1e-6 and abs(cur["v"][-1][1] - cur["v"][0][1]) < 1e-6:
                        cur["i"][0] = cur["i"][-1]
                        cur["v"].pop(); cur["i"].pop(); cur["o"].pop()
                    cur["c"] = True
                    x, y = cur["v"][0]
                last_ctrl = None
                continue
        rel = cmd.islower()
        c = cmd.upper()
        if c == "M":
            nx, ny = num(), num()
            if rel: nx += x; ny += y
            x, y = nx, ny
            start(x, y)
            cmd = "l" if rel else "L"
            last_ctrl = None
        elif c == "L":
            nx, ny = num(), num()
            if rel: nx += x; ny += y
            x, y = nx, ny
            add(x, y); last_ctrl = None
        elif c == "H":
            nx = num(); x = nx + x if rel else nx
            add(x, y); last_ctrl = None
        elif c == "V":
            ny = num(); y = ny + y if rel else ny
            add(x, y); last_ctrl = None
        elif c == "C":
            x1, y1, x2, y2, nx, ny = (num() for _ in range(6))
            if rel:
                x1 += x; y1 += y; x2 += x; y2 += y; nx += x; ny += y
            add(nx, ny, (x1, y1), (x2, y2))
            last_ctrl = (x2, y2); x, y = nx, ny
        elif c == "S":
            x2, y2, nx, ny = (num() for _ in range(4))
            if rel:
                x2 += x; y2 += y; nx += x; ny += y
            x1, y1 = (2 * x - last_ctrl[0], 2 * y - last_ctrl[1]) if last_ctrl else (x, y)
            add(nx, ny, (x1, y1), (x2, y2))
            last_ctrl = (x2, y2); x, y = nx, ny
        elif c == "Q":
            qx, qy, nx, ny = (num() for _ in range(4))
            if rel:
                qx += x; qy += y; nx += x; ny += y
            c1 = (x + 2 / 3 * (qx - x), y + 2 / 3 * (qy - y))
            c2 = (nx + 2 / 3 * (qx - nx), ny + 2 / 3 * (qy - ny))
            add(nx, ny, c1, c2)
            last_ctrl = None; x, y = nx, ny
        else:
            raise ValueError("unsupported command " + cmd)
    return subs


def smooth(points, closed=True, tension=0.5):
    """A smooth bezier through points (Catmull-Rom)."""
    n = len(points)
    v, ins, outs = [], [], []
    for k in range(n):
        p = points[k]
        if closed:
            a, b = points[(k - 1) % n], points[(k + 1) % n]
        else:
            a = points[max(k - 1, 0)]; b = points[min(k + 1, n - 1)]
        tx, ty = (b[0] - a[0]) * tension / 3 * 2, (b[1] - a[1]) * tension / 3 * 2
        if not closed and (k == 0 or k == n - 1):
            tx, ty = tx / 2, ty / 2
        v.append(list(p)); ins.append([-tx, -ty]); outs.append([tx, ty])
    return {"v": v, "i": ins, "o": outs, "c": closed}


def shape_value(s):
    return {"i": s["i"], "o": s["o"], "v": s["v"], "c": s["c"]}


# ---------------------------------------------------------------- shape items

def sh(shape, morph=None):
    """A path. `morph` is a list of (t, shape) for an animated path; all shapes need the same vertex count."""
    if morph:
        frames = []
        for idx, (t, s) in enumerate(morph):
            k = {"t": t, "s": [shape_value(s)]}
            if idx < len(morph) - 1:
                k["o"] = {"x": [0.42], "y": [0]}; k["i"] = {"x": [0.58], "y": [1]}
            frames.append(k)
        return {"ty": "sh", "ks": {"a": 1, "k": frames}}
    return {"ty": "sh", "ks": static(shape_value(shape))}


def paths(d):
    return [sh(s) for s in svg_path(d)]


def ellipse(cx, cy, w, h=None):
    return {"ty": "el", "p": prop([cx, cy]), "s": prop([w, w if h is None else h])}


def rect(cx, cy, w, h, r=0):
    return {"ty": "rc", "p": prop([cx, cy]), "s": prop([w, h]), "r": prop(r)}


def star(cx, cy, outer, inner, points=4, rot=0):
    return {"ty": "sr", "sy": 1, "d": 1, "p": prop([cx, cy]), "or": prop(outer), "ir": prop(inner),
            "os": static(0), "is": static(0), "pt": prop(points), "r": prop(rot)}


def fill(color, opacity=100):
    return {"ty": "fl", "c": prop(color if isinstance(color, dict) else (hexc(color) if isinstance(color, str) else color)),
            "o": prop(opacity), "r": 1}


def stroke(color, width, opacity=100, cap=2, join=2):
    return {"ty": "st", "c": prop(hexc(color) if isinstance(color, str) else color), "o": prop(opacity),
            "w": prop(width), "lc": cap, "lj": join, "ml": 4}


def _stops(stops):
    """stops: [(pos, '#hex', alpha?), ...] -> Lottie gradient array with optional alpha stops."""
    col, alp, has_alpha = [], [], False
    for s in stops:
        pos, h = s[0], s[1]
        a = s[2] if len(s) > 2 else 1.0
        r, g, b, _ = hexc(h)
        col += [pos, r, g, b]
        alp += [pos, a]
        if a != 1.0:
            has_alpha = True
    return col + (alp if has_alpha else []), len(stops)


def gfill(stops, start, end, radial=False, opacity=100, highlight=0):
    arr, n = _stops(stops)
    g = {"ty": "gf", "o": prop(opacity), "r": 1, "s": prop(start), "e": prop(end), "t": 2 if radial else 1,
         "g": {"p": n, "k": static(arr)}}
    if radial:
        g["h"] = static(highlight); g["a"] = static(0)
    return g


def gstroke(stops, start, end, width, opacity=100):
    arr, n = _stops(stops)
    return {"ty": "gs", "o": prop(opacity), "w": prop(width), "s": prop(start), "e": prop(end), "t": 1,
            "g": {"p": n, "k": static(arr)}, "lc": 2, "lj": 2, "ml": 4}


def trim(start=0, end=100, offset=0):
    return {"ty": "tm", "s": prop(start), "e": prop(end), "o": prop(offset), "m": 1}


def tr(anchor=(0, 0), pos=(0, 0), scale=(100, 100), rot=0, opacity=100):
    return {"ty": "tr", "a": prop(list(anchor)), "p": prop(list(pos)) if not isinstance(pos, dict) else pos,
            "s": prop(list(scale)) if not isinstance(scale, dict) else scale, "r": prop(rot), "o": prop(opacity),
            "sk": static(0), "sa": static(0)}


def group(*items, name="g", anchor=(0, 0), pos=(0, 0), scale=(100, 100), rot=0, opacity=100):
    flat = []
    for it in items:
        if isinstance(it, list):
            flat.extend(it)
        else:
            flat.append(it)
    return {"ty": "gr", "nm": name, "it": flat + [tr(anchor, pos, scale, rot, opacity)]}


# ---------------------------------------------------------------- layers

class Comp:
    def __init__(self, name, frames, size=SIZE, fps=FPS):
        self.name, self.frames, self.size, self.fps = name, frames, size, fps
        self.layers = []

    def layer(self, name, *shapes, anchor=None, pos=None, scale=(100, 100), rot=0, opacity=100, ip=0, op=None, parent=None):
        """Add a shape layer. Painter's order: layers added first sit at the back."""
        c = self.size / 2
        ind = len(self.layers) + 1
        flat = []
        for s in shapes:
            flat.extend(s if isinstance(s, list) else [s])
        # Painter's order here too: Lottie draws the first shape on top, so groups are written back to front.
        flat.reverse()
        L = {
            "ddd": 0, "ind": ind, "ty": 4, "nm": name, "sr": 1,
            "ks": {
                "o": prop(opacity), "r": prop(rot),
                "p": prop(list(pos) if pos is not None and not isinstance(pos, dict) else (pos if pos is not None else [c, c, 0])),
                "a": prop(list(anchor) if anchor is not None else [c, c, 0]),
                "s": prop(list(scale) if not isinstance(scale, dict) else scale) if not isinstance(scale, dict) else scale,
            },
            "ao": 0, "shapes": flat, "ip": ip, "op": op if op is not None else self.frames, "st": 0, "bm": 0,
        }
        if parent:
            L["parent"] = parent
        self.layers.append(L)
        return ind

    def matte(self, target, *shapes, **kw):
        """Show layer `target` only inside `shapes` (an alpha track matte). Add it straight after its target."""
        assert self.layers[-1]["ind"] == target, "a matte has to be added straight after the layer it masks"
        ind = self.layer("matte", *shapes, **kw)
        self.layers[-1]["td"] = 1
        self.layers[-2]["tt"] = 1
        return ind

    def null(self, name, anchor=None, pos=None, scale=(100, 100), rot=0):
        c = self.size / 2
        ind = len(self.layers) + 1
        self.layers.append({
            "ddd": 0, "ind": ind, "ty": 3, "nm": name, "sr": 1,
            "ks": {"o": static(0), "r": prop(rot), "p": prop(list(pos) if pos is not None and not isinstance(pos, dict) else (pos or [c, c, 0])),
                   "a": prop(list(anchor) if anchor is not None else [c, c, 0]),
                   "s": prop(list(scale)) if not isinstance(scale, dict) else scale},
            "ao": 0, "ip": 0, "op": self.frames, "st": 0, "bm": 0,
        })
        return ind

    def json(self):
        # Lottie draws its first layer on top, so the list is written back to front.
        return {"v": "5.7.4", "fr": self.fps, "ip": 0, "op": self.frames, "w": self.size, "h": self.size,
                "nm": self.name, "ddd": 0, "assets": [], "layers": list(reversed(self.layers)), "markers": []}


# ---------------------------------------------------------------- reusable bits

def sparkle(comp, x, y, size, color="#FFFFFF", t0=0, period=45, parent=None, name="sparkle"):
    """A four-point glint that grows, turns and fades, then waits for its next turn. Loops on period."""
    F = comp.frames
    frames = []
    t = t0 % period
    # Each cycle: 0 -> full at +8 -> 0 at +18, then rest.
    cycles = []
    base = t - period
    while base <= F + period:
        cycles.append(base); base += period
    sc = []
    for b in cycles:
        sc += [(b, 0), (b + 8, 100), (b + 18, 0)]
    sc = [(round(tt, 2), v) for tt, v in sc]
    # Clip to [0, F] keeping a value at both ends.
    def at(tt):
        for (a, va), (bb, vb) in zip(sc, sc[1:]):
            if a <= tt <= bb:
                return va + (vb - va) * ((tt - a) / (bb - a) if bb > a else 0)
        return 0
    kept = [(0, at(0))] + [(tt, v) for tt, v in sc if 0 < tt < F] + [(F, at(F))]
    scale = anim(*[(tt, [v, v]) for tt, v in kept])
    return comp.layer(
        name,
        group(ellipse(0, 0, size * 0.7), gfill([(0, color, 0.55), (1, color, 0.0)], [0, 0], [size * 0.35, 0], radial=True), name="halo"),
        group(star(0, 0, size, size * 0.22, 4), fill(color), name="glint"),
        anchor=[0, 0, 0], pos=[x, y, 0], scale=scale, rot=anim((0, 0), (F, 90), ease="linear"), parent=parent,
    )


def soft_shadow(comp, cx, cy, w, h, opacity=28, scale=None):
    return comp.layer(
        "shadow",
        group(ellipse(0, 0, w, h), gfill([(0, "#000000", 0.55), (1, "#000000", 0.0)], [0, 0], [w / 2, 0], radial=True)),
        anchor=[0, 0, 0], pos=[cx, cy, 0], opacity=opacity, scale=scale or (100, 100),
    )


def glow(comp, cx, cy, r, color, opacity=60, pulse=None):
    o = pulse if pulse is not None else opacity
    return comp.layer(
        "glow",
        group(ellipse(0, 0, r * 2), gfill([(0, color, 0.9), (0.45, color, 0.35), (1, color, 0.0)], [0, 0], [r, 0], radial=True)),
        anchor=[0, 0, 0], pos=[cx, cy, 0], opacity=o,
    )


def _lerp(a, b, f):
    if isinstance(a, list):
        return [x + (y - x) * f for x, y in zip(a, b)]
    return a + (b - a) * f


def shifted(frames, t0, total, ease="linear"):
    """A looping keyframe list [(t, v)...] from 0 to total (v(0) == v(total)), started t0 frames later.
    Used to run the same motion on several things out of step with each other."""
    t0 = t0 % total
    if t0 == 0:
        return anim(*frames, ease=ease)

    def at(t):
        for (a, va), (b, vb) in zip(frames, frames[1:]):
            if a <= t <= b:
                return _lerp(va, vb, (t - a) / (b - a) if b > a else 0)
        return frames[-1][1]

    start = total - t0  # the source time shown at frame 0
    out = [(0, at(start))]
    for t, v in frames:
        nt = (t - start) % total
        if 0 < nt < total and not (t == total):
            out.append((nt, v))
    out.append((total, at(start)))
    out.sort(key=lambda kv: kv[0])
    # Remove duplicate times.
    clean = []
    for t, v in out:
        if clean and abs(clean[-1][0] - t) < 1e-6:
            clean[-1] = (t, v)
        else:
            clean.append((t, v))
    return anim(*[(round(t, 3), v) for t, v in clean], ease=ease)


def drift_layer(comp, name, shapes, path_from, path_to, t0, opacity=85, spin=(0, 0), grow=(100, 100)):
    """Something that travels from path_from to path_to over the whole loop, fading in and out,
    started t0 frames into the loop so several can be spread out."""
    F = comp.frames
    pos = [(0, list(path_from) + [0]), (F * 0.999, list(path_to) + [0]), (F, list(path_from) + [0])]
    # A hard reset at the end of travel; it is invisible then.
    op = [(0, 0), (F * 0.18, opacity), (F * 0.7, opacity * 0.8), (F * 0.98, 0), (F, 0)]
    rot = [(0, spin[0]), (F * 0.999, spin[1]), (F, spin[0])]
    sc = [(0, [grow[0], grow[0]]), (F * 0.999, [grow[1], grow[1]]), (F, [grow[0], grow[0]])]
    return comp.layer(name, shapes, anchor=[0, 0, 0], pos=shifted(pos, t0, F), opacity=shifted(op, t0, F),
                      rot=shifted(rot, t0, F), scale=shifted(sc, t0, F))
