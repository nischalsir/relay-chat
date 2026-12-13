"""Verify all 3 Relay gifts, update manifest + README.md from real reports, and build dist/relay-gifts-v1.0.0.zip."""

from __future__ import annotations

import hashlib
import json
import zipfile
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
FENCE = chr(96) * 3
DOLLAR = chr(36)
GIFT_IDS = ("rose", "diamond", "rocket")

GITIGNORE = """__pycache__/
*.py[cod]
*.blend1
dist/
.env
local.properties
*.keystore
*.jks
"""


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def build_readme(manifest: dict, reports: dict[str, dict]) -> str:
    rows = []
    for gid in GIFT_IDS:
        cfg = manifest["gifts"][gid]
        rep = reports[gid]
        m = rep["metrics"]
        anims = ", ".join(
            f"`{k}` {v['duration_sec']:.2f}s" for k, v in rep["animations"].items()
        )
        rows.append(
            f"| **{cfg['display_name']}** (`{gid}`) | {cfg['tier'].title()} | **{rep['status']}** "
            f"| {m['file_size_kb']} KB | {m['triangles']:,} | {m['materials']} | {m['embedded_textures']} | {anims} |"
        )
    metrics_table = "\n".join(rows)

    return f"""# Relay 3D Virtual Gifting Pipeline (v1.0.0)

Production Blender Python asset pipeline and binary glTF 2.0 validation toolkit for **Relay**'s Android 3D virtual gifting system.

---

## Architecture Overview

1. **Authoring & Export Pipeline (`pipeline/`, `gifts/`, `tools/`)**: Deterministic Blender Python (`bpy` + `bmesh` + `numpy`) generators build `.blend` sources, glTF 2.0 `.glb` runtime binaries, studio preview PNGs, and automated binary validation reports.
2. **Canonical Gift Catalog (`catalog/gifts_manifest.json`)**: Single source of truth for gift IDs, tiers, Android performance budgets, and animation clip contracts.
3. **Android Runtime Integration (Planned — Not Modified Here)**:
   - Transparent Filament / SceneView overlay layered over Relay's chat UI without modifying auth, messaging, or database logic.
   - Deterministic state machine: `IDLE -> PRELOAD -> ENTRY -> MAIN (loop) -> EXIT -> RELEASE`.
   - Local cache with SHA-256 verification against `SHA256SUMS.txt` / manifest.

---

## Verified Gift Catalog (Blender 5.3.1)

| Gift | Tier | Status | GLB Size | Triangles | Materials | Embedded PNGs | Animations (30 FPS) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
{metrics_table}

---

## Android Mobile Asset Budgets

| Specification | Common (`rose`) | Premium (`diamond`) | Legendary (`rocket`) |
| :--- | :--- | :--- | :--- |
| **Max Triangles** | <= 8,000 | <= 15,000 | <= 25,000 |
| **Max GLB Size** | <= 1.5 MB | <= 2.5 MB | <= 4.0 MB |
| **Max Texture Size** | 512x512 PNG | 1024x1024 PNG | 1024x1024 PNG |
| **Max Materials** | <= 6 | <= 8 | <= 12 |
| **Coordinate System** | glTF +Y up, meters, centered at `(0, 0, 0)` | Same | Same |
| **Required Clips** | `entry`, `main` (loop), `exit` | Same | Same |

---

## Directory Structure

{FENCE}text
relay-gift-pipeline/
|-- .gitignore
|-- README.md
|-- catalog/
|   `-- gifts_manifest.json
|-- pipeline/
|   |-- __init__.py
|   |-- base_gift.py
|   `-- core.py
|-- gifts/
|   |-- __init__.py
|   |-- rose.py
|   |-- diamond.py
|   `-- rocket.py
|-- tools/
|   |-- build_gift.py
|   |-- validate_glb.py
|   `-- package_release.py
`-- output/
    |-- rose/     (rose.glb, rose.blend, preview_*.png, textures/, validation_report.json)
    |-- diamond/  (diamond.glb, diamond.blend, preview_*.png, textures/, validation_report.json)
    `-- rocket/   (rocket.glb, rocket.blend, preview_*.png, textures/, validation_report.json)
{FENCE}

---

## How to Rebuild & Validate on Windows

Compatible with **Blender 3.6 LTS, 4.x, and 5.x** (tested on **Blender 5.3.1**). Zero third-party `pip` dependencies required.

{FENCE}powershell
{DOLLAR}BLENDER = (Get-ChildItem "C:\\Program Files\\Blender Foundation\\Blender*\\blender.exe" | Sort-Object FullName -Descending | Select-Object -First 1).FullName

foreach ({DOLLAR}g in @("rose", "diamond", "rocket")) {{
    & {DOLLAR}BLENDER --background --factory-startup --python-exit-code 1 --python .\\tools\\build_gift.py -- --gift {DOLLAR}g
    & {DOLLAR}BLENDER --background --python-exit-code 1 --python .\\tools\\validate_glb.py -- --gift {DOLLAR}g
}}

# Package verified release archive
& {DOLLAR}BLENDER --background --python-exit-code 1 --python .\\tools\\package_release.py
{FENCE}

### Visual Playback Check

Open `output/<gift>/<gift>.glb` in any glTF 2.0 viewer (such as `https://gltf-viewer.donmccurdy.com/` or the Khronos glTF Sample Viewer) and switch between `entry`, `main`, and `exit` to verify transitions, looping, and PBR shading.

---

## Adding Future Gifts

1. Create `gifts/<gift_id>.py` subclassing `BaseGiftGenerator`.
2. Register the gift in `catalog/gifts_manifest.json` with tier and frame ranges.
3. Run `tools/build_gift.py --gift <gift_id>` and `tools/validate_glb.py --gift <gift_id>`.

---

## Known Notes & Guardrails

- Untextured accent meshes (dewdrops, sparkles, fins, puffs) intentionally omit `TEXCOORD_0` and emit a benign warning in `validation_report.json`.
- Relay Android source code has not been modified yet.
- No secrets, API keys, keystores, or `local.properties` files are present.
"""


def main() -> None:
    manifest_path = PROJECT_ROOT / "catalog" / "gifts_manifest.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

    reports: dict[str, dict] = {}
    for gid in GIFT_IDS:
        glb_path = PROJECT_ROOT / "output" / gid / f"{gid}.glb"
        rep_path = PROJECT_ROOT / "output" / gid / "validation_report.json"
        if not glb_path.exists():
            raise SystemExit(f"[ERROR] Missing {glb_path}")
        if not rep_path.exists():
            raise SystemExit(f"[ERROR] Missing {rep_path}")
        rep = json.loads(rep_path.read_text(encoding="utf-8"))
        if rep.get("status") != "PASS":
            raise SystemExit(f"[ERROR] Gift '{gid}' validation status is '{rep.get('status')}'.")
        reports[gid] = rep
        manifest["gifts"][gid]["status"] = "verified"

    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8", newline="\n")
    (PROJECT_ROOT / ".gitignore").write_text(GITIGNORE, encoding="utf-8", newline="\n")
    (PROJECT_ROOT / "README.md").write_text(build_readme(manifest, reports), encoding="utf-8", newline="\n")

    files_to_pack: list[Path] = [
        PROJECT_ROOT / ".gitignore",
        PROJECT_ROOT / "README.md",
        manifest_path,
        PROJECT_ROOT / "pipeline" / "__init__.py",
        PROJECT_ROOT / "pipeline" / "base_gift.py",
        PROJECT_ROOT / "pipeline" / "core.py",
        PROJECT_ROOT / "gifts" / "__init__.py",
        PROJECT_ROOT / "gifts" / "rose.py",
        PROJECT_ROOT / "gifts" / "diamond.py",
        PROJECT_ROOT / "gifts" / "rocket.py",
        PROJECT_ROOT / "tools" / "build_gift.py",
        PROJECT_ROOT / "tools" / "validate_glb.py",
        PROJECT_ROOT / "tools" / "package_release.py",
    ]

    for gid in GIFT_IDS:
        g_dir = PROJECT_ROOT / "output" / gid
        files_to_pack.extend([
            g_dir / f"{gid}.glb",
            g_dir / f"{gid}.blend",
            g_dir / "validation_report.json",
        ])
        files_to_pack.extend(sorted(g_dir.glob("preview_*.png")))
        tex_dir = g_dir / "textures"
        if tex_dir.exists():
            files_to_pack.extend(sorted(tex_dir.glob("*.png")))

    existing = sorted({p for p in files_to_pack if p.exists()})
    dist_dir = PROJECT_ROOT / "dist"
    dist_dir.mkdir(parents=True, exist_ok=True)
    zip_path = dist_dir / "relay-gifts-v1.0.0.zip"

    checksum_lines: list[str] = []
    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for file_path in existing:
            rel_posix = file_path.relative_to(PROJECT_ROOT).as_posix()
            zf.write(file_path, arcname=rel_posix)
            checksum_lines.append(f"{sha256_file(file_path)}  {rel_posix}")
        zf.writestr("SHA256SUMS.txt", "\n".join(checksum_lines) + "\n")

    zip_kb = zip_path.stat().st_size / 1024.0
    print("\n================ RELAY v1.0.0 RELEASE PACKAGE READY ================")
    print(f"ZIP File:  {zip_path} ({zip_kb:.1f} KB)")
    print(f"Files:     {len(checksum_lines)} + SHA256SUMS.txt")
    for gid in GIFT_IDS:
        m = reports[gid]["metrics"]
        print(f"  - {gid:8s}: PASS | {m['file_size_kb']:6.1f} KB | {m['triangles']:,} tris | {m['embedded_textures']} PNGs")
    print("====================================================================\n")


if __name__ == "__main__":
    main()
