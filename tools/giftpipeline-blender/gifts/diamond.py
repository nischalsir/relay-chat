"""Sprint 2 Gift: Big Radiant Diamond (Premium) for Relay."""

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
class ShardRecord:
    obj: bpy.types.Object
    orbit_radius: float
    orbit_angle: float
    base_z: float
    tilt_x: float
    tilt_y: float
    scale: float
    phase: float


@dataclass
class SparkleRecord:
    obj: bpy.types.Object
    base_location: Vector
    base_scale: float
    phase: float


class DiamondGiftGenerator(BaseGiftGenerator):
    """Generates a big, iconic, Android-optimized 3D Brilliant-Cut Diamond (Premium)."""

    gift_id = "diamond"
    tier = "premium"

    def __init__(self, output_dir, config) -> None:
        super().__init__(output_dir, config)
        self.root: bpy.types.Object | None = None
        self.hero_gem: bpy.types.Object | None = None
        self.halo_pivot: bpy.types.Object | None = None
        self.halo_ring: bpy.types.Object | None = None
        self.shards: List[ShardRecord] = []
        self.sparkles: List[SparkleRecord] = []

    # ------------------------------------------------------------------
    # 1. Procedural High-Contrast Prismatic Crystal & Platinum Textures
    # ------------------------------------------------------------------
    def _generate_diamond_textures(self) -> Tuple[bpy.types.Image, bpy.types.Image]:
        size = 512
        y, x = np.mgrid[0:size, 0:size].astype(np.float32)
        u = x / (size - 1)  # 0..1 facet azimuth / palette column
        v = y / (size - 1)  # 0=culet (deep sapphire) .. 1=table (dazzling ice white)

        # Crisp stepped prismatic bands so adjacent diamond facets read with bold luxury contrast
        ang = u * 2.0 * math.pi
        band8 = np.sign(np.sin(ang * 8.0)) * 0.5 + 0.5
        band16 = 0.5 + 0.5 * np.cos(ang * 16.0 + v * 5.0)
        fire_spark = np.clip(np.sin(ang * 8.0 + v * 11.0), 0.0, 1.0) ** 2

        # Rich luxury diamond tones: deep royal ice-blue culet -> vibrant glacial cyan -> crisp brilliant white crown
        deep_blue = np.array([0.14, 0.44, 0.94], dtype=np.float32)
        sky_cyan = np.array([0.46, 0.82, 1.00], dtype=np.float32)
        ice_white = np.array([0.94, 0.98, 1.00], dtype=np.float32)

        t1 = np.clip(v / 0.55, 0.0, 1.0)[..., None]
        t2 = np.clip((v - 0.50) / 0.50, 0.0, 1.0)[..., None]
        rgb = deep_blue * (1.0 - t1) + sky_cyan * t1
        rgb = rgb * (1.0 - t2) + ice_white * t2

        # Alternating light/shadow facet contrast (creates classic diamond internal refraction look)
        facet_contrast = 0.62 + 0.38 * (0.65 * band8 + 0.35 * band16)
        rgb = rgb * facet_contrast[..., None]

        # Subtle rainbow diamond fire (cyan-aqua + lavender glints on crown & upper pavilion)
        aqua_fire = np.array([0.14, 0.28, 0.30], dtype=np.float32)
        violet_fire = np.array([0.22, 0.10, 0.32], dtype=np.float32)
        rgb = rgb + (fire_spark * 0.45)[..., None] * aqua_fire
        rgb = rgb + (band16 * (1.0 - band8) * 0.28)[..., None] * violet_fire

        # Extra crisp bright gleam across the top table band (v > 0.86)
        table_gleam = np.clip((v - 0.86) / 0.14, 0.0, 1.0)[..., None]
        rgb = rgb * (1.0 - 0.65 * table_gleam) + ice_white * (0.65 * table_gleam)

        albedo_rgba = np.ones((size, size, 4), dtype=np.float32)
        albedo_rgba[..., :3] = np.clip(rgb, 0.0, 1.0)
        albedo_img = create_packed_image(
            "diamond_prism_albedo", albedo_rgba, self.output_dir, colorspace="sRGB"
        )

        # Ultra-glossy facet roughness map (256x256): 0.04..0.14
        r_size = 256
        ry, rx = np.mgrid[0:r_size, 0:r_size].astype(np.float32)
        ru = rx / (r_size - 1)
        rv = ry / (r_size - 1)
        r_pat = 0.5 + 0.5 * np.cos(ru * 16.0 * math.pi + rv * 6.0)
        rough_val = np.clip(0.04 + 0.07 * r_pat + 0.03 * (1.0 - rv), 0.04, 0.15)

        rough_rgba = np.ones((r_size, r_size, 4), dtype=np.float32)
        rough_rgba[..., 0] = rough_val
        rough_rgba[..., 1] = rough_val
        rough_rgba[..., 2] = rough_val
        rough_img = create_packed_image(
            "diamond_roughness", rough_rgba, self.output_dir, colorspace="Non-Color"
        )

        return albedo_img, rough_img

    def _generate_platinum_texture(self) -> bpy.types.Image:
        size = 256
        y, x = np.mgrid[0:size, 0:size].astype(np.float32)
        u = x / (size - 1)
        v = y / (size - 1)

        brush = 0.5 + 0.5 * np.sin(v * 80.0 + np.sin(u * 10.0 * math.pi) * 0.4)
        sheen = 0.5 + 0.5 * np.cos(u * 4.0 * math.pi)

        base_pt = np.array([0.82, 0.86, 0.94], dtype=np.float32)
        bright_pt = np.array([0.97, 0.98, 1.00], dtype=np.float32)
        t = np.clip(0.35 * brush + 0.65 * sheen, 0.0, 1.0)[..., None]
        rgb = np.clip(base_pt * (1.0 - t) + bright_pt * t, 0.0, 1.0)

        rgba = np.ones((size, size, 4), dtype=np.float32)
        rgba[..., :3] = rgb
        return create_packed_image(
            "platinum_ring_albedo", rgba, self.output_dir, colorspace="sRGB"
        )

    def build_materials(self) -> Dict[str, bpy.types.Material]:
        diamond_albedo, diamond_rough = self._generate_diamond_textures()
        platinum_albedo = self._generate_platinum_texture()

        return {
            "diamond": create_pbr_material(
                name="Mat_BrilliantDiamond",
                base_color=(0.76, 0.92, 1.0, 1.0),
                metallic=0.22,
                roughness=0.07,
                emission_color=(0.30, 0.68, 1.0, 1.0),
                emission_strength=0.16,
                double_sided=True,
                albedo_image=diamond_albedo,
                roughness_image=diamond_rough,
                coat_weight=1.0,
                coat_roughness=0.02,
            ),
            "platinum": create_pbr_material(
                name="Mat_PlatinumHalo",
                base_color=(0.90, 0.93, 0.98, 1.0),
                metallic=0.92,
                roughness=0.18,
                double_sided=False,
                albedo_image=platinum_albedo,
                coat_weight=0.35,
                coat_roughness=0.08,
            ),
            "shard": create_pbr_material(
                name="Mat_PrismShard",
                base_color=(0.68, 0.89, 1.0, 1.0),
                metallic=0.28,
                roughness=0.07,
                emission_color=(0.38, 0.78, 1.0, 1.0),
                emission_strength=0.32,
                double_sided=True,
                albedo_image=diamond_albedo,
                coat_weight=1.0,
                coat_roughness=0.02,
            ),
            "sparkle": create_pbr_material(
                name="Mat_IceSparkle",
                base_color=(0.96, 0.99, 1.0, 1.0),
                metallic=0.80,
                roughness=0.10,
                emission_color=(0.86, 0.96, 1.0, 1.0),
                emission_strength=2.6,
            ),
        }

    # ------------------------------------------------------------------
    # 2. Procedural Big Diamond & Luxury Accents Geometry
    # ------------------------------------------------------------------
    def _create_mesh_object(
        self,
        name: str,
        bm: bmesh.types.BMesh,
        material: bpy.types.Material,
        parent: bpy.types.Object,
        smooth: bool = True,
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

    @staticmethod
    def _ensure_outward_normals(bm: bmesh.types.BMesh, center: Vector) -> None:
        bm.normal_update()
        for face in bm.faces:
            out_dir = face.calc_center_median() - center
            if face.normal.dot(out_dir) < 0.0:
                face.normal_flip()
        bm.normal_update()

    @staticmethod
    def _assign_facet_uvs(bm: bmesh.types.BMesh, z_min: float, z_max: float) -> None:
        """Artifact-free planar per-facet UVs — zero polar pinching on table or culet."""
        uv_layer = bm.loops.layers.uv.verify()
        z_span = max(1e-5, z_max - z_min)
        for idx, face in enumerate(bm.faces):
            fc = face.calc_center_median()
            v_center = max(0.0, min(1.0, (fc.z - z_min) / z_span))

            # Clean uniform ice-white sample across flat top table (no polar waves)
            if v_center > 0.96 and face.normal.z > 0.9:
                for loop in face.loops:
                    co = loop.vert.co
                    u = max(0.15, min(0.85, 0.5 + co.x * 0.75))
                    v = max(0.90, min(0.98, 0.94 + co.y * 0.08))
                    loop[uv_layer].uv = (u, v)
                continue

            # Pick a clean vertical column per facet so adjacent cuts alternate crisp light/sapphire tones
            col_u = ((idx * 0.193 + (math.atan2(fc.y, fc.x) / (2.0 * math.pi))) % 0.86) + 0.07
            for loop in face.loops:
                co = loop.vert.co
                v = max(0.02, min(0.88, (co.z - z_min) / z_span * 0.86 + 0.02))
                # Gentle local spread across facet without crossing UV seams
                du = max(-0.04, min(0.04, (co.x - fc.x) * 0.14 + (co.y - fc.y) * 0.14))
                loop[uv_layer].uv = (max(0.02, min(0.98, col_u + du)), v)

    def _build_big_brilliant_diamond(self, material: bpy.types.Material) -> bpy.types.Object:
        """Build a large, unmistakable, watertight 57-facet Round Brilliant Cut Diamond."""
        bm = bmesh.new()

        # Hero Big Diamond proportions (~0.68m diameter, ~0.46m tall)
        R = 0.340
        z_gtop = 0.095
        z_gbot = 0.075
        z_table = z_gtop + 0.38 * R      # +0.224
        z_star = z_gtop + 0.20 * R       # +0.163
        z_pav = z_gbot - 0.66 * R        # -0.149
        z_culet = z_gbot - 0.92 * R      # -0.238

        r_table = 0.57 * R
        r_star = 0.79 * R
        r_pav = 0.24 * R

        v_tcenter = bm.verts.new(Vector((0.0, 0.0, z_table)))
        v_culet = bm.verts.new(Vector((0.0, 0.0, z_culet)))

        v_table = [
            bm.verts.new(Vector((r_table * math.cos(i * math.pi / 4.0),
                                 r_table * math.sin(i * math.pi / 4.0), z_table)))
            for i in range(8)
        ]
        v_star = [
            bm.verts.new(Vector((r_star * math.cos((i + 0.5) * math.pi / 4.0),
                                 r_star * math.sin((i + 0.5) * math.pi / 4.0), z_star)))
            for i in range(8)
        ]
        v_gtop = [
            bm.verts.new(Vector((R * math.cos(k * math.pi / 8.0),
                                 R * math.sin(k * math.pi / 8.0), z_gtop)))
            for k in range(16)
        ]
        v_gbot = [
            bm.verts.new(Vector((R * math.cos(k * math.pi / 8.0),
                                 R * math.sin(k * math.pi / 8.0), z_gbot)))
            for k in range(16)
        ]
        v_pav = [
            bm.verts.new(Vector((r_pav * math.cos((i + 0.5) * math.pi / 4.0),
                                 r_pav * math.sin((i + 0.5) * math.pi / 4.0), z_pav)))
            for i in range(8)
        ]

        # 1. Crown: Table + Star facets + Bezel kites + Upper Girdle facets
        for i in range(8):
            inext = (i + 1) % 8
            iprev = (i - 1) % 8
            bm.faces.new((v_tcenter, v_table[i], v_table[inext]))
            bm.faces.new((v_table[i], v_star[i], v_table[inext]))
            bm.faces.new((v_table[i], v_star[iprev], v_gtop[2 * i]))
            bm.faces.new((v_table[i], v_gtop[2 * i], v_star[i]))
            bm.faces.new((v_star[i], v_gtop[2 * i], v_gtop[2 * i + 1]))
            bm.faces.new((v_star[i], v_gtop[2 * i + 1], v_gtop[2 * inext]))

        # 2. Faceted Girdle (16 crisp faces)
        for k in range(16):
            knext = (k + 1) % 16
            bm.faces.new((v_gtop[k], v_gbot[k], v_gbot[knext], v_gtop[knext]))

        # 3. Pavilion: Lower Girdle + Pavilion Main facets tapering to Culet
        for i in range(8):
            inext = (i + 1) % 8
            iprev = (i - 1) % 8
            bm.faces.new((v_gbot[2 * i], v_pav[i], v_gbot[2 * i + 1]))
            bm.faces.new((v_gbot[2 * i + 1], v_pav[i], v_gbot[2 * inext]))
            bm.faces.new((v_gbot[2 * i], v_culet, v_pav[iprev]))
            bm.faces.new((v_gbot[2 * i], v_pav[i], v_culet))

        self._ensure_outward_normals(bm, Vector((0.0, 0.0, 0.04)))
        self._assign_facet_uvs(bm, z_culet, z_table)

        obj = self._create_mesh_object("Diamond_HeroGem", bm, material, self.root, smooth=False)
        obj.location = Vector((0.0, 0.0, 0.0))
        obj.scale = Vector((1.0, 1.0, 1.0))
        return obj

    def _build_halo_ring(
        self,
        name: str,
        parent: bpy.types.Object,
        major_radius: float,
        minor_rx: float,
        minor_rz: float,
        major_segs: int,
        material: bpy.types.Material,
        pave_count: int,
        pave_material: bpy.types.Material,
    ) -> bpy.types.Object:
        """Sleek wide platinum halo framing the Big Diamond without blocking its facets."""
        bm = bmesh.new()
        uv_layer = bm.loops.layers.uv.verify()

        profile = [
            ( minor_rx,  0.0),
            ( minor_rx * 0.55,  minor_rz),
            (-minor_rx * 0.55,  minor_rz),
            (-minor_rx,  0.0),
            (-minor_rx * 0.55, -minor_rz),
            ( minor_rx * 0.55, -minor_rz),
        ]
        p_len = len(profile)

        rings: List[List[bmesh.types.BMVert]] = []
        for i in range(major_segs):
            ang = (2.0 * math.pi * i) / major_segs
            ca, sa = math.cos(ang), math.sin(ang)
            rings.append([
                bm.verts.new(Vector(((major_radius + px) * ca, (major_radius + px) * sa, pz)))
                for px, pz in profile
            ])

        for i in range(major_segs):
            inext = (i + 1) % major_segs
            u0, u1 = i / major_segs, (i + 1) / major_segs
            for j in range(p_len):
                jnext = (j + 1) % p_len
                v0, v1 = j / p_len, (j + 1) / p_len
                face = bm.faces.new(
                    (rings[i][j], rings[inext][j], rings[inext][jnext], rings[i][jnext])
                )
                for loop, uv in zip(face.loops, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]):
                    loop[uv_layer].uv = uv

        ring_obj = self._create_mesh_object(name, bm, material, parent, smooth=True)

        # 8 crisp accent micro-gems mounted along the outer rim
        p_bm = bmesh.new()
        for idx in range(pave_count):
            ang = (2.0 * math.pi * idx) / pave_count
            cx = (major_radius + minor_rx * 0.95) * math.cos(ang)
            cy = (major_radius + minor_rx * 0.95) * math.sin(ang)
            center = Vector((cx, cy, 0.0))
            out_dir = Vector((math.cos(ang), math.sin(ang), 0.0))
            tan_dir = Vector((-math.sin(ang), math.cos(ang), 0.0))
            up_dir = Vector((0.0, 0.0, 1.0))

            g_r = 0.014
            tip_out = p_bm.verts.new(center + out_dir * (g_r * 1.15))
            tip_in = p_bm.verts.new(center - out_dir * (g_r * 0.85))
            eq = [
                p_bm.verts.new(center + tan_dir * g_r),
                p_bm.verts.new(center + up_dir * g_r),
                p_bm.verts.new(center - tan_dir * g_r),
                p_bm.verts.new(center - up_dir * g_r),
            ]
            for k in range(4):
                kn = (k + 1) % 4
                p_bm.faces.new((eq[k], eq[kn], tip_out))
                p_bm.faces.new((eq[kn], eq[k], tip_in))

        self._assign_facet_uvs(p_bm, -0.02, 0.02)
        self._create_mesh_object(f"{name}_PaveGems", p_bm, pave_material, ring_obj, smooth=False)
        return ring_obj

    def _build_crystal_shard(
        self,
        name: str,
        orbit_radius: float,
        orbit_angle: float,
        base_z: float,
        scale: float,
        phase: float,
        material: bpy.types.Material,
    ) -> ShardRecord:
        bm = bmesh.new()
        sides = 6
        r_mid = 0.38
        z_top, z_u, z_l, z_bot = 1.0, 0.36, -0.36, -1.0

        v_top = bm.verts.new(Vector((0.0, 0.0, z_top)))
        v_bot = bm.verts.new(Vector((0.0, 0.0, z_bot)))
        ring_u = [
            bm.verts.new(Vector((r_mid * math.cos(2 * math.pi * k / sides),
                                 r_mid * math.sin(2 * math.pi * k / sides), z_u)))
            for k in range(sides)
        ]
        ring_l = [
            bm.verts.new(Vector((r_mid * math.cos(2 * math.pi * k / sides),
                                 r_mid * math.sin(2 * math.pi * k / sides), z_l)))
            for k in range(sides)
        ]
        for k in range(sides):
            kn = (k + 1) % sides
            bm.faces.new((ring_u[k], ring_u[kn], v_top))
            bm.faces.new((ring_l[k], ring_l[kn], ring_u[kn], ring_u[k]))
            bm.faces.new((ring_l[kn], ring_l[k], v_bot))

        self._ensure_outward_normals(bm, Vector((0.0, 0.0, 0.0)))
        self._assign_facet_uvs(bm, z_bot, z_top)

        obj = self._create_mesh_object(name, bm, material, self.root, smooth=False)
        obj.location = Vector((orbit_radius * math.cos(orbit_angle),
                               orbit_radius * math.sin(orbit_angle), base_z))
        tilt_x = 0.25 * math.sin(phase)
        tilt_y = 0.22 * math.cos(phase)
        obj.rotation_euler = Euler((tilt_x, tilt_y, orbit_angle), "XYZ")
        obj.scale = Vector((scale, scale, scale))

        rec = ShardRecord(obj, orbit_radius, orbit_angle, base_z, tilt_x, tilt_y, scale, phase)
        self.shards.append(rec)
        return rec

    def _build_sparkle(
        self,
        name: str,
        location: Vector,
        scale: float,
        phase: float,
        material: bpy.types.Material,
    ) -> SparkleRecord:
        bm = bmesh.new()

        def _add_spike(axis_vec: Vector, tip_len: float, mid_rad: float) -> None:
            side1 = Vector((1.0, 0.0, 0.0)) if abs(axis_vec.z) > 0.9 else axis_vec.cross(Vector((0.0, 0.0, 1.0))).normalized()
            side2 = axis_vec.cross(side1).normalized()
            vp = bm.verts.new(axis_vec * tip_len)
            vn = bm.verts.new(-axis_vec * tip_len)
            ring = [
                bm.verts.new(side1 * mid_rad),
                bm.verts.new(side2 * mid_rad),
                bm.verts.new(-side1 * mid_rad),
                bm.verts.new(-side2 * mid_rad),
            ]
            for i in range(4):
                inext = (i + 1) % 4
                bm.faces.new((ring[i], ring[inext], vp))
                bm.faces.new((ring[inext], ring[i], vn))

        _add_spike(Vector((0.0, 0.0, 1.0)), 1.00, 0.16)
        _add_spike(Vector((1.0, 0.0, 0.0)), 0.78, 0.14)
        _add_spike(Vector((0.0, 1.0, 0.0)), 0.78, 0.14)

        obj = self._create_mesh_object(name, bm, material, self.root, smooth=False)
        obj.location = location.copy()
        obj.scale = Vector((scale, scale, scale))
        rec = SparkleRecord(obj, location.copy(), scale, phase)
        self.sparkles.append(rec)
        return rec

    def build_geometry(self, materials: Dict[str, bpy.types.Material]) -> bpy.types.Object:
        self.root = bpy.data.objects.new("DiamondRoot", None)
        self.root.empty_display_type = "PLAIN_AXES"
        self.root.empty_display_size = 0.1
        bpy.context.scene.collection.objects.link(self.root)

        # 1. BIG Hero 57-Facet Round Brilliant Diamond (unmistakable centerpiece)
        self.hero_gem = self._build_big_brilliant_diamond(materials["diamond"])

        # 2. Single Wide Sleek Platinum Halo Ring orbiting outside the Big Diamond
        self.halo_pivot = bpy.data.objects.new("Diamond_HaloPivot", None)
        self.halo_pivot.location = Vector((0.0, 0.0, 0.03))
        self.halo_pivot.rotation_euler = Euler((math.radians(22.0), math.radians(-14.0), 0.0), "XYZ")
        bpy.context.scene.collection.objects.link(self.halo_pivot)
        self.halo_pivot.parent = self.root

        self.halo_ring = self._build_halo_ring(
            name="Diamond_HaloRing",
            parent=self.halo_pivot,
            major_radius=0.465,
            minor_rx=0.0085,
            minor_rz=0.0052,
            major_segs=56,
            material=materials["platinum"],
            pave_count=8,
            pave_material=materials["shard"],
        )

        # 3. 6 Delicate Outer Orbiting Crystal Shards
        for i in range(6):
            ang = i * (2.0 * math.pi / 6.0) + 0.35
            rad = 0.495 + 0.025 * (1 if i % 2 == 0 else -1)
            z_pos = 0.02 + 0.14 * math.sin(i * 1.7)
            sc = 0.028 + 0.007 * (i % 3)
            self._build_crystal_shard(
                name=f"Diamond_Shard_{i}",
                orbit_radius=rad,
                orbit_angle=ang,
                base_z=z_pos,
                scale=sc,
                phase=i * (math.pi / 3.0),
                material=materials["shard"],
            )

        # 4. 8 Crisp 3D Starlight Bling Sparkles highlighting the Big Diamond's crown & edges
        sparkle_specs = [
            ( 0.28, -0.22,  0.26, 0.044),  # Hero crown corner bling
            (-0.30, -0.18,  0.22, 0.036),
            ( 0.12, -0.34,  0.09, 0.032),
            (-0.18,  0.30,  0.27, 0.034),
            ( 0.36,  0.14,  0.04, 0.030),
            (-0.36,  0.12, -0.06, 0.028),
            ( 0.14, -0.22, -0.20, 0.026),
            ( 0.00,  0.00, -0.30, 0.030),  # Culet star glint
        ]
        for idx, (sx, sy, sz, sc) in enumerate(sparkle_specs):
            self._build_sparkle(
                name=f"Diamond_Sparkle_{idx}",
                location=Vector((sx, sy, sz)),
                scale=sc,
                phase=idx * (math.pi / 4.0),
                material=materials["sparkle"],
            )

        return self.root

    # ------------------------------------------------------------------
    # 3. Separate NLA Animations: entry (1..46), main (1..91), exit (1..37)
    # ------------------------------------------------------------------
    def _animate_entry(self) -> None:
        f_start, f_end = 1, 46

        begin_clip_action(self.root, "entry")
        root_keys = [
            (1,  (0.0, 0.0,  0.24), (0.04, 0.0, -math.pi * 0.8), (0.001, 0.001, 0.001)),
            (16, (0.0, 0.0,  0.05), (0.08, 0.0, -math.pi * 0.3), (0.90, 0.90, 0.90)),
            (32, (0.0, 0.0, -0.02), (0.05, 0.0,  0.10),          (1.07, 1.07, 1.07)),
            (46, (0.0, 0.0,  0.00), (0.06, 0.0,  0.00),          (1.00, 1.00, 1.00)),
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

        # Big Hero Diamond spins cleanly into place (explicit loc/rot/scale)
        begin_clip_action(self.hero_gem, "entry")
        for frame, yaw in [(1, -math.pi), (22, -0.22), (36, 0.06), (46, 0.0)]:
            self.hero_gem.location = Vector((0.0, 0.0, 0.0))
            self.hero_gem.rotation_euler = Euler((0.0, 0.0, yaw), "XYZ")
            self.hero_gem.scale = Vector((1.0, 1.0, 1.0))
            self.hero_gem.keyframe_insert("location", frame=frame)
            self.hero_gem.keyframe_insert("rotation_euler", frame=frame)
            self.hero_gem.keyframe_insert("scale", frame=frame)
        set_action_interpolation(self.hero_gem, "BEZIER")
        push_active_action_to_nla(self.hero_gem, "entry", f_start, f_end)

        # Outer platinum halo expands & spins open
        begin_clip_action(self.halo_ring, "entry")
        for frame, sc, yaw in [(1, 0.001, -math.pi), (12, 0.001, -math.pi * 0.8), (32, 1.07, 0.12), (46, 1.0, 0.0)]:
            self.halo_ring.scale = Vector((sc, sc, sc))
            self.halo_ring.rotation_euler = Euler((0.0, 0.0, yaw), "XYZ")
            self.halo_ring.keyframe_insert("scale", frame=frame)
            self.halo_ring.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.halo_ring, "BEZIER")
        push_active_action_to_nla(self.halo_ring, "entry", f_start, f_end)

        for idx, sh in enumerate(self.shards):
            begin_clip_action(sh.obj, "entry")
            s0 = 10 + idx * 2
            s_peak = min(40, s0 + 16)
            base_pos = Vector((sh.orbit_radius * math.cos(sh.orbit_angle),
                               sh.orbit_radius * math.sin(sh.orbit_angle), sh.base_z))
            far_pos = Vector(((sh.orbit_radius + 0.22) * math.cos(sh.orbit_angle - 0.4),
                              (sh.orbit_radius + 0.22) * math.sin(sh.orbit_angle - 0.4), sh.base_z - 0.06))
            for frame, loc, sc in [(1, far_pos, 0.001), (s0, far_pos, 0.001), (s_peak, base_pos * 0.96, sh.scale * 1.18), (f_end, base_pos, sh.scale)]:
                sh.obj.location = loc
                sh.obj.scale = Vector((sc, sc, sc))
                sh.obj.keyframe_insert("location", frame=frame)
                sh.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(sh.obj, "BEZIER")
            push_active_action_to_nla(sh.obj, "entry", f_start, f_end)

        for idx, sp in enumerate(self.sparkles):
            begin_clip_action(sp.obj, "entry")
            pop_f = 16 + idx * 2
            peak_f = min(42, pop_f + 10)
            for frame, sc in [(1, 0.001), (pop_f, 0.001), (peak_f, sp.base_scale * 1.35), (f_end, sp.base_scale)]:
                sp.obj.location = sp.base_location
                sp.obj.scale = Vector((sc, sc, sc))
                sp.obj.keyframe_insert("location", frame=frame)
                sp.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(sp.obj, "BEZIER")
            push_active_action_to_nla(sp.obj, "entry", f_start, f_end)

    def _animate_main(self) -> None:
        f_start, f_end = 1, 91
        duration = f_end - f_start

        # Tilted slightly forward (pitch ~0.18 rad) so the giant faceted crown & table face the viewer
        begin_clip_action(self.root, "main")
        for i in range(13):
            frac = i / 12.0
            frame = f_start + round(frac * duration)
            theta = frac * 2.0 * math.pi
            self.root.location = Vector((0.0, 0.0, 0.028 * math.sin(theta)))
            self.root.rotation_euler = Euler((0.06 + 0.045 * math.sin(theta), 0.05 * math.sin(theta * 2.0), 0.0), "XYZ")
            self.root.scale = Vector((1.0, 1.0, 1.0))
            self.root.keyframe_insert("location", frame=frame)
            self.root.keyframe_insert("rotation_euler", frame=frame)
            self.root.keyframe_insert("scale", frame=frame)
        set_action_interpolation(self.root, "BEZIER")
        push_active_action_to_nla(self.root, "main", f_start, f_end)

        # Big Hero Diamond continuous linear 360-degree showcase rotation
        begin_clip_action(self.hero_gem, "main")
        for i in range(5):
            frac = i / 4.0
            frame = f_start + round(frac * duration)
            self.hero_gem.location = Vector((0.0, 0.0, 0.0))
            self.hero_gem.rotation_euler = Euler((0.0, 0.0, frac * 2.0 * math.pi), "XYZ")
            self.hero_gem.scale = Vector((1.0, 1.0, 1.0))
            self.hero_gem.keyframe_insert("location", frame=frame)
            self.hero_gem.keyframe_insert("rotation_euler", frame=frame)
            self.hero_gem.keyframe_insert("scale", frame=frame)
        set_action_interpolation(self.hero_gem, "LINEAR")
        push_active_action_to_nla(self.hero_gem, "main", f_start, f_end)

        # Counter-rotating Platinum Halo Ring
        begin_clip_action(self.halo_ring, "main")
        for i in range(5):
            frac = i / 4.0
            frame = f_start + round(frac * duration)
            self.halo_ring.scale = Vector((1.0, 1.0, 1.0))
            self.halo_ring.rotation_euler = Euler((0.0, 0.0, -frac * 2.0 * math.pi), "XYZ")
            self.halo_ring.keyframe_insert("scale", frame=frame)
            self.halo_ring.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.halo_ring, "LINEAR")
        push_active_action_to_nla(self.halo_ring, "main", f_start, f_end)

        for sh in self.shards:
            begin_clip_action(sh.obj, "main")
            steps = 16
            for i in range(steps + 1):
                frac = i / steps
                frame = f_start + round(frac * duration)
                ang = sh.orbit_angle + frac * 2.0 * math.pi
                z_bob = sh.base_z + 0.025 * math.sin(frac * 4.0 * math.pi + sh.phase)
                if i in (0, steps):
                    ang = sh.orbit_angle + (2.0 * math.pi if i == steps else 0.0)
                    z_bob = sh.base_z + 0.025 * math.sin(sh.phase)
                sh.obj.location = Vector((sh.orbit_radius * math.cos(ang),
                                          sh.orbit_radius * math.sin(ang), z_bob))
                sh.obj.rotation_euler = Euler((sh.tilt_x, sh.tilt_y, ang * 2.0), "XYZ")
                sh.obj.scale = Vector((sh.scale, sh.scale, sh.scale))
                sh.obj.keyframe_insert("location", frame=frame)
                sh.obj.keyframe_insert("rotation_euler", frame=frame)
                sh.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(sh.obj, "BEZIER")
            set_action_interpolation(sh.obj, "LINEAR", data_path_filter="rotation_euler", index_filter=2)
            push_active_action_to_nla(sh.obj, "main", f_start, f_end)

        for sp in self.sparkles:
            begin_clip_action(sp.obj, "main")
            for i in range(9):
                frac = i / 8.0
                frame = f_start + round(frac * duration)
                ang = frac * 2.0 * math.pi
                bob = 0.018 * math.sin(ang + sp.phase)
                twinkle = sp.base_scale * (0.72 + 0.48 * math.sin(ang * 2.0 + sp.phase))
                if i in (0, 8):
                    bob = 0.018 * math.sin(sp.phase)
                    twinkle = sp.base_scale * (0.72 + 0.48 * math.sin(sp.phase))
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
        f_start, f_end = 1, 37

        begin_clip_action(self.root, "exit")
        root_keys = [
            (1,  (0.0, 0.0,  0.00), (0.06, 0.0, 0.0),           (1.00, 1.00, 1.00)),
            (9,  (0.0, 0.0, -0.04), (0.04, 0.0, 0.45),          (1.08, 1.08, 1.08)),
            (24, (0.0, 0.0,  0.22), (0.12, 0.0, math.pi * 1.1), (0.60, 0.60, 0.60)),
            (37, (0.0, 0.0,  0.48), (0.18, 0.0, math.pi * 1.8), (0.001, 0.001, 0.001)),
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

        # Explicit exit clip on hero_gem so all 3 NLA tracks are completely symmetric
        begin_clip_action(self.hero_gem, "exit")
        for frame, yaw in [(1, 0.0), (14, 0.8), (37, math.pi * 1.5)]:
            self.hero_gem.location = Vector((0.0, 0.0, 0.0))
            self.hero_gem.rotation_euler = Euler((0.0, 0.0, yaw), "XYZ")
            self.hero_gem.scale = Vector((1.0, 1.0, 1.0))
            self.hero_gem.keyframe_insert("location", frame=frame)
            self.hero_gem.keyframe_insert("rotation_euler", frame=frame)
            self.hero_gem.keyframe_insert("scale", frame=frame)
        set_action_interpolation(self.hero_gem, "BEZIER")
        push_active_action_to_nla(self.hero_gem, "exit", f_start, f_end)

        begin_clip_action(self.halo_ring, "exit")
        for frame, sc, yaw in [(1, 1.0, 0.0), (11, 1.18, -0.55), (30, 0.001, -math.pi), (37, 0.001, -math.pi)]:
            self.halo_ring.scale = Vector((sc, sc, sc))
            self.halo_ring.rotation_euler = Euler((0.0, 0.0, yaw), "XYZ")
            self.halo_ring.keyframe_insert("scale", frame=frame)
            self.halo_ring.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.halo_ring, "BEZIER")
        push_active_action_to_nla(self.halo_ring, "exit", f_start, f_end)

        for sh in self.shards:
            begin_clip_action(sh.obj, "exit")
            p0 = Vector((sh.orbit_radius * math.cos(sh.orbit_angle),
                         sh.orbit_radius * math.sin(sh.orbit_angle), sh.base_z))
            p1 = Vector(((sh.orbit_radius + 0.14) * math.cos(sh.orbit_angle + 0.25),
                         (sh.orbit_radius + 0.14) * math.sin(sh.orbit_angle + 0.25), sh.base_z + 0.06))
            p2 = Vector(((sh.orbit_radius + 0.28) * math.cos(sh.orbit_angle + 0.55),
                         (sh.orbit_radius + 0.28) * math.sin(sh.orbit_angle + 0.55), sh.base_z + 0.16))
            for frame, loc, sc in [(1, p0, sh.scale), (12, p1, sh.scale * 1.2), (31, p2, 0.001), (37, p2, 0.001)]:
                sh.obj.location = loc
                sh.obj.scale = Vector((sc, sc, sc))
                sh.obj.keyframe_insert("location", frame=frame)
                sh.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(sh.obj, "BEZIER")
            push_active_action_to_nla(sh.obj, "exit", f_start, f_end)

        for sp in self.sparkles:
            begin_clip_action(sp.obj, "exit")
            radial = Vector((sp.base_location.x, sp.base_location.y, 0.0))
            radial = radial.normalized() if radial.length > 1e-4 else Vector((0.0, 0.0, -1.0))
            for frame, loc, sc in [
                (1,  sp.base_location, sp.base_scale),
                (12, sp.base_location + radial * 0.08 + Vector((0.0, 0.0, 0.05)), sp.base_scale * 1.45),
                (30, sp.base_location + radial * 0.18 + Vector((0.0, 0.0, 0.14)), 0.001),
                (37, sp.base_location + radial * 0.20 + Vector((0.0, 0.0, 0.16)), 0.001),
            ]:
                sp.obj.location = loc
                sp.obj.scale = Vector((sc, sc, sc))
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
            ("preview_entry.png", "entry", 24, (0.0, -1.76, 0.36), (0.0, 0.0, 0.00)),
            ("preview_main.png", "main", 15, (0.0, -1.74, 0.38), (0.0, 0.0, 0.00)),
            ("preview_closeup.png", "main", 30, (0.0, -1.14, 0.36), (0.0, 0.0, 0.01)),
            ("preview_exit.png", "exit", 14, (0.0, -1.82, 0.38), (0.0, 0.0, 0.03)),
        ]
