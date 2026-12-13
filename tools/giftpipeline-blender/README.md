# Relay 3D Virtual Gifting Pipeline (v1.0.0)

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
| **Velvet Rose** (`rose`) | Common | **PASS** | 532.3 KB | 5,828 | 5 | 3 | `entry` 1.20s, `main` 3.00s, `exit` 1.00s |
| **Radiant Diamond** (`diamond`) | Premium | **PASS** | 458.3 KB | 1,184 | 4 | 3 | `entry` 1.50s, `main` 3.00s, `exit` 1.20s |
| **Starlight Rocket** (`rocket`) | Legendary | **PASS** | 402.4 KB | 9,470 | 9 | 4 | `entry` 2.00s, `main` 3.00s, `exit` 1.50s |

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

```text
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
```

---

## How to Rebuild & Validate on Windows

Compatible with **Blender 3.6 LTS, 4.x, and 5.x** (tested on **Blender 5.3.1**). Zero third-party `pip` dependencies required.

```powershell
$BLENDER = (Get-ChildItem "C:\Program Files\Blender Foundation\Blender*\blender.exe" | Sort-Object FullName -Descending | Select-Object -First 1).FullName

foreach ($g in @("rose", "diamond", "rocket")) {
    & $BLENDER --background --factory-startup --python-exit-code 1 --python .\tools\build_gift.py -- --gift $g
    & $BLENDER --background --python-exit-code 1 --python .\tools\validate_glb.py -- --gift $g
}

# Package verified release archive
& $BLENDER --background --python-exit-code 1 --python .\tools\package_release.py
```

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

---

## How Relay uses these models

`tools/giftart/build.py` copies each model into the app as `ui/src/main/assets/gifts/<gift id>/model.glb`,
cuts `preview_main.png` onto transparency for the gift panel, and lists it in the app's gift manifest with its clip
lengths. The app plays `entry` once, loops `main`, and plays `exit` as the full-screen scene ends.

| Model | Relay gift | Price |
| :--- | :--- | :--- |
| `rose` | Blooming Rose (`blooming_rose`) | 50 Stars |
| `rocket` | Moon Rocket (`moon_rocket`) | 1,999 Stars |
| `diamond` | Crown Jewels (`crown_jewels`) | 5,000 Stars |

After changing a model here, run `python3 tools/giftart/build.py` from the repo root.
