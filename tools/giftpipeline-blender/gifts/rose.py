"""Sprint 1 Gift: Velvet Rose (Common) for Relay — High-Polish Production Edition."""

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


@dataclass
class PetalRecord:
    obj: bpy.types.Object
    whorl_index: int
    azimuth: float
    closed_tilt: float
    open_tilt: float
    phase: float


@dataclass
class SparkleRecord:
    obj: bpy.types.Object
    base_location: Vector
    base_scale: float
    phase: float


class RoseGiftGenerator(BaseGiftGenerator):
    """Generates an animated, Android-optimized 3D Velvet Rose."""

    gift_id = "rose"
    tier = "common"

    def __init__(self, output_dir, config) -> None:
        super().__init__(output_dir, config)
        self.root: bpy.types.Object | None = None
        self.bloom_head: bpy.types.Object | None = None
        self.petals: List[PetalRecord] = []
        self.sparkles: List[SparkleRecord] = []
        self.leaves: List[Tuple[bpy.types.Object, Euler]] = []

    # ------------------------------------------------------------------
    # 1. Procedural Botanical PBR Textures & Materials
    # ------------------------------------------------------------------
    def _generate_petal_textures(self) -> Tuple[bpy.types.Image, bpy.types.Image]:
        size = 512
        y, x = np.mgrid[0:size, 0:size].astype(np.float32)
        u = (x / (size - 1)) * 2.0 - 1.0  # -1..1 across width
        v = y / (size - 1)                # 0=base .. 1=upper rim

        # Organic radial petal veining
        angle = np.arctan2(u * 0.85, v + 0.16)
        veins = 0.5 + 0.5 * np.sin(angle * 36.0 + np.sin(v * 8.0) * 1.1)
        fine_veins = 0.5 + 0.5 * np.sin(angle * 84.0 - v * 5.0)
        vein_mask = (0.65 * veins + 0.35 * fine_veins) * np.clip(v * 1.8, 0.0, 1.0)

        # Lush sRGB crimson-velvet palette: deep burgundy heart -> royal ruby -> vibrant rose-crimson lip
        base_col = np.array([0.26, 0.020, 0.040], dtype=np.float32)
        mid_col = np.array([0.74, 0.048, 0.095], dtype=np.float32)
        tip_col = np.array([0.93, 0.140, 0.220], dtype=np.float32)

        t1 = np.clip(v / 0.52, 0.0, 1.0)[..., None]
        t2 = np.clip((v - 0.45) / 0.55, 0.0, 1.0)[..., None]
        rgb = base_col * (1.0 - t1) + mid_col * t1
        rgb = rgb * (1.0 - t2) + tip_col * t2

        # Soft velvety lip glow + delicate vein contrast + warm edge richness
        lip_glow = (np.clip((v - 0.72) / 0.28, 0.0, 1.0) ** 1.5)[..., None]
        rgb = rgb + lip_glow * np.array([0.09, 0.04, 0.055], dtype=np.float32)
        rgb = rgb * (0.91 + 0.11 * vein_mask[..., None])
        edge_depth = 1.0 - 0.15 * (u ** 4)
        rgb = np.clip(rgb * edge_depth[..., None], 0.0, 1.0)

        albedo_rgba = np.ones((size, size, 4), dtype=np.float32)
        albedo_rgba[..., :3] = rgb
        albedo_img = create_packed_image(
            "rose_petal_albedo", albedo_rgba, self.output_dir, colorspace="sRGB"
        )

        # True velvet roughness map (256x256): soft matte heart (0.76) -> silky outer rim (0.58)
        r_size = 256
        ry, rx = np.mgrid[0:r_size, 0:r_size].astype(np.float32)
        ru = (rx / (r_size - 1)) * 2.0 - 1.0
        rv = ry / (r_size - 1)
        r_angle = np.arctan2(ru * 0.85, rv + 0.16)
        r_veins = 0.5 + 0.5 * np.sin(r_angle * 36.0)
        rough_val = 0.76 - 0.16 * (rv ** 1.4) + 0.04 * r_veins
        rough_val = np.clip(rough_val, 0.56, 0.82)

        rough_rgba = np.ones((r_size, r_size, 4), dtype=np.float32)
        rough_rgba[..., 0] = rough_val
        rough_rgba[..., 1] = rough_val
        rough_rgba[..., 2] = rough_val
        rough_img = create_packed_image(
            "rose_petal_roughness", rough_rgba, self.output_dir, colorspace="Non-Color"
        )

        return albedo_img, rough_img

    def _generate_foliage_texture(self) -> bpy.types.Image:
        size = 512
        y, x = np.mgrid[0:size, 0:size].astype(np.float32)
        u = (x / (size - 1)) * 2.0 - 1.0
        v = y / (size - 1)

        midrib = np.exp(-((u / 0.042) ** 2)) * (1.0 - 0.30 * v)
        chevron = np.abs(u) * 1.45 - v * 1.15
        lateral = np.exp(-(((np.sin(chevron * 24.0)) / 0.28) ** 2)) * np.exp(-((u / 0.88) ** 2))
        veins = np.clip(midrib * 0.85 + lateral * 0.32, 0.0, 1.0)

        deep_green = np.array([0.085, 0.275, 0.105], dtype=np.float32)
        fresh_green = np.array([0.165, 0.435, 0.155], dtype=np.float32)
        vein_green = np.array([0.320, 0.580, 0.220], dtype=np.float32)
        crimson_edge = np.array([0.360, 0.115, 0.115], dtype=np.float32)

        t = np.clip(v * 0.80 + 0.20 * (1.0 - np.abs(u)), 0.0, 1.0)[..., None]
        rgb = deep_green * (1.0 - t) + fresh_green * t
        rgb = rgb * (1.0 - 0.52 * veins[..., None]) + vein_green * (0.52 * veins[..., None])

        margin = np.clip((np.abs(u) - 0.80) / 0.20, 0.0, 1.0)[..., None]
        rgb = rgb * (1.0 - 0.35 * margin) + crimson_edge * (0.35 * margin)

        rgba = np.ones((size, size, 4), dtype=np.float32)
        rgba[..., :3] = np.clip(rgb, 0.0, 1.0)
        return create_packed_image(
            "rose_foliage_albedo", rgba, self.output_dir, colorspace="sRGB"
        )

    def build_materials(self) -> Dict[str, bpy.types.Material]:
        petal_albedo, petal_rough = self._generate_petal_textures()
        foliage_albedo = self._generate_foliage_texture()

        return {
            "petal": create_pbr_material(
                name="Mat_RosePetal",
                base_color=(0.82, 0.07, 0.13, 1.0),
                metallic=0.0,
                roughness=0.68,
                double_sided=True,
                albedo_image=petal_albedo,
                roughness_image=petal_rough,
                coat_weight=0.0,
            ),
            "foliage": create_pbr_material(
                name="Mat_RoseFoliage",
                base_color=(0.14, 0.38, 0.14, 1.0),
                metallic=0.0,
                roughness=0.40,
                double_sided=True,
                albedo_image=foliage_albedo,
                coat_weight=0.14,
                coat_roughness=0.28,
            ),
            "stem": create_pbr_material(
                name="Mat_RoseStem",
                base_color=(0.11, 0.31, 0.11, 1.0),
                metallic=0.0,
                roughness=0.46,
                double_sided=False,
            ),
            "dewdrop": create_pbr_material(
                name="Mat_Dewdrop",
                base_color=(0.90, 0.96, 1.0, 1.0),
                metallic=0.25,
                roughness=0.05,
                coat_weight=1.0,
                coat_roughness=0.02,
            ),
            "sparkle": create_pbr_material(
                name="Mat_GoldSparkle",
                base_color=(1.0, 0.85, 0.40, 1.0),
                metallic=0.90,
                roughness=0.16,
                emission_color=(1.0, 0.78, 0.28, 1.0),
                emission_strength=2.4,
            ),
        }

    # ------------------------------------------------------------------
    # 2. Procedural Botanical Geometry
    # ------------------------------------------------------------------
    @staticmethod
    def _stem_center(t: float) -> Vector:
        x = 0.020 * math.sin(t * math.pi) * math.cos(t * math.pi * 0.65)
        y = -0.010 * math.sin(t * math.pi)
        z = -0.38 + 0.54 * t
        return Vector((x, y, z))

    def _create_mesh_object(
        self,
        name: str,
        bm: bmesh.types.BMesh,
        material: bpy.types.Material,
        parent: bpy.types.Object,
    ) -> bpy.types.Object:
        bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
        mesh = bpy.data.meshes.new(name)
        bm.to_mesh(mesh)
        bm.free()
        set_smooth_shading(mesh)

        obj = bpy.data.objects.new(name, mesh)
        bpy.context.scene.collection.objects.link(obj)
        obj.data.materials.append(material)
        obj.parent = parent
        return obj

    def _build_stem_and_thorns(self, material: bpy.types.Material) -> bpy.types.Object:
        bm = bmesh.new()
        uv_layer = bm.loops.layers.uv.verify()

        rings = 18
        sides = 10
        ring_verts: List[List[bmesh.types.BMVert]] = []

        for i in range(rings + 1):
            t = i / rings
            center = self._stem_center(t)
            dt = 0.01
            p_prev = self._stem_center(max(0.0, t - dt))
            p_next = self._stem_center(min(1.0, t + dt))
            tangent = (p_next - p_prev).normalized()
            ref = Vector((0.0, 1.0, 0.0))
            side = tangent.cross(ref).normalized()
            fwd = side.cross(tangent).normalized()

            radius = 0.0132 - 0.0022 * t
            if t > 0.86:
                swell = (t - 0.86) / 0.14
                radius += 0.014 * (swell ** 1.65)

            ring: List[bmesh.types.BMVert] = []
            for j in range(sides):
                ang = (2.0 * math.pi * j) / sides
                offset = (side * math.cos(ang) + fwd * math.sin(ang)) * radius
                ring.append(bm.verts.new(center + offset))
            ring_verts.append(ring)

        for i in range(rings):
            v0, v1 = i / rings, (i + 1) / rings
            for j in range(sides):
                jn = (j + 1) % sides
                u0, u1 = j / sides, (j + 1) / sides
                face = bm.faces.new(
                    (ring_verts[i][j], ring_verts[i][jn], ring_verts[i + 1][jn], ring_verts[i + 1][j])
                )
                for loop, uv in zip(face.loops, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]):
                    loop[uv_layer].uv = uv

        bm.faces.new(list(reversed(ring_verts[0])))

        # 4 curved rose thorns along the stem
        for t_pos, azim in [(0.19, 0.45), (0.39, 2.55), (0.58, 4.40), (0.76, 1.15)]:
            base = self._stem_center(t_pos)
            out_dir = Vector((math.cos(azim), math.sin(azim), 0.0)).normalized()
            side_dir = Vector((-math.sin(azim), math.cos(azim), 0.0)).normalized()
            up_dir = Vector((0.0, 0.0, 1.0))

            b_center = base + out_dir * 0.0102
            base_ring = [
                bm.verts.new(b_center + up_dir * 0.0105),
                bm.verts.new(b_center + side_dir * 0.0042),
                bm.verts.new(b_center - up_dir * 0.0105),
                bm.verts.new(b_center - side_dir * 0.0042),
            ]
            mid_center = b_center + out_dir * 0.013 - up_dir * 0.003
            mid_ring = [
                bm.verts.new(mid_center + up_dir * 0.0042),
                bm.verts.new(mid_center + side_dir * 0.0020),
                bm.verts.new(mid_center - up_dir * 0.0042),
                bm.verts.new(mid_center - side_dir * 0.0020),
            ]
            tip = bm.verts.new(b_center + out_dir * 0.026 - up_dir * 0.011)

            for k in range(4):
                kn = (k + 1) % 4
                bm.faces.new((base_ring[k], base_ring[kn], mid_ring[kn], mid_ring[k]))
                bm.faces.new((mid_ring[k], mid_ring[kn], tip))

        # Swollen bulbous calyx receptacle cradling the bloom
        calyx_steps = 6
        calyx_rings: List[List[bmesh.types.BMVert]] = []
        for i in range(calyx_steps + 1):
            s = i / calyx_steps
            z = 0.155 + 0.044 * s
            rad = 0.019 + 0.028 * math.sin(s * math.pi * 0.80)
            c_ring = [
                bm.verts.new(Vector((rad * math.cos(2 * math.pi * j / sides),
                                     rad * math.sin(2 * math.pi * j / sides), z)))
                for j in range(sides)
            ]
            calyx_rings.append(c_ring)

        for i in range(calyx_steps):
            for j in range(sides):
                jn = (j + 1) % sides
                bm.faces.new(
                    (calyx_rings[i][j], calyx_rings[i][jn], calyx_rings[i + 1][jn], calyx_rings[i + 1][j])
                )

        return self._create_mesh_object("Rose_Stem", bm, material, self.root)

    def _build_sepals(self, material: bpy.types.Material) -> bpy.types.Object:
        bm = bmesh.new()
        uv_layer = bm.loops.layers.uv.verify()

        u_segs = 4
        v_segs = 7

        for idx in range(5):
            azim = idx * (2.0 * math.pi / 5.0) + 0.25
            rot_z = Euler((0.0, 0.0, azim), "XYZ")
            grid: List[List[bmesh.types.BMVert]] = []

            for iv in range(v_segs + 1):
                v = iv / v_segs
                row: List[bmesh.types.BMVert] = []
                half_w = 0.025 * ((1.0 - v) ** 1.05) * (0.50 + 0.50 * math.sin(min(1.0, v * 2.4) * math.pi * 0.5))
                rad = 0.040 + 0.088 * (v ** 1.05) + 0.016 * (v ** 2.4)
                z = 0.176 + 0.056 * math.sin(v * math.pi * 0.65) - 0.058 * (v ** 2.1)

                for iu in range(u_segs + 1):
                    u = (iu / u_segs) * 2.0 - 1.0
                    local_x = u * half_w
                    local_y = rad - 0.008 * (1.0 - u * u) * math.sin(v * math.pi)
                    pt = Vector((local_x, local_y, z))
                    pt.rotate(rot_z)
                    row.append(bm.verts.new(pt))
                grid.append(row)

            for iv in range(v_segs):
                v0, v1 = iv / v_segs, (iv + 1) / v_segs
                for iu in range(u_segs):
                    u0, u1 = iu / u_segs, (iu + 1) / u_segs
                    face = bm.faces.new(
                        (grid[iv][iu], grid[iv][iu + 1], grid[iv + 1][iu + 1], grid[iv + 1][iu])
                    )
                    for loop, uv in zip(face.loops, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]):
                        loop[uv_layer].uv = uv

        return self._create_mesh_object("Rose_Sepals", bm, material, self.root)

    def _add_leaflet_to_bmesh(
        self,
        bm: bmesh.types.BMesh,
        uv_layer,
        origin: Vector,
        direction_euler: Euler,
        length: float,
        width: float,
    ) -> None:
        u_segs = 6
        v_segs = 8
        grid: List[List[bmesh.types.BMVert]] = []

        for iv in range(v_segs + 1):
            v = iv / v_segs
            base_shape = math.sin(v * math.pi) ** 0.72
            serration = 1.0 + 0.05 * math.sin(v * math.pi * 10.0) * math.sin(v * math.pi)
            half_w = (width * 0.5) * base_shape * serration

            y_pos = length * v
            z_arch = 0.018 * math.sin(v * math.pi) - 0.018 * (v ** 2.1)

            row: List[bmesh.types.BMVert] = []
            for iu in range(u_segs + 1):
                u = (iu / u_segs) * 2.0 - 1.0
                z_fold = 0.0095 * abs(u) * math.sin(v * math.pi)
                pt = Vector((u * half_w, y_pos, z_arch + z_fold))
                pt.rotate(direction_euler)
                row.append(bm.verts.new(origin + pt))
            grid.append(row)

        for iv in range(v_segs):
            v0, v1 = iv / v_segs, (iv + 1) / v_segs
            for iu in range(u_segs):
                u0, u1 = iu / u_segs, (iu + 1) / u_segs
                face = bm.faces.new(
                    (grid[iv][iu], grid[iv][iu + 1], grid[iv + 1][iu + 1], grid[iv + 1][iu])
                )
                for loop, uv in zip(face.loops, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]):
                    loop[uv_layer].uv = uv

    def _build_compound_leaf(
        self,
        name: str,
        stem_t: float,
        azimuth: float,
        scale: float,
        foliage_mat: bpy.types.Material,
    ) -> bpy.types.Object:
        bm = bmesh.new()
        uv_layer = bm.loops.layers.uv.verify()

        petiole_len = 0.068 * scale
        p_sides = 6
        p_rings = []
        for s in (0.0, 0.5, 1.0):
            r = (0.0040 - 0.0014 * s) * scale
            z = 0.004 * s * scale
            y = petiole_len * s
            ring = [
                bm.verts.new(Vector((r * math.cos(2 * math.pi * k / p_sides), y, z + r * math.sin(2 * math.pi * k / p_sides))))
                for k in range(p_sides)
            ]
            p_rings.append(ring)
        for i in range(2):
            for k in range(p_sides):
                kn = (k + 1) % p_sides
                bm.faces.new((p_rings[i][k], p_rings[i][kn], p_rings[i + 1][kn], p_rings[i + 1][k]))

        self._add_leaflet_to_bmesh(
            bm,
            uv_layer,
            origin=Vector((0.0, petiole_len * 0.92, 0.004 * scale)),
            direction_euler=Euler((-0.05, 0.0, 0.0), "XYZ"),
            length=0.152 * scale,
            width=0.098 * scale,
        )
        for sign in (-1.0, 1.0):
            self._add_leaflet_to_bmesh(
                bm,
                uv_layer,
                origin=Vector((sign * 0.004 * scale, petiole_len * 0.52, 0.002 * scale)),
                direction_euler=Euler((-0.04, sign * 0.14, sign * 1.04), "XYZ"),
                length=0.112 * scale,
                width=0.074 * scale,
            )

        obj = self._create_mesh_object(name, bm, foliage_mat, self.root)
        obj.location = self._stem_center(stem_t)
        base_rot = Euler((0.08, 0.0, azimuth), "XYZ")
        obj.rotation_euler = base_rot.copy()
        self.leaves.append((obj, base_rot))
        return obj

    def _build_petal(
        self,
        name: str,
        whorl_index: int,
        azimuth: float,
        radius_offset: float,
        z_offset: float,
        height: float,
        width: float,
        cup_depth: float,
        curl_out: float,
        closed_tilt: float,
        open_tilt: float,
        phase: float,
        material: bpy.types.Material,
    ) -> PetalRecord:
        bm = bmesh.new()
        uv_layer = bm.loops.layers.uv.verify()

        # Higher 8x9 organic resolution for velvety curved silhouettes
        u_segs = 8
        v_segs = 9
        grid: List[List[bmesh.types.BMVert]] = []

        for iv in range(v_segs + 1):
            v = iv / v_segs
            width_profile = 0.24 + 0.76 * (math.sin(min(1.0, v * 1.05) * math.pi * 0.80) ** 0.68)
            if v > 0.84:
                width_profile *= 1.0 - 0.22 * ((v - 0.84) / 0.16) ** 1.5
            half_w = (width * 0.5) * width_profile

            row: List[bmesh.types.BMVert] = []
            for iu in range(u_segs + 1):
                u = (iu / u_segs) * 2.0 - 1.0
                lip_notch = -0.008 * height * math.exp(-((u / 0.28) ** 2)) * (v ** 3.2)
                top_arch = 0.055 * height * (1.0 - u * u) * (v ** 1.8)

                # Smooth classic hybrid-tea outward lip curl concentrated near the upper edge
                curl_t = max(0.0, (v - 0.58) / 0.42)
                corner_curl = 0.85 + 0.45 * (u * u)
                y_curl = curl_out * (curl_t ** 2.1) * corner_curl
                z_curl_drop = -0.35 * y_curl

                # Deep romantic bowl-cupping around the flower axis
                y_cup = -cup_depth * (u * u) * math.sin(v * math.pi * 0.90)
                y_belly = 0.016 * math.sin(v * math.pi) * (1.0 - 0.45 * u * u)

                px = u * half_w
                py = y_cup + y_belly + y_curl
                pz = height * v + top_arch + lip_notch + z_curl_drop

                row.append(bm.verts.new(Vector((px, py, pz))))
            grid.append(row)

        for iv in range(v_segs):
            v0, v1 = iv / v_segs, (iv + 1) / v_segs
            for iu in range(u_segs):
                u0, u1 = iu / u_segs, (iu + 1) / u_segs
                face = bm.faces.new(
                    (grid[iv][iu], grid[iv][iu + 1], grid[iv + 1][iu + 1], grid[iv + 1][iu])
                )
                for loop, uv in zip(face.loops, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]):
                    loop[uv_layer].uv = uv

        obj = self._create_mesh_object(name, bm, material, self.bloom_head)
        obj.location = Vector(
            (-math.sin(azimuth) * radius_offset, math.cos(azimuth) * radius_offset, z_offset)
        )
        obj.rotation_mode = "XYZ"
        obj.rotation_euler = Euler((-open_tilt, 0.0, azimuth), "XYZ")

        record = PetalRecord(
            obj=obj,
            whorl_index=whorl_index,
            azimuth=azimuth,
            closed_tilt=closed_tilt,
            open_tilt=open_tilt,
            phase=phase,
        )
        self.petals.append(record)
        return record

    def _build_dewdrop(
        self,
        name: str,
        parent: bpy.types.Object,
        local_pos: Vector,
        radius: float,
        material: bpy.types.Material,
    ) -> bpy.types.Object:
        bm = bmesh.new()
        bmesh.ops.create_uvsphere(bm, u_segments=10, v_segments=6, radius=radius)
        for v in bm.verts:
            v.co.y *= 0.62
        obj = self._create_mesh_object(name, bm, material, parent)
        obj.location = local_pos
        return obj

    def _build_sparkle(
        self,
        name: str,
        location: Vector,
        scale: float,
        phase: float,
        material: bpy.types.Material,
    ) -> SparkleRecord:
        """Create a crisp 3D 6-point starlight burst (3 orthogonal tapered spikes)."""
        bm = bmesh.new()

        def _add_spike(axis_vec: Vector, tip_len: float, mid_rad: float) -> None:
            if abs(axis_vec.z) < 0.9:
                side1 = axis_vec.cross(Vector((0.0, 0.0, 1.0))).normalized()
            else:
                side1 = Vector((1.0, 0.0, 0.0))
            side2 = axis_vec.cross(side1).normalized()
            v_pos = bm.verts.new(axis_vec * tip_len)
            v_neg = bm.verts.new(-axis_vec * tip_len)
            ring = [
                bm.verts.new(side1 * mid_rad),
                bm.verts.new(side2 * mid_rad),
                bm.verts.new(-side1 * mid_rad),
                bm.verts.new(-side2 * mid_rad),
            ]
            for i in range(4):
                inext = (i + 1) % 4
                bm.faces.new((ring[i], ring[inext], v_pos))
                bm.faces.new((ring[inext], ring[i], v_neg))

        _add_spike(Vector((0.0, 0.0, 1.0)), 1.00, 0.18)
        _add_spike(Vector((1.0, 0.0, 0.0)), 0.72, 0.15)
        _add_spike(Vector((0.0, 1.0, 0.0)), 0.72, 0.15)

        obj = self._create_mesh_object(name, bm, material, self.root)
        obj.location = location.copy()
        obj.scale = Vector((scale, scale, scale))
        rec = SparkleRecord(obj=obj, base_location=location.copy(), base_scale=scale, phase=phase)
        self.sparkles.append(rec)
        return rec

    def build_geometry(self, materials: Dict[str, bpy.types.Material]) -> bpy.types.Object:
        self.root = bpy.data.objects.new("RoseRoot", None)
        self.root.empty_display_type = "PLAIN_AXES"
        self.root.empty_display_size = 0.1
        bpy.context.scene.collection.objects.link(self.root)

        self._build_stem_and_thorns(materials["stem"])
        self._build_sepals(materials["foliage"])

        leaf_low = self._build_compound_leaf("Rose_Leaf_Lower", 0.34, azimuth=0.55, scale=1.06, foliage_mat=materials["foliage"])
        leaf_high = self._build_compound_leaf("Rose_Leaf_Upper", 0.56, azimuth=-2.25, scale=0.92, foliage_mat=materials["foliage"])

        self.bloom_head = bpy.data.objects.new("Rose_BloomHead", None)
        self.bloom_head.location = Vector((0.0, 0.0, 0.188))
        bpy.context.scene.collection.objects.link(self.bloom_head)
        self.bloom_head.parent = self.root

        # 5 botanical whorls (26 petals) forming a tall, iconic high-centered rosebud crown
        golden_angle = math.radians(137.508)
        whorl_specs = [
            # (count, rad, z_off, height, width, cup, curl, closed_tilt, open_tilt)
            (4, 0.009,  0.022, 0.155, 0.088, 0.030, 0.004, -0.05, 0.08),
            (5, 0.017,  0.016, 0.175, 0.118, 0.038, 0.012,  0.02, 0.24),
            (5, 0.026,  0.009, 0.192, 0.145, 0.044, 0.024,  0.07, 0.44),
            (6, 0.035,  0.002, 0.202, 0.168, 0.046, 0.038,  0.12, 0.64),
            (6, 0.043, -0.005, 0.208, 0.184, 0.042, 0.054,  0.17, 0.84),
        ]

        petal_idx = 0
        outer_petals: List[PetalRecord] = []
        for w_idx, (count, rad, z_off, h, w, cup, curl, c_tilt, o_tilt) in enumerate(whorl_specs):
            for k in range(count):
                azim = petal_idx * golden_angle
                jitter = 1.0 + 0.035 * math.sin(petal_idx * 2.3)
                rec = self._build_petal(
                    name=f"Rose_Petal_W{w_idx}_{k}",
                    whorl_index=w_idx,
                    azimuth=azim,
                    radius_offset=rad,
                    z_offset=z_off + 0.0015 * (k % 2),
                    height=h * jitter,
                    width=w * jitter,
                    cup_depth=cup,
                    curl_out=curl,
                    closed_tilt=c_tilt,
                    open_tilt=o_tilt + 0.025 * math.sin(petal_idx * 1.7),
                    phase=petal_idx * 0.55,
                    material=materials["petal"],
                )
                if w_idx == 4:
                    outer_petals.append(rec)
                petal_idx += 1

        # 5 delicate glossy dewdrops resting naturally on outer petals & upper leaflets
        for i, p_rec in enumerate(outer_petals[:3]):
            self._build_dewdrop(
                name=f"Rose_Dewdrop_Petal_{i}",
                parent=p_rec.obj,
                local_pos=Vector((0.022 * (1 if i % 2 == 0 else -1), 0.015, 0.128)),
                radius=0.0046,
                material=materials["dewdrop"],
            )
        self._build_dewdrop(
            name="Rose_Dewdrop_Leaf_0",
            parent=leaf_high,
            local_pos=Vector((0.006, 0.122, 0.014)),
            radius=0.0045,
            material=materials["dewdrop"],
        )
        self._build_dewdrop(
            name="Rose_Dewdrop_Leaf_1",
            parent=leaf_low,
            local_pos=Vector((-0.010, 0.140, 0.015)),
            radius=0.0048,
            material=materials["dewdrop"],
        )

        # 6 orbiting golden 3D starlight bursts framing the bloom
        sparkle_coords = [
            (0.22,  0.06, 0.37, 0.024),
            (-0.23, -0.07, 0.31, 0.020),
            (0.12, -0.22, 0.22, 0.018),
            (-0.15,  0.20, 0.42, 0.022),
            (0.18,  0.14, 0.11, 0.017),
            (-0.19, -0.15, 0.45, 0.016),
        ]
        for idx, (sx, sy, sz, sc) in enumerate(sparkle_coords):
            self._build_sparkle(
                name=f"Rose_Sparkle_{idx}",
                location=Vector((sx, sy, sz)),
                scale=sc,
                phase=idx * (math.pi / 3.0),
                material=materials["sparkle"],
            )

        return self.root

    # ------------------------------------------------------------------
    # 3. Separate NLA Animations: entry, main, exit
    # ------------------------------------------------------------------
    def _animate_entry(self) -> None:
        f_start, f_end = 1, 37

        begin_clip_action(self.root, "entry")
        root_keys = [
            (1,  (0.0, 0.0, -0.34), (0.06, 0.0, -math.pi),      (0.001, 0.001, 0.001)),
            (14, (0.0, 0.0, -0.05), (0.09, 0.0, -math.pi * 0.4), (0.88, 0.88, 0.88)),
            (27, (0.0, 0.0,  0.03), (0.07, 0.0,  0.08),          (1.05, 1.05, 1.05)),
            (37, (0.0, 0.0,  0.00), (0.08, 0.0,  0.00),          (1.00, 1.00, 1.00)),
        ]
        for frame, loc, rot, scl in root_keys:
            self.root.location = Vector(loc)
            self.root.rotation_euler = Euler(rot, "XYZ")
            self.root.scale = Vector(scl)
            self.root.keyframe_insert("location", frame=frame)
            self.root.keyframe_insert("rotation_euler", frame=frame)
            self.root.keyframe_insert("scale", frame=frame)
        set_action_interpolation(self.root, "BEZIER")
        push_active_action_to_nla(self.root, "entry", f_start, f_end)

        for p in self.petals:
            begin_clip_action(p.obj, "entry")
            delay = (4 - p.whorl_index) * 2
            unfold_start = 8 + delay
            unfold_peak = min(33, unfold_start + 17)

            keys = [
                (1,            p.closed_tilt),
                (unfold_start, p.closed_tilt),
                (unfold_peak,  p.open_tilt * 1.06),
                (f_end,        p.open_tilt),
            ]
            for frame, tilt in keys:
                p.obj.rotation_euler = Euler((-tilt, 0.0, p.azimuth), "XYZ")
                p.obj.keyframe_insert("rotation_euler", frame=frame)
            set_action_interpolation(p.obj, "BEZIER")
            push_active_action_to_nla(p.obj, "entry", f_start, f_end)

        for idx, sp in enumerate(self.sparkles):
            begin_clip_action(sp.obj, "entry")
            pop_start = 15 + idx * 2
            pop_peak = min(34, pop_start + 9)
            keys = [
                (1,         0.001, -0.05),
                (pop_start, 0.001, -0.04),
                (pop_peak,  sp.base_scale * 1.25, 0.015),
                (f_end,     sp.base_scale, 0.0),
            ]
            for frame, s_val, z_off in keys:
                sp.obj.location = sp.base_location + Vector((0.0, 0.0, z_off))
                sp.obj.scale = Vector((s_val, s_val, s_val))
                sp.obj.keyframe_insert("location", frame=frame)
                sp.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(sp.obj, "BEZIER")
            push_active_action_to_nla(sp.obj, "entry", f_start, f_end)

    def _animate_main(self) -> None:
        f_start, f_end = 1, 91
        duration = f_end - f_start

        begin_clip_action(self.root, "main")
        sample_steps = 12
        for i in range(sample_steps + 1):
            frac = i / sample_steps
            frame = f_start + round(frac * duration)
            theta = frac * 2.0 * math.pi

            z_float = 0.030 * math.sin(theta)
            pitch = 0.08 + 0.040 * math.sin(theta)
            roll = 0.040 * math.sin(theta * 2.0)
            yaw = theta

            self.root.location = Vector((0.0, 0.0, z_float))
            self.root.rotation_euler = Euler((pitch, roll, yaw), "XYZ")
            self.root.scale = Vector((1.0, 1.0, 1.0))
            self.root.keyframe_insert("location", frame=frame)
            self.root.keyframe_insert("rotation_euler", frame=frame)
            self.root.keyframe_insert("scale", frame=frame)

        set_action_interpolation(self.root, "BEZIER")
        set_action_interpolation(self.root, "LINEAR", data_path_filter="rotation_euler", index_filter=2)
        push_active_action_to_nla(self.root, "main", f_start, f_end)

        for p in self.petals:
            begin_clip_action(p.obj, "main")
            amp = 0.026 + 0.008 * p.whorl_index
            for i in range(7):
                frac = i / 6.0
                frame = f_start + round(frac * duration)
                tilt = p.open_tilt + amp * math.sin(2.0 * math.pi * frac + p.phase)
                if i in (0, 6):
                    tilt = p.open_tilt + amp * math.sin(p.phase)
                p.obj.rotation_euler = Euler((-tilt, 0.0, p.azimuth), "XYZ")
                p.obj.keyframe_insert("rotation_euler", frame=frame)
            set_action_interpolation(p.obj, "BEZIER")
            push_active_action_to_nla(p.obj, "main", f_start, f_end)

        for sp in self.sparkles:
            begin_clip_action(sp.obj, "main")
            for i in range(9):
                frac = i / 8.0
                frame = f_start + round(frac * duration)
                ang = 2.0 * math.pi * frac
                bob = 0.024 * math.sin(ang + sp.phase)
                twinkle = sp.base_scale * (0.85 + 0.30 * math.sin(ang * 2.0 + sp.phase))
                if i in (0, 8):
                    bob = 0.024 * math.sin(sp.phase)
                    twinkle = sp.base_scale * (0.85 + 0.30 * math.sin(sp.phase))
                sp.obj.location = sp.base_location + Vector((0.0, 0.0, bob))
                sp.obj.rotation_euler = Euler((0.0, 0.0, ang), "XYZ")
                sp.obj.scale = Vector((twinkle, twinkle, twinkle))
                sp.obj.keyframe_insert("location", frame=frame)
                sp.obj.keyframe_insert("rotation_euler", frame=frame)
                sp.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(sp.obj, "BEZIER")
            set_action_interpolation(sp.obj, "LINEAR", data_path_filter="rotation_euler", index_filter=2)
            push_active_action_to_nla(sp.obj, "main", f_start, f_end)

    def _animate_exit(self) -> None:
        f_start, f_end = 1, 31

        begin_clip_action(self.root, "exit")
        root_keys = [
            (1,  (0.0, 0.0,  0.00), (0.08, 0.0, 0.0),           (1.00, 1.00, 1.00)),
            (8,  (0.0, 0.0, -0.03), (0.05, 0.0, 0.35),          (1.06, 1.06, 1.06)),
            (21, (0.0, 0.0,  0.22), (0.14, 0.0, math.pi * 0.9), (0.62, 0.62, 0.62)),
            (31, (0.0, 0.0,  0.46), (0.20, 0.0, math.pi * 1.5), (0.001, 0.001, 0.001)),
        ]
        for frame, loc, rot, scl in root_keys:
            self.root.location = Vector(loc)
            self.root.rotation_euler = Euler(rot, "XYZ")
            self.root.scale = Vector(scl)
            self.root.keyframe_insert("location", frame=frame)
            self.root.keyframe_insert("rotation_euler", frame=frame)
            self.root.keyframe_insert("scale", frame=frame)
        set_action_interpolation(self.root, "BEZIER")
        push_active_action_to_nla(self.root, "exit", f_start, f_end)

        for p in self.petals:
            begin_clip_action(p.obj, "exit")
            keys = [
                (1,  p.open_tilt),
                (10, p.open_tilt * 1.08),
                (31, p.closed_tilt + 0.12),
            ]
            for frame, tilt in keys:
                p.obj.rotation_euler = Euler((-tilt, 0.0, p.azimuth), "XYZ")
                p.obj.keyframe_insert("rotation_euler", frame=frame)
            set_action_interpolation(p.obj, "BEZIER")
            push_active_action_to_nla(p.obj, "exit", f_start, f_end)

        for sp in self.sparkles:
            begin_clip_action(sp.obj, "exit")
            radial = Vector((sp.base_location.x, sp.base_location.y, 0.0)).normalized()
            keys = [
                (1,  sp.base_location, sp.base_scale),
                (11, sp.base_location + radial * 0.07 + Vector((0.0, 0.0, 0.05)), sp.base_scale * 1.35),
                (26, sp.base_location + radial * 0.16 + Vector((0.0, 0.0, 0.14)), 0.001),
                (31, sp.base_location + radial * 0.18 + Vector((0.0, 0.0, 0.16)), 0.001),
            ]
            for frame, loc, s_val in keys:
                sp.obj.location = loc
                sp.obj.scale = Vector((s_val, s_val, s_val))
                sp.obj.keyframe_insert("location", frame=frame)
                sp.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(sp.obj, "BEZIER")
            push_active_action_to_nla(sp.obj, "exit", f_start, f_end)

    def build_animations(self) -> None:
        self._animate_entry()
        self._animate_main()
        self._animate_exit()

    def preview_shots(self):
        return [
            ("preview_entry.png", "entry", 18, (0.0, -1.28, 0.52), (0.0, 0.0, 0.08)),
            ("preview_main.png", "main", 12, (0.0, -1.28, 0.56), (0.0, 0.0, 0.08)),
            ("preview_closeup.png", "main", 22, (0.0, -0.68, 0.58), (0.0, 0.0, 0.25)),
        ]