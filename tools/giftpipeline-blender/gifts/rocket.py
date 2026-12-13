"""Sprint 3 Gift: Starlight Rocket (Legendary) for Relay — Visually Polished Edition."""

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
    set_bsdf_input,
    set_smooth_shading,
)


@dataclass
class StarRecord:
    obj: bpy.types.Object
    orbit_radius: float
    orbit_angle: float
    base_z: float
    base_scale: float
    phase: float


@dataclass
class PuffRecord:
    obj: bpy.types.Object
    angle: float
    base_radius: float
    base_z: float
    peak_scale: float
    delay: int


class RocketGiftGenerator(BaseGiftGenerator):
    """Generates an animated, Android-optimized 3D Starlight Rocket (Legendary)."""

    gift_id = "rocket"
    tier = "legendary"

    CRUISE_ROT = Euler((0.10, -0.18, 0.0), "XYZ")
    HULL_Z_MIN = -0.26
    HULL_Z_MAX = 0.44

    def __init__(self, output_dir, config) -> None:
        super().__init__(output_dir, config)
        self.root: bpy.types.Object | None = None
        self.ship_body: bpy.types.Object | None = None
        self.flame_outer: bpy.types.Object | None = None
        self.flame_inner: bpy.types.Object | None = None
        self.orbit_pivot: bpy.types.Object | None = None
        self.orbit_ring: bpy.types.Object | None = None
        self.boost_rings: List[bpy.types.Object] = []
        self.puffs: List[PuffRecord] = []
        self.stars: List[StarRecord] = []

    # ------------------------------------------------------------------
    # 1. Procedural Aerospace Livery, Canopy & Plasma PBR Textures
    # ------------------------------------------------------------------
    def _generate_hull_textures(self) -> Tuple[bpy.types.Image, bpy.types.Image]:
        size = 512
        y, x = np.mgrid[0:size, 0:size].astype(np.float32)
        u = x / (size - 1)
        v = y / (size - 1)

        pearl = np.array([0.93, 0.94, 0.97], dtype=np.float32)
        cool_white = np.array([0.84, 0.87, 0.93], dtype=np.float32)
        crimson = np.array([0.84, 0.09, 0.14], dtype=np.float32)
        deep_crimson = np.array([0.62, 0.04, 0.08], dtype=np.float32)
        gold = np.array([0.95, 0.77, 0.30], dtype=np.float32)
        slate = np.array([0.16, 0.19, 0.25], dtype=np.float32)

        t_body = np.clip(v, 0.0, 1.0)[..., None]
        rgb = cool_white * (1.0 - t_body) + pearl * t_body

        rgb = np.where((v < 0.11)[..., None], slate, rgb)
        rgb = np.where(((v >= 0.11) & (v < 0.145))[..., None], gold, rgb)
        rgb = np.where(((v >= 0.145) & (v < 0.225))[..., None], crimson, rgb)
        rgb = np.where(((v >= 0.225) & (v < 0.242))[..., None], gold, rgb)
        rgb = np.where(((v >= 0.715) & (v < 0.748))[..., None], gold, rgb)

        nose_t = np.clip((v - 0.748) / 0.252, 0.0, 1.0)[..., None]
        nose_col = crimson * (1.0 - nose_t * 0.45) + deep_crimson * (nose_t * 0.45)
        rgb = np.where((v >= 0.748)[..., None], nose_col, rgb)

        seam_u = np.minimum(np.abs((u * 4.0) % 1.0), 1.0 - np.abs((u * 4.0) % 1.0))
        seam_v1 = np.abs(v - 0.41)
        seam_v2 = np.abs(v - 0.59)
        in_mid = (v > 0.25) & (v < 0.71)
        seam_mask = ((seam_u < 0.008) | (seam_v1 < 0.004) | (seam_v2 < 0.004)) & in_mid
        rgb = np.where(seam_mask[..., None], rgb * 0.76, rgb)

        rivet_u = np.abs(((u * 32.0) % 1.0) - 0.5)
        rivet_mask = (rivet_u < 0.10) & ((np.abs(v - 0.422) < 0.0045) | (np.abs(v - 0.578) < 0.0045))
        rgb = np.where(rivet_mask[..., None], rgb * 0.68, rgb)

        albedo_rgba = np.ones((size, size, 4), dtype=np.float32)
        albedo_rgba[..., :3] = np.clip(rgb, 0.0, 1.0)
        albedo_img = create_packed_image(
            "rocket_hull_albedo", albedo_rgba, self.output_dir, colorspace="sRGB"
        )

        r_size = 256
        ry, rx = np.mgrid[0:r_size, 0:r_size].astype(np.float32)
        ru = rx / (r_size - 1)
        rv = ry / (r_size - 1)
        rough = np.full((r_size, r_size), 0.28, dtype=np.float32)
        rough = np.where(rv < 0.11, 0.36, rough)
        rough = np.where((rv >= 0.11) & (rv < 0.145), 0.14, rough)
        rough = np.where((rv >= 0.715) & (rv < 0.748), 0.14, rough)
        rough = np.where(rv >= 0.748, 0.16, rough)
        micro = 0.03 * np.sin(ru * 16.0 * math.pi + rv * 10.0)
        rough = np.clip(rough + micro, 0.10, 0.45)

        rough_rgba = np.ones((r_size, r_size, 4), dtype=np.float32)
        rough_rgba[..., 0] = rough
        rough_rgba[..., 1] = rough
        rough_rgba[..., 2] = rough
        rough_img = create_packed_image(
            "rocket_hull_roughness", rough_rgba, self.output_dir, colorspace="Non-Color"
        )

        return albedo_img, rough_img

    def _generate_canopy_texture(self) -> bpy.types.Image:
        size = 256
        y, x = np.mgrid[0:size, 0:size].astype(np.float32)
        nx = (x / (size - 1)) * 2.0 - 1.0
        ny = (y / (size - 1)) * 2.0 - 1.0
        r = np.sqrt(nx * nx + ny * ny)

        deep_space = np.array([0.04, 0.16, 0.44], dtype=np.float32)
        cyan_glow = np.array([0.14, 0.62, 0.96], dtype=np.float32)
        sky_rim = np.array([0.62, 0.93, 1.00], dtype=np.float32)

        t_rad = np.clip(1.0 - r * 0.85, 0.0, 1.0)[..., None]
        rgb = deep_space * (1.0 - t_rad) + cyan_glow * t_rad

        glint = np.exp(-(((nx + 0.34) / 0.24) ** 2 + ((ny - 0.36) / 0.17) ** 2))
        glint2 = np.exp(-(((nx - 0.32) / 0.12) ** 2 + ((ny + 0.32) / 0.12) ** 2)) * 0.45
        rgb = rgb + (glint * 0.72 + glint2)[..., None] * sky_rim

        rgba = np.ones((size, size, 4), dtype=np.float32)
        rgba[..., :3] = np.clip(rgb, 0.0, 1.0)
        return create_packed_image(
            "rocket_glass_albedo", rgba, self.output_dir, colorspace="sRGB"
        )

    def _generate_flame_texture(self) -> bpy.types.Image:
        """Rich multi-stop plasma jet gradient: white-gold core -> vivid orange -> crimson tail."""
        size = 256
        y, x = np.mgrid[0:size, 0:size].astype(np.float32)
        u = x / (size - 1)  # circumference
        v = y / (size - 1)  # 0=nozzle throat .. 1=flame tip

        # Longitudinal plasma streaks + Mach diamond bands
        streaks = 0.5 + 0.5 * np.sin(u * 12.0 * math.pi + np.sin(v * 8.0) * 0.6)
        mach = 0.5 + 0.5 * np.cos(v * 14.0)
        v_eff = np.clip(v - 0.07 * streaks * np.sin(v * math.pi), 0.0, 1.0)

        c0 = np.array([1.00, 0.96, 0.72], dtype=np.float32)  # incandescent core
        c1 = np.array([1.00, 0.62, 0.08], dtype=np.float32)  # solar gold-orange
        c2 = np.array([0.96, 0.22, 0.03], dtype=np.float32)  # fiery rocket orange-red
        c3 = np.array([0.52, 0.02, 0.01], dtype=np.float32)  # deep crimson tail

        t1 = np.clip(v_eff / 0.28, 0.0, 1.0)[..., None]
        t2 = np.clip((v_eff - 0.25) / 0.45, 0.0, 1.0)[..., None]
        t3 = np.clip((v_eff - 0.65) / 0.35, 0.0, 1.0)[..., None]

        rgb = c0 * (1.0 - t1) + c1 * t1
        rgb = rgb * (1.0 - t2) + c2 * t2
        rgb = rgb * (1.0 - t3) + c3 * t3

        # Brighten Mach diamond knots slightly near upper plume
        knot = (mach * np.clip(1.0 - v * 1.4, 0.0, 1.0) * 0.18)[..., None]
        rgb = np.clip(rgb + knot * np.array([0.9, 0.7, 0.2], dtype=np.float32), 0.0, 1.0)

        rgba = np.ones((size, size, 4), dtype=np.float32)
        rgba[..., :3] = rgb
        return create_packed_image(
            "rocket_flame_albedo", rgba, self.output_dir, colorspace="sRGB"
        )

    def _create_emissive_textured_material(
        self,
        name: str,
        image: bpy.types.Image,
        emission_strength: float = 1.65,
    ) -> bpy.types.Material:
        """Create a glTF 2.0 material with textured emissive color so fiery gradients stay saturated."""
        mat = create_pbr_material(
            name=name,
            base_color=(1.0, 0.45, 0.06, 1.0),
            metallic=0.0,
            roughness=0.35,
            albedo_image=image,
        )
        nodes = mat.node_tree.nodes
        links = mat.node_tree.links
        bsdf = next(n for n in nodes if n.type == "BSDF_PRINCIPLED")
        tex = next(n for n in nodes if n.type == "TEX_IMAGE")

        em_sock = bsdf.inputs.get("Emission Color") or bsdf.inputs.get("Emission")
        if em_sock is not None:
            links.new(tex.outputs["Color"], em_sock)
        set_bsdf_input(bsdf, ("Emission Strength",), emission_strength)
        return mat

    def build_materials(self) -> Dict[str, bpy.types.Material]:
        hull_albedo, hull_rough = self._generate_hull_textures()
        glass_albedo = self._generate_canopy_texture()
        flame_albedo = self._generate_flame_texture()

        return {
            "hull": create_pbr_material(
                name="Mat_RocketHull",
                base_color=(0.92, 0.94, 0.97, 1.0),
                metallic=0.14,
                roughness=0.26,
                albedo_image=hull_albedo,
                roughness_image=hull_rough,
                coat_weight=0.45,
                coat_roughness=0.12,
            ),
            # Linear-calibrated crimson matching sRGB [0.84, 0.09, 0.14] on the nosecone & stripe
            "accent": create_pbr_material(
                name="Mat_RocketCrimson",
                base_color=(0.64, 0.010, 0.018, 1.0),
                metallic=0.18,
                roughness=0.18,
                coat_weight=0.65,
                coat_roughness=0.10,
            ),
            "gold": create_pbr_material(
                name="Mat_RocketGold",
                base_color=(0.94, 0.62, 0.12, 1.0),
                metallic=0.95,
                roughness=0.16,
                coat_weight=0.30,
                coat_roughness=0.08,
            ),
            "engine": create_pbr_material(
                name="Mat_EngineTitanium",
                base_color=(0.14, 0.17, 0.22, 1.0),
                metallic=0.88,
                roughness=0.32,
            ),
            "glass": create_pbr_material(
                name="Mat_CockpitGlass",
                base_color=(0.12, 0.55, 0.95, 1.0),
                metallic=0.18,
                roughness=0.05,
                emission_color=(0.08, 0.45, 0.88, 1.0),
                emission_strength=0.30,
                albedo_image=glass_albedo,
                coat_weight=1.0,
                coat_roughness=0.02,
            ),
            "flame_outer": self._create_emissive_textured_material(
                "Mat_PlasmaOuter", flame_albedo, emission_strength=1.55
            ),
            "flame_inner": create_pbr_material(
                name="Mat_PlasmaCore",
                base_color=(1.0, 0.94, 0.65, 1.0),
                metallic=0.0,
                roughness=0.15,
                emission_color=(1.0, 0.88, 0.42, 1.0),
                emission_strength=2.4,
            ),
            "cloud": create_pbr_material(
                name="Mat_LaunchVapor",
                base_color=(0.92, 0.88, 0.84, 1.0),
                metallic=0.0,
                roughness=0.84,
                emission_color=(1.0, 0.52, 0.16, 1.0),
                emission_strength=0.14,
            ),
            "starlight": create_pbr_material(
                name="Mat_StarlightGold",
                base_color=(1.0, 0.84, 0.34, 1.0),
                metallic=0.85,
                roughness=0.12,
                emission_color=(1.0, 0.72, 0.20, 1.0),
                emission_strength=2.2,
            ),
        }

    # ------------------------------------------------------------------
    # 2. Procedural Spacecraft Geometry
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

    @classmethod
    def _hull_radius(cls, v: float) -> float:
        v = max(0.0, min(1.0, v))
        if v < 0.08:
            t = v / 0.08
            return 0.072 + 0.036 * math.sin(t * math.pi * 0.5)
        if v < 0.56:
            t = (v - 0.08) / 0.48
            return 0.108 + 0.026 * math.sin(t * math.pi * 0.85)
        t = (v - 0.56) / 0.44
        base_r = 0.108 + 0.026 * math.sin(math.pi * 0.85)
        return max(0.0025, base_r * ((1.0 - t ** 1.65) ** 0.72))

    @classmethod
    def _hull_front_y(cls, x: float, z: float) -> float:
        """Exact -Y hull surface coordinate at (x, z) so porthole elements never clip."""
        v = (z - cls.HULL_Z_MIN) / (cls.HULL_Z_MAX - cls.HULL_Z_MIN)
        r = cls._hull_radius(v)
        return -math.sqrt(max(0.0, r * r - x * x))

    def _build_fuselage(self, material: bpy.types.Material) -> bpy.types.Object:
        bm = bmesh.new()
        uv_layer = bm.loops.layers.uv.verify()

        v_steps = 30
        u_steps = 28
        z_min, z_max = self.HULL_Z_MIN, self.HULL_Z_MAX

        rings: List[List[bmesh.types.BMVert]] = []
        for iv in range(v_steps + 1):
            v = iv / v_steps
            z = z_min + (z_max - z_min) * v
            r = self._hull_radius(v)
            ring = [
                bm.verts.new(Vector((r * math.cos(2 * math.pi * iu / u_steps),
                                     r * math.sin(2 * math.pi * iu / u_steps), z)))
                for iu in range(u_steps)
            ]
            rings.append(ring)

        for iv in range(v_steps):
            v0, v1 = iv / v_steps, (iv + 1) / v_steps
            for iu in range(u_steps):
                iun = (iu + 1) % u_steps
                u0, u1 = iu / u_steps, (iu + 1) / u_steps
                face = bm.faces.new((rings[iv][iu], rings[iv][iun], rings[iv + 1][iun], rings[iv + 1][iu]))
                for loop, uv in zip(face.loops, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]):
                    loop[uv_layer].uv = uv

        v_nose = bm.verts.new(Vector((0.0, 0.0, z_max + 0.006)))
        v_aft = bm.verts.new(Vector((0.0, 0.0, z_min)))
        for iu in range(u_steps):
            iun = (iu + 1) % u_steps
            f_top = bm.faces.new((rings[-1][iu], rings[-1][iun], v_nose))
            for loop in f_top.loops:
                loop[uv_layer].uv = (iu / u_steps, 1.0)
            f_bot = bm.faces.new((rings[0][iun], rings[0][iu], v_aft))
            for loop in f_bot.loops:
                loop[uv_layer].uv = (iu / u_steps, 0.0)

        return self._create_mesh_object("Rocket_Fuselage", bm, material, self.ship_body, smooth=True)

    def _build_nose_spire(self, material: bpy.types.Material) -> bpy.types.Object:
        bm = bmesh.new()
        profile = [
            (0.016, 0.432),
            (0.012, 0.452),
            (0.0045, 0.460),
            (0.0032, 0.502),
            (0.0095, 0.511),
            (0.0095, 0.519),
            (0.0020, 0.527),
        ]
        sides = 14
        rings = []
        for rad, z in profile:
            rings.append([
                bm.verts.new(Vector((rad * math.cos(2 * math.pi * k / sides),
                                     rad * math.sin(2 * math.pi * k / sides), z)))
                for k in range(sides)
            ])
        for i in range(len(rings) - 1):
            for k in range(sides):
                kn = (k + 1) % sides
                bm.faces.new((rings[i][k], rings[i][kn], rings[i + 1][kn], rings[i + 1][k]))
        bm.faces.new(rings[-1])
        return self._create_mesh_object("Rocket_NoseSpire", bm, material, self.ship_body, smooth=True)

    def _build_porthole(self, gold_mat: bpy.types.Material, glass_mat: bpy.types.Material) -> None:
        """Surface-conforming gold bezel, 8 micro-rivets, and domed sapphire glass — zero hull clipping."""
        port_z = 0.095
        major_r = 0.056
        minor_rx = 0.013
        protrude = 0.0145  # proud extrusion outside hull surface
        embed = 0.012      # clean anchor into hull interior

        # 1. Exact hull-conforming gold bezel collar
        bm_b = bmesh.new()
        m_segs = 32
        prof = [
            ( minor_rx,        -embed),
            ( minor_rx,         protrude * 0.45),
            ( minor_rx * 0.52,  protrude),
            (-minor_rx * 0.52,  protrude),
            (-minor_rx,         protrude * 0.45),
            (-minor_rx,        -embed),
        ]
        rings = []
        for i in range(m_segs):
            ang = 2.0 * math.pi * i / m_segs
            ca, sa = math.cos(ang), math.sin(ang)
            r_verts = []
            for pr, py_out in prof:
                rad = major_r + pr
                vx = rad * ca
                vz = port_z + rad * sa
                vy = self._hull_front_y(vx, vz) - py_out
                r_verts.append(bm_b.verts.new(Vector((vx, vy, vz))))
            rings.append(r_verts)

        plen = len(prof)
        for i in range(m_segs):
            inext = (i + 1) % m_segs
            for j in range(plen):
                jnext = (j + 1) % plen
                bm_b.faces.new((rings[i][j], rings[inext][j], rings[inext][jnext], rings[i][jnext]))

        # 8 crisp raised gold bolts evenly spaced around the bezel face
        for k in range(8):
            ang = 2.0 * math.pi * k / 8.0
            rx = major_r * math.cos(ang)
            rz = port_z + major_r * math.sin(ang)
            ry = self._hull_front_y(rx, rz) - protrude - 0.0015
            res = bmesh.ops.create_icosphere(bm_b, subdivisions=1, radius=0.0038)
            for v in res["verts"]:
                v.co.y *= 0.65
                v.co += Vector((rx, ry, rz))

        self._create_mesh_object("Rocket_PortholeBezel", bm_b, gold_mat, self.ship_body, smooth=True)

        # 2. Convex domed sapphire cockpit lens conforming to hull & seated inside bezel
        bm_g = bmesh.new()
        uv_layer = bm_g.loops.layers.uv.verify()
        g_rings = 7
        g_segs = 28
        g_rad = 0.050

        v_center = bm_g.verts.new(Vector((0.0, self._hull_front_y(0.0, port_z) - 0.022, port_z)))
        ring_list: List[List[bmesh.types.BMVert]] = []
        for ir in range(1, g_rings + 1):
            frac = ir / g_rings
            rad = g_rad * frac
            dome = 0.006 + 0.016 * math.cos(frac * math.pi * 0.5)
            ring = []
            for j in range(g_segs):
                ang = 2.0 * math.pi * j / g_segs
                px = rad * math.cos(ang)
                pz = port_z + rad * math.sin(ang)
                py = self._hull_front_y(px, pz) - dome
                ring.append(bm_g.verts.new(Vector((px, py, pz))))
            ring_list.append(ring)

        for j in range(g_segs):
            jn = (j + 1) % g_segs
            f = bm_g.faces.new((v_center, ring_list[0][jn], ring_list[0][j]))
            for loop in f.loops:
                u = 0.5 + loop.vert.co.x / (2.0 * g_rad)
                v = 0.5 + (loop.vert.co.z - port_z) / (2.0 * g_rad)
                loop[uv_layer].uv = (max(0.0, min(1.0, u)), max(0.0, min(1.0, v)))

        for ir in range(g_rings - 1):
            for j in range(g_segs):
                jn = (j + 1) % g_segs
                f = bm_g.faces.new((ring_list[ir][j], ring_list[ir][jn], ring_list[ir + 1][jn], ring_list[ir + 1][j]))
                for loop in f.loops:
                    u = 0.5 + loop.vert.co.x / (2.0 * g_rad)
                    v = 0.5 + (loop.vert.co.z - port_z) / (2.0 * g_rad)
                    loop[uv_layer].uv = (max(0.0, min(1.0, u)), max(0.0, min(1.0, v)))

        self._create_mesh_object("Rocket_PortholeGlass", bm_g, glass_mat, self.ship_body, smooth=True)

    def _build_fins_and_pods(self, accent_mat: bpy.types.Material, gold_mat: bpy.types.Material) -> None:
        bm_fins = bmesh.new()
        bm_pods = bmesh.new()

        fin_angles = [math.radians(90.0), math.radians(210.0), math.radians(330.0)]
        stations = [
            (0.095, -0.020, -0.215, 0.015),
            (0.145, -0.045, -0.240, 0.013),
            (0.192, -0.092, -0.270, 0.010),
            (0.228, -0.155, -0.295, 0.007),
            (0.246, -0.220, -0.315, 0.0045),
        ]

        for azim in fin_angles:
            rot_z = Euler((0.0, 0.0, azim), "XYZ")
            loops_v: List[List[bmesh.types.BMVert]] = []
            for r_out, z_top, z_bot, ht in stations:
                z_mid_u = z_top - 0.25 * (z_top - z_bot)
                z_mid_l = z_bot + 0.25 * (z_top - z_bot)
                pts = [
                    Vector((r_out,  0.0,      z_top)),
                    Vector((r_out,  ht,       z_mid_u)),
                    Vector((r_out,  ht * 0.8, z_mid_l)),
                    Vector((r_out,  0.0,      z_bot)),
                    Vector((r_out, -ht * 0.8, z_mid_l)),
                    Vector((r_out, -ht,       z_mid_u)),
                ]
                ring = []
                for pt in pts:
                    pt.rotate(rot_z)
                    ring.append(bm_fins.verts.new(pt))
                loops_v.append(ring)

            for i in range(len(loops_v) - 1):
                for k in range(6):
                    kn = (k + 1) % 6
                    bm_fins.faces.new((loops_v[i][k], loops_v[i + 1][k], loops_v[i + 1][kn], loops_v[i][kn]))
            bm_fins.faces.new(loops_v[-1])

            pod_prof = [
                (0.002, -0.170),
                (0.013, -0.195),
                (0.016, -0.238),
                (0.014, -0.295),
                (0.009, -0.325),
                (0.002, -0.332),
            ]
            p_sides = 12
            pod_r = 0.246
            p_rings = []
            for rad, pz in pod_prof:
                ring = []
                for k in range(p_sides):
                    ang = 2.0 * math.pi * k / p_sides
                    pt = Vector((pod_r + rad * math.cos(ang), rad * math.sin(ang), pz))
                    pt.rotate(rot_z)
                    ring.append(bm_pods.verts.new(pt))
                p_rings.append(ring)
            for i in range(len(p_rings) - 1):
                for k in range(p_sides):
                    kn = (k + 1) % p_sides
                    bm_pods.faces.new((p_rings[i][k], p_rings[i][kn], p_rings[i + 1][kn], p_rings[i + 1][k]))

        self._create_mesh_object("Rocket_AeroFins", bm_fins, accent_mat, self.ship_body, smooth=True)
        self._create_mesh_object("Rocket_WingtipPods", bm_pods, gold_mat, self.ship_body, smooth=True)

    def _build_engine_nozzle(self, material: bpy.types.Material) -> bpy.types.Object:
        bm = bmesh.new()
        sides = 24
        profile = [
            (0.072, -0.255),
            (0.056, -0.272),
            (0.048, -0.286),
            (0.068, -0.312),
            (0.074, -0.318),
            (0.070, -0.324),
            (0.088, -0.348),
            (0.094, -0.354),
            (0.090, -0.362),
            (0.098, -0.376),
            (0.084, -0.376),
            (0.042, -0.292),
        ]
        rings = []
        for rad, z in profile:
            rings.append([
                bm.verts.new(Vector((rad * math.cos(2 * math.pi * k / sides),
                                     rad * math.sin(2 * math.pi * k / sides), z)))
                for k in range(sides)
            ])
        for i in range(len(rings) - 1):
            for k in range(sides):
                kn = (k + 1) % sides
                bm.faces.new((rings[i][k], rings[i][kn], rings[i + 1][kn], rings[i + 1][k]))
        bm.faces.new(list(reversed(rings[-1])))
        return self._create_mesh_object("Rocket_EngineNozzle", bm, material, self.ship_body, smooth=True)

    def _build_flame_plume(
        self,
        name: str,
        max_radius: float,
        length: float,
        material: bpy.types.Material,
        flutes: int = 6,
        flute_amp: float = 0.12,
        z_origin: float = -0.356,
    ) -> bpy.types.Object:
        """UV-mapped fluted plasma exhaust plume with fiery emissive gradient."""
        bm = bmesh.new()
        uv_layer = bm.loops.layers.uv.verify()
        sides = 24
        v_steps = 14
        rings: List[List[bmesh.types.BMVert]] = []

        for iv in range(v_steps + 1):
            t = iv / v_steps
            z = -length * t
            r_base = max_radius * (math.sin(t * math.pi) ** 0.62) * ((1.0 - t * 0.42) ** 0.72)
            if iv == 0:
                r_base = max_radius * 0.62
            elif iv == v_steps:
                r_base = 0.0025
            mach = 1.0 + 0.06 * math.sin(t * math.pi * 5.0) * math.sin(t * math.pi)
            ring = []
            for k in range(sides):
                ang = 2.0 * math.pi * k / sides
                flute = 1.0 + flute_amp * math.cos(ang * flutes + t * 2.4) * math.sin(t * math.pi)
                r = r_base * mach * flute
                ring.append(bm.verts.new(Vector((r * math.cos(ang), r * math.sin(ang), z))))
            rings.append(ring)

        for iv in range(v_steps):
            v0, v1 = iv / v_steps, (iv + 1) / v_steps
            for k in range(sides):
                kn = (k + 1) % sides
                u0, u1 = k / sides, (k + 1) / sides
                face = bm.faces.new((rings[iv][k], rings[iv][kn], rings[iv + 1][kn], rings[iv + 1][k]))
                for loop, uv in zip(face.loops, [(u0, v0), (u1, v0), (u1, v1), (u0, v1)]):
                    loop[uv_layer].uv = uv
        bm.faces.new(rings[-1])

        obj = self._create_mesh_object(name, bm, material, self.ship_body, smooth=True)
        obj.location = Vector((0.0, 0.0, z_origin))
        return obj

    def _build_torus_ring(
        self,
        name: str,
        parent: bpy.types.Object,
        major_r: float,
        minor_rx: float,
        minor_rz: float,
        segs: int,
        material: bpy.types.Material,
    ) -> bpy.types.Object:
        bm = bmesh.new()
        prof = [
            (minor_rx, 0.0),
            (minor_rx * 0.5, minor_rz),
            (-minor_rx * 0.5, minor_rz),
            (-minor_rx, 0.0),
            (-minor_rx * 0.5, -minor_rz),
            (minor_rx * 0.5, -minor_rz),
        ]
        rings = []
        for i in range(segs):
            ang = 2.0 * math.pi * i / segs
            ca, sa = math.cos(ang), math.sin(ang)
            rings.append([
                bm.verts.new(Vector(((major_r + px) * ca, (major_r + px) * sa, pz)))
                for px, pz in prof
            ])
        plen = len(prof)
        for i in range(segs):
            inext = (i + 1) % segs
            for j in range(plen):
                jnext = (j + 1) % plen
                bm.faces.new((rings[i][j], rings[inext][j], rings[inext][jnext], rings[i][jnext]))
        return self._create_mesh_object(name, bm, material, parent, smooth=True)

    def _build_star_mote(
        self,
        name: str,
        orbit_radius: float,
        orbit_angle: float,
        base_z: float,
        scale: float,
        phase: float,
        material: bpy.types.Material,
    ) -> StarRecord:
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

        _add_spike(Vector((0.0, 0.0, 1.0)), 1.00, 0.19)
        _add_spike(Vector((1.0, 0.0, 0.0)), 0.78, 0.16)
        _add_spike(Vector((0.0, 1.0, 0.0)), 0.78, 0.16)

        obj = self._create_mesh_object(name, bm, material, self.root, smooth=False)
        obj.location = Vector((orbit_radius * math.cos(orbit_angle), orbit_radius * math.sin(orbit_angle), base_z))
        obj.scale = Vector((scale, scale, scale))
        rec = StarRecord(obj=obj, orbit_radius=orbit_radius, orbit_angle=orbit_angle, base_z=base_z, base_scale=scale, phase=phase)
        self.stars.append(rec)
        return rec

    def _build_exhaust_puff(
        self,
        name: str,
        angle: float,
        base_radius: float,
        base_z: float,
        peak_scale: float,
        delay: int,
        material: bpy.types.Material,
    ) -> PuffRecord:
        bm = bmesh.new()
        # Subdivision 3 for smooth stylized vapor billows
        bmesh.ops.create_icosphere(bm, subdivisions=3, radius=1.0)
        for v in bm.verts:
            bump = 1.0 + 0.11 * math.sin(v.co.x * 4.2 + v.co.y * 3.8) * math.cos(v.co.z * 4.2)
            v.co *= bump
        obj = self._create_mesh_object(name, bm, material, self.root, smooth=True)
        obj.location = Vector((0.0, 0.0, -0.22))
        obj.scale = Vector((0.001, 0.001, 0.001))
        rec = PuffRecord(obj=obj, angle=angle, base_radius=base_radius, base_z=base_z, peak_scale=peak_scale, delay=delay)
        self.puffs.append(rec)
        return rec

    def build_geometry(self, materials: Dict[str, bpy.types.Material]) -> bpy.types.Object:
        self.root = bpy.data.objects.new("RocketRoot", None)
        self.root.empty_display_type = "PLAIN_AXES"
        self.root.empty_display_size = 0.1
        bpy.context.scene.collection.objects.link(self.root)

        self.ship_body = bpy.data.objects.new("Rocket_ShipBody", None)
        self.ship_body.rotation_euler = self.CRUISE_ROT.copy()
        bpy.context.scene.collection.objects.link(self.ship_body)
        self.ship_body.parent = self.root

        self._build_fuselage(materials["hull"])
        self._build_nose_spire(materials["gold"])
        self._build_porthole(materials["gold"], materials["glass"])
        self._build_fins_and_pods(materials["accent"], materials["gold"])
        self._build_engine_nozzle(materials["engine"])

        # Textured fiery outer plasma plume + bright incandescent nozzle-throat core
        self.flame_outer = self._build_flame_plume(
            "Rocket_FlameOuter", 0.092, 0.34, materials["flame_outer"], flutes=6, flute_amp=0.14, z_origin=-0.354
        )
        self.flame_inner = self._build_flame_plume(
            "Rocket_FlameInner", 0.068, 0.14, materials["flame_inner"], flutes=6, flute_amp=0.06, z_origin=-0.348
        )

        self.orbit_pivot = bpy.data.objects.new("Rocket_OrbitPivot", None)
        self.orbit_pivot.location = Vector((0.0, 0.0, 0.04))
        self.orbit_pivot.rotation_euler = Euler((math.radians(22.0), math.radians(-16.0), 0.0), "XYZ")
        bpy.context.scene.collection.objects.link(self.orbit_pivot)
        self.orbit_pivot.parent = self.root

        self.orbit_ring = self._build_torus_ring(
            name="Rocket_OrbitRing",
            parent=self.orbit_pivot,
            major_r=0.355,
            minor_rx=0.008,
            minor_rz=0.0045,
            segs=48,
            material=materials["gold"],
        )

        for i, z_off in enumerate((-0.18, -0.02)):
            ring = self._build_torus_ring(
                name=f"Rocket_BoostRing_{i}",
                parent=self.ship_body,
                major_r=0.175,
                minor_rx=0.009,
                minor_rz=0.004,
                segs=36,
                material=materials["starlight"],
            )
            ring.location = Vector((0.0, 0.0, z_off))
            ring.scale = Vector((0.001, 0.001, 0.001))
            self.boost_rings.append(ring)

        for i in range(8):
            ang = i * (2.0 * math.pi / 8.0) + 0.22
            self._build_exhaust_puff(
                name=f"Rocket_ExhaustPuff_{i}",
                angle=ang,
                base_radius=0.075 + 0.020 * (i % 2),
                base_z=-0.42 - 0.03 * (i % 3),
                peak_scale=0.068 + 0.016 * (i % 3),
                delay=(i % 4) * 2,
                material=materials["cloud"],
            )

        for i in range(8):
            ang = i * (2.0 * math.pi / 8.0) + 0.35
            rad = 0.345 + 0.055 * (1 if i % 2 == 0 else -1)
            z_pos = -0.14 + 0.56 * (i / 7.0)
            sc = 0.024 + 0.008 * (i % 3)
            self._build_star_mote(
                name=f"Rocket_Star_{i}",
                orbit_radius=rad,
                orbit_angle=ang,
                base_z=z_pos,
                scale=sc,
                phase=i * (math.pi / 4.0),
                material=materials["starlight"],
            )

        return self.root

    # ------------------------------------------------------------------
    # 3. Separate NLA Animations: entry (1..61), main (1..91), exit (1..46)
    # ------------------------------------------------------------------
    def _star_main_start_pose(self, st: StarRecord) -> Tuple[Vector, float]:
        z_bob = st.base_z + 0.028 * math.sin(st.phase)
        loc = Vector((st.orbit_radius * math.cos(st.orbit_angle), st.orbit_radius * math.sin(st.orbit_angle), z_bob))
        twinkle = st.base_scale * (0.82 + 0.34 * math.sin(st.phase))
        return loc, twinkle

    def _animate_entry(self) -> None:
        f_start, f_end = 1, 61

        begin_clip_action(self.root, "entry")
        root_keys = [
            (1,  (0.000, 0.0, -0.58), (0.0, 0.0, 0.0), (0.001, 0.001, 0.001)),
            (10, (0.000, 0.0, -0.44), (0.0, 0.0, 0.0), (0.88, 0.88, 0.88)),
            (14, (0.012, 0.0, -0.42), (0.0, 0.0, 0.0), (0.94, 0.94, 0.94)),
            (18, (-0.012, 0.0, -0.40), (0.0, 0.0, 0.0), (0.98, 0.98, 0.98)),
            (22, (0.008, 0.0, -0.36), (0.0, 0.0, 0.0), (1.00, 1.00, 1.00)),
            (36, (0.000, 0.0, -0.02), (0.0, 0.0, 0.0), (1.03, 1.03, 1.03)),
            (48, (0.000, 0.0,  0.07), (0.0, 0.0, 0.0), (1.02, 1.02, 1.02)),
            (61, (0.000, 0.0,  0.00), (0.0, 0.0, 0.0), (1.00, 1.00, 1.00)),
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

        begin_clip_action(self.ship_body, "entry")
        body_keys = [
            (1,  (0.00,  0.00, -math.pi * 0.35)),
            (16, (0.00,  0.00, -0.25)),
            (28, (0.02, -0.04,  0.00)),
            (46, (0.14, -0.23,  0.06)),
            (61, (self.CRUISE_ROT.x, self.CRUISE_ROT.y, self.CRUISE_ROT.z)),
        ]
        for frame, rot in body_keys:
            self.ship_body.rotation_euler = Euler(rot, "XYZ")
            self.ship_body.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.ship_body, "BEZIER")
        push_active_action_to_nla(self.ship_body, "entry", f_start, f_end)

        for flame_obj, surge_z in [(self.flame_outer, 1.48), (self.flame_inner, 1.40)]:
            begin_clip_action(flame_obj, "entry")
            keys = [
                (1,  (0.001, 0.001, 0.001)),
                (10, (0.45,  0.45,  0.30)),
                (18, (1.18,  1.18,  surge_z)),
                (30, (1.24,  1.24,  surge_z * 1.08)),
                (44, (1.06,  1.06,  1.12)),
                (61, (1.00,  1.00,  1.00)),
            ]
            for frame, scl in keys:
                flame_obj.scale = Vector(scl)
                flame_obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(flame_obj, "BEZIER")
            push_active_action_to_nla(flame_obj, "entry", f_start, f_end)

        begin_clip_action(self.orbit_ring, "entry")
        for frame, sc, yaw in [(1, 0.001, -math.pi), (26, 0.001, -math.pi * 0.8), (48, 1.09, 0.12), (61, 1.0, 0.0)]:
            self.orbit_ring.scale = Vector((sc, sc, sc))
            self.orbit_ring.rotation_euler = Euler((0.0, 0.0, yaw), "XYZ")
            self.orbit_ring.keyframe_insert("scale", frame=frame)
            self.orbit_ring.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.orbit_ring, "BEZIER")
        push_active_action_to_nla(self.orbit_ring, "entry", f_start, f_end)

        for idx, ring in enumerate(self.boost_rings):
            begin_clip_action(ring, "entry")
            t0 = 20 + idx * 7
            keys = [
                (1,       0.001),
                (t0,      0.001),
                (t0 + 4,  0.95),
                (t0 + 14, 1.95),
                (t0 + 20, 0.001),
                (f_end,   0.001),
            ]
            for frame, sc in keys:
                ring.scale = Vector((sc, sc, 1.0 if sc > 0.1 else 0.001))
                ring.keyframe_insert("scale", frame=frame)
            set_action_interpolation(ring, "BEZIER")
            push_active_action_to_nla(ring, "entry", f_start, f_end)

        hidden_pos = Vector((0.0, 0.0, -0.22))
        for pf in self.puffs:
            begin_clip_action(pf.obj, "entry")
            t0 = 8 + pf.delay
            p_start = Vector((pf.base_radius * math.cos(pf.angle), pf.base_radius * math.sin(pf.angle), pf.base_z))
            p_mid = Vector(((pf.base_radius + 0.16) * math.cos(pf.angle), (pf.base_radius + 0.16) * math.sin(pf.angle), pf.base_z - 0.10))
            p_end = Vector(((pf.base_radius + 0.28) * math.cos(pf.angle), (pf.base_radius + 0.28) * math.sin(pf.angle), pf.base_z - 0.22))
            keys = [
                (1,       hidden_pos, 0.001),
                (t0,      p_start,    0.001),
                (t0 + 10, p_mid,      pf.peak_scale),
                (t0 + 26, p_end,      0.001),
                (f_end,   hidden_pos, 0.001),
            ]
            for frame, loc, sc in keys:
                pf.obj.location = loc
                pf.obj.scale = Vector((sc, sc, sc))
                pf.obj.keyframe_insert("location", frame=frame)
                pf.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(pf.obj, "BEZIER")
            push_active_action_to_nla(pf.obj, "entry", f_start, f_end)

        for idx, st in enumerate(self.stars):
            begin_clip_action(st.obj, "entry")
            end_loc, end_sc = self._star_main_start_pose(st)
            t0 = 24 + idx * 3
            t_peak = min(56, t0 + 12)
            for frame, loc, sc in [
                (1,      end_loc + Vector((0.0, 0.0, -0.10)), 0.001),
                (t0,     end_loc + Vector((0.0, 0.0, -0.08)), 0.001),
                (t_peak, end_loc + Vector((0.0, 0.0,  0.02)), end_sc * 1.32),
                (f_end,  end_loc, end_sc),
            ]:
                st.obj.location = loc
                st.obj.rotation_euler = Euler((0.0, 0.0, 0.0), "XYZ")
                st.obj.scale = Vector((sc, sc, sc))
                st.obj.keyframe_insert("location", frame=frame)
                st.obj.keyframe_insert("rotation_euler", frame=frame)
                st.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(st.obj, "BEZIER")
            push_active_action_to_nla(st.obj, "entry", f_start, f_end)

    def _animate_main(self) -> None:
        f_start, f_end = 1, 91
        duration = f_end - f_start

        begin_clip_action(self.root, "main")
        for i in range(13):
            frac = i / 12.0
            frame = f_start + round(frac * duration)
            theta = frac * 2.0 * math.pi
            self.root.location = Vector((0.016 * math.sin(theta), 0.0, 0.034 * math.sin(theta)))
            self.root.rotation_euler = Euler((0.0, 0.0, 0.0), "XYZ")
            self.root.scale = Vector((1.0, 1.0, 1.0))
            self.root.keyframe_insert("location", frame=frame)
            self.root.keyframe_insert("rotation_euler", frame=frame)
            self.root.keyframe_insert("scale", frame=frame)
        set_action_interpolation(self.root, "BEZIER")
        push_active_action_to_nla(self.root, "main", f_start, f_end)

        begin_clip_action(self.ship_body, "main")
        for i in range(13):
            frac = i / 12.0
            frame = f_start + round(frac * duration)
            theta = frac * 2.0 * math.pi
            pitch = self.CRUISE_ROT.x + 0.055 * math.sin(theta)
            roll = self.CRUISE_ROT.y + 0.075 * math.sin(theta * 2.0)
            yaw = 0.42 * math.sin(theta)
            self.ship_body.rotation_euler = Euler((pitch, roll, yaw), "XYZ")
            self.ship_body.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.ship_body, "BEZIER")
        push_active_action_to_nla(self.ship_body, "main", f_start, f_end)

        for flame_obj, amp_xy, amp_z, phase in [
            (self.flame_outer, 0.08, 0.16, 0.0),
            (self.flame_inner, 0.10, 0.18, 0.8),
        ]:
            begin_clip_action(flame_obj, "main")
            steps = 24
            for i in range(steps + 1):
                frac = i / steps
                frame = f_start + round(frac * duration)
                w = frac * 12.0 * math.pi
                if i in (0, steps):
                    sx, sz = 1.0, 1.0
                else:
                    sx = 1.0 + amp_xy * math.sin(w + phase)
                    sz = 1.0 + amp_z * math.sin(w + phase)
                flame_obj.scale = Vector((sx, sx, sz))
                flame_obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(flame_obj, "BEZIER")
            push_active_action_to_nla(flame_obj, "main", f_start, f_end)

        begin_clip_action(self.orbit_ring, "main")
        for i in range(5):
            frac = i / 4.0
            frame = f_start + round(frac * duration)
            self.orbit_ring.scale = Vector((1.0, 1.0, 1.0))
            self.orbit_ring.rotation_euler = Euler((0.0, 0.0, frac * 2.0 * math.pi), "XYZ")
            self.orbit_ring.keyframe_insert("scale", frame=frame)
            self.orbit_ring.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.orbit_ring, "LINEAR")
        push_active_action_to_nla(self.orbit_ring, "main", f_start, f_end)

        # Park launch-only boost rings and vapor puffs cleanly inside the hull so zero stray pixels appear
        for ring in self.boost_rings:
            begin_clip_action(ring, "main")
            for frame in (f_start, f_end):
                ring.scale = Vector((0.001, 0.001, 0.001))
                ring.keyframe_insert("scale", frame=frame)
            push_active_action_to_nla(ring, "main", f_start, f_end)

        hidden_pos = Vector((0.0, 0.0, -0.22))
        for pf in self.puffs:
            begin_clip_action(pf.obj, "main")
            for frame in (f_start, f_end):
                pf.obj.location = hidden_pos
                pf.obj.scale = Vector((0.001, 0.001, 0.001))
                pf.obj.keyframe_insert("location", frame=frame)
                pf.obj.keyframe_insert("scale", frame=frame)
            push_active_action_to_nla(pf.obj, "main", f_start, f_end)

        for st in self.stars:
            begin_clip_action(st.obj, "main")
            steps = 16
            for i in range(steps + 1):
                frac = i / steps
                frame = f_start + round(frac * duration)
                ang = st.orbit_angle + frac * 2.0 * math.pi
                if i in (0, steps):
                    loc, twinkle = self._star_main_start_pose(st)
                    spin_z = 2.0 * math.pi if i == steps else 0.0
                else:
                    z_bob = st.base_z + 0.028 * math.sin(frac * 4.0 * math.pi + st.phase)
                    loc = Vector((st.orbit_radius * math.cos(ang), st.orbit_radius * math.sin(ang), z_bob))
                    twinkle = st.base_scale * (0.82 + 0.34 * math.sin(frac * 4.0 * math.pi + st.phase))
                    spin_z = frac * 2.0 * math.pi
                st.obj.location = loc
                st.obj.rotation_euler = Euler((0.0, 0.0, spin_z), "XYZ")
                st.obj.scale = Vector((twinkle, twinkle, twinkle))
                st.obj.keyframe_insert("location", frame=frame)
                st.obj.keyframe_insert("rotation_euler", frame=frame)
                st.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(st.obj, "BEZIER")
            set_action_interpolation(st.obj, "LINEAR", data_path_filter="rotation_euler", index_filter=2)
            push_active_action_to_nla(st.obj, "main", f_start, f_end)

    def _animate_exit(self) -> None:
        f_start, f_end = 1, 46

        begin_clip_action(self.root, "exit")
        root_keys = [
            (1,  (0.0, 0.0,  0.00), (0.0, 0.0, 0.0), (1.00, 1.00, 1.00)),
            (11, (0.0, 0.0, -0.10), (0.0, 0.0, 0.0), (1.05, 1.05, 0.96)),
            (22, (0.0, 0.0,  0.16), (0.0, 0.0, 0.0), (0.98, 0.98, 1.12)),
            (35, (0.0, 0.0,  0.72), (0.0, 0.0, 0.0), (0.55, 0.55, 0.72)),
            (46, (0.0, 0.0,  1.25), (0.0, 0.0, 0.0), (0.001, 0.001, 0.001)),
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

        begin_clip_action(self.ship_body, "exit")
        for frame, rot in [
            (1,  (self.CRUISE_ROT.x, self.CRUISE_ROT.y, 0.0)),
            (11, (0.04, -0.05, 0.0)),
            (24, (0.00,  0.00, math.pi * 0.6)),
            (46, (0.00,  0.00, math.pi * 2.0)),
        ]:
            self.ship_body.rotation_euler = Euler(rot, "XYZ")
            self.ship_body.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.ship_body, "BEZIER")
        push_active_action_to_nla(self.ship_body, "exit", f_start, f_end)

        for flame_obj, boost_z in [(self.flame_outer, 2.35), (self.flame_inner, 2.20)]:
            begin_clip_action(flame_obj, "exit")
            for frame, scl in [
                (1,  (1.00, 1.00, 1.00)),
                (9,  (0.78, 0.78, 0.65)),
                (18, (1.35, 1.35, boost_z)),
                (34, (1.10, 1.10, boost_z * 1.1)),
                (46, (0.001, 0.001, 0.001)),
            ]:
                flame_obj.scale = Vector(scl)
                flame_obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(flame_obj, "BEZIER")
            push_active_action_to_nla(flame_obj, "exit", f_start, f_end)

        begin_clip_action(self.orbit_ring, "exit")
        for frame, sc, yaw in [(1, 1.0, 0.0), (13, 1.25, 0.6), (32, 0.001, math.pi * 1.4), (46, 0.001, math.pi * 1.4)]:
            self.orbit_ring.scale = Vector((sc, sc, sc))
            self.orbit_ring.rotation_euler = Euler((0.0, 0.0, yaw), "XYZ")
            self.orbit_ring.keyframe_insert("scale", frame=frame)
            self.orbit_ring.keyframe_insert("rotation_euler", frame=frame)
        set_action_interpolation(self.orbit_ring, "BEZIER")
        push_active_action_to_nla(self.orbit_ring, "exit", f_start, f_end)

        for idx, ring in enumerate(self.boost_rings):
            begin_clip_action(ring, "exit")
            t0 = 11 + idx * 5
            for frame, sc in [
                (1,       0.001),
                (t0,      0.001),
                (t0 + 4,  1.10),
                (t0 + 16, 2.55),
                (t0 + 23, 0.001),
                (f_end,   0.001),
            ]:
                ring.scale = Vector((sc, sc, 1.0 if sc > 0.1 else 0.001))
                ring.keyframe_insert("scale", frame=frame)
            set_action_interpolation(ring, "BEZIER")
            push_active_action_to_nla(ring, "exit", f_start, f_end)

        hidden_pos = Vector((0.0, 0.0, -0.22))
        for pf in self.puffs:
            begin_clip_action(pf.obj, "exit")
            t0 = 10 + pf.delay
            p_start = Vector((pf.base_radius * math.cos(pf.angle), pf.base_radius * math.sin(pf.angle), -0.35))
            p_mid = Vector(((pf.base_radius + 0.18) * math.cos(pf.angle), (pf.base_radius + 0.18) * math.sin(pf.angle), -0.52))
            p_end = Vector(((pf.base_radius + 0.30) * math.cos(pf.angle), (pf.base_radius + 0.30) * math.sin(pf.angle), -0.70))
            for frame, loc, sc in [
                (1,       hidden_pos, 0.001),
                (t0,      p_start,    0.001),
                (t0 + 8,  p_mid,      pf.peak_scale * 1.15),
                (t0 + 22, p_end,      0.001),
                (f_end,   hidden_pos, 0.001),
            ]:
                pf.obj.location = loc
                pf.obj.scale = Vector((sc, sc, sc))
                pf.obj.keyframe_insert("location", frame=frame)
                pf.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(pf.obj, "BEZIER")
            push_active_action_to_nla(pf.obj, "exit", f_start, f_end)

        for st in self.stars:
            begin_clip_action(st.obj, "exit")
            p0, sc0 = self._star_main_start_pose(st)
            radial = Vector((p0.x, p0.y, 0.0)).normalized()
            for frame, loc, sc in [
                (1,  p0, sc0),
                (14, p0 + radial * 0.12 + Vector((0.0, 0.0, -0.06)), sc0 * 1.40),
                (34, p0 + radial * 0.28 + Vector((0.0, 0.0, -0.22)), 0.001),
                (46, p0 + radial * 0.30 + Vector((0.0, 0.0, -0.25)), 0.001),
            ]:
                st.obj.location = loc
                st.obj.scale = Vector((sc, sc, sc))
                st.obj.keyframe_insert("location", frame=frame)
                st.obj.keyframe_insert("scale", frame=frame)
            set_action_interpolation(st.obj, "BEZIER")
            push_active_action_to_nla(st.obj, "exit", f_start, f_end)

    def build_animations(self) -> None:
        self._animate_entry()
        self._animate_main()
        self._animate_exit()

    def preview_shots(self):
        return [
            ("preview_entry.png", "entry", 24, (0.0, -2.05, 0.30), (0.0, 0.0, -0.14)),
            ("preview_main.png", "main", 18, (0.0, -1.96, 0.38), (0.0, 0.0, 0.02)),
            ("preview_closeup.png", "main", 36, (0.0, -1.08, 0.34), (0.0, 0.0, 0.10)),
            ("preview_exit.png", "exit", 18, (0.0, -2.12, 0.34), (0.0, 0.0, -0.04)),
        ]
