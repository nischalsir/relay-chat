"""Core Blender utilities for Relay's 3D virtual gift pipeline."""

from __future__ import annotations

import struct
import zlib
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

import bpy
import numpy as np
from mathutils import Vector


def reset_scene(fps: int = 30) -> None:
    """Reset Blender to a clean empty scene configured for mobile glTF assets."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.fps = fps
    scene.render.fps_base = 1.0
    scene.frame_start = 1
    scene.frame_end = 91
    scene.frame_set(1)
    scene.unit_settings.system = "METRIC"
    scene.unit_settings.scale_length = 1.0


def set_smooth_shading(mesh: bpy.types.Mesh) -> None:
    """Apply smooth polygon shading safely across Blender 3.6, 4.x, and 5.x."""
    if len(mesh.polygons) > 0:
        mesh.polygons.foreach_set("use_smooth", [True] * len(mesh.polygons))
    mesh.update()


def set_bsdf_input(bsdf: bpy.types.Node, names: Sequence[str], value) -> bool:
    """Set the first matching Principled BSDF socket name for version safety."""
    for name in names:
        sock = bsdf.inputs.get(name)
        if sock is not None:
            sock.default_value = value
            return True
    return False


def _encode_png_rgba8(rgba_array: np.ndarray) -> bytes:
    """Encode (H, W, 4) float32 [0..1] (UV v=0 bottom) into a verified 8-bit RGBA PNG."""
    # Flip rows so UV v=0 sits at image bottom (PNG row 0 is top)
    img_u8 = np.clip(np.round(rgba_array[::-1] * 255.0), 0, 255).astype(np.uint8)
    height, width, channels = img_u8.shape
    if channels != 4:
        raise ValueError(f"Expected 4 RGBA channels, got {channels}")

    filter_col = np.zeros((height, 1), dtype=np.uint8)
    raw = np.hstack([filter_col, img_u8.reshape(height, width * 4)]).tobytes()
    compressed = zlib.compress(raw, level=6)

    def _chunk(tag: bytes, payload: bytes) -> bytes:
        crc = zlib.crc32(tag + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + tag + payload + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + _chunk(b"IHDR", ihdr)
        + _chunk(b"IDAT", compressed)
        + _chunk(b"IEND", b"")
    )


def create_packed_image(
    name: str,
    rgba_array: np.ndarray,
    output_dir: Path,
    colorspace: str = "sRGB",
) -> bpy.types.Image:
    """Write a verified 8-bit RGBA PNG to disk, load into Blender, and pack into the asset."""
    tex_dir = output_dir / "textures"
    tex_dir.mkdir(parents=True, exist_ok=True)
    tex_path = tex_dir / f"{name}.png"

    png_bytes = _encode_png_rgba8(rgba_array)
    tex_path.write_bytes(png_bytes)

    img = bpy.data.images.load(str(tex_path), check_existing=False)
    img.name = name
    try:
        img.colorspace_settings.name = colorspace
    except Exception:
        pass
    img.pack()
    return img


def create_pbr_material(
    name: str,
    base_color: Tuple[float, float, float, float] = (0.8, 0.8, 0.8, 1.0),
    metallic: float = 0.0,
    roughness: float = 0.5,
    emission_color: Optional[Tuple[float, float, float, float]] = None,
    emission_strength: float = 0.0,
    double_sided: bool = False,
    albedo_image: Optional[bpy.types.Image] = None,
    roughness_image: Optional[bpy.types.Image] = None,
    coat_weight: float = 0.0,
    coat_roughness: float = 0.1,
) -> bpy.types.Material:
    """Build a glTF 2.0-compatible Principled BSDF material."""
    mat = bpy.data.materials.new(name=name)
    mat.use_nodes = True
    mat.use_backface_culling = not double_sided

    nodes = mat.node_tree.nodes
    links = mat.node_tree.links
    nodes.clear()

    out_node = nodes.new("ShaderNodeOutputMaterial")
    out_node.location = (360, 0)

    bsdf = nodes.new("ShaderNodeBsdfPrincipled")
    bsdf.location = (0, 0)
    links.new(bsdf.outputs["BSDF"], out_node.inputs["Surface"])

    set_bsdf_input(bsdf, ("Base Color",), base_color)
    set_bsdf_input(bsdf, ("Metallic",), metallic)
    set_bsdf_input(bsdf, ("Roughness",), roughness)

    if coat_weight > 0.0:
        set_bsdf_input(bsdf, ("Coat Weight", "Clearcoat"), coat_weight)
        set_bsdf_input(bsdf, ("Coat Roughness", "Clearcoat Roughness"), coat_roughness)

    if emission_color is not None and emission_strength > 0.0:
        set_bsdf_input(bsdf, ("Emission Color", "Emission"), emission_color)
        set_bsdf_input(bsdf, ("Emission Strength",), emission_strength)

    if albedo_image is not None:
        tex_node = nodes.new("ShaderNodeTexImage")
        tex_node.location = (-360, 140)
        tex_node.image = albedo_image
        links.new(tex_node.outputs["Color"], bsdf.inputs["Base Color"])

    if roughness_image is not None:
        rough_node = nodes.new("ShaderNodeTexImage")
        rough_node.location = (-360, -160)
        rough_node.image = roughness_image
        links.new(rough_node.outputs["Color"], bsdf.inputs["Roughness"])

    return mat


def get_action_fcurves(action: bpy.types.Action, slot=None) -> List:
    """Retrieve F-Curves compatibly across Blender 3.6-4.3 and Blender 4.4-5.x Action Slots."""
    if hasattr(action, "fcurves"):
        return list(action.fcurves)
    try:
        from bpy_extras import anim_utils

        if slot is not None:
            cb = anim_utils.action_get_channelbag_for_slot(action, slot)
            if cb is not None:
                return list(cb.fcurves)
        for layer in getattr(action, "layers", []):
            for strip in getattr(layer, "strips", []):
                for cb in getattr(strip, "channelbags", []):
                    return list(cb.fcurves)
    except Exception:
        pass
    return []


def begin_clip_action(obj: bpy.types.Object, clip_name: str) -> bpy.types.Action:
    """Create and bind a fresh Action to an object for a named animation clip."""
    if obj.animation_data is None:
        obj.animation_data_create()
    action = bpy.data.actions.new(name=f"{obj.name}__{clip_name}")
    obj.animation_data.action = action
    return action


def set_action_interpolation(
    obj: bpy.types.Object,
    interpolation: str = "BEZIER",
    data_path_filter: Optional[str] = None,
    index_filter: Optional[int] = None,
) -> None:
    """Set keyframe interpolation on the active action (Blender 3.6-5.x safe)."""
    ad = obj.animation_data
    if ad is None or ad.action is None:
        return
    slot = getattr(ad, "action_slot", None)
    for fc in get_action_fcurves(ad.action, slot):
        if data_path_filter is not None and fc.data_path != data_path_filter:
            continue
        if index_filter is not None and fc.array_index != index_filter:
            continue
        for kp in fc.keyframe_points:
            kp.interpolation = interpolation
        fc.update()


def push_active_action_to_nla(
    obj: bpy.types.Object,
    clip_name: str,
    start_frame: int,
    end_frame: int,
) -> None:
    """Push the object's active action onto a named NLA track so glTF exports distinct clips."""
    ad = obj.animation_data
    if ad is None or ad.action is None:
        return

    action = ad.action
    slot = getattr(ad, "action_slot", None)

    track = ad.nla_tracks.new()
    track.name = clip_name
    track.mute = False

    strip = track.strips.new(name=clip_name, start=start_frame, action=action)
    if hasattr(strip, "action_slot") and slot is not None:
        try:
            strip.action_slot = slot
        except Exception:
            pass

    strip.action_frame_start = float(start_frame)
    strip.action_frame_end = float(end_frame)
    strip.frame_start = float(start_frame)
    strip.frame_end = float(end_frame)
    strip.extrapolation = "NOTHING"

    ad.action = None


def finalize_all_nla_tracks(objects: Iterable[bpy.types.Object]) -> None:
    """Ensure every animated object has no active override action and all NLA tracks are unmuted."""
    for obj in objects:
        ad = obj.animation_data
        if ad is None:
            continue
        ad.action = None
        for track in ad.nla_tracks:
            track.mute = False


def export_glb(filepath: Path, root_objects: Sequence[bpy.types.Object]) -> None:
    """Export the gift hierarchy to glTF 2.0 (.glb) with separate NLA animations."""
    filepath.parent.mkdir(parents=True, exist_ok=True)

    bpy.ops.object.select_all(action="DESELECT")
    selected_objs: List[bpy.types.Object] = []

    def _select_recursive(o: bpy.types.Object) -> None:
        o.select_set(True)
        selected_objs.append(o)
        for child in o.children:
            _select_recursive(child)

    for root in root_objects:
        _select_recursive(root)

    if selected_objs:
        bpy.context.view_layer.objects.active = selected_objs[0]

    finalize_all_nla_tracks(selected_objs)

    supported_props = set(bpy.ops.export_scene.gltf.get_rna_type().properties.keys())
    desired_kwargs: Dict[str, object] = {
        "filepath": str(filepath),
        "export_format": "GLB",
        "use_selection": True,
        "export_yup": True,
        "export_apply": False,
        "export_texcoords": True,
        "export_normals": True,
        "export_tangents": False,
        "export_materials": "EXPORT",
        "export_image_format": "AUTO",
        "export_animations": True,
        "export_animation_mode": "NLA_TRACKS",
        "export_nla_strips": True,
        "export_frame_range": False,
        "export_frame_step": 1,
        "export_force_sampling": True,
        "export_optimize_animation_size": True,
        "export_draco_mesh_compression_enable": False,
        "export_cameras": False,
        "export_lights": False,
    }
    filtered_kwargs = {k: v for k, v in desired_kwargs.items() if k in supported_props}
    bpy.ops.export_scene.gltf(**filtered_kwargs)


def _pick_render_engine(scene: bpy.types.Scene) -> str:
    """Select the fastest available shaded render engine across Blender 3.6-5.x."""
    available = {item.identifier for item in scene.render.bl_rna.properties["engine"].enum_items}
    for candidate in ("BLENDER_EEVEE_NEXT", "BLENDER_EEVEE", "CYCLES"):
        if candidate in available:
            return candidate
    return next(iter(available))


def render_studio_previews(
    output_dir: Path,
    clip_frames: Sequence[Tuple[str, str, int]],
    camera_location: Tuple[float, float, float] = (0.0, -1.28, 0.56),
    target_location: Tuple[float, float, float] = (0.0, 0.0, 0.08),
    resolution: int = 768,
) -> List[Path]:
    """Render clean studio preview PNGs of specified NLA clips at specific frames."""
    scene = bpy.context.scene
    scene.render.engine = _pick_render_engine(scene)
    scene.render.resolution_x = resolution
    scene.render.resolution_y = resolution
    scene.render.resolution_percentage = 100
    scene.render.image_settings.file_format = "PNG"
    scene.render.film_transparent = False

    if scene.render.engine == "CYCLES":
        scene.cycles.samples = 32
        scene.cycles.device = "CPU"

    world = bpy.data.worlds.new("RelayStudioWorld")
    scene.world = world
    world.use_nodes = True
    bg = world.node_tree.nodes.get("Background")
    if bg is not None:
        bg.inputs[0].default_value = (0.032, 0.034, 0.055, 1.0)
        bg.inputs[1].default_value = 0.9

    cam_data = bpy.data.cameras.new("StudioCam")
    cam_data.lens = 58.0
    cam_obj = bpy.data.objects.new("StudioCam", cam_data)
    scene.collection.objects.link(cam_obj)
    scene.camera = cam_obj

    lights_spec = [
        ("KeyLight", "AREA", (1.15, -1.05, 1.45), 115.0, (1.0, 0.95, 0.90), 1.1),
        ("FillLight", "AREA", (-1.30, -0.85, 0.75), 55.0, (0.88, 0.93, 1.0), 1.6),
        ("RimLight", "AREA", (0.15, 1.30, 1.25), 95.0, (1.0, 0.82, 0.72), 1.0),
        ("UnderBounce", "AREA", (0.0, -0.80, -0.65), 24.0, (1.0, 0.88, 0.85), 1.4),
    ]
    for lname, ltype, loc, energy, color, size in lights_spec:
        ldata = bpy.data.lights.new(lname, type=ltype)
        ldata.energy = energy
        ldata.color = color
        if hasattr(ldata, "size"):
            ldata.size = size
        lobj = bpy.data.objects.new(lname, ldata)
        scene.collection.objects.link(lobj)
        lobj.location = Vector(loc)
        ldir = Vector(target_location) - lobj.location
        lobj.rotation_euler = ldir.to_track_quat("-Z", "Y").to_euler()

    rendered_paths: List[Path] = []
    animated_objs = [o for o in bpy.data.objects if o.animation_data and o.animation_data.nla_tracks]

    for shot in clip_frames:
        if len(shot) == 5:
            filename, clip_name, frame, cam_loc, tgt_loc = shot
        else:
            filename, clip_name, frame = shot
            cam_loc, tgt_loc = camera_location, target_location

        cam_obj.location = Vector(cam_loc)
        direction = Vector(tgt_loc) - cam_obj.location
        cam_obj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()

        for o in animated_objs:
            for tr in o.animation_data.nla_tracks:
                tr.mute = (tr.name != clip_name)
        scene.frame_set(frame)
        bpy.context.view_layer.update()

        out_path = output_dir / filename
        scene.render.filepath = str(out_path)
        bpy.ops.render.render(write_still=True)
        rendered_paths.append(out_path)

    finalize_all_nla_tracks(animated_objs)
    return rendered_paths