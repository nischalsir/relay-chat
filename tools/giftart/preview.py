"""Renders gift animations so they can be looked at: still frames over the panel's dark colour, and GIFs."""
import sys
from PIL import Image
from rlottie_python import LottieAnimation

BG = (21, 19, 29, 255)


def frame(path, n, size=256, bg=BG):
    a = LottieAnimation.from_file(path)
    img = a.render_pillow_frame(frame_num=n, width=size, height=size)
    base = Image.new("RGBA", img.size, bg)
    base.alpha_composite(img)
    return base


def sheet(path, out, frames=(0, 15, 30, 45, 60, 75), size=256):
    imgs = [frame(path, f, size) for f in frames]
    s = Image.new("RGBA", (size * len(imgs), size), BG)
    for i, im in enumerate(imgs):
        s.paste(im, (i * size, 0))
    s.save(out)


def gif(path, out, size=240, step=2):
    a = LottieAnimation.from_file(path)
    total = a.lottie_animation_get_totalframe()
    fps = a.lottie_animation_get_framerate()
    imgs = []
    for n in range(0, total - 1, step):
        imgs.append(frame(path, n, size).convert("RGB"))
    imgs[0].save(out, save_all=True, append_images=imgs[1:], duration=int(1000 * step / fps), loop=0)


if __name__ == "__main__":
    sheet(sys.argv[1], sys.argv[2])
