"""Gift: Heartbeat (Common) for Relay - plush glossy heart with a lub-dub pulse.

Silent by design. Budget: common tier (8000 tris, 512 px textures, 6 materials).
Approximate triangles: hero 5120 + minis 2x320 + rings 2x672 + sparkles 6x24 = 7248.
"""

from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Dict, List, Tuple

import bmesh
import bpy
import numpy as np
from mathutils import Euler, Vector

from pipeline.base_gift import BaseGiftGenerator
from pipeline.core import (
    begin_clip_action,
    create_packed_image,
    create_pbr_material,
    push_active_action_to_nla,
    set_action_interpolation,
    set_smooth_shading,
)

# Main loop: 3 beats at 60 bpm in 90 frames (30 fps); frame 91 equals frame 1.
MAIN_START, MAIN_END = 1, 91
BEATS = (1, 31, 61)
TINY = 0.001


@dataclass
class SparkleRecord:
    obj: bpy.types.Object
    base_location: Vector
    base_scale: float
    phase: float

    def loop_location(self) -> Vector:
        """Location at the main clip's first and last frame (entry ends here, exit starts here)."""
        return self.base_location + Vector((0.0, 0.0, 0.020 * math.sin(self.phase)))

    def loop_scale(self) -> float:
        return self.base_scale * (0.80 + 0.36 * math.sin(self.phase))


@dataclass
class MiniHeartRecord:
    obj: bpy.types.Object
    base_location: Vector
    phase: float

    def loop_location(self) -> Vector:
        return self.base_location + Vector((0.0, 0.0, 0.025 * math.sin(self.phase)))


class HeartbeatGiftGenerator(BaseGiftGenerator):
    """A glossy red plush heart that beats lub-dub, sends out pulse rings and twinkles."""

    gift_id = "heartbeat"
    tier = "common"

    def __init__(self, output_dir, config) -> None:
        super().__init__(output_dir, config)
        self.root: bpy.types.Object | None = None
        self.hero_heart: bpy.types.Object | None = None
        self.pulse_rings: List[bpy.types.Object] = []
        self.mini_hearts: List[MiniHeartRecord] = []
        self.sparkles: List[SparkleRecord] = []

    # ------------------------------------------------------------------ textures / materials

    def _generate_heart_textures(self) -> Tuple[bpy.types.Image, bpy.types.Image]:
        size = 512
        y, x = np.mgrid[0:size, 0:size].astype(np.float32)
        nx = (x / (size - 1)) * 2.0 - 1.0
        ny = (y / (size - 1)) * 2.0 - 1.0
        r = np.sqrt(nx * nx + ny * ny)

        deep_ruby = np.array([0.42, 0.008, 0.032], dtype=np.float32)
        vivid_red = np.array([0.84, 0.025, 0.072], dtype=np.float32)
        rose_glow = np.array([0.96, 0.140, 0.215], dtype=np.float32)

        t_rad = np.clip(1.0 - r * 0.85, 0.0, 1.0)[..., None]
        rgb = deep_ruby * (1.0 - t_rad) + vivid_red * t_rad

        # Soft rosy glow over both upper lobes.
        lobe_hi = np.exp(-(((nx + 0.26) / 0.44) ** 2 + ((ny - 0.30) / 0.36) ** 2))
        lobe_hi2 = np.exp(-(((nx - 0.28) / 0.46) ** 2 + ((ny - 0.26) / 0.38) ** 2)) * 0.72
        hi_mask = np.clip((lobe_hi + lobe_hi2) * 0.48, 0.0, 1.0)[..., None]
        rgb = rgb * (1.0 - hi_mask) + rose_glow * hi_mask

        # Gentle plush fibre noise (deterministic) instead of visible stripes.
        rng = np.random.default_rng(7)
        fibre = rng.random((size // 4, size // 4)).astype(np.float32)
        fibre = np.kron(fibre, np.ones((4, 4), dtype=np.float32))
        micro = 0.975 + 0.035 * fibre

        albedo_rgba = np.ones((size, size, 4), dtype=np.float32)
        albedo_rgba[..., :3] = np.clip(rgb * micro[..., None], 0.0, 1.0)
        albedo_img = create_packed_image("heartbeat_albedo", albedo_rgba, self.output_dir, colorspace="sRGB")

        # Satin-gloss roughness 0.14..0.26, slightly rougher toward the edges.
        r_size = 256
        ry, rx = np.mgrid[0:r_size, 0:r_size].astype(np.float32)
        rnx = (rx / (r_size - 1)) * 2.0 - 1.0
        rny = (ry / (r_size - 1)) * 2.0 - 1.0
        rough_val = np.clip(0.15 + 0.08 * np.sqrt(rnx * rnx + rny * rny), 0.14, 0.26)
        rough_rgba = np.ones((r_size, r_size, 4), dtype=np.float32)
        rough_rgba[..., 0] = rough_val
        rough_rgba[..., 1] = rough_val
        rough_rgba[..., 2] = rough_val
        rough_img = create_packed_image("heartbeat_roughness", rough_rgba, self.output_dir, colorspace="Non-Color")
        return albedo_img, rough_img

    def build_materials(self) -> Dict[str, bpy.types.Material]:
        heart_albedo, heart_rough = self._generate_heart_textures()
        return {
            "heart": create_pbr_material(
                name="Mat_GlossyHeart",
                base_color=(0.84, 0.025, 0.072, 1.0),
                metallic=0.04,
                roughness=0.18,
                emission_color=(0.52, 0.015, 0.045, 1.0),
                emission_strength=0.12,
                albedo_image=heart_albedo,
                roughness_image=heart_rough,
                coat_weight=0.85,
                coat_roughness=0.12,
            ),
            "mini_heart": create_pbr_material(
                name="Mat_MiniHeart",
                base_color=(0.94, 0.14, 0.28, 1.0),
                metallic=0.06,
                roughness=0.22,
                emission_color=(0.82, 0.10, 0.22, 1.0),
                emission_strength=0.25,
                coat_weight=0.75,
                coat_roughness=0.15,
            ),
            "pulse": create_pbr_material(
                name="Mat_PulseGlow",
                base_color=(1.0, 0.30, 0.44, 1.0),
                metallic=0.0,
                roughness=0.30,
                emission_color=(1.0, 0.22, 0.38, 1.0),
                emission_strength=2.2,
            ),
            "sparkle": create_pbr_material(
                name="Mat_GoldSparkle",
                base_color=(1.0, 0.88, 0.48, 1.0),
                metallic=0.90,
                roughness=0.16,
                emission_color=(1.0, 0.80, 0.34, 1.0),
                emission_strength=2.4,
            ),
        }

    # ------------------------------------------------------------------ geometry

    @staticmethod
    def _heart_xy(t: float, scale: float = 1.0) -> Tuple[float, float]:
        s = math.sin(t)
        x = (16.0 * (s ** 3)) / 48.0 * scale
        z = (13.0 * math.cos(t) - 5.0 * math.cos(2.0 * t) - 2.0 * math.cos(3.0 * t) - math.cos(4.0 * t)) / 48.0 * scale
        return x, z + 0.04 * scale

    def _create_mesh_object(
        self, name: str, bm: bmesh.types.BMesh, material: bpy.types.Material, parent: bpy.types.Object, smooth: bool = True
    ) -> bpy.types.Object:
        bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
        mesh = bpy.data.meshes.new(name)
        bm.to_mesh(mesh)
        bm.free()
        if smooth:
            set_smooth_shading(mesh)
        else:
            if len(mesh.polygons) > 0:
                mesh.polygons.foreach_set("use_smooth", [False] * len(mesh.polygons))
            mesh.update()
        obj = bpy.data.objects.new(name, mesh)
        bpy.context.scene.collection.objects.link(obj)
        obj.data.materials.append(material)
        obj.parent = parent
        return obj

    def _build_plush_heart_mesh(
        self, name: str, parent: bpy.types.Object, material: bpy.types.Material, scale: float = 1.0, subdivisions: int = 5
    ) -> bpy.types.Object:
        """Crease-free plush heart deformed from an icosphere (subdivisions 5 = 5120 tris, 3 = 320)."""
        bm = bmesh.new()
        bmesh.ops.create_icosphere(bm, subdivisions=subdivisions, radius=1.0)
        uv_layer = bm.loops.layers.uv.verify()

        s_base = 0.315 * scale
        for v in bm.verts:
            sx, sy, sz = v.co.x, v.co.y, v.co.z
            s_abs = math.sqrt(sx * sx + 0.025)

            # Wide plump upper lobes and a graceful lower V-taper.
            x = sx * (1.06 + 0.18 * sz - 0.26 * (max(0.0, -sz) ** 1.35))
            lobe_lift = 0.34 * math.exp(-(((s_abs - 0.54) / 0.36) ** 2)) * (max(0.0, (sz + 0.35) / 1.35) ** 1.8)
            cleft_dip = 0.28 * math.exp(-(sx * sx) / 0.085) * (max(0.0, sz) ** 2.2)
            tip_pull = 0.18 * (max(0.0, -sz) ** 2.4)
            z = sz * 0.90 + lobe_lift - cleft_dip - tip_pull + 0.04

            # Pillowy depth, thinned at the top cleft and the bottom tip.
            y = (
                sy
                * 0.54
                * (1.0 - 0.28 * math.exp(-(sx * sx) / 0.07) * (max(0.0, sz) ** 2.0))
                * (1.0 - 0.32 * (max(0.0, -sz) ** 2.0))
            )
            v.co = Vector((x * s_base, y * s_base, z * s_base))

        inv = 1.0 / max(1e-4, 0.72 * scale)
        for face in bm.faces:
            for loop in face.loops:
                co = loop.vert.co
                loop[uv_layer].uv = (
                    max(0.02, min(0.98, 0.5 + co.x * inv)),
                    max(0.02, min(0.98, 0.5 + co.z * inv)),
                )

        return self._create_mesh_object(name, bm, material, parent, smooth=True)

    def _build_heart_pulse_ring(self, name: str, material: bpy.types.Material, scale: float = 1.02, tube_r: float = 0.0055) -> bpy.types.Object:
        bm = bmesh.new()
        u_segs, sides = 56, 6
        pts = []
        for i in range(u_segs):
            px, pz = self._heart_xy(2.0 * math.pi * i / u_segs, scale=scale)
            pts.append(Vector((px, 0.0, pz)))
        fwd = Vector((0.0, 1.0, 0.0))
        rings = []
        for i in range(u_segs):
            tang = (pts[(i + 1) % u_segs] - pts[(i - 1) % u_segs]).normalized()
            out_n = tang.cross(fwd).normalized()
            rings.append([
                bm.verts.new(pts[i] + (out_n * math.cos(2 * math.pi * k / sides) + fwd * math.sin(2 * math.pi * k / sides)) * tube_r)
                for k in range(sides)
            ])
        for i in range(u_segs):
            inext = (i + 1) % u_segs
            for k in range(sides):
                kn = (k + 1) % sides
                bm.faces.new((rings[i][k], rings[inext][k], rings[inext][kn], rings[i][kn]))
        obj = self._create_mesh_object(name, bm, material, self.root, smooth=True)
        obj.scale = Vector((TINY, TINY, TINY))
        return obj

    def _build_sparkle(self, name: str, location: Vector, scale: float, phase: float, material: bpy.types.Material) -> SparkleRecord:
        bm = bmesh.new()
        for axis, tlen, mrad in [(Vector((0, 0, 1)), 1.0, 0.18), (Vector((1, 0, 0)), 0.74, 0.15), (Vector((0, 1, 0)), 0.74, 0.15)]:
            s1 = Vector((1, 0, 0)) if abs(axis.z) > 0.9 else axis.cross(Vector((0, 0, 1))).normalized()
            s2 = axis.cross(s1).normalized()
            vp, vn = bm.verts.new(axis * tlen), bm.verts.new(-axis * tlen)
            ring = [bm.verts.new(s1 * mrad), bm.verts.new(s2 * mrad), bm.verts.new(-s1 * mrad), bm.verts.new(-s2 * mrad)]
            for i in range(4):
                bm.faces.new((ring[i], ring[(i + 1) % 4], vp))
                bm.faces.new((ring[(i + 1) % 4], ring[i], vn))
        obj = self._create_mesh_object(name, bm, material, self.root, smooth=False)
        obj.location = location.copy()
        obj.scale = Vector((scale, scale, scale))
        rec = SparkleRecord(obj, location.copy(), scale, phase)
        self.sparkles.append(rec)
        return rec

    def build_geometry(self, materials: Dict[str, bpy.types.Material]) -> bpy.types.Object:
        self.root = bpy.data.objects.new("HeartbeatRoot", None)
        self.root.empty_display_type = "PLAIN_AXES"
        self.root.empty_display_size = 0.1
        bpy.context.scene.collection.objects.link(self.root)

        self.hero_heart = self._build_plush_heart_mesh("Heartbeat_HeroHeart", self.root, materials["heart"], scale=1.0, subdivisions=5)
        self.pulse_rings = [
            self._build_heart_pulse_ring("Heartbeat_PulseWave_0", materials["pulse"], scale=1.02, tube_r=0.0055),
            self._build_heart_pulse_ring("Heartbeat_PulseWave_1", materials["pulse"], scale=1.02, tube_r=0.0045),
        ]

        # Mini hearts sit just outside the hero silhouette, tilted toward it.
        for mname, mloc, mscale, mphase in [
            ("Heartbeat_MiniHeart_L", Vector((-0.44, -0.05, 0.27)), 0.21, 0.0),
            ("Heartbeat_MiniHeart_R", Vector((0.44, -0.04, 0.21)), 0.18, math.pi),
        ]:
            mh = self._build_plush_heart_mesh(mname, self.root, materials["mini_heart"], scale=mscale, subdivisions=3)
            mh.location = mloc.copy()
            mh.rotation_euler = Euler((0.0, 0.20 if mloc.x < 0 else -0.22, 0.0), "XYZ")
            self.mini_hearts.append(MiniHeartRecord(mh, mloc.copy(), mphase))

        for idx, (sx, sy, sz, sc) in enumerate([
            (0.30, -0.10, 0.37, 0.026), (-0.32, -0.08, 0.39, 0.024),
            (0.44, -0.06, -0.08, 0.022), (-0.42, -0.06, -0.10, 0.024),
            (0.18, -0.12, -0.36, 0.020), (-0.20, -0.12, -0.34, 0.022),
        ]):
            self._build_sparkle(f"Heartbeat_Sparkle_{idx}", Vector((sx, sy, sz)), sc, idx * (math.pi / 3.0), materials["sparkle"])

        return self.root

    # ------------------------------------------------------------------ animation helpers

    @staticmethod
    def _key_scale(obj: bpy.types.Object, frame: int, sx: float, sy: float = None, sz: float = None) -> None:
        sy = sx if sy is None else sy
        sz = sx if sz is None else sz
        obj.scale = Vector((sx, sy, sz))
        obj.keyframe_insert("scale", frame=frame)

    # ------------------------------------------------------------------ entry (frames 1-37)

    def _animate_entry(self) -> None:
        f_start, f_end = 1, 37

        begin_clip_action(self.root, "entry")
        for frame, loc, rot, scl in [
            (1, (0.0, 0.0, -0.30), (0.0, 0.0, -0.65), TINY),
            (14, (0.0, 0.0, 0.04), (0.0, 0.0, 0.10), 1.10),
            (24, (0.0, 0.0, -0.01), (0.0, 0.0, -0.04), 0.96),
            (31, (0.0, 0.0, 0.01), (0.0, 0.0, 0.02), 1.03),
            (37, (0.0, 0.0, 0.00), (0.0, 0.0, 0.00), 1.00),
        ]:
            self.root.location, self.root.rotation_euler = Vector(loc), Euler(rot, "XYZ")
            self.root.keyframe_insert("location", frame=frame)
            self.root.keyframe_insert("rotation_euler", frame=frame)
            self._key_scale(self.root, frame, scl)
        set_action_interpolation(self.root, "BEZIER")
        push_active_action_to_nla(self.root, "entry", f_start, f_end)

        # The heart lands with one strong beat of its own.
        begin_clip_action(self.hero_heart, "entry")
        for frame, sx, sy, sz in [(1, 1.0, 1.0, 1.0), (14, 1.08, 1.12, 1.06), (20, 0.97, 0.96, 0.98), (26, 1.05, 1.07, 1.04), (37, 1.0, 1.0, 1.0)]:
            self._key_scale(self.hero_heart, frame, sx, sy, sz)
        set_action_interpolation(self.hero_heart, "BEZIER")
        push_active_action_to_nla(self.hero_heart, "entry", f_start, f_end)

        for idx, ring in enumerate(self.pulse_rings):
            begin_clip_action(ring, "entry")
            t0 = 13 + idx * 12
            for frame, sc in sorted({(1, TINY), (t0, TINY), (t0 + 3, 1.0), (t0 + 10, 1.38), (min(f_end, t0 + 13), TINY), (f_end, TINY)}):
                self._key_scale(ring, frame, sc)
            set_action_interpolation(ring, "BEZIER")
            push_active_action_to_nla(ring, "entry", f_start, f_end)

        for idx, mh in enumerate(self.mini_hearts):
            begin_clip_action(mh.obj, "entry")
            t0 = 12 + idx * 5
            end_loc = mh.loop_location()
            for frame, loc, sc in [
                (1, mh.base_location * 0.4, TINY),
                (t0, mh.base_location * 0.5, TINY),
                (min(33, t0 + 11), end_loc, 1.16),
                (f_end, end_loc, 1.0),
            ]:
                mh.obj.location = loc
                mh.obj.keyframe_insert("location", frame=frame)
                self._key_scale(mh.obj, frame, sc)
            set_action_interpolation(mh.obj, "BEZIER")
            push_active_action_to_nla(mh.obj, "entry", f_start, f_end)

        for idx, sp in enumerate(self.sparkles):
            begin_clip_action(sp.obj, "entry")
            t0 = 14 + idx * 2
            end_loc, end_sc = sp.loop_location(), sp.loop_scale()
            for frame, loc, sc in [
                (1, sp.base_location, TINY),
                (t0, sp.base_location, TINY),
                (min(34, t0 + 9), end_loc, end_sc * 1.3),
                (f_end, end_loc, end_sc),
            ]:
                sp.obj.location = loc
                sp.obj.keyframe_insert("location", frame=frame)
                self._key_scale(sp.obj, frame, sc)
            set_action_interpolation(sp.obj, "BEZIER")
            push_active_action_to_nla(sp.obj, "entry", f_start, f_end)

    # ------------------------------------------------------------------ main loop (frames 1-91)

    def _animate_main(self) -> None:
        f_start, f_end = MAIN_START, MAIN_END
        dur = f_end - f_start

        # Root: slow seamless sway (first and last keys are identical).
        begin_clip_action(self.root, "main")
        for i in range(13):
            frac = i / 12.0
            frame = f_start + round(frac * dur)
            th = frac * 2.0 * math.pi
            self.root.location = Vector((0.0, 0.0, 0.022 * math.sin(th)))
            self.root.rotation_euler = Euler((0.03 * math.sin(th), 0.04 * math.sin(th * 2.0), 0.12 * math.sin(th)), "XYZ")
            self.root.keyframe_insert("location", frame=frame)
            self.root.keyframe_insert("rotation_euler", frame=frame)
            self._key_scale(self.root, frame, 1.0)
        set_action_interpolation(self.root, "BEZIER")
        push_active_action_to_nla(self.root, "main", f_start, f_end)

        # Hero heart: lub (big), quick recoil, dub (smaller), settle, rest. 60 bpm.
        # Scale is (width, depth, height): it swells forward more than up, like a real squeeze.
        beat_shape = [
            (0, 1.00, 1.00, 1.00, 0.000),
            (4, 1.13, 1.18, 1.10, 0.012),
            (8, 0.97, 0.96, 0.98, -0.004),
            (12, 1.07, 1.10, 1.06, 0.006),
            (18, 0.995, 0.99, 0.995, 0.000),
        ]
        begin_clip_action(self.hero_heart, "main")
        for b in BEATS:
            for off, sx, sy, sz, hop in beat_shape:
                frame = b + off
                self.hero_heart.location = Vector((0.0, 0.0, hop))
                self.hero_heart.keyframe_insert("location", frame=frame)
                self._key_scale(self.hero_heart, frame, sx, sy, sz)
        self.hero_heart.location = Vector((0.0, 0.0, 0.0))
        self.hero_heart.keyframe_insert("location", frame=f_end)
        self._key_scale(self.hero_heart, f_end, 1.0)
        set_action_interpolation(self.hero_heart, "BEZIER")
        push_active_action_to_nla(self.hero_heart, "main", f_start, f_end)
        self.hero_heart.location = Vector((0.0, 0.0, 0.0))
        self.hero_heart.scale = Vector((1.0, 1.0, 1.0))

        # Pulse rings: one ring per beat, fired on the lub, alternating rings.
        for idx, ring in enumerate(self.pulse_rings):
            begin_clip_action(ring, "main")
            keys = {(f_start, TINY), (f_end, TINY)}
            for n, b in enumerate(BEATS):
                if n % 2 != idx:
                    continue
                keys.update({(b + 1, TINY), (b + 4, 1.0), (b + 16, 1.42), (b + 20, TINY)})
            for frame, sc in sorted(keys):
                self._key_scale(ring, frame, sc)
            set_action_interpolation(ring, "BEZIER")
            push_active_action_to_nla(ring, "main", f_start, f_end)

        # Mini hearts: gentle float, plus a small echo pulse just after each lub.
        for mh in self.mini_hearts:
            begin_clip_action(mh.obj, "main")
            for i in range(9):
                frac = i / 8.0
                frame = f_start + round(frac * dur)
                ang = frac * 2.0 * math.pi
                mh.obj.location = mh.base_location + Vector((0.0, 0.0, 0.025 * math.sin(ang * 2.0 + mh.phase)))
                mh.obj.keyframe_insert("location", frame=frame)
            scale_keys = {(f_start, 1.0), (f_end, 1.0)}
            for b in BEATS:
                scale_keys.update({(b + 6, 1.12), (b + 12, 0.97), (b + 18, 1.0)})
            for frame, sc in sorted(scale_keys):
                self._key_scale(mh.obj, frame, sc)
            set_action_interpolation(mh.obj, "BEZIER")
            push_active_action_to_nla(mh.obj, "main", f_start, f_end)

        # Sparkles: float, twinkle and spin one full turn (linear spin loops cleanly).
        for sp in self.sparkles:
            begin_clip_action(sp.obj, "main")
            for i in range(9):
                frac = i / 8.0
                frame = f_start + round(frac * dur)
                ang = frac * 2.0 * math.pi
                sp.obj.location = sp.base_location + Vector((0.0, 0.0, 0.020 * math.sin(ang + sp.phase)))
                sp.obj.rotation_euler = Euler((0.0, 0.0, ang), "XYZ")
                sp.obj.keyframe_insert("location", frame=frame)
                sp.obj.keyframe_insert("rotation_euler", frame=frame)
                tw = sp.base_scale * (0.80 + 0.36 * math.sin(ang * 2.0 + sp.phase))
                self._key_scale(sp.obj, frame, tw)
            set_action_interpolation(sp.obj, "BEZIER")
            set_action_interpolation(sp.obj, "LINEAR", data_path_filter="rotation_euler", index_filter=2)
            push_active_action_to_nla(sp.obj, "main", f_start, f_end)
            sp.obj.rotation_euler = Euler((0.0, 0.0, 0.0), "XYZ")

    # ------------------------------------------------------------------ exit (frames 1-31)

    def _animate_exit(self) -> None:
        f_start, f_end = 1, 31

        begin_clip_action(self.root, "exit")
        for frame, loc, rot, scl in [
            (1, (0.0, 0.0, 0.00), (0.0, 0.0, 0.00), 1.00),
            (8, (0.0, 0.0, -0.03), (0.0, 0.0, 0.18), 1.14),
            (20, (0.0, 0.0, 0.20), (0.0, 0.0, 0.85), 0.55),
            (31, (0.0, 0.0, 0.42), (0.0, 0.0, 1.45), TINY),
        ]:
            self.root.location, self.root.rotation_euler = Vector(loc), Euler(rot, "XYZ")
            self.root.keyframe_insert("location", frame=frame)
            self.root.keyframe_insert("rotation_euler", frame=frame)
            self._key_scale(self.root, frame, scl)
        set_action_interpolation(self.root, "BEZIER")
        push_active_action_to_nla(self.root, "exit", f_start, f_end)

        # One last big beat as it leaves.
        begin_clip_action(self.hero_heart, "exit")
        for frame, sx, sy, sz in [(1, 1.0, 1.0, 1.0), (6, 1.14, 1.20, 1.11), (10, 0.98, 0.97, 0.99), (22, 0.85, 0.85, 0.85), (31, TINY, TINY, TINY)]:
            self._key_scale(self.hero_heart, frame, sx, sy, sz)
        set_action_interpolation(self.hero_heart, "BEZIER")
        push_active_action_to_nla(self.hero_heart, "exit", f_start, f_end)

        for idx, ring in enumerate(self.pulse_rings):
            begin_clip_action(ring, "exit")
            d = idx * 4
            for frame, sc in [(1, TINY), (3 + d, TINY), (6 + d, 1.05), (18 + d, 1.55), (22 + d, TINY), (31, TINY)]:
                self._key_scale(ring, frame, sc)
            set_action_interpolation(ring, "BEZIER")
            push_active_action_to_nla(ring, "exit", f_start, f_end)

        for mh in self.mini_hearts:
            begin_clip_action(mh.obj, "exit")
            start = mh.loop_location()
            for frame, loc, sc in [
                (1, start, 1.0),
                (10, start + Vector((0, 0, 0.08)), 1.2),
                (26, start + Vector((0, 0, 0.24)), TINY),
                (31, start + Vector((0, 0, 0.26)), TINY),
            ]:
                mh.obj.location = loc
                mh.obj.keyframe_insert("location", frame=frame)
                self._key_scale(mh.obj, frame, sc)
            set_action_interpolation(mh.obj, "BEZIER")
            push_active_action_to_nla(mh.obj, "exit", f_start, f_end)

        for sp in self.sparkles:
            begin_clip_action(sp.obj, "exit")
            start, start_sc = sp.loop_location(), sp.loop_scale()
            for frame, loc, sc in [
                (1, start, start_sc),
                (10, start + Vector((0, 0, 0.06)), start_sc * 1.4),
                (26, start + Vector((0, 0, 0.20)), TINY),
                (31, start + Vector((0, 0, 0.22)), TINY),
            ]:
                sp.obj.location = loc
                sp.obj.keyframe_insert("location", frame=frame)
                self._key_scale(sp.obj, frame, sc)
            set_action_interpolation(sp.obj, "BEZIER")
            push_active_action_to_nla(sp.obj, "exit", f_start, f_end)

    def build_animations(self) -> None:
        self._animate_entry()
        self._animate_main()
        self._animate_exit()

    def preview_shots(self):
        # (filename, clip, frame, camera location, camera target)
        return [
            ("preview_entry.png", "entry", 14, (0.0, -1.78, 0.14), (0.0, 0.0, 0.02)),
            ("preview_main.png", "main", 5, (0.0, -1.78, 0.14), (0.0, 0.0, 0.02)),
            ("preview_closeup.png", "main", 35, (0.0, -1.16, 0.12), (0.0, 0.0, 0.02)),
        ]
