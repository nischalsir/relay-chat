"""
A small kit for building Relay's 3D gifts as glTF binary (.glb) files from code: lathe, loft,
torus, extrude and faceted-gem meshes, PBR materials, a node tree and baked animations.
Everything is generated here, so the models are original and ours to ship.

It also has a tiny software renderer, used to check the models and to make each gift's still
preview without any 3D program.
"""
import math
import struct

import numpy as np
import pygltflib as G


# ------------------------------------------------------------------------------------- maths

def quat_axis(axis, deg):
    a = np.asarray(axis, float); a = a / np.linalg.norm(a)
    h = math.radians(deg) / 2
    return [*(a * math.sin(h)), math.cos(h)]  # x, y, z, w


def quat_mul(q, r):
    x1, y1, z1, w1 = q; x2, y2, z2, w2 = r
    return [w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2,
            w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2,
            w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2,
            w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2]


def quat_matrix(q):
    x, y, z, w = q
    return np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                     [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                     [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])


def slerp(a, b, f):
    a, b = np.asarray(a, float), np.asarray(b, float)
    d = float(np.dot(a, b))
    if d < 0:
        b, d = -b, -d
    if d > 0.9995:
        r = a + f * (b - a); return list(r / np.linalg.norm(r))
    th = math.acos(d)
    r = (math.sin((1 - f) * th) * a + math.sin(f * th) * b) / math.sin(th)
    return list(r)


# ------------------------------------------------------------------------------------- meshes

class Mesh:
    def __init__(self, pos, nrm, idx, material):
        self.pos = np.asarray(pos, np.float32)
        self.nrm = np.asarray(nrm, np.float32)
        self.idx = np.asarray(idx, np.uint32)
        self.material = material


def _normalize(v):
    n = np.linalg.norm(v, axis=-1, keepdims=True)
    n[n == 0] = 1
    return v / n


def smooth_normals(pos, idx):
    pos = np.asarray(pos, float); idx = np.asarray(idx).reshape(-1, 3)
    nrm = np.zeros_like(pos)
    a, b, c = pos[idx[:, 0]], pos[idx[:, 1]], pos[idx[:, 2]]
    fn = np.cross(b - a, c - a)
    for k in range(3):
        np.add.at(nrm, idx[:, k], fn)
    return _normalize(nrm)


def flat(pos, idx):
    """Gives every triangle its own vertices so it shades as one flat facet."""
    pos = np.asarray(pos, float); idx = np.asarray(idx).reshape(-1, 3)
    p = pos[idx.reshape(-1)]
    tri = p.reshape(-1, 3, 3)
    fn = _normalize(np.cross(tri[:, 1] - tri[:, 0], tri[:, 2] - tri[:, 0]))
    n = np.repeat(fn, 3, axis=0)
    return p, n, np.arange(len(p))


def grid_mesh(rings, closed_u=True, cap_start=False, cap_end=False):
    """rings: array [n_rings, n_pts, 3]. Joins ring i to ring i+1. Normals smooth."""
    rings = np.asarray(rings, float)
    nr, npnt, _ = rings.shape
    pos = rings.reshape(-1, 3)
    idx = []
    cols = npnt if closed_u else npnt - 1
    for i in range(nr - 1):
        for j in range(cols):
            j2 = (j + 1) % npnt
            a, b = i * npnt + j, i * npnt + j2
            c, d = (i + 1) * npnt + j, (i + 1) * npnt + j2
            idx += [a, c, b, b, c, d]
    pos = list(pos)
    for cap, ring_i, flip in ((cap_start, 0, True), (cap_end, nr - 1, False)):
        if cap:
            centre = rings[ring_i].mean(axis=0)
            ci = len(pos); pos.append(centre)
            for j in range(cols):
                j2 = (j + 1) % npnt
                a, b = ring_i * npnt + j, ring_i * npnt + j2
                idx += [ci, b, a] if flip else [ci, a, b]
    pos = np.asarray(pos)
    return pos, np.asarray(idx)


def orient_outward(pos, idx, centre=None):
    """Flips triangles so their normals face away from centre (good enough for convex-ish parts)."""
    pos = np.asarray(pos, float); idx = np.asarray(idx).reshape(-1, 3).copy()
    centre = pos.mean(axis=0) if centre is None else np.asarray(centre, float)
    a, b, c = pos[idx[:, 0]], pos[idx[:, 1]], pos[idx[:, 2]]
    fn = np.cross(b - a, c - a)
    mid = (a + b + c) / 3
    bad = np.einsum("ij,ij->i", fn, mid - centre) < 0
    idx[bad] = idx[bad][:, [0, 2, 1]]
    return idx.reshape(-1)


def lathe(profile, segments=48, material=None, axis_offset=(0, 0, 0), smooth=True):
    """Spins a profile [(radius, y), ...] round the Y axis."""
    rings = []
    for r, y in profile:
        ring = []
        for s in range(segments):
            a = 2 * math.pi * s / segments
            ring.append([r * math.cos(a) + axis_offset[0], y + axis_offset[1], r * math.sin(a) + axis_offset[2]])
        rings.append(ring)
    pos, idx = grid_mesh(rings)
    idx = orient_lathe(pos, idx, profile)
    if smooth:
        return Mesh(pos, smooth_normals(pos, idx), idx, material)
    p, n, i = flat(pos, idx)
    return Mesh(p, n, i, material)


def orient_lathe(pos, idx, profile):
    idx = np.asarray(idx).reshape(-1, 3).copy()
    a, b, c = pos[idx[:, 0]], pos[idx[:, 1]], pos[idx[:, 2]]
    fn = np.cross(b - a, c - a)
    mid = (a + b + c) / 3
    radial = mid.copy(); radial[:, 1] = 0
    # Use the radial direction, but for near-flat discs fall back to the y direction of the profile end.
    score = np.einsum("ij,ij->i", fn, radial)
    flatish = np.abs(fn[:, 1]) > np.linalg.norm(fn[:, [0, 2]], axis=1) * 3
    ymid = (min(p[1] for p in profile) + max(p[1] for p in profile)) / 2
    score_y = fn[:, 1] * (mid[:, 1] - ymid)
    score = np.where(flatish, score_y, score)
    bad = score < 0
    idx[bad] = idx[bad][:, [0, 2, 1]]
    return idx.reshape(-1)


def torus(R, r, seg=64, sides=20, material=None):
    rings = []
    for i in range(seg + 1):
        u = 2 * math.pi * i / seg
        ring = []
        for j in range(sides):
            v = 2 * math.pi * j / sides
            x = (R + r * math.cos(v)) * math.cos(u)
            y = (R + r * math.cos(v)) * math.sin(u)
            z = r * math.sin(v)
            ring.append([x, y, z])
        rings.append(ring)
    pos, idx = grid_mesh(rings)
    # Outward from the tube centre.
    idx = np.asarray(idx).reshape(-1, 3).copy()
    a, b, c = pos[idx[:, 0]], pos[idx[:, 1]], pos[idx[:, 2]]
    fn = np.cross(b - a, c - a); mid = (a + b + c) / 3
    ang = np.arctan2(mid[:, 1], mid[:, 0])
    tube_c = np.stack([R * np.cos(ang), R * np.sin(ang), np.zeros_like(ang)], axis=1)
    bad = np.einsum("ij,ij->i", fn, mid - tube_c) < 0
    idx[bad] = idx[bad][:, [0, 2, 1]]
    idx = idx.reshape(-1)
    return Mesh(pos, smooth_normals(pos, idx), idx, material)


def superellipse_ring(cx, y0, y1, half_w, n=4.0, pts=40, top_narrow=1.0):
    """A rounded-box cross-section at x = cx, from y0 to y1, half_w wide (in z)."""
    ring = []
    ym, hh = (y0 + y1) / 2, (y1 - y0) / 2
    for k in range(pts):
        t = 2 * math.pi * k / pts
        c, s = math.cos(t), math.sin(t)
        z = half_w * math.copysign(abs(c) ** (2 / n), c)
        y = ym + hh * math.copysign(abs(s) ** (2 / n), s)
        if y > ym:
            z *= 1 - (1 - top_narrow) * ((y - ym) / hh)
        ring.append([cx, y, z])
    return ring


def loft(xs, bottom, top, half_w, material, n=4.0, pts=40, top_narrow=1.0):
    """Lofts rounded cross-sections along x. bottom/top/half_w are functions of x."""
    rings = [superellipse_ring(x, bottom(x), top(x), half_w(x), n, pts, top_narrow) for x in xs]
    pos, idx = grid_mesh(rings, cap_start=True, cap_end=True)
    centre = np.asarray(rings).reshape(-1, 3).mean(axis=0)
    idx = orient_outward(pos, idx, centre)
    return Mesh(pos, smooth_normals(pos, idx), idx, material)


def box(sx, sy, sz, material, centre=(0, 0, 0)):
    cx, cy, cz = centre
    hx, hy, hz = sx / 2, sy / 2, sz / 2
    faces = [
        ([1, 0, 0], [[hx, -hy, -hz], [hx, hy, -hz], [hx, hy, hz], [hx, -hy, hz]]),
        ([-1, 0, 0], [[-hx, -hy, hz], [-hx, hy, hz], [-hx, hy, -hz], [-hx, -hy, -hz]]),
        ([0, 1, 0], [[-hx, hy, -hz], [-hx, hy, hz], [hx, hy, hz], [hx, hy, -hz]]),
        ([0, -1, 0], [[-hx, -hy, hz], [-hx, -hy, -hz], [hx, -hy, -hz], [hx, -hy, hz]]),
        ([0, 0, 1], [[-hx, -hy, hz], [hx, -hy, hz], [hx, hy, hz], [-hx, hy, hz]]),
        ([0, 0, -1], [[hx, -hy, -hz], [-hx, -hy, -hz], [-hx, hy, -hz], [hx, hy, -hz]]),
    ]
    pos, nrm, idx = [], [], []
    for n, quad in faces:
        b = len(pos)
        for p in quad:
            pos.append([p[0] + cx, p[1] + cy, p[2] + cz]); nrm.append(n)
        q = [b, b + 1, b + 2, b, b + 2, b + 3]
        # Make winding agree with the normal.
        a, bb, c = np.array(pos[b]), np.array(pos[b + 1]), np.array(pos[b + 2])
        if np.dot(np.cross(bb - a, c - a), n) < 0:
            q = [b, b + 2, b + 1, b, b + 3, b + 2]
        idx += q
    return Mesh(pos, nrm, idx, material)


def _ear_clip(poly):
    """Triangulates a simple 2D polygon (list of (x, y)) by ear clipping."""
    pts = list(range(len(poly)))
    area = sum(poly[i][0] * poly[(i + 1) % len(poly)][1] - poly[(i + 1) % len(poly)][0] * poly[i][1] for i in range(len(poly)))
    if area < 0:
        pts.reverse()
    tris = []

    def inside(p, a, b, c):
        def sgn(p1, p2, p3):
            return (p1[0] - p3[0]) * (p2[1] - p3[1]) - (p2[0] - p3[0]) * (p1[1] - p3[1])
        d1, d2, d3 = sgn(p, a, b), sgn(p, b, c), sgn(p, c, a)
        return not ((d1 < 0 or d2 < 0 or d3 < 0) and (d1 > 0 or d2 > 0 or d3 > 0))

    guard = 0
    while len(pts) > 3 and guard < 10000:
        guard += 1
        for k in range(len(pts)):
            i0, i1, i2 = pts[k - 1], pts[k], pts[(k + 1) % len(pts)]
            a, b, c = poly[i0], poly[i1], poly[i2]
            if (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]) <= 0:
                continue
            if any(inside(poly[j], a, b, c) for j in pts if j not in (i0, i1, i2)):
                continue
            tris.append((i0, i1, i2)); pts.pop(k); break
    tris.append(tuple(pts))
    return tris


def extrude(poly, depth, material, plane="xy", centre_z=0.0):
    """Extrudes a 2D polygon (in the xy plane) depth thick along z, flat shaded."""
    n = len(poly)
    z0, z1 = centre_z - depth / 2, centre_z + depth / 2
    pos, idx = [], []
    tris = _ear_clip(poly)
    for z, flip in ((z1, False), (z0, True)):
        b = len(pos)
        pos += [[x, y, z] for x, y in poly]
        for t in tris:
            idx += [b + t[0], b + t[2], b + t[1]] if flip else [b + t[0], b + t[1], b + t[2]]
    for i in range(n):
        j = (i + 1) % n
        a, b = poly[i], poly[j]
        base = len(pos)
        pos += [[a[0], a[1], z0], [b[0], b[1], z0], [b[0], b[1], z1], [a[0], a[1], z1]]
        idx += [base, base + 1, base + 2, base, base + 2, base + 3]
    pos = np.asarray(pos, float)
    idx = orient_outward(pos, idx, [np.mean([p[0] for p in poly]), np.mean([p[1] for p in poly]), centre_z])
    p, nn, i = flat(pos, idx)
    return Mesh(p, nn, i, material)


def transform_mesh(m, rot=None, scale=None, move=None):
    p, n = m.pos.astype(float), m.nrm.astype(float)
    if scale is not None:
        p = p * np.asarray(scale, float)
        n = _normalize(n / np.asarray(scale, float))
    if rot is not None:
        R = quat_matrix(rot)
        p = p @ R.T; n = n @ R.T
    if move is not None:
        p = p + np.asarray(move, float)
    return Mesh(p, n, m.idx, m.material)


def merge(*meshes):
    """Joins meshes that share a material into one."""
    pos, nrm, idx, off = [], [], [], 0
    for m in meshes:
        pos.append(m.pos); nrm.append(m.nrm); idx.append(m.idx + off); off += len(m.pos)
    return Mesh(np.vstack(pos), np.vstack(nrm), np.concatenate(idx), meshes[0].material)


# ------------------------------------------------------------------------------------- scene

class Material:
    def __init__(self, name, color, metallic=0.0, roughness=0.5, emissive=(0, 0, 0), emissive_strength=1.0,
                 alpha=1.0, ior=None, clearcoat=None, transmission=None, double_sided=False):
        self.name, self.color, self.metallic, self.roughness = name, color, metallic, roughness
        self.emissive, self.emissive_strength, self.alpha = emissive, emissive_strength, alpha
        self.ior, self.clearcoat, self.transmission, self.double_sided = ior, clearcoat, transmission, double_sided


class Node:
    def __init__(self, name, meshes=(), t=(0, 0, 0), r=(0, 0, 0, 1), s=(1, 1, 1), children=()):
        self.name, self.meshes, self.t, self.r, self.s = name, list(meshes), list(t), list(r), list(s)
        self.children = list(children)


class Track:
    """One animated property of one node: path is translation, rotation or scale."""
    def __init__(self, node, path, times, values):
        self.node, self.path, self.times, self.values = node, path, list(times), [list(v) for v in values]


class Scene:
    def __init__(self, name):
        self.name = name
        self.roots = []
        self.animations = {}  # name -> [Track]

    def add(self, node):
        self.roots.append(node); return node

    # ---- writing
    def write(self, path):
        gl = G.GLTF2(asset=G.Asset(version="2.0", generator="Relay giftart"))
        gl.scene = 0
        blob = bytearray()
        used_ext = set()

        def push(arr, target=None):
            nonlocal blob
            while len(blob) % 4:
                blob.append(0)
            off = len(blob)
            data = arr.tobytes()
            blob += data
            gl.bufferViews.append(G.BufferView(buffer=0, byteOffset=off, byteLength=len(data), target=target))
            return len(gl.bufferViews) - 1

        def accessor(arr, kind, ctype, target=None, minmax=False):
            bv = push(arr, target)
            acc = G.Accessor(bufferView=bv, componentType=ctype, count=len(arr), type=kind)
            if minmax:
                acc.min = arr.min(axis=0).tolist() if arr.ndim > 1 else [float(arr.min())]
                acc.max = arr.max(axis=0).tolist() if arr.ndim > 1 else [float(arr.max())]
            gl.accessors.append(acc)
            return len(gl.accessors) - 1

        mats = {}

        def material(m):
            if m.name in mats:
                return mats[m.name]
            ext = {}
            if m.ior is not None:
                ext["KHR_materials_ior"] = {"ior": m.ior}
            if m.clearcoat is not None:
                ext["KHR_materials_clearcoat"] = {"clearcoatFactor": m.clearcoat[0], "clearcoatRoughnessFactor": m.clearcoat[1]}
            if m.transmission is not None:
                ext["KHR_materials_transmission"] = {"transmissionFactor": m.transmission}
            if m.emissive_strength != 1.0:
                ext["KHR_materials_emissive_strength"] = {"emissiveStrength": m.emissive_strength}
            used_ext.update(ext.keys())
            gm = G.Material(
                name=m.name,
                pbrMetallicRoughness=G.PbrMetallicRoughness(baseColorFactor=[*m.color[:3], m.alpha], metallicFactor=m.metallic,
                                                          roughnessFactor=m.roughness),
                emissiveFactor=list(m.emissive), alphaMode="BLEND" if m.alpha < 1 else "OPAQUE", doubleSided=m.double_sided,
                extensions=ext or {},
            )
            gl.materials.append(gm)
            mats[m.name] = len(gl.materials) - 1
            return mats[m.name]

        node_index = {}

        def add_node(n):
            prims = []
            for m in n.meshes:
                pa = accessor(m.pos.astype(np.float32), "VEC3", G.FLOAT, G.ARRAY_BUFFER, minmax=True)
                na = accessor(m.nrm.astype(np.float32), "VEC3", G.FLOAT, G.ARRAY_BUFFER)
                ia = accessor(m.idx.astype(np.uint32), "SCALAR", G.UNSIGNED_INT, G.ELEMENT_ARRAY_BUFFER)
                prims.append(G.Primitive(attributes=G.Attributes(POSITION=pa, NORMAL=na), indices=ia, material=material(m.material)))
            gn = G.Node(name=n.name, translation=n.t, rotation=n.r, scale=n.s)
            if prims:
                gl.meshes.append(G.Mesh(name=n.name, primitives=prims))
                gn.mesh = len(gl.meshes) - 1
            gl.nodes.append(gn)
            i = len(gl.nodes) - 1
            node_index[id(n)] = i
            gn.children = [add_node(c) for c in n.children]
            return i

        roots = [add_node(r) for r in self.roots]
        gl.scenes.append(G.Scene(name=self.name, nodes=roots))

        for aname, tracks in self.animations.items():
            samplers, channels = [], []
            for tr in tracks:
                ta = accessor(np.asarray(tr.times, np.float32), "SCALAR", G.FLOAT, minmax=True)
                kind = "VEC4" if tr.path == "rotation" else "VEC3"
                va = accessor(np.asarray(tr.values, np.float32), kind, G.FLOAT)
                samplers.append(G.AnimationSampler(input=ta, output=va, interpolation="LINEAR"))
                channels.append(G.AnimationChannel(sampler=len(samplers) - 1,
                                                   target=G.AnimationChannelTarget(node=node_index[id(tr.node)], path=tr.path)))
            gl.animations.append(G.Animation(name=aname, samplers=samplers, channels=channels))

        while len(blob) % 4:
            blob.append(0)
        gl.buffers.append(G.Buffer(byteLength=len(blob)))
        if used_ext:
            gl.extensionsUsed = sorted(used_ext)
        gl.set_binary_blob(bytes(blob))
        gl.save_binary(path)

    # ---- sampling, for the preview renderer
    def pose(self, anim=None, t=0.0):
        """Returns {node id: (t, r, s)} with the animation applied at time t."""
        over = {}
        for tr in self.animations.get(anim, []) if anim else []:
            times = tr.times
            if t <= times[0]:
                v = tr.values[0]
            elif t >= times[-1]:
                v = tr.values[-1]
            else:
                k = max(i for i in range(len(times)) if times[i] <= t)
                f = (t - times[k]) / (times[k + 1] - times[k])
                a, b = tr.values[k], tr.values[k + 1]
                v = slerp(a, b, f) if tr.path == "rotation" else [x + (y - x) * f for x, y in zip(a, b)]
            over.setdefault(id(tr.node), {})[tr.path] = v
        return over

    def world_meshes(self, anim=None, t=0.0):
        over = self.pose(anim, t)
        out = []

        def walk(n, M):
            o = over.get(id(n), {})
            T = np.asarray(o.get("translation", n.t), float)
            R = quat_matrix(o.get("rotation", n.r))
            S = np.asarray(o.get("scale", n.s), float)
            local = np.eye(4); local[:3, :3] = R * S; local[:3, 3] = T
            W = M @ local
            for m in n.meshes:
                p = m.pos @ W[:3, :3].T + W[:3, 3]
                nm = np.linalg.inv(W[:3, :3]).T
                nn = _normalize(m.nrm @ nm.T)
                out.append((p, nn, m.idx.reshape(-1, 3), m.material))
            for c in n.children:
                walk(c, W)

        for r in self.roots:
            walk(r, np.eye(4))
        return out


# ------------------------------------------------------------------------------------- preview renderer

def _env(dirs):
    """A soft studio: bright top, warm key on the left, cool fill on the right, dark floor."""
    y = dirs[..., 1]; x = dirs[..., 0]; z = dirs[..., 2]
    sky = np.clip(0.25 + 0.75 * y, 0, 1)[..., None] * np.array([0.95, 0.97, 1.0])
    key = np.exp(-((x + 0.7) ** 2 + (y - 0.4) ** 2 + (z - 0.4) ** 2) * 4)[..., None] * np.array([1.6, 1.4, 1.1])
    fill = np.exp(-((x - 0.8) ** 2 + (y - 0.1) ** 2 + (z - 0.3) ** 2) * 5)[..., None] * np.array([0.5, 0.7, 1.2])
    floor = np.where(y[..., None] < 0, np.array([0.08, 0.07, 0.1]), 0)
    return np.clip(sky * 0.6 + key + fill, 0, 3) * (y[..., None] >= 0) + floor


def render(scene, anim=None, t=0.0, size=256, yaw=0.0, pitch=12.0, fov=30.0, ss=2, bg=(21, 19, 29)):
    """A small rasteriser: per-pixel normals, Lambert + Blinn specular, metal reflects the studio."""
    from PIL import Image
    W = H = size * ss
    meshes = scene.world_meshes(anim, t)
    allp = np.vstack([m[0] for m in meshes])
    lo, hi = allp.min(axis=0), allp.max(axis=0)
    centre = (lo + hi) / 2
    radius = np.linalg.norm(hi - lo) / 2
    Ry = quat_matrix(quat_axis([0, 1, 0], yaw)); Rx = quat_matrix(quat_axis([1, 0, 0], pitch))
    Rv = Rx @ Ry
    dist = radius / math.tan(math.radians(fov / 2)) * 1.05
    f = (W / 2) / math.tan(math.radians(fov / 2))
    zbuf = np.full((H, W), np.inf)
    img = np.zeros((H, W, 3)); alpha = np.zeros((H, W))
    L = _normalize(np.array([-0.5, 0.8, 0.6]))
    for p, n, tri, mat in meshes:
        pv = (p - centre) @ Rv.T; pv[:, 2] -= dist
        nv = n @ Rv.T
        zc = -pv[:, 2]
        sx = W / 2 + pv[:, 0] / zc * f
        sy = H / 2 - pv[:, 1] / zc * f
        col = np.asarray(mat.color[:3], float)
        em = np.asarray(mat.emissive, float) * mat.emissive_strength
        for a, b, c in tri:
            xs = np.array([sx[a], sx[b], sx[c]]); ys = np.array([sy[a], sy[b], sy[c]])
            x0, x1 = int(max(0, math.floor(xs.min()))), int(min(W - 1, math.ceil(xs.max())))
            y0, y1 = int(max(0, math.floor(ys.min()))), int(min(H - 1, math.ceil(ys.max())))
            if x0 > x1 or y0 > y1:
                continue
            den = (ys[1] - ys[2]) * (xs[0] - xs[2]) + (xs[2] - xs[1]) * (ys[0] - ys[2])
            if abs(den) < 1e-9:
                continue
            gx, gy = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
            w0 = ((ys[1] - ys[2]) * (gx - xs[2]) + (xs[2] - xs[1]) * (gy - ys[2])) / den
            w1 = ((ys[2] - ys[0]) * (gx - xs[2]) + (xs[0] - xs[2]) * (gy - ys[2])) / den
            w2 = 1 - w0 - w1
            inside = (w0 >= 0) & (w1 >= 0) & (w2 >= 0)
            if not inside.any():
                continue
            z = w0 * zc[a] + w1 * zc[b] + w2 * zc[c]
            sub = zbuf[y0:y1 + 1, x0:x1 + 1]
            vis = inside & (z < sub)
            if not vis.any():
                continue
            nn = (w0[..., None] * nv[a] + w1[..., None] * nv[b] + w2[..., None] * nv[c])
            nn = _normalize(nn)
            V = np.array([0, 0, 1.0])
            ndl = np.clip(nn @ L, 0, 1)
            Hh = _normalize(L + V)
            spec = np.clip(nn @ Hh, 0, 1) ** (2 + (1 - mat.roughness) ** 2 * 200)
            refl = _normalize(2 * (nn @ V)[..., None] * nn - V)
            # Back into world space for the environment lookup.
            env = _env(refl @ Rv)
            fres = 0.04 + 0.96 * (1 - np.clip(nn @ V, 0, 1)) ** 5
            if mat.ior:
                fres = fres + 0.12
            diffuse = col * (0.25 + 0.85 * ndl[..., None]) * (1 - mat.metallic)
            metal = col * env * mat.metallic
            gloss = env * fres[..., None] * (1 - mat.roughness) * (1 - mat.metallic) * (1.5 if mat.clearcoat else 1)
            c_ = diffuse + metal + gloss + spec[..., None] * (1 - mat.roughness) * 1.2 + em
            sub_img = img[y0:y1 + 1, x0:x1 + 1]; sub_a = alpha[y0:y1 + 1, x0:x1 + 1]
            if mat.alpha < 1:
                sub_img[vis] = sub_img[vis] * (1 - mat.alpha) + c_[vis] * mat.alpha
                sub_a[vis] = np.maximum(sub_a[vis], mat.alpha)
            else:
                sub_img[vis] = c_[vis]; sub_a[vis] = 1; sub[vis] = z[vis]
    img = img / (1 + img) * 1.6  # a gentle tone curve
    img = np.clip(img, 0, 1)
    rgba = np.dstack([img, alpha]) * 255
    im = Image.fromarray(rgba.astype(np.uint8), "RGBA").resize((size, size), Image.LANCZOS)
    if bg is None:
        return im
    base = Image.new("RGBA", (size, size), (*bg, 255)); base.alpha_composite(im)
    return base
