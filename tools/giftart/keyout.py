"""Cuts the flat studio background out of a Blender preview render, leaving the gift on transparency."""
import sys
import numpy as np
from PIL import Image
from PIL import ImageDraw, ImageFilter


def key_out(src, size=256):
    im = Image.open(src).convert("RGB")
    a = np.asarray(im).astype(np.float32)
    h, w, _ = a.shape
    edge = np.concatenate([a[:4].reshape(-1, 3), a[-4:].reshape(-1, 3), a[:, :4].reshape(-1, 3), a[:, -4:].reshape(-1, 3)])
    bg = np.median(edge, axis=0)
    dist = np.sqrt(((a - bg) ** 2).sum(-1))
    near = dist < 14
    # Every large flat patch of the backdrop goes, including ones closed in by a ring; small specks of a
    # similar colour on the gift itself stay.
    m = Image.fromarray((near * 255).astype(np.uint8)).convert("L").copy()
    outside = np.zeros((h, w), bool)
    for y in range(0, h, 6):
        for x in range(0, w, 6):
            if m.getpixel((x, y)) != 255:
                continue
            ImageDraw.floodfill(m, (x, y), 64)
            region = np.asarray(m) == 64
            if region.sum() > 0.004 * h * w:
                outside |= region
            m.paste(Image.fromarray(np.where(region, 1, np.asarray(m)).astype(np.uint8)).convert("L"))
    # Soft edge: inside a thin band around the cut, alpha follows the colour distance.
    grown = np.asarray(Image.fromarray((outside * 255).astype(np.uint8)).filter(ImageFilter.MaxFilter(5))) > 0
    band = grown & ~outside
    alpha = np.ones((h, w), np.float32)
    alpha[outside] = 0
    alpha[band] = np.clip((dist[band] - 6) / 40, 0, 1)
    al = alpha[..., None]
    rgb = np.where(al > 0.01, (a - (1 - al) * bg) / np.maximum(al, 0.01), 0)
    out = np.dstack([np.clip(rgb, 0, 255), alpha * 255]).astype(np.uint8)
    img = Image.fromarray(out, "RGBA")
    bbox = img.getchannel("A").point(lambda v: 255 if v > 8 else 0).getbbox()
    if bbox:
        x0, y0, x1, y1 = bbox
        side = int(max(x1 - x0, y1 - y0) * 1.06)
        cx, cy = (x0 + x1) // 2, (y0 + y1) // 2
        sq = Image.new("RGBA", (side, side), (0, 0, 0, 0))
        sq.paste(img.crop((cx - side // 2, cy - side // 2, cx - side // 2 + side, cy - side // 2 + side)), (0, 0))
        img = sq
    return img.resize((size, size), Image.LANCZOS)


if __name__ == "__main__":
    key_out(sys.argv[1]).save(sys.argv[2])
