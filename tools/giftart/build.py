"""
Builds Relay's finished gifts into the app's assets and checks them.

    python3 tools/giftart/build.py            # writes ui/src/main/assets/gifts/
    python3 tools/giftart/build.py --check    # only checks what is there

For each gift it writes ui/src/main/assets/gifts/<id>/:
  animation.json (Lottie, 2D gifts) or model.glb (3D gifts), preview.webp, metadata.json
and one gifts/manifest.json listing only gifts whose files all exist and pass the checks. A gift that fails
is left out of the manifest, so the app never shows it as finished.

Kinds: "lottie" and "glb" are drawn by the scripts here. "blender" takes a model made by the Blender pipeline in
tools/giftpipeline-blender (its output/<source>/<source>.glb with entry, main and exit clips) and cuts its studio
preview onto transparency. All art is original, made for Relay, so there is nothing to license.
"""
import hashlib
import json
import os
import shutil
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
OUT = os.path.join(ROOT, "ui", "src", "main", "assets", "gifts")

VERSION = 1
# Gifts play silently (your call, Dec 13 2026). Set True to bundle the sounds from sounds.py again.
SOUND = False
TIERS = [("basic", 1, 50, "Common"), ("standard", 51, 250, "Uncommon"), ("special", 251, 750, "Rare"),
         ("premium", 751, 1500, "Epic"), ("legendary", 1501, 3000, "Legendary"), ("ultra", 3001, 5000, "Mythic")]
# How long the full-screen show runs, by tier.
SHOW_MS = {"basic": 2600, "standard": 3200, "special": 3800, "premium": 4800, "legendary": 6500, "ultra": 6500}

# Models from the Blender pipeline, by gift id.
BLENDER = os.path.join(ROOT, "tools", "giftpipeline-blender", "output")
BLENDER_SOURCE = {"blooming_rose": "rose", "moon_rocket": "rocket", "diamond_ring": "diamond"}
CLIPS = ("entry", "main", "exit")

# id, name, price, category, kind, description
GIFTS = [
    ("little_heart", "Little Heart", 1, "love", "lottie", "A heart that beats twice, just for them."),
    ("butterfly", "Butterfly", 10, "nature", "lottie", "A butterfly that flutters across the chat."),
    ("blooming_rose", "Blooming Rose", 50, "love", "blender", "A 3D velvet rose that grows in, sways and sparkles."),
    ("balloons", "Balloons", 99, "celebration", "lottie", "Three glossy balloons bobbing on their strings."),
    ("party_cake", "Party Cake", 199, "celebration", "lottie", "A two-tier cake with flickering candles."),
    ("royal_crown", "Royal Crown", 499, "luxury", "lottie", "A jewelled gold crown with a sweep of light."),
    ("diamond_ring", "Diamond Ring", 999, "love", "blender", "A 3D brilliant diamond circled by a ring of light."),
    ("sports_car", "Sports Car", 1499, "luxury", "glb", "A 3D red sports car with its wheels spinning."),
    ("moon_rocket", "Moon Rocket", 1999, "fantasy", "blender", "A 3D rocket in a gold ring that lifts off in smoke."),
    ("milky_way", "Milky Way", 5000, "fantasy", "lottie", "A whole galaxy, slowly turning."),
]


def tier_of(price):
    for key, lo, hi, rarity in TIERS:
        if lo <= price <= hi:
            return key, rarity
    raise ValueError(price)


def _round(o, nd=3):
    if isinstance(o, float):
        r = round(o, nd)
        return int(r) if r == int(r) else r
    if isinstance(o, list):
        return [_round(x, nd) for x in o]
    if isinstance(o, dict):
        return {k: _round(v, nd) for k, v in o.items()}
    return o


def sha(path):
    with open(path, "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()[:16]


# ---------------------------------------------------------------- checks

def check_lottie(path):
    from rlottie_python import LottieAnimation
    from PIL import Image
    with open(path) as f:
        data = json.load(f)
    assert data.get("layers"), "no layers"
    a = LottieAnimation.from_file(path)
    total = a.lottie_animation_get_totalframe()
    assert total >= 30, f"only {total} frames"
    seen = []
    for n in (0, total // 3, 2 * total // 3):
        img = a.render_pillow_frame(frame_num=n, width=128, height=128)
        covered = float((np.asarray(img.getchannel("A")) > 16).mean())
        assert covered > 0.04, f"frame {n} is nearly empty"
        seen.append(img.tobytes())
    assert len(set(seen)) > 1, "frames don't change, so it isn't animated"
    return (total - 1) / a.lottie_animation_get_framerate()


def glb_clips(path):
    """Each animation's length in seconds, by name."""
    import pygltflib
    g = pygltflib.GLTF2().load_binary(path)
    assert g.meshes, "no meshes"
    assert g.animations and g.animations[0].channels, "no animation"
    blob = g.binary_blob()
    for acc in g.accessors:
        bv = g.bufferViews[acc.bufferView]
        assert (bv.byteOffset or 0) + bv.byteLength <= len(blob), "buffer view runs past the data"
    for img in g.images:
        assert img.bufferView is not None, "an image isn't packed inside the file"
    assert not g.extensionsRequired, f"needs extensions {g.extensionsRequired}"
    return {(a.name or f"clip{i}").lower(): max(max(g.accessors[s.input].max) for s in a.samplers)
            for i, a in enumerate(g.animations)}


def check_glb(path, kind="glb"):
    clips = glb_clips(path)
    if kind == "blender":
        missing = [c for c in CLIPS if c not in clips]
        assert not missing, f"missing clips {missing}"
        return clips["main"], clips
    return max(clips[next(iter(clips))], 0), None


def check_sound(path):
    import soundfile as sf
    info = sf.info(path)
    assert 0.3 < info.duration < 8, f"sound is {info.duration:.1f}s"
    return info.duration


# ---------------------------------------------------------------- build

def build():
    import gifts as lottie_gifts
    import models
    import sounds
    import ibl
    from glb_kit import render
    from rlottie_python import LottieAnimation

    if os.path.isdir(OUT):
        shutil.rmtree(OUT)
    os.makedirs(OUT)
    ibl.build(os.path.join(OUT, "studio.ibl"))
    for gid, name, price, category, kind, desc in GIFTS:
        d = os.path.join(OUT, gid)
        os.makedirs(d)
        if kind == "lottie":
            comp = getattr(lottie_gifts, gid)()
            path = os.path.join(d, "animation.json")
            with open(path, "w") as f:
                json.dump(_round(comp.json()), f, separators=(",", ":"))
            a = LottieAnimation.from_file(path)
            a.render_pillow_frame(frame_num=0, width=256, height=256).save(os.path.join(d, "preview.webp"), quality=90)
        elif kind == "blender":
            from keyout import key_out
            src = os.path.join(BLENDER, BLENDER_SOURCE[gid])
            shutil.copyfile(os.path.join(src, f"{BLENDER_SOURCE[gid]}.glb"), os.path.join(d, "model.glb"))
            key_out(os.path.join(src, "preview_main.png")).save(os.path.join(d, "preview.webp"), quality=90)
        else:
            sc = getattr(models, gid)()
            sc.write(os.path.join(d, "model.glb"))
            render(sc, "loop", 0.0, size=256, pitch=18 if gid == "diamond_ring" else 12, bg=None) \
                .save(os.path.join(d, "preview.webp"), quality=90)
        if SOUND:
            sounds.write_ogg(getattr(sounds, gid)(), os.path.join(d, "sound.ogg"))
    return check(write=True)


def check(write=False):
    manifest, problems = [], []
    for gid, name, price, category, kind, desc in GIFTS:
        d = os.path.join(OUT, gid)
        art = os.path.join(d, "animation.json" if kind == "lottie" else "model.glb")
        clips = None
        files = {"art": art, "preview": os.path.join(d, "preview.webp")}
        if SOUND:
            files["sound"] = os.path.join(d, "sound.ogg")
        try:
            for label, p in files.items():
                assert os.path.isfile(p) and os.path.getsize(p) > 0, f"{label} file is missing"
            if kind == "lottie":
                loop_s = check_lottie(art)
            else:
                loop_s, clips = check_glb(art, kind)
            sound_s = check_sound(files["sound"]) if SOUND else 0
        except AssertionError as e:
            problems.append(f"{gid}: {e}")
            continue
        tier, rarity = tier_of(price)
        show_ms = SHOW_MS[tier]
        if clips:
            # Long enough for the model to come in, loop once and leave.
            show_ms = max(show_ms, int(sum(clips[c] for c in CLIPS) * 1000))
        meta = {
            "id": gid, "name": name, "description": desc, "price": price, "category": category, "tier": tier,
            "rarity": rarity, "type": "lottie" if kind == "lottie" else "glb",
            "art": f"gifts/{gid}/{os.path.basename(art)}",
            "preview": f"gifts/{gid}/preview.webp",
            "loop_ms": int(loop_s * 1000), "duration_ms": show_ms,
            "version": VERSION, "hash": sha(art), "license": "Original artwork made for Relay",
        }
        if SOUND:
            meta["sound"] = f"gifts/{gid}/sound.ogg"
            meta["sound_ms"] = int(sound_s * 1000)
        if clips:
            meta["clips_ms"] = {c: int(clips[c] * 1000) for c in CLIPS}
            meta["source"] = f"tools/giftpipeline-blender (Blender, {BLENDER_SOURCE[gid]})"
        if write:
            with open(os.path.join(d, "metadata.json"), "w") as f:
                json.dump(meta, f, indent=1)
        manifest.append(meta)
    if write:
        with open(os.path.join(OUT, "manifest.json"), "w") as f:
            json.dump({"version": VERSION, "ibl": "gifts/studio.ibl", "gifts": manifest}, f, indent=1)
    return manifest, problems


if __name__ == "__main__":
    m, problems = check() if "--check" in sys.argv else build()
    for g in m:
        print(f"ok  {g['id']:<14} {g['type']:<6} {g['tier']:<9} loop {g['loop_ms']}ms")
    for p in problems:
        print("FAIL", p)
    sys.exit(1 if problems else 0)
