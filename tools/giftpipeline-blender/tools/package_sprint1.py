"""Creates .gitignore, README.md, SHA256SUMS.txt, and dist/relay-gifts-sprint1-rose.zip."""

from __future__ import annotations

import hashlib
import json
import sys
import zipfile
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
FENCE = chr(96) * 3
DOLLAR = chr(36)

GITIGNORE = """__pycache__/
*.py[cod]
*.blend1
dist/
.env
local.properties
*.keystore
*.jks
"""

README = f"""# Relay 3D Virtual Gifting Pipeline

Production-oriented Blender Python asset pipeline and glTF 2.0 validation toolkit for **Relay**'s Android 3D virtual gifting system.

---

## Architecture Overview

The gifting system decouples **offline 3D asset generation** from **Android runtime rendering** through a strict glTF 2.0 contract:

1. **Authoring Pipeline (`pipeline/`, `gifts/`, `tools/`)**: Deterministic Blender Python (`bpy` + `bmesh` + `numpy`) generators produce inspectable `.blend` sources, Android-ready `.glb` runtime binaries, studio preview PNGs, and automated binary validation reports.
2. **Canonical Catalog (`catalog/gifts_manifest.json`)**: Single source of truth for gift IDs, tiers, polygon/size/texture budgets, and required animation clips.
3. **Planned Android Runtime Layer (Sprint 2+ - Not Modified in Sprint 1)**:
   - Transparent Filament / SceneView overlay rendered above Relay's existing chat screen without altering auth, messaging, or database architecture.
   - Deterministic playback state machine: `IDLE -> PRELOAD -> ENTRY -> MAIN (loop) -> EXIT -> RELEASE`.
   - On-demand caching with SHA-256 verification against `gifts_manifest.json`.

---

## Directory Structure

{FENCE}text
relay-gift-pipeline/
|-- .gitignore
|-- README.md
|-- catalog/
|   `-- gifts_manifest.json        # Gift definitions, tiers, and mobile budgets
|-- pipeline/
|   |-- __init__.py
|   |-- base_gift.py               # Abstract BaseGiftGenerator contract
|   `-- core.py                    # Scene setup, pure-Python PNG packer, PBR & NLA helpers
|-- gifts/
|   |-- __init__.py
|   `-- rose.py                    # Sprint 1: Velvet Rose (Common)
|-- tools/
|   |-- build_gift.py              # Headless Blender CLI builder & preview renderer
|   |-- validate_glb.py            # Zero-dependency binary glTF 2.0 validator
|   `-- package_sprint1.py         # Verified Sprint 1 ZIP & SHA-256 packager
`-- output/
    `-- rose/
        |-- rose.glb               # Exported glTF 2.0 runtime asset
        |-- rose.blend             # Inspectable Blender source with packed textures
        |-- preview_entry.png      # Entry bloom frame preview
        |-- preview_main.png       # Main showcase frame preview
        |-- preview_closeup.png    # Bloom detail close-up preview
        |-- textures/              # Procedural RGBA PNG textures embedded in rose.glb
        `-- validation_report.json # Machine-readable PASS/FAIL audit
{FENCE}

---

## Android Mobile Asset Budgets

| Specification | Common (`rose`) | Premium (`diamond`) | Legendary (`rocket`) |
| :--- | :--- | :--- | :--- |
| **Max Triangles** | <= 8,000 | <= 15,000 | <= 25,000 |
| **Max GLB Size** | <= 1.5 MB | <= 2.5 MB | <= 4.0 MB |
| **Max Texture Size** | 512x512 PNG | 1024x1024 PNG | 1024x1024 PNG |
| **Max Materials** | <= 6 | <= 8 | <= 12 |
| **Coordinate System** | glTF +Y up, meters, origin `(0, 0, 0)` | Same | Same |
| **Required Clips (30 FPS)** | `entry`, `main`, `exit` | `entry`, `main`, `exit` | `entry`, `main`, `exit` |

---

## Animation Contract

Every exported `.glb` contains three separate glTF 2.0 animations driven via Blender NLA tracks:

- **`entry`**: One-shot reveal sequence ending in the exact resting pose where `main` starts.
- **`main`**: Seamless loop (`start` and `end` transforms and angular velocity match).
- **`exit`**: One-shot flourish/vanish sequence starting from the `main` resting pose.
- Scale-out keyframes use `0.001` instead of `0.0` to avoid singular-matrix warnings in Filament/SceneView.

---

## Sprint Status

| Gift | Tier | Status | Notes |
| :--- | :--- | :--- | :--- |
| **Velvet Rose** (`rose`) | Common | **Sprint 1 Complete (Verified)** | 5-whorl (26-petal) blooming rose, curved thorny stem, calyx, 5 sepals, 2 compound leaves, 5 dewdrops, 6 3D starlight bursts, 3 embedded procedural PNG textures. Exact verified metrics are recorded in `output/rose/validation_report.json`. |
| **Radiant Diamond** (`diamond`) | Premium | Planned (Sprint 2) | Registered in `catalog/gifts_manifest.json`. |
| **Starlight Rocket** (`rocket`) | Legendary | Planned (Sprint 3) | Registered in `catalog/gifts_manifest.json`. |

---

## How to Build & Validate on Windows

Tested on **Blender 5.3.1** (compatible with Blender 3.6 LTS, 4.x, and 5.x). No third-party `pip` packages are required.

{FENCE}powershell
# 1. Auto-detect installed Blender executable
{DOLLAR}BLENDER = (Get-ChildItem "C:\\Program Files\\Blender Foundation\\Blender*\\blender.exe" | Sort-Object FullName -Descending | Select-Object -First 1).FullName

# 2. Build GLB, .blend source, and studio preview PNGs
& {DOLLAR}BLENDER --background --factory-startup --python-exit-code 1 --python .\\tools\\build_gift.py -- --gift rose

# 3. Validate the binary GLB (container, animations, geometry, materials, non-blank PNG decode)
& {DOLLAR}BLENDER --background --python-exit-code 1 --python .\\tools\\validate_glb.py -- --gift rose
{FENCE}

Optional flags for `tools/build_gift.py`:
- `--skip-preview`: Export `.glb` and `.blend` without rendering PNG previews.
- `--preview-res 1024`: Override preview render square resolution (default `768`).

---

## Adding Future Gifts

1. Create `gifts/<gift_id>.py` implementing `BaseGiftGenerator` (`build_materials`, `build_geometry`, `build_animations`).
2. Register the gift entry, tier, and frame ranges in `catalog/gifts_manifest.json`.
3. Run `tools/build_gift.py --gift <gift_id>` and `tools/validate_glb.py --gift <gift_id>`.

---

## Repository & Publishing Guardrails

- No Relay Android application files were modified in Sprint 1.
- No secrets, API keys, keystores, or `local.properties` files are included in this package.
- Git commits, pushes, pull requests, and releases are handled separately during review.
"""


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> None:
    (PROJECT_ROOT / ".gitignore").write_text(GITIGNORE, encoding="utf-8", newline="\n")
    (PROJECT_ROOT / "README.md").write_text(README, encoding="utf-8", newline="\n")
    print("Created: .gitignore")
    print("Created: README.md")

    glb_path = PROJECT_ROOT / "output" / "rose" / "rose.glb"
    report_path = PROJECT_ROOT / "output" / "rose" / "validation_report.json"

    if not glb_path.exists():
        raise SystemExit(f"[ERROR] Missing {glb_path} - run build_gift.py first.")
    if not report_path.exists():
        raise SystemExit(f"[ERROR] Missing {report_path} - run validate_glb.py first.")

    report = json.loads(report_path.read_text(encoding="utf-8"))
    if report.get("status") != "PASS":
        raise SystemExit(f"[ERROR] Validation status is '{report.get('status')}'. Fix errors before packaging.")

    files_to_pack: list[Path] = [
        PROJECT_ROOT / ".gitignore",
        PROJECT_ROOT / "README.md",
        PROJECT_ROOT / "catalog" / "gifts_manifest.json",
        PROJECT_ROOT / "pipeline" / "__init__.py",
        PROJECT_ROOT / "pipeline" / "base_gift.py",
        PROJECT_ROOT / "pipeline" / "core.py",
        PROJECT_ROOT / "gifts" / "__init__.py",
        PROJECT_ROOT / "gifts" / "rose.py",
        PROJECT_ROOT / "tools" / "build_gift.py",
        PROJECT_ROOT / "tools" / "validate_glb.py",
        PROJECT_ROOT / "tools" / "package_sprint1.py",
        glb_path,
        PROJECT_ROOT / "output" / "rose" / "rose.blend",
        report_path,
    ]

    for preview in sorted((PROJECT_ROOT / "output" / "rose").glob("preview_*.png")):
        files_to_pack.append(preview)

    tex_dir = PROJECT_ROOT / "output" / "rose" / "textures"
    if tex_dir.exists():
        for tex in sorted(tex_dir.glob("*.png")):
            files_to_pack.append(tex)

    existing_files = [p for p in files_to_pack if p.exists()]
    dist_dir = PROJECT_ROOT / "dist"
    dist_dir.mkdir(parents=True, exist_ok=True)
    zip_path = dist_dir / "relay-gifts-sprint1-rose.zip"

    checksum_lines: list[str] = []
    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for file_path in sorted(set(existing_files)):
            rel_posix = file_path.relative_to(PROJECT_ROOT).as_posix()
            zf.write(file_path, arcname=rel_posix)
            checksum_lines.append(f"{sha256_file(file_path)}  {rel_posix}")
        zf.writestr("SHA256SUMS.txt", "\n".join(checksum_lines) + "\n")

    zip_kb = zip_path.stat().st_size / 1024.0
    m = report["metrics"]
    anims = ", ".join(f"{k}={v['duration_sec']}s" for k, v in report["animations"].items())
    print("\n================ SPRINT 1 PACKAGE READY ================")
    print(f"ZIP File:    {zip_path} ({zip_kb:.1f} KB)")
    print(f"Files:       {len(checksum_lines)} + SHA256SUMS.txt")
    print(f"GLB Status:  {report['status']} | Size: {m['file_size_kb']} KB | Triangles: {m['triangles']:,} | Textures: {m['embedded_textures']}")
    print(f"Animations:  {anims}")
    print("========================================================\n")


if __name__ == "__main__":
    main()
