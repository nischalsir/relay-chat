"""
Relay's gift art. One function per gift, each drawing an original animated vector illustration
with lottie_kit. Every animation is a seamless loop whose first frame is the full gift, so
frame 0 doubles as the still shown in the gift panel. Run build.py to write the app's assets.
"""
import math
from lottie_kit import *

C = 256  # centre of the 512 canvas


def heart_shape(cx, cy, w, h):
    """A plump heart, w wide and h tall, centred on (cx, cy)."""
    x0, y0 = cx - w / 2, cy - h / 2
    X = lambda f: x0 + f * w
    Y = lambda f: y0 + f * h
    return (f"M{X(.5)} {Y(.27)} "
            f"C{X(.40)} {Y(.06)} {X(.12)} {Y(-.02)} {X(.03)} {Y(.20)} "
            f"C{X(-.06)} {Y(.44)} {X(.16)} {Y(.70)} {X(.5)} {Y(1.0)} "
            f"C{X(.84)} {Y(.70)} {X(1.06)} {Y(.44)} {X(.97)} {Y(.20)} "
            f"C{X(.88)} {Y(-.02)} {X(.60)} {Y(.06)} {X(.5)} {Y(.27)} Z")


# ------------------------------------------------------------------------------------------ Little Heart
def little_heart():
    F = 90
    c = Comp("Little Heart", F)
    # Two heartbeats per loop: a strong pump then a softer one.
    beat = [(0, [100, 100]), (6, [114, 114]), (11, [101, 101]), (16, [109, 109]), (26, [100, 100]),
            (45, [100, 100]), (51, [114, 114]), (56, [101, 101]), (61, [109, 109]), (71, [100, 100]), (90, [100, 100])]
    glow_o = anim((0, 35), (6, 75), (26, 35), (45, 35), (51, 75), (71, 35), (90, 35))
    glow(c, C, C + 6, 190, "#FF4D7D", pulse=glow_o)
    soft_shadow(c, C, 430, 220, 34, opacity=35, scale=anim(*[(t, [s[0] * 0.9 + 10, 100]) for t, s in beat]))

    # Small hearts drift up from behind and fade.
    for i, (dx, t0, sz) in enumerate([(-120, 0, 34), (130, 30, 26), (-70, 60, 22)]):
        drift_layer(c, f"mini{i}",
                    group(paths(heart_shape(0, 0, sz, sz * .9)), gfill([(0, "#FF9EB5"), (1, "#E0234E")], [0, -sz / 2], [0, sz / 2])),
                    (C + dx, 390), (C + dx * 1.2, 110), t0, spin=(-12 if i % 2 else 12, 12 if i % 2 else -12), grow=(70, 120))

    hw, hh = 300, 270
    body = heart_shape(0, 0, hw, hh)
    heart = c.null("beat", anchor=[0, 0, 0], pos=[C, C + 10, 0], scale=anim(*beat))
    # Rim: a slightly larger deep-red heart gives the edge depth.
    c.layer("rim", group(paths(heart_shape(0, 4, hw + 10, hh + 10)), fill("#8E0B2A")), anchor=[0, 0, 0], pos=[0, 0, 0], parent=heart)
    c.layer("body", group(paths(body), gfill([(0, "#FF7A98"), (0.45, "#F2295B"), (1, "#B3123E")], [-60, -120], [70, 140])),
            anchor=[0, 0, 0], pos=[0, 0, 0], parent=heart)
    # Shade on the lower right for a rounded look.
    c.layer("shade", group(paths(body), gfill([(0, "#7A0A2A", 0.0), (0.55, "#7A0A2A", 0.0), (1, "#7A0A2A", 0.55)], [-90, -90], [120, 140])),
            anchor=[0, 0, 0], pos=[0, 0, 0], parent=heart)
    # Big soft highlight on the left lobe, and a small hard one.
    c.layer("shine", group(paths("M-118 -64 C-118 -104 -84 -126 -52 -118 C-30 -112 -36 -92 -58 -86 C-86 -78 -96 -52 -100 -30 C-104 -10 -118 -30 -118 -64 Z"),
                           gfill([(0, "#FFFFFF", 0.85), (1, "#FFFFFF", 0.15)], [-100, -120], [-80, -20])),
            anchor=[0, 0, 0], pos=[0, 0, 0], parent=heart)
    c.layer("dot", group(ellipse(-62, -96, 20, 14), fill("#FFFFFF", 80)), anchor=[0, 0, 0], pos=[0, 0, 0], parent=heart)
    c.layer("glint", group(ellipse(70, -98, 54, 22), gfill([(0, "#FFFFFF", 0.5), (1, "#FFFFFF", 0.0)], [70, -98], [27, 0], radial=True)),
            anchor=[0, 0, 0], pos=[0, 0, 0], rot=20, parent=heart)

    sparkle(c, 380, 140, 30, t0=4, period=45)
    sparkle(c, 128, 330, 22, t0=26, period=45)
    sparkle(c, 400, 330, 18, t0=38, period=90)
    return c


# ------------------------------------------------------------------------------------------ Butterfly
def butterfly():
    F = 60
    c = Comp("Butterfly", F)
    glow(c, C, C, 200, "#60A5FA", pulse=anim((0, 40), (30, 65), (60, 40)))
    # A little trail of glowing dust behind it.
    for i in range(5):
        drift_layer(c, f"dust{i}", group(ellipse(0, 0, 10 - i), gfill([(0, "#E0F2FE", 1), (1, "#60A5FA", 0)], [0, 0], [6, 0], radial=True)),
                    (C - 20 + i * 8, C + 70), (C - 150 + i * 30, C + 200 - i * 12), t0=i * 12, opacity=90, grow=(120, 40))

    bob = c.null("fly", anchor=[0, 0, 0],
                 pos=anim((0, [C, C + 6, 0]), (15, [C + 10, C - 14, 0]), (30, [C, C - 4, 0]), (45, [C - 10, C - 16, 0]), (60, [C, C + 6, 0])),
                 rot=anim((0, -4), (30, 6), (60, -4)))

    up = "M6 -8 C30 -112 150 -168 184 -112 C206 -70 168 -14 6 4 Z"
    low = "M6 6 C92 6 150 42 138 100 C126 150 52 134 6 24 Z"

    def wing_side(sx, name):
        flap = anim((0, [sx * 100, 100]), (6, [sx * 22, 100]), (12, [sx * 100, 100]), (18, [sx * 22, 100]), (24, [sx * 100, 100]),
                    (30, [sx * 22, 100]), (36, [sx * 100, 100]), (42, [sx * 22, 100]), (48, [sx * 100, 100]), (54, [sx * 22, 100]),
                    (60, [sx * 100, 100]))
        side = c.null(name, anchor=[0, 0, 0], pos=[0, 0, 0], scale=flap)
        c.layers[-1]["parent"] = bob
        # Lower wing first so the upper one overlaps it.
        c.layer(name + "-low",
                group(paths(low), gfill([(0, "#F9A8D4"), (0.5, "#A855F7"), (1, "#3B0764")], [10, 20], [140, 120], radial=True)),
                group(paths("M14 16 C60 30 96 60 110 96"), stroke("#FFFFFF", 2, opacity=35)),
                group(ellipse(98, 98, 22), fill("#FDF4FF", 90)), group(ellipse(70, 112, 11), fill("#FDF4FF", 75)),
                group(paths(low), stroke("#1E1B4B", 6)),
                anchor=[0, 0, 0], pos=[0, 0, 0], parent=side)
        c.layer(name + "-up",
                group(paths(up), gfill([(0, "#A5F3FC"), (0.35, "#38BDF8"), (0.75, "#2563EB"), (1, "#1E1B4B")], [10, -10], [190, 0], radial=True)),
                group(paths("M14 -6 C60 -60 110 -100 160 -110"), stroke("#FFFFFF", 2.5, opacity=40)),
                group(paths("M14 -2 C70 -40 120 -56 170 -60"), stroke("#FFFFFF", 2, opacity=30)),
                group(ellipse(150, -118, 26), fill("#FFFFFF", 92)), group(ellipse(176, -86, 15), fill("#FFFFFF", 85)),
                group(ellipse(120, -136, 12), fill("#FFFFFF", 75)),
                group(paths("M30 -60 C60 -110 110 -140 150 -140 C120 -120 80 -96 40 -50 Z"), fill("#FFFFFF", 22)),
                group(paths(up), stroke("#1E1B4B", 6)),
                anchor=[0, 0, 0], pos=[0, 0, 0], parent=side)
        return side

    wing_side(-1, "left")
    wing_side(1, "right")
    # Body, head and antennae on top.
    c.layer("body",
            group(paths("M-6 -66 C-24 -96 -40 -122 -54 -132"), stroke("#1E1B4B", 4)),
            group(paths("M6 -66 C24 -96 40 -122 54 -132"), stroke("#1E1B4B", 4)),
            group(ellipse(-55, -133, 12), fill("#1E1B4B")), group(ellipse(55, -133, 12), fill("#1E1B4B")),
            group(ellipse(0, 18, 26, 120), gfill([(0, "#4C1D95"), (1, "#0F0A1F")], [-10, -40], [10, 80])),
            group(paths("M-10 -10 H10 M-11 14 H11 M-10 38 H10"), stroke("#7C3AED", 3, opacity=70)),
            group(ellipse(0, -56, 34), gfill([(0, "#6D28D9"), (1, "#1E1B4B")], [-8, -66], [10, -40])),
            group(ellipse(-7, -64, 9, 7), fill("#FFFFFF", 70)),
            anchor=[0, 0, 0], pos=[0, 0, 0], parent=bob)
    sparkle(c, 396, 136, 24, t0=5, period=30)
    sparkle(c, 120, 150, 18, t0=20, period=30)
    return c


# ------------------------------------------------------------------------------------------ Blooming Rose
def blooming_rose():
    F = 90
    c = Comp("Blooming Rose", F)
    glow(c, C, 200, 190, "#FB7185", pulse=anim((0, 45), (45, 70), (90, 45)))
    soft_shadow(c, C - 6, 478, 150, 22, opacity=40)
    sway = c.null("sway", anchor=[256, 476, 0], pos=[256, 476, 0], rot=anim((0, -2.5), (45, 2.5), (90, -2.5)))
    leaf = "M0 0 C30 -40 80 -46 112 -30 C84 6 40 18 0 0 Z"
    c.layer("stem",
            group(paths("M254 476 C246 420 266 360 256 262"), gstroke([(0, "#14532D"), (1, "#22C55E")], [250, 476], [256, 262], 15)),
            group(paths("M251 430 L236 418 L250 412 Z"), fill("#166534")),
            group(paths("M262 360 L278 350 L263 344 Z"), fill("#166534")),
            group(paths(leaf), gfill([(0, "#15803D"), (1, "#4ADE80")], [0, 0], [110, -30]),
                  group(paths("M4 -2 C40 -20 80 -28 106 -29"), stroke("#14532D", 3, opacity=60)), pos=(258, 392), rot=-8,
                  scale=anim((0, [100, 100]), (45, [100, 92]), (90, [100, 100]))),
            group(paths(leaf), gfill([(0, "#15803D"), (1, "#4ADE80")], [0, 0], [110, -30]),
                  group(paths("M4 -2 C40 -20 80 -28 106 -29"), stroke("#14532D", 3, opacity=60)), pos=(252, 330), scale=(-90, 90), rot=10),
            anchor=[256, 476, 0], pos=[256, 476, 0], parent=sway)
    # The flower head, built back to front.
    head = c.null("head", anchor=[0, 0, 0], pos=[256, 198, 0], scale=anim((0, [100, 100]), (45, [104, 104]), (90, [100, 100])))
    c.layers[-1]["parent"] = sway
    red_back = [(0, "#BE123C"), (1, "#4C0519")]
    c.layer("rose",
            # Sepals under the head.
            group(paths("M-6 74 C-40 88 -70 108 -92 112 C-56 124 -24 110 2 92 Z"), fill("#15803D")),
            group(paths("M6 74 C40 88 70 108 92 112 C56 124 24 110 -2 92 Z"), fill("#166534")),
            # Outer petals.
            group(paths("M-14 -44 C-92 -86 -140 -8 -116 46 C-98 88 -46 98 -8 76 Z"), gfill(red_back, [-60, -40], [-80, 90])),
            group(paths("M14 -44 C92 -86 140 -8 116 46 C98 88 46 98 8 76 Z"), gfill(red_back, [60, -40], [80, 90])),
            group(paths("M-90 -30 C-70 -100 70 -100 90 -30 C60 -60 -60 -60 -90 -30 Z"), gfill([(0, "#F43F5E"), (1, "#9F1239")], [0, -90], [0, -30])),
            # The cup.
            group(paths("M-76 -14 C-76 -82 76 -82 76 -14 C76 52 44 86 0 88 C-44 86 -76 52 -76 -14 Z"),
                  gfill([(0, "#FB7185"), (0.4, "#E11D48"), (1, "#881337")], [-30, -70], [30, 90])),
            # Rolled rim and the spiral at the heart of the rose.
            group(paths("M-64 -24 C-44 -62 44 -62 64 -24 C34 -42 -34 -42 -64 -24 Z"), fill("#FDA4AF", 80)),
            group(paths("M-34 -30 C-14 -60 34 -50 36 -22 C38 2 12 14 -6 2 C-20 -8 -10 -30 8 -26"),
                  stroke("#881337", 6), name="swirl"),
            group(paths("M-26 -36 C-6 -56 26 -48 28 -26"), stroke("#FECDD3", 3, opacity=70)),
            # Front petals wrap around the cup.
            group(paths("M-82 -2 C-96 54 -52 100 2 100 C-22 74 -40 40 -32 -6 C-52 -22 -74 -18 -82 -2 Z"),
                  gfill([(0, "#F43F5E"), (1, "#9F1239")], [-80, 0], [0, 100])),
            group(paths("M82 -2 C96 54 52 100 -2 100 C22 74 40 40 32 -6 C52 -22 74 -18 82 -2 Z"),
                  gfill([(0, "#E11D48"), (1, "#881337")], [80, 0], [0, 100])),
            group(paths("M-44 38 C-30 66 30 66 44 38 C34 92 -34 92 -44 38 Z"), gfill([(0, "#FB7185"), (1, "#BE123C")], [0, 40], [0, 92])),
            # Highlights along the petal edges.
            group(paths("M-78 4 C-86 40 -64 76 -30 92"), stroke("#FFE4E6", 3, opacity=55)),
            group(paths("M-40 50 C-20 70 20 70 40 50"), stroke("#FFE4E6", 3, opacity=50)),
            anchor=[0, 0, 0], pos=[0, 0, 0], parent=head)
    # A petal falls now and then.
    petal = group(paths("M0 -16 C16 -14 20 6 0 18 C-20 6 -16 -14 0 -16 Z"), gfill([(0, "#FB7185"), (1, "#9F1239")], [0, -16], [0, 18]))
    drift_layer(c, "falling", petal, (330, 230), (380, 470), t0=0, opacity=95, spin=(0, 220), grow=(100, 80))
    drift_layer(c, "falling2", petal, (180, 250), (140, 480), t0=45, opacity=85, spin=(30, -160), grow=(80, 70))
    sparkle(c, 214, 168, 20, t0=10, period=45)
    sparkle(c, 330, 140, 26, t0=32, period=45)
    sparkle(c, 300, 236, 14, t0=60, period=90)
    return c


# ------------------------------------------------------------------------------------------ Balloons
def _balloon(color_light, color_mid, color_dark, r):
    """One glossy balloon centred on (0, 0) with its knot at the bottom."""
    body = f"M0 {-r} C{r * .62} {-r} {r} {-r * .58} {r} {-r * .05} C{r} {r * .52} {r * .5} {r * .98} 0 {r * 1.08} " \
           f"C{-r * .5} {r * .98} {-r} {r * .52} {-r} {-r * .05} C{-r} {-r * .58} {-r * .62} {-r} 0 {-r} Z"
    return [
        group(paths(body), gfill([(0, color_light), (0.5, color_mid), (1, color_dark)], [-r * .45, -r * .55], [r * 1.1, r * .9], radial=True)),
        group(paths(f"M{-r * .56} {-r * .2} C{-r * .56} {-r * .62} {-r * .22} {-r * .86} {r * .08} {-r * .8} "
                    f"C{-r * .2} {-r * .66} {-r * .4} {-r * .42} {-r * .44} {-r * .1} Z"), fill("#FFFFFF", 70)),
        group(ellipse(r * .5, r * .42, r * .16, r * .1), fill("#FFFFFF", 30)),
        group(paths(f"M{-r * .12} {r * 1.16} L{r * .12} {r * 1.16} L0 {r * 1.02} Z"), fill(color_dark)),
    ]


def balloons():
    F = 90
    c = Comp("Balloons", F)
    glow(c, C, 220, 200, "#F472B6", opacity=45)
    knot = (C, 440)
    specs = [  # x, y, radius, colours, phase, sway
        (C - 92, 176, 74, ("#93C5FD", "#3B82F6", "#1E3A8A"), 30, 5),
        (C + 96, 168, 76, ("#FDE68A", "#F59E0B", "#92400E"), 60, -5),
        (C, 128, 86, ("#FDA4AF", "#EF4444", "#7F1D1D"), 0, 3),
    ]
    # Strings first, behind everything. Each bends between two shapes in step with its balloon's bob.
    for i, (x, y, r, cols, ph, sw) in enumerate(specs):
        def string(dy, dx):
            bx, by = x + dx, y + r * 1.16 + dy
            return svg_path(f"M{bx} {by} C{bx - 18} {by + 60} {knot[0] + 26} {knot[1] - 80} {knot[0]} {knot[1]}")[0]
        s0, s1 = string(0, 0), string(-14, sw * 2)
        frames = [(0, s0), (45, s1), (90, s0)]
        shifted_frames = [((t + ph) % 90, s) for t, s in frames]
        # Keep it simple: the string's bend follows the same phase as its balloon.
        c.layer(f"string{i}", group(sh(None, morph=[(0, s0 if ph % 90 == 0 else s1 if ph == 45 else s0), (45, s1), (90, s0)]),
                                    stroke("#E5E7EB", 2.5, opacity=85)),
                anchor=[0, 0, 0], pos=[0, 0, 0])
        # Rewrite the string morph so its timing matches the balloon's phase exactly.
        morph = []
        for t in (0, 45, 90):
            tt = (t - ph) % 90
            morph.append((tt, s0 if t in (0, 90) else s1))
        morph.sort(key=lambda m: m[0])
        if morph[0][0] != 0:
            # The phase offset leaves the loop between keyframes at 0; start and end on the midway shape.
            mid = {"i": [[(a[0] + b[0]) / 2, (a[1] + b[1]) / 2] for a, b in zip(s0["i"], s1["i"])],
                   "o": [[(a[0] + b[0]) / 2, (a[1] + b[1]) / 2] for a, b in zip(s0["o"], s1["o"])],
                   "v": [[(a[0] + b[0]) / 2, (a[1] + b[1]) / 2] for a, b in zip(s0["v"], s1["v"])], "c": False}
            morph = [(0, mid)] + morph + [(90, mid)]
        c.layers[-1]["shapes"][-1]["it"][0] = sh(None, morph=morph)
    # Ribbon bow where the strings meet.
    c.layer("bow",
            group(paths(f"M{C} 440 C{C - 30} 418 {C - 52} 430 {C - 46} 452 C{C - 40} 470 {C - 16} 456 {C} 440 Z"), fill("#DB2777")),
            group(paths(f"M{C} 440 C{C + 30} 418 {C + 52} 430 {C + 46} 452 C{C + 40} 470 {C + 16} 456 {C} 440 Z"), fill("#BE185D")),
            group(paths(f"M{C - 4} 444 C{C - 14} 470 {C - 22} 486 {C - 30} 496 M{C + 4} 444 C{C + 14} 470 {C + 24} 484 {C + 34} 492"),
                  stroke("#DB2777", 6)),
            group(ellipse(C, 441, 16), fill("#F472B6")))
    for i, (x, y, r, cols, ph, sw) in enumerate(specs):
        bob = [(0, [x, y, 0]), (45, [x + sw * 2, y - 14, 0]), (90, [x, y, 0])]
        c.layer(f"balloon{i}", _balloon(*cols, r), anchor=[0, 0, 0], pos=shifted(bob, ph, F, ease="ease"),
                rot=shifted([(0, -sw), (45, sw), (90, -sw)], ph, F, ease="ease"))
    sparkle(c, 140, 90, 22, t0=8, period=45)
    sparkle(c, 380, 80, 26, t0=30, period=45)
    sparkle(c, 330, 300, 16, t0=60, period=90)
    return c


# ------------------------------------------------------------------------------------------ Party Cake
def _flame(comp, x, y, phase, name):
    F = comp.frames
    tall = svg_path("M0 -34 C10 -20 14 -6 12 4 C10 14 -10 14 -12 4 C-14 -6 -10 -20 0 -34 Z")[0]
    lean = svg_path("M4 -30 C12 -18 14 -6 12 4 C10 14 -10 14 -12 4 C-14 -8 -6 -18 4 -30 Z")[0]
    short = svg_path("M-2 -26 C8 -16 13 -6 12 4 C10 14 -10 14 -12 4 C-14 -6 -8 -16 -2 -26 Z")[0]
    seq = [tall, lean, short, tall, lean, tall]
    morph = [(round(i * F / (len(seq) - 1), 2), s) for i, s in enumerate(seq)]
    morph = [(t, s) for t, s in morph]
    comp.layer(name + "-glow", group(ellipse(0, -8, 70), gfill([(0, "#FDE68A", 0.8), (1, "#F59E0B", 0)], [0, -8], [35, 0], radial=True)),
               anchor=[0, 0, 0], pos=[x, y, 0], opacity=shifted([(0, 70), (F / 4, 100), (F / 2, 65), (3 * F / 4, 95), (F, 70)], phase, F))
    comp.layer(name,
               group(sh(None, morph=morph), gfill([(0, "#FFFBEB"), (0.4, "#FCD34D"), (1, "#F97316")], [0, 8], [0, -34])),
               group(ellipse(0, 4, 8, 12), fill("#FFFFFF", 85)),
               anchor=[0, 0, 0], pos=[x, y, 0], scale=shifted([(0, [100, 100]), (F / 3, [92, 108]), (2 * F / 3, [106, 94]), (F, [100, 100])], phase, F))


def party_cake():
    F = 60
    c = Comp("Party Cake", F)
    glow(c, C, 300, 210, "#C084FC", opacity=45)
    soft_shadow(c, C, 452, 330, 30, opacity=45)
    # Plate.
    c.layer("plate", group(ellipse(C, 432, 330, 52), gfill([(0, "#F8FAFC"), (1, "#94A3B8")], [C, 410], [C, 458])),
            group(ellipse(C, 426, 296, 34), fill("#E2E8F0")))
    # Bottom tier.
    c.layer("tier1",
            group(paths(f"M{C - 130} 330 L{C - 130} 418 C{C - 130} 440 {C + 130} 440 {C + 130} 418 L{C + 130} 330 Z"),
                  gfill([(0, "#7C3AED"), (0.5, "#A78BFA"), (1, "#6D28D9")], [C - 130, 0], [C + 130, 0])),
            group(paths(f"M{C - 130} 360 C{C - 130} 382 {C + 130} 382 {C + 130} 360"), stroke("#F9A8D4", 8)),
            group(ellipse(C, 330, 260, 46), fill("#F5D0FE")),
            # Icing drips.
            group(paths(f"M{C - 130} 330 C{C - 130} 352 {C - 112} 356 {C - 108} 344 C{C - 104} 372 {C - 82} 372 {C - 80} 350 "
                        f"C{C - 74} 366 {C - 52} 366 {C - 46} 352 C{C - 40} 380 {C - 14} 380 {C - 10} 356 C{C - 2} 368 {C + 22} 368 {C + 28} 352 "
                        f"C{C + 34} 376 {C + 60} 376 {C + 64} 354 C{C + 72} 366 {C + 94} 366 {C + 98} 350 C{C + 104} 370 {C + 126} 362 {C + 130} 330 "
                        f"C{C + 100} 352 {C - 100} 352 {C - 130} 330 Z"), fill("#FAE8FF")))
    # Sprinkles on the bottom tier.
    cols = ["#F43F5E", "#22C55E", "#3B82F6", "#F59E0B", "#FFFFFF"]
    spr = []
    for i in range(14):
        x = C - 110 + (i * 37) % 220
        y = 392 + (i * 13) % 30
        spr.append(group(rect(0, 0, 14, 5, 2.5), fill(cols[i % len(cols)]), pos=(x, y), rot=(i * 47) % 180))
    c.layer("sprinkles", *spr)
    # Top tier.
    c.layer("tier2",
            group(paths(f"M{C - 86} 250 L{C - 86} 318 C{C - 86} 336 {C + 86} 336 {C + 86} 318 L{C + 86} 250 Z"),
                  gfill([(0, "#DB2777"), (0.5, "#F9A8D4"), (1, "#BE185D")], [C - 86, 0], [C + 86, 0])),
            group(ellipse(C, 250, 172, 34), fill("#FFF1F2")),
            group(paths(f"M{C - 86} 250 C{C - 86} 268 {C - 70} 272 {C - 66} 262 C{C - 62} 284 {C - 40} 284 {C - 38} 264 C{C - 30} 278 {C - 10} 278 {C - 6} 264 "
                        f"C{C} 288 {C + 26} 288 {C + 30} 264 C{C + 38} 276 {C + 58} 276 {C + 62} 262 C{C + 68} 282 {C + 84} 270 {C + 86} 250 "
                        f"C{C + 60} 266 {C - 60} 266 {C - 86} 250 Z"), fill("#FFFFFF")),
            *[group(ellipse(C - 60 + i * 30, 300, 12), gfill([(0, "#FFFFFF"), (1, "#FBCFE8")], [0, -6], [0, 6]), pos=(0, 0)) for i in range(5)])
    # Candles with flames.
    for i, x in enumerate([C - 44, C, C + 44]):
        h = 66 if i == 1 else 56
        top = 246 - h
        stripes = [group(paths(f"M{x - 7} {top + 10 + k * 14} L{x + 7} {top + 4 + k * 14}"), stroke("#FFFFFF", 4, opacity=90)) for k in range(h // 14)]
        c.layer(f"candle{i}",
                group(rect(x, top + h / 2, 14, h, 4), gfill([(0, "#38BDF8"), (1, "#0EA5E9")] if i != 1 else [(0, "#FDE047"), (1, "#F59E0B")], [x - 7, 0], [x + 7, 0])),
                *stripes,
                group(paths(f"M{x} {top} L{x} {top - 8}"), stroke("#1F2937", 3)))
        _flame(c, x, top - 12, phase=i * 17, name=f"flame{i}")
    # Confetti falling.
    conf = ["#F43F5E", "#FACC15", "#22D3EE", "#A3E635", "#C084FC", "#FB923C"]
    for i in range(8):
        x0 = 60 + i * 56
        drift_layer(c, f"confetti{i}", group(rect(0, 0, 12, 7, 2), fill(conf[i % len(conf)])),
                    (x0, 40), (x0 + (20 if i % 2 else -20), 260), t0=(i * 23) % F, opacity=95, spin=(0, 300 if i % 2 else -300))
    return c


# ------------------------------------------------------------------------------------------ Royal Crown
def royal_crown():
    F = 90
    c = Comp("Royal Crown", F)
    glow(c, C, 250, 220, "#FBBF24", pulse=anim((0, 45), (45, 75), (90, 45)))
    soft_shadow(c, C, 430, 280, 30, opacity=45)
    lift = c.null("float", anchor=[0, 0, 0], pos=anim((0, [C, C, 0]), (45, [C, C - 12, 0]), (90, [C, C, 0])),
                  rot=anim((0, -2), (45, 2), (90, -2)))
    gold = [(0, "#FFF7AE"), (0.35, "#FACC15"), (0.7, "#D97706"), (1, "#92400E")]
    crown = ("M-150 70 L-166 -60 L-96 -6 L-48 -96 L0 -24 L48 -96 L96 -6 L166 -60 L150 70 Z")
    band = "M-156 60 C-80 84 80 84 156 60 L152 110 C80 132 -80 132 -152 110 Z"
    c.layer("crown",
            # Back rim inside the crown.
            group(paths("M-146 58 C-80 40 80 40 146 58 L140 70 C80 54 -80 54 -140 70 Z"), fill("#7C2D12")),
            group(paths(crown), gfill(gold, [-120, -100], [140, 110])),
            group(paths("M-140 40 L-150 -36 L-96 6 L-48 -70 L0 -6 L48 -70 L96 6 L150 -36 L140 40 C80 56 -80 56 -140 40 Z"),
                  gfill([(0, "#FFFFFF", 0.35), (1, "#FFFFFF", 0.0)], [0, -70], [0, 50])),
            group(paths(crown), stroke("#78350F", 4, opacity=60)),
            # Balls on the points.
            *[group(ellipse(x, y, 26), gfill([(0, "#FFFBEB"), (0.4, "#FDE047"), (1, "#B45309")], [x - 6, y - 8], [x + 10, y + 12]))
              for x, y in [(-166, -64), (-48, -100), (48, -100), (166, -64)]],
            group(ellipse(0, -30, 30), gfill([(0, "#FFFBEB"), (0.4, "#FDE047"), (1, "#B45309")], [-6, -40], [10, -14])),
            # Band.
            group(paths(band), gfill([(0, "#FDE68A"), (0.5, "#F59E0B"), (1, "#B45309")], [0, 60], [0, 130])),
            group(paths("M-152 70 C-80 92 80 92 152 70"), stroke("#FFFBEB", 3, opacity=70)),
            # Pearls along the band.
            *[group(ellipse(x, 96 + abs(x) * -0.02 + (1 - (x / 150) ** 2) * 14, 12), gfill([(0, "#FFFFFF"), (1, "#CBD5E1")], [x - 4, 90], [x + 4, 108]))
              for x in range(-130, 131, 26) if abs(x) > 40],
            # Gems: ruby in the middle, sapphires and emeralds beside it.
            group(paths("M0 74 L-28 96 L0 124 L28 96 Z"), gfill([(0, "#FDA4AF"), (0.5, "#E11D48"), (1, "#4C0519")], [-14, 80], [16, 120])),
            group(paths("M0 74 L-12 96 L0 124 L12 96 Z"), fill("#FFFFFF", 25)),
            group(paths("M-14 84 L-4 80 L-8 92 Z"), fill("#FFFFFF", 85)),
            *[group(ellipse(x, 98, 26, 30), gfill([(0, "#BAE6FD"), (0.5, "#2563EB"), (1, "#172554")], [x - 8, 86], [x + 10, 112])) for x in (-60, 60)],
            *[group(ellipse(x - 5, 92, 7, 5), fill("#FFFFFF", 80)) for x in (-60, 60)],
            *[group(paths(f"M{x} 84 L{x - 11} 98 L{x} 112 L{x + 11} 98 Z"), gfill([(0, "#BBF7D0"), (0.5, "#16A34A"), (1, "#052E16")], [x - 6, 86], [x + 6, 112]))
              for x in (-112, 112)],
            # Gems on the crown face.
            *[group(ellipse(x, y, 20, 24), gfill([(0, "#F5D0FE"), (0.5, "#A21CAF"), (1, "#3B0764")], [x - 6, y - 8], [x + 6, y + 10]))
              for x, y in [(-48, -18), (48, -18), (0, 26)]],
            *[group(ellipse(x - 4, y - 6, 6, 4), fill("#FFFFFF", 85)) for x, y in [(-48, -18), (48, -18), (0, 26)]],
            anchor=[0, 0, 0], pos=[0, 0, 0], parent=lift)
    # A band of light sweeps across, only over the crown.
    shine = c.layer("shine", group(rect(0, 0, 60, 420), gfill([(0, "#FFFFFF", 0), (0.5, "#FFFFFF", 0.75), (1, "#FFFFFF", 0)], [-30, 0], [30, 0])),
                    anchor=[0, 0, 0], pos=anim((0, [-260, 0, 0]), (40, [260, 0, 0]), (90, [260, 0, 0]), ease="ease"), rot=20, parent=lift)
    c.matte(shine, group(paths(crown), fill("#FFFFFF")), group(paths(band), fill("#FFFFFF")), anchor=[0, 0, 0], pos=[0, 0, 0], parent=lift)
    sparkle(c, C - 40, 150, 30, t0=10, period=45)
    sparkle(c, C + 150, 200, 24, t0=30, period=45)
    sparkle(c, C - 120, 340, 18, t0=55, period=90)
    sparkle(c, C + 60, 360, 16, t0=75, period=90)
    return c


# ------------------------------------------------------------------------------------------ Milky Way
def milky_way():
    F = 150
    c = Comp("Milky Way", F)
    import random
    rnd = random.Random(7)
    # Deep space disc behind.
    c.layer("space", group(ellipse(C, C, 470), gfill([(0, "#312E81", 0.95), (0.55, "#1E1B4B", 0.75), (1, "#0B0A1A", 0.0)], [C, C], [235, 0], radial=True)))
    # Far stars twinkle.
    for i in range(26):
        a = rnd.random() * math.tau
        d = 120 + rnd.random() * 110
        x, y = C + math.cos(a) * d, C + math.sin(a) * d
        s = 3 + rnd.random() * 4
        ph = rnd.randint(0, F)
        c.layer(f"star{i}", group(ellipse(0, 0, s), fill("#FFFFFF")), anchor=[0, 0, 0], pos=[x, y, 0],
                opacity=shifted([(0, 20), (F / 2, 100), (F, 20)], ph, F, ease="ease"))
    # Nebula clouds that breathe.
    c.layer("nebula",
            group(ellipse(C - 60, C - 40, 260, 180), gfill([(0, "#DB2777", 0.45), (1, "#DB2777", 0)], [C - 60, C - 40], [130, 0], radial=True)),
            group(ellipse(C + 70, C + 50, 280, 200), gfill([(0, "#0EA5E9", 0.4), (1, "#0EA5E9", 0)], [C + 70, C + 50], [140, 0], radial=True)),
            opacity=anim((0, 70), (75, 100), (150, 70)))
    # The galaxy: two spiral arms of glowing dust round a bright core. It has two-fold symmetry,
    # so half a turn per loop joins up without a jump.
    tilt = c.null("tilt", anchor=[0, 0, 0], pos=[C, C, 0], scale=(100, 60), rot=-18)
    spin = c.null("spin", anchor=[0, 0, 0], pos=[0, 0, 0], rot=anim((0, 0), (F, 180), ease="linear"))
    c.layers[-1]["parent"] = tilt
    arms = []
    cols = ["#A78BFA", "#F0ABFC", "#93C5FD", "#FFFFFF", "#C4B5FD"]
    for arm in range(2):
        for k in range(110):
            t = k / 110
            ang = arm * math.pi + t * 3.4 * math.pi / 1.4
            rad = 18 + t * 190
            jitter = (rnd.random() - .5) * 22 * (0.4 + t)
            x = math.cos(ang) * (rad + jitter)
            y = math.sin(ang) * (rad + jitter)
            size = (13 - t * 8) * (0.6 + rnd.random() * 0.8)
            col = cols[rnd.randint(0, len(cols) - 1)]
            arms.append(group(ellipse(x, y, size * 3.2), gfill([(0, col, 0.4), (1, col, 0)], [x, y], [size * 1.6, 0], radial=True)))
            if rnd.random() < 0.35:
                arms.append(group(ellipse(x, y, max(2.0, size * 0.35)), fill("#FFFFFF", 90)))
    c.layer("arms", *arms, anchor=[0, 0, 0], pos=[0, 0, 0], parent=spin)
    # Bright core.
    c.layer("core",
            group(ellipse(0, 0, 220), gfill([(0, "#FFFFFF", 1), (0.2, "#FDE68A", 0.9), (0.5, "#F472B6", 0.4), (1, "#7C3AED", 0)], [0, 0], [110, 0], radial=True)),
            group(ellipse(0, 0, 60), fill("#FFFFFF")),
            anchor=[0, 0, 0], pos=[0, 0, 0], parent=spin, scale=anim((0, [100, 100]), (75, [112, 112]), (150, [100, 100])))
    # A shooting star crosses once per loop.
    c.layer("meteor", group(paths("M0 0 L-90 -40"), gstroke([(0, "#FFFFFF", 1), (1, "#FFFFFF", 0)], [0, 0], [-90, -40], 4)),
            group(ellipse(0, 0, 8), fill("#FFFFFF")),
            anchor=[0, 0, 0], pos=anim((0, [80, 70, 0]), (60, [80, 70, 0]), (84, [420, 220, 0]), (150, [420, 220, 0]), ease="in"),
            opacity=anim((0, 0), (60, 0), (64, 100), (80, 100), (86, 0), (150, 0)))
    sparkle(c, C + 130, C - 120, 30, t0=20, period=75)
    sparkle(c, C - 150, C + 110, 24, t0=55, period=75)
    return c
