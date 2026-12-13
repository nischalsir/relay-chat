"""CLI entry point to build and export any Relay 3D gift using Blender."""

from __future__ import annotations

import argparse
import importlib
import json
import sys
from pathlib import Path

import bpy

PROJECT_ROOT = Path(__file__).resolve().parent.parent
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from pipeline.core import export_glb, render_studio_previews, reset_scene


def parse_args() -> argparse.Namespace:
    argv = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description="Build a Relay 3D virtual gift asset.")
    parser.add_argument("--gift", required=True, help="Gift ID from catalog/gifts_manifest.json (e.g. rose)")
    parser.add_argument("--skip-preview", action="store_true", help="Skip studio PNG preview renders")
    parser.add_argument("--preview-res", type=int, default=768, help="Preview image resolution (square)")
    return parser.parse_args(argv)


def main() -> None:
    args = parse_args()
    manifest_path = PROJECT_ROOT / "catalog" / "gifts_manifest.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

    if args.gift not in manifest["gifts"]:
        valid = ", ".join(manifest["gifts"].keys())
        raise SystemExit(f"[ERROR] Unknown gift '{args.gift}'. Available: {valid}")

    gift_cfg = manifest["gifts"][args.gift]
    fps = int(manifest.get("fps", 30))

    module = importlib.import_module(gift_cfg["module"])
    generator_cls = getattr(module, gift_cfg["class"])

    output_dir = PROJECT_ROOT / "output" / args.gift
    output_dir.mkdir(parents=True, exist_ok=True)

    print(f"[Relay Pipeline] Blender version: {bpy.app.version_string}")
    print(f"[Relay Pipeline] Building gift: {gift_cfg['display_name']} ({args.gift} / {gift_cfg['tier']})")

    reset_scene(fps=fps)
    generator = generator_cls(output_dir=output_dir, config=gift_cfg)
    root_obj = generator.build()

    glb_path = output_dir / f"{args.gift}.glb"
    export_glb(glb_path, [root_obj])
    print(f"[Relay Pipeline] Exported GLB: {glb_path} ({glb_path.stat().st_size:,} bytes)")

    blend_path = output_dir / f"{args.gift}.blend"
    bpy.ops.wm.save_as_mainfile(filepath=str(blend_path))
    print(f"[Relay Pipeline] Saved .blend: {blend_path}")

    if not args.skip_preview:
        shots = generator.preview_shots()
        rendered = render_studio_previews(
            output_dir=output_dir,
            clip_frames=shots,
            resolution=args.preview_res,
        )
        for p in rendered:
            print(f"[Relay Pipeline] Rendered preview: {p}")

    print(f"[Relay Pipeline] Build complete for '{args.gift}'. Run tools/validate_glb.py to verify.")


if __name__ == "__main__":
    main()