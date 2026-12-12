"""Relay's original 3D gifts, built from code with glb_kit. Each function returns a Scene."""
import math

import numpy as np

from glb_kit import (Material, Mesh, Node, Scene, Track, box, extrude, lathe, loft, merge, quat_axis, quat_mul,
                     torus, transform_mesh)

GOLD = Material("gold", (1.0, 0.77, 0.34), metallic=1.0, roughness=0.18)
WHITE_GOLD = Material("white_gold", (0.92, 0.93, 0.96), metallic=1.0, roughness=0.14)
DIAMOND = Material("diamond", (0.93, 0.97, 1.0), metallic=0.55, roughness=0.03, ior=2.42)


def spin_track(node, seconds, steps=8, axis=(0, 1, 0), base=(0, 0, 0, 1), turns=1.0):
    times = [seconds * i / steps for i in range(steps + 1)]
    vals = [quat_mul(quat_axis(axis, 360 * turns * i / steps), base) for i in range(steps + 1)]
    return Track(node, "rotation", times, vals)


def wave_track(node, path, seconds, base, amp, steps=24, phase=0.0, cycles=1):
    """A smooth sine wobble of translation or scale, as a seamless loop."""
    steps = max(steps, 8 * cycles)
    times = [seconds * i / steps for i in range(steps + 1)]
    vals = []
    for i in range(steps + 1):
        s = math.sin(2 * math.pi * cycles * (i / steps) + phase)
        vals.append([b + a * s for b, a in zip(base, amp)])
    return Track(node, path, times, vals)


# ------------------------------------------------------------------------------------- diamond ring

def brilliant(radius=0.42):
    """A round brilliant: table, star and kite facets on the crown, a pointed pavilion. Flat shaded."""
    r = radius
    profile = [(0.0, -0.86 * r), (0.55 * r, -0.42 * r), (r, -0.02 * r), (r, 0.03 * r), (0.78 * r, 0.22 * r),
               (0.55 * r, 0.33 * r), (0.0, 0.33 * r)]
    return lathe(profile, segments=16, material=DIAMOND, smooth=False)


def rod(p0, p1, radius, material, segments=12, tip=True):
    """A rounded rod from p0 to p1."""
    p0, p1 = np.asarray(p0, float), np.asarray(p1, float)
    d = p1 - p0
    length = float(np.linalg.norm(d))
    prof = [(0.0, 0.0), (radius, 0.0), (radius, length - (radius if tip else 0))]
    prof += [(radius * 0.6, length - radius * 0.25), (0.0, length)] if tip else [(0.0, length)]
    m = lathe(prof, segments=segments, material=material)
    up = np.array([0, 1.0, 0]); dn = d / length
    axis = np.cross(up, dn)
    if np.linalg.norm(axis) < 1e-6:
        q = (0, 0, 0, 1)
    else:
        q = quat_axis(axis, math.degrees(math.acos(float(np.clip(up @ dn, -1, 1)))))
    return transform_mesh(m, rot=q, move=p0)


def diamond_ring():
    R, r = 1.0, 0.1
    band = torus(R, r, seg=96, sides=24, material=GOLD)
    head_y = R + r * 0.6
    basket = lathe([(0.0, head_y - 0.04), (0.11, head_y - 0.04), (0.13, head_y + 0.1), (0.2, head_y + 0.2),
                    (0.17, head_y + 0.23), (0.0, head_y + 0.23)], segments=40, material=WHITE_GOLD)
    sr = 0.5
    centre = head_y + 0.08 + 0.86 * sr
    prongs = []
    for k in range(6):
        a = 2 * math.pi * k / 6 + math.pi / 6
        c, s_ = math.cos(a), math.sin(a)
        prongs.append(rod((0.16 * c, head_y + 0.12, 0.16 * s_), (0.5 * c, centre + 0.1, 0.5 * s_), 0.035, WHITE_GOLD))
    stone = transform_mesh(brilliant(sr), move=(0, centre, 0))

    gem_node = Node("diamond", [stone])
    ring = Node("ring", [band, basket, merge(*prongs)], children=[gem_node])
    tilt = quat_axis([1, 0, 0], -14)
    pivot = Node("spin", children=[ring], r=tilt)
    root = Node("diamond_ring", children=[pivot], t=(0, -0.45, 0))

    sc = Scene("diamond_ring")
    sc.add(root)
    sc.animations["loop"] = [
        spin_track(pivot, 6.0, steps=12, base=tilt),
        wave_track(ring, "translation", 3.0, (0, 0, 0), (0, 0.06, 0)),
    ]
    return sc


# ------------------------------------------------------------------------------------- sports car

PAINT = Material("paint", (0.86, 0.04, 0.09), metallic=0.35, roughness=0.22, clearcoat=(1.0, 0.04))
GLASS = Material("glass", (0.06, 0.08, 0.13), metallic=0.4, roughness=0.04, clearcoat=(1.0, 0.02))
TYRE = Material("tyre", (0.05, 0.05, 0.06), roughness=0.85)
RIM = Material("rim", (0.85, 0.86, 0.9), metallic=1.0, roughness=0.2)
CARBON = Material("carbon", (0.07, 0.07, 0.08), metallic=0.2, roughness=0.4)
HEADLIGHT = Material("headlight", (1, 1, 1), emissive=(1.0, 0.96, 0.85), emissive_strength=4.0)
TAILLIGHT = Material("taillight", (0.6, 0.02, 0.02), emissive=(1.0, 0.08, 0.06), emissive_strength=4.0)


def wheel(name, x, z, side):
    tyre = torus(0.27, 0.13, seg=48, sides=16, material=TYRE)
    face = quat_axis([1, 0, 0], 90)
    rim = transform_mesh(lathe([(0.0, -0.06), (0.27, -0.06), (0.27, 0.06), (0.06, 0.07 * side), (0.0, 0.07 * side)],
                                segments=32, material=RIM), rot=face)
    spokes = [transform_mesh(box(0.46, 0.06, 0.04, RIM), rot=quat_axis([0, 0, 1], 36 * k), move=(0, 0, 0.07 * side))
              for k in range(5)]
    return Node(name, [tyre, rim, merge(*spokes)], t=(x, 0.4, z))


def sports_car():
    xs = np.linspace(-2.05, 2.05, 41)
    top_x = [-2.05, -1.9, -1.2, 0.0, 0.8, 1.6, 2.05]
    top_y = [0.64, 0.84, 0.88, 0.88, 0.80, 0.66, 0.5]
    body = loft(xs, bottom=lambda x: 0.28 + 0.12 * (abs(x) / 2.05) ** 6,
                top=lambda x: float(np.interp(x, top_x, top_y)),
                half_w=lambda x: 0.92 * max(0.25, 1 - (abs(x) / 2.12) ** 8) ** 0.5, material=PAINT, n=5.0, pts=44)
    cx = np.linspace(-1.25, 0.75, 21)
    cabin = loft(cx, bottom=lambda x: 0.8,
                 top=lambda x: float(np.interp(x, [-1.25, -0.85, 0.05, 0.75], [0.86, 1.26, 1.3, 0.84])),
                 half_w=lambda x: 0.74, material=GLASS, n=4.0, pts=36, top_narrow=0.72)
    spoiler = merge(box(0.34, 0.05, 1.7, CARBON, centre=(-1.86, 1.06, 0)),
                    box(0.06, 0.2, 0.06, CARBON, centre=(-1.86, 0.95, 0.55)),
                    box(0.06, 0.2, 0.06, CARBON, centre=(-1.86, 0.95, -0.55)))
    lights = merge(box(0.08, 0.1, 0.34, HEADLIGHT, centre=(1.99, 0.58, 0.5)),
                   box(0.08, 0.1, 0.34, HEADLIGHT, centre=(1.99, 0.58, -0.5)))
    tails = merge(box(0.06, 0.08, 0.5, TAILLIGHT, centre=(-2.05, 0.7, 0.48)),
                  box(0.06, 0.08, 0.5, TAILLIGHT, centre=(-2.05, 0.7, -0.48)))
    skirt = box(3.0, 0.08, 1.7, CARBON, centre=(0, 0.3, 0))

    wheels = [wheel(f"wheel_{i}", x, z * 0.84, z) for i, (x, z) in enumerate([(1.3, 1), (1.3, -1), (-1.3, 1), (-1.3, -1)])]
    shell = Node("body", [body, cabin, spoiler, lights, tails, skirt])
    car = Node("car", children=[shell, *wheels])
    turn = quat_axis([0, 1, 0], -30)
    stand = Node("turntable", children=[car], r=turn)
    root = Node("sports_car", children=[stand], t=(0, -0.65, 0))

    sc = Scene("sports_car")
    sc.add(root)
    tracks = [spin_track(stand, 8.0, steps=16, base=turn),
              wave_track(shell, "translation", 8.0, (0, 0, 0), (0, 0.018, 0), cycles=16)]
    for w in wheels:
        tracks.append(spin_track(w, 8.0, steps=96, axis=(0, 0, -1), turns=8))
    sc.animations["loop"] = tracks
    return sc


# ------------------------------------------------------------------------------------- moon rocket

HULL = Material("hull", (0.94, 0.95, 0.97), metallic=0.1, roughness=0.3, clearcoat=(0.6, 0.1))
NOSE = Material("nose", (0.9, 0.12, 0.2), metallic=0.2, roughness=0.28, clearcoat=(0.8, 0.06))
FIN = Material("fin", (0.18, 0.32, 0.86), metallic=0.25, roughness=0.3)
BELL = Material("bell", (0.28, 0.29, 0.33), metallic=1.0, roughness=0.35)
PORT_GLASS = Material("port_glass", (0.2, 0.55, 0.95), metallic=0.3, roughness=0.05, emissive=(0.1, 0.35, 0.8),
                      emissive_strength=1.5)
FLAME_CORE = Material("flame_core", (1, 0.95, 0.8), emissive=(1.0, 0.9, 0.6), emissive_strength=8.0)
FLAME_OUTER = Material("flame_outer", (1, 0.45, 0.1), emissive=(1.0, 0.42, 0.08), emissive_strength=6.0, alpha=0.75)


def moon_rocket():
    hull = lathe([(0.0, 0.0), (0.4, 0.0), (0.5, 0.3), (0.55, 1.0), (0.53, 1.6), (0.47, 2.0), (0.0, 2.0)],
                 segments=48, material=HULL)
    nose = lathe([(0.0, 1.98), (0.47, 1.98), (0.4, 2.3), (0.26, 2.6), (0.1, 2.8), (0.0, 2.84)], segments=48, material=NOSE)
    band = lathe([(0.5, 0.42), (0.535, 0.42), (0.55, 0.56), (0.515, 0.56)], segments=48, material=NOSE)
    face = quat_axis([1, 0, 0], 90)
    port_ring = transform_mesh(torus(0.17, 0.045, seg=40, sides=12, material=GOLD), move=(0, 1.3, 0.55))
    port = transform_mesh(lathe([(0.0, 0.0), (0.17, 0.0), (0.15, 0.03), (0.0, 0.05)], segments=32, material=PORT_GLASS),
                          rot=face, move=(0, 1.3, 0.53))
    fins = []
    for k in range(3):
        f = extrude([(0.42, 0.05), (1.02, -0.32), (1.0, 0.12), (0.5, 0.95)], 0.07, FIN)
        fins.append(transform_mesh(f, rot=quat_axis([0, 1, 0], 120 * k + 90)))
    bell = lathe([(0.0, 0.02), (0.26, 0.02), (0.36, -0.2), (0.4, -0.34), (0.0, -0.34)], segments=36, material=BELL)
    core = lathe([(0.0, 0.0), (0.2, 0.0), (0.17, -0.35), (0.08, -0.8), (0.0, -0.95)], segments=24, material=FLAME_CORE)
    outer = lathe([(0.0, 0.02), (0.33, 0.02), (0.3, -0.5), (0.14, -1.15), (0.0, -1.4)], segments=24, material=FLAME_OUTER)

    flame = Node("flame", [core, outer], t=(0, -0.3, 0))
    rocket = Node("rocket", [hull, nose, band, port_ring, port, merge(*fins), bell], children=[flame])
    tilt = quat_axis([0, 0, 1], 10)
    pivot = Node("spin", children=[rocket], r=tilt)
    root = Node("moon_rocket", children=[pivot], t=(0, -1.1, 0))

    sc = Scene("moon_rocket")
    sc.add(root)
    sc.animations["loop"] = [
        spin_track(pivot, 6.0, steps=12, base=tilt),
        wave_track(rocket, "translation", 6.0, (0, 0, 0), (0, 0.08, 0), cycles=2),
        wave_track(flame, "scale", 6.0, (1, 1, 1), (0.06, 0.2, 0.06), cycles=30),
    ]
    return sc


if __name__ == "__main__":
    import sys
    from glb_kit import render
    name = sys.argv[1]
    sc = globals()[name]()
    sc.write(f"/tmp/g3/{name}.glb")
    from PIL import Image
    frames = [render(sc, "loop", t, size=200, yaw=0, pitch=18) for t in (0, 0.75, 1.5, 2.25, 3.0, 4.5)]
    sheet = Image.new("RGBA", (200 * len(frames), 200))
    for i, f in enumerate(frames):
        sheet.paste(f, (200 * i, 0))
    sheet.save(f"/tmp/g3/{name}.png")
    print("ok")
