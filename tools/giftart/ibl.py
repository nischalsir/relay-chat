"""
Builds the soft studio lighting the 3D gifts are lit by, as a small binary asset the app loads
into Filament: a prefiltered cubemap (one mip level per roughness) and 3-band spherical
harmonics for diffuse light. Everything is computed here from a procedural studio, so there is
no HDR photo to license.

File layout (little endian):
  b"RIBL", u32 version=1, u32 size, u32 levels
  27 x f32: SH coefficients, 9 RGB triples, already in Filament's irradiance form
  then for each level (size >> level), each face +X -X +Y -Y +Z -Z: rows of RGB half floats
"""
import math
import struct
import sys

import numpy as np

# Soft boxes: (direction, colour, angular size in radians)
LIGHTS = [
    ((-0.6, 0.55, 0.6), (5.0, 4.5, 3.8), 0.35),   # warm key, front left, above
    ((0.75, 0.25, 0.45), (1.6, 2.1, 3.2), 0.45),  # cool fill, front right
    ((0.1, 0.95, -0.3), (3.0, 3.0, 3.0), 0.5),    # top strip
    ((-0.2, 0.2, -0.95), (1.4, 1.1, 1.8), 0.6),   # rim from behind
]


def _norm(v):
    return v / np.linalg.norm(v, axis=-1, keepdims=True)


def env(d, blur=0.0):
    """Radiance in direction d (N x 3), with the lights widened by blur radians."""
    y = d[:, 1]
    base = np.stack([0.16 + 0.22 * np.clip(y, 0, 1), 0.15 + 0.24 * np.clip(y, 0, 1), 0.2 + 0.32 * np.clip(y, 0, 1)], 1)
    floor = np.where(y[:, None] < 0, np.array([[0.05, 0.045, 0.06]]) + 0.1 * (1 + y[:, None]), 0)
    out = np.where(y[:, None] >= 0, base, floor)
    for direction, colour, size in LIGHTS:
        L = np.asarray(direction, float); L /= np.linalg.norm(L)
        cosang = np.clip(d @ L, -1, 1)
        ang = np.arccos(cosang)
        s = math.hypot(size, blur)
        # Energy kept roughly constant as the light widens.
        out = out + np.exp(-(ang / s) ** 2)[:, None] * np.asarray(colour) * (size / s) ** 2
    return out


def face_dirs(face, n):
    """OpenGL cubemap convention: face order +X -X +Y -Y +Z -Z, pixel (u, v) from the top left."""
    c = (np.arange(n) + 0.5) / n * 2 - 1
    u, v = np.meshgrid(c, c)
    one = np.ones_like(u)
    if face == 0: d = np.stack([one, -v, -u], -1)
    elif face == 1: d = np.stack([-one, -v, u], -1)
    elif face == 2: d = np.stack([u, one, v], -1)
    elif face == 3: d = np.stack([u, -one, -v], -1)
    elif face == 4: d = np.stack([u, -v, one], -1)
    else: d = np.stack([-u, -v, -one], -1)
    return _norm(d.reshape(-1, 3))


def sh_coefficients(samples=200000):
    rng = np.random.default_rng(7)
    d = _norm(rng.normal(size=(samples, 3)))
    L = env(d)
    x, y, z = d[:, 0], d[:, 1], d[:, 2]
    polys = [np.ones_like(x), y, z, x, x * y, y * z, 3 * z * z - 1, x * z, x * x - y * y]
    K2 = [1 / (4 * math.pi), 3 / (4 * math.pi), 3 / (4 * math.pi), 3 / (4 * math.pi), 15 / (4 * math.pi),
          15 / (4 * math.pi), 5 / (16 * math.pi), 15 / (4 * math.pi), 15 / (16 * math.pi)]
    A = [math.pi, 2 * math.pi / 3, 2 * math.pi / 3, 2 * math.pi / 3] + [math.pi / 4] * 5
    w = 4 * math.pi / samples
    out = []
    for p, k2, a in zip(polys, K2, A):
        integral = (L * p[:, None]).sum(0) * w
        out.append(integral * k2 * a / math.pi)
    return np.array(out, np.float32)


def build(path, size=64):
    levels = int(math.log2(size)) + 1
    blob = bytearray(b"RIBL" + struct.pack("<III", 1, size, levels))
    blob += sh_coefficients().astype("<f4").tobytes()
    for lvl in range(levels):
        n = size >> lvl
        lod = lvl / (levels - 1)
        rough = 1 - math.sqrt(max(0.0, 1 - lod))  # Filament's lod -> perceptual roughness
        blur = 1.6 * rough * rough + 0.02
        for face in range(6):
            rgb = env(face_dirs(face, n), blur).astype(np.float16)
            blob += rgb.astype("<f2").tobytes()
    with open(path, "wb") as f:
        f.write(blob)
    return len(blob)


if __name__ == "__main__":
    print(build(sys.argv[1] if len(sys.argv) > 1 else "/tmp/g3/studio.ibl"))
