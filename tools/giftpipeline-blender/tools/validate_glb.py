"""Standalone glTF 2.0 (.glb) binary validator for Relay 3D virtual gifts."""

from __future__ import annotations

import argparse
import json
import struct
import sys
import zlib
from pathlib import Path
from typing import Any, Dict, List, Tuple

PROJECT_ROOT = Path(__file__).resolve().parent.parent

ALLOWED_EXTENSIONS = {
    "KHR_materials_clearcoat",
    "KHR_materials_ior",
    "KHR_materials_specular",
    "KHR_materials_emissive_strength",
    "KHR_materials_sheen",
    "KHR_materials_unlit",
    "KHR_texture_transform",
}


def parse_glb(glb_path: Path) -> Tuple[Dict[str, Any], bytes]:
    data = glb_path.read_bytes()
    if len(data) < 20:
        raise ValueError("File too small to be a valid GLB container.")

    magic, version, total_length = struct.unpack("<4sII", data[:12])
    if magic != b"glTF":
        raise ValueError(f"Invalid GLB magic header: {magic!r}")
    if version != 2:
        raise ValueError(f"Expected glTF version 2, got {version}")
    if total_length != len(data):
        raise ValueError(f"GLB header length ({total_length}) != file size ({len(data)})")

    offset = 12
    gltf_json: Dict[str, Any] | None = None
    bin_chunk = b""

    while offset < len(data):
        chunk_len, chunk_type = struct.unpack("<II", data[offset : offset + 8])
        chunk_data = data[offset + 8 : offset + 8 + chunk_len]
        offset += 8 + chunk_len
        if chunk_type == 0x4E4F534A:
            gltf_json = json.loads(chunk_data.decode("utf-8"))
        elif chunk_type == 0x004E4942:
            bin_chunk = chunk_data

    if gltf_json is None:
        raise ValueError("Missing JSON chunk in GLB.")
    return gltf_json, bin_chunk


def read_accessor_scalar_minmax(
    gltf: Dict[str, Any], bin_chunk: bytes, accessor_idx: int
) -> Tuple[float, float]:
    acc = gltf["accessors"][accessor_idx]
    if "min" in acc and "max" in acc:
        return float(acc["min"][0]), float(acc["max"][0])

    bv = gltf["bufferViews"][acc["bufferView"]]
    byte_offset = bv.get("byteOffset", 0) + acc.get("byteOffset", 0)
    count = acc["count"]
    vals = struct.unpack_from(f"<{count}f", bin_chunk, byte_offset)
    return min(vals), max(vals)


def inspect_png_info(raw: bytes) -> Dict[str, Any]:
    """Decode PNG IHDR + unfiltered scanlines to verify dimensions and true RGB pixel data."""
    if len(raw) < 26 or raw[:8] != b"\x89PNG\r\n\x1a\n":
        return {"width": 0, "height": 0, "non_blank": False, "unique_sample_bytes": 0, "min_rgb": 0, "max_rgb": 0}

    w, h, bit_depth, color_type = struct.unpack(">IIBB", raw[16:26])
    channels_map = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}
    channels = channels_map.get(color_type, 4)
    rgb_channels = 3 if color_type in (2, 6) else 1
    bpp = channels * max(1, bit_depth // 8)
    stride = w * bpp

    idat_parts: List[bytes] = []
    pos = 8
    while pos + 8 <= len(raw):
        clen, ctype = struct.unpack(">I4s", raw[pos : pos + 8])
        cdata = raw[pos + 8 : pos + 8 + clen]
        pos += 12 + clen
        if ctype == b"IDAT":
            idat_parts.append(cdata)
        elif ctype == b"IEND":
            break

    non_blank = False
    unique_rgb: set[int] = set()
    min_rgb = 255
    max_rgb = 0

    if idat_parts and bit_depth == 8 and stride > 0:
        try:
            decompressed = zlib.decompress(b"".join(idat_parts))
            expected_len = h * (1 + stride)
            if len(decompressed) >= expected_len:
                prev = bytearray(stride)
                row_step = max(1, h // 64)
                col_step = max(1, w // 64)

                for y in range(h):
                    base = y * (1 + stride)
                    ftype = decompressed[base]
                    row = bytearray(decompressed[base + 1 : base + 1 + stride])

                    if ftype == 1:  # Sub
                        for i in range(bpp, stride):
                            row[i] = (row[i] + row[i - bpp]) & 0xFF
                    elif ftype == 2:  # Up
                        for i in range(stride):
                            row[i] = (row[i] + prev[i]) & 0xFF
                    elif ftype == 3:  # Average
                        for i in range(stride):
                            a = row[i - bpp] if i >= bpp else 0
                            row[i] = (row[i] + ((a + prev[i]) >> 1)) & 0xFF
                    elif ftype == 4:  # Paeth
                        for i in range(stride):
                            a = row[i - bpp] if i >= bpp else 0
                            b = prev[i]
                            c = prev[i - bpp] if i >= bpp else 0
                            p = a + b - c
                            pa = abs(p - a)
                            pb = abs(p - b)
                            pc = abs(p - c)
                            pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                            row[i] = (row[i] + pr) & 0xFF

                    if y % row_step == 0:
                        for x in range(0, w, col_step):
                            p0 = x * bpp
                            for ch in range(rgb_channels):
                                val = row[p0 + ch]
                                unique_rgb.add(val)
                                if val < min_rgb:
                                    min_rgb = val
                                if val > max_rgb:
                                    max_rgb = val

                    prev = row

                non_blank = (max_rgb > 0) and (len(unique_rgb) > 4)
        except Exception:
            non_blank = False

    return {
        "width": w,
        "height": h,
        "bit_depth": bit_depth,
        "color_type": color_type,
        "non_blank": non_blank,
        "unique_sample_bytes": len(unique_rgb),
        "min_rgb": min_rgb if unique_rgb else 0,
        "max_rgb": max_rgb,
    }


def validate_gift_glb(gift_id: str, glb_path: Path) -> Dict[str, Any]:
    manifest = json.loads((PROJECT_ROOT / "catalog" / "gifts_manifest.json").read_text(encoding="utf-8"))
    if gift_id not in manifest["gifts"]:
        raise ValueError(f"Gift '{gift_id}' not found in manifest.")

    gift_cfg = manifest["gifts"][gift_id]
    tier = gift_cfg["tier"]
    budget = manifest["tier_budgets"][tier]
    required_anims = set(manifest["required_animations"])

    errors: List[str] = []
    warnings: List[str] = []

    if not glb_path.exists():
        raise FileNotFoundError(f"GLB file not found: {glb_path}")

    file_size = glb_path.stat().st_size
    if file_size > budget["max_file_size_bytes"]:
        errors.append(
            f"GLB size {file_size:,} bytes exceeds {tier} limit ({budget['max_file_size_bytes']:,} bytes)."
        )

    gltf, bin_chunk = parse_glb(glb_path)

    exts_required = set(gltf.get("extensionsRequired", []))
    disallowed_req = exts_required - ALLOWED_EXTENSIONS
    if disallowed_req:
        errors.append(f"Unsupported required glTF extensions for Android Filament: {sorted(disallowed_req)}")

    total_triangles = 0
    primitives_without_normals = 0
    primitives_without_uvs = 0
    accessors = gltf.get("accessors", [])

    for mesh in gltf.get("meshes", []):
        for prim in mesh.get("primitives", []):
            attrs = prim.get("attributes", {})
            if "NORMAL" not in attrs:
                primitives_without_normals += 1
            if "TEXCOORD_0" not in attrs:
                primitives_without_uvs += 1

            mode = prim.get("mode", 4)
            if mode == 4:
                if "indices" in prim:
                    idx_count = accessors[prim["indices"]]["count"]
                    total_triangles += idx_count // 3
                elif "POSITION" in attrs:
                    pos_count = accessors[attrs["POSITION"]]["count"]
                    total_triangles += pos_count // 3

    if total_triangles == 0:
        errors.append("GLB contains 0 triangles.")
    elif total_triangles > budget["max_triangles"]:
        errors.append(f"Triangle count {total_triangles:,} exceeds {tier} limit ({budget['max_triangles']:,}).")
    if primitives_without_normals > 0:
        errors.append(f"{primitives_without_normals} mesh primitive(s) missing vertex normals.")
    if primitives_without_uvs > 0:
        warnings.append(f"{primitives_without_uvs} mesh primitive(s) have no TEXCOORD_0 (OK for untextured parts).")

    materials = gltf.get("materials", [])
    if len(materials) == 0:
        errors.append("No PBR materials found in GLB.")
    elif len(materials) > budget["max_materials"]:
        errors.append(f"Material count {len(materials)} exceeds {tier} limit ({budget['max_materials']}).")

    material_summary = []
    for m in materials:
        pbr = m.get("pbrMetallicRoughness", {})
        material_summary.append(
            {
                "name": m.get("name", "<unnamed>"),
                "doubleSided": bool(m.get("doubleSided", False)),
                "hasBaseColorTexture": "baseColorTexture" in pbr,
                "hasMetallicRoughnessTexture": "metallicRoughnessTexture" in pbr,
                "hasEmissive": any(c > 0 for c in m.get("emissiveFactor", [0, 0, 0])),
            }
        )

    images = gltf.get("images", [])
    buffer_views = gltf.get("bufferViews", [])
    texture_summary = []
    if len(images) == 0:
        errors.append("No embedded textures found in GLB.")

    for idx, img in enumerate(images):
        if "bufferView" not in img:
            errors.append(f"Image #{idx} ({img.get('name', '')}) is not embedded in GLB bufferView.")
            continue
        bv = buffer_views[img["bufferView"]]
        start = bv.get("byteOffset", 0)
        length = bv["byteLength"]
        raw = bin_chunk[start : start + length]
        png_info = inspect_png_info(raw)
        w, h = png_info["width"], png_info["height"]
        if max(w, h) > budget["max_texture_size"]:
            errors.append(
                f"Texture '{img.get('name', idx)}' ({w}x{h}) exceeds {tier} limit ({budget['max_texture_size']}px)."
            )
        if not png_info["non_blank"]:
            errors.append(
                f"Texture '{img.get('name', idx)}' appears blank or uniform (unique RGB values={png_info['unique_sample_bytes']}, range={png_info['min_rgb']}..{png_info['max_rgb']})."
            )
        texture_summary.append(
            {
                "name": img.get("name", f"image_{idx}"),
                "mimeType": img.get("mimeType", "unknown"),
                "bytes": length,
                "width": w,
                "height": h,
                "non_blank": png_info["non_blank"],
                "unique_sample_bytes": png_info["unique_sample_bytes"],
                "rgb_range": [png_info["min_rgb"], png_info["max_rgb"]],
            }
        )

    animations = gltf.get("animations", [])
    found_anims: Dict[str, Dict[str, Any]] = {}
    for anim in animations:
        name = anim.get("name", "")
        channels = anim.get("channels", [])
        samplers = anim.get("samplers", [])
        min_t, max_t = float("inf"), 0.0
        for s in samplers:
            t0, t1 = read_accessor_scalar_minmax(gltf, bin_chunk, s["input"])
            min_t = min(min_t, t0)
            max_t = max(max_t, t1)
        duration = round(max(0.0, max_t - (min_t if min_t != float("inf") else 0.0)), 3)
        found_anims[name] = {
            "channels": len(channels),
            "samplers": len(samplers),
            "duration_sec": duration,
        }
        if len(channels) == 0 or duration <= 0.0:
            errors.append(f"Animation '{name}' has empty channels or zero duration.")

    missing_anims = required_anims - set(found_anims.keys())
    if missing_anims:
        errors.append(f"Missing required animation clip(s): {sorted(missing_anims)}")

    report = {
        "gift_id": gift_id,
        "tier": tier,
        "glb_path": str(glb_path),
        "status": "PASS" if not errors else "FAIL",
        "metrics": {
            "file_size_bytes": file_size,
            "file_size_kb": round(file_size / 1024.0, 1),
            "triangles": total_triangles,
            "meshes": len(gltf.get("meshes", [])),
            "nodes": len(gltf.get("nodes", [])),
            "materials": len(materials),
            "embedded_textures": len(images),
            "extensions_used": gltf.get("extensionsUsed", []),
            "extensions_required": gltf.get("extensionsRequired", []),
        },
        "animations": found_anims,
        "materials": material_summary,
        "textures": texture_summary,
        "warnings": warnings,
        "errors": errors,
    }
    return report


def main() -> None:
    argv = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else sys.argv[1:]
    parser = argparse.ArgumentParser(description="Validate an exported Relay gift GLB.")
    parser.add_argument("--gift", required=True, help="Gift ID (e.g. rose)")
    parser.add_argument("--glb", type=Path, default=None, help="Optional custom path to .glb")
    args = parser.parse_args(argv)

    glb_path = args.glb or (PROJECT_ROOT / "output" / args.gift / f"{args.gift}.glb")
    report = validate_gift_glb(args.gift, glb_path)

    report_path = glb_path.parent / "validation_report.json"
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")

    m = report["metrics"]
    print("\n================ RELAY GLB VALIDATION REPORT ================")
    print(f"Gift:        {report['gift_id']} ({report['tier']})")
    print(f"Status:      {report['status']}")
    print(f"File Size:   {m['file_size_kb']} KB ({m['file_size_bytes']:,} bytes)")
    print(f"Triangles:   {m['triangles']:,}")
    print(f"Materials:   {m['materials']}")
    print(f"Textures:    {m['embedded_textures']}")
    print("Animations:")
    for anim_name, info in report["animations"].items():
        print(f"  - {anim_name:8s}: {info['duration_sec']:.2f}s ({info['channels']} channels)")
    print("Embedded Textures:")
    for tex in report["textures"]:
        r0, r1 = tex["rgb_range"]
        print(f"  - {tex['name']}: {tex['width']}x{tex['height']} {tex['mimeType']} ({tex['bytes']:,} bytes, non_blank={tex['non_blank']}, unique={tex['unique_sample_bytes']}, rgb={r0}..{r1})")
    if report["warnings"]:
        print("Warnings:")
        for w in report["warnings"]:
            print(f"  [WARN] {w}")
    if report["errors"]:
        print("Errors:")
        for e in report["errors"]:
            print(f"  [FAIL] {e}")
    print(f"Report JSON: {report_path}")
    print("=============================================================\n")

    sys.exit(0 if report["status"] == "PASS" else 1)


if __name__ == "__main__":
    main()
