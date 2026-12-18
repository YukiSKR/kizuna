"""Generate Kizuna launcher icons from assets/app-icon.jpg (requires Pillow).

Usage: python tools/gen_icons.py
Writes app/src/main/res/mipmap-*/ic_launcher.png and assets/app-icon.png (512px preview).
"""
import os
from collections import deque

from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "assets", "app-icon.jpg")
SIZES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}


def is_background(c):
    # 新图标是白底圆角方形，把与边缘连通的白色区域去掉，只保留圆角图标本体
    return c[0] > 242 and c[1] > 242 and c[2] > 242


def load_icon():
    im = Image.open(SRC).convert("RGBA")
    w, h = im.size
    px = im.load()

    visited = bytearray(w * h)
    dq = deque()

    def push(x, y):
        idx = y * w + x
        if not visited[idx] and is_background(px[x, y]):
            visited[idx] = 1
            dq.append((x, y))

    for x in range(w):
        push(x, 0)
        push(x, h - 1)
    for y in range(h):
        push(0, y)
        push(w - 1, y)

    while dq:
        x, y = dq.popleft()
        if x > 0:
            push(x - 1, y)
        if x < w - 1:
            push(x + 1, y)
        if y > 0:
            push(x, y - 1)
        if y < h - 1:
            push(x, y + 1)

    for y in range(h):
        base = y * w
        for x in range(w):
            if visited[base + x]:
                px[x, y] = (0, 0, 0, 0)

    bbox = im.getbbox()
    if bbox:
        im = im.crop(bbox)
    return im


def main():
    icon = load_icon()
    print("cropped icon size:", icon.size)

    for density, size in SIZES.items():
        out = os.path.join(ROOT, "app", "src", "main", "res", "mipmap-" + density, "ic_launcher.png")
        os.makedirs(os.path.dirname(out), exist_ok=True)
        icon.resize((size, size), Image.LANCZOS).save(out, "PNG", optimize=True)
        print("wrote", os.path.relpath(out, ROOT), size)

    preview = icon.resize((512, 512), Image.LANCZOS)
    preview_path = os.path.join(ROOT, "assets", "app-icon.png")
    preview.save(preview_path, "PNG", optimize=True)
    print("wrote", os.path.relpath(preview_path, ROOT), 512)


if __name__ == "__main__":
    main()
