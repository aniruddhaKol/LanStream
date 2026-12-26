"""Draws the TV home-screen banner (320x180) and the app icon in the mockup's style: pastel sky, a zig-zag photo
frame with a sunset over mountains, and the app name. Run: python tools/make_art.py"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "src" / "main" / "res"
INK = (20, 33, 61)
SCALE = 4  # draw big, then shrink for smooth edges


def gradient(w, h, left, right):
    img = Image.new("RGB", (w, h))
    px = img.load()
    for x in range(w):
        t = x / max(1, w - 1)
        c = tuple(int(left[i] + (right[i] - left[i]) * t) for i in range(3))
        for y in range(h):
            px[x, y] = c
    return img


def zigzag(box, tooth, depth):
    l, t, r, b = box
    pts = []

    def side(x0, y0, x1, y1, dx, dy):
        n = max(2, int(((x1 - x0) ** 2 + (y1 - y0) ** 2) ** 0.5 / (tooth / 2)) // 2 * 2)
        for i in range(1, n + 1):
            f = i / n
            inward = i % 2 == 1 and i != n
            pts.append((x0 + (x1 - x0) * f + (dx if inward else 0), y0 + (y1 - y0) * f + (dy if inward else 0)))

    pts.append((l, t))
    side(l, t, r, t, 0, depth)
    side(r, t, r, b, -depth, 0)
    side(r, b, l, b, 0, -depth)
    side(l, b, l, t, depth, 0)
    return pts


def scene(w, h):
    """Sunset sky, sun, two mountain ridges and a lake."""
    img = gradient(w, h, (250, 196, 170), (196, 182, 228)).rotate(90, expand=True).resize((w, h))
    d = ImageDraw.Draw(img)
    d.ellipse((w * 0.22, h * 0.42, w * 0.40, h * 0.42 + w * 0.18), fill=(255, 226, 150))
    d.polygon([(0, h * 0.70), (w * 0.30, h * 0.45), (w * 0.55, h * 0.62), (w * 0.78, h * 0.38), (w, h * 0.58), (w, h), (0, h)], fill=(122, 128, 170))
    d.polygon([(0, h * 0.80), (w * 0.40, h * 0.62), (w * 0.70, h * 0.76), (w, h * 0.66), (w, h), (0, h)], fill=(70, 98, 92))
    d.rectangle((0, h * 0.84, w, h), fill=(196, 176, 214))
    return img


def framed_photo(w, h):
    pad = w * 0.03
    photo = scene(w, h)
    mask = Image.new("L", (w, h), 0)
    pts = zigzag((pad, pad, w - pad, h - pad), tooth=w * 0.06, depth=w * 0.025)
    ImageDraw.Draw(mask).polygon(pts, fill=255)
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    out.paste(photo, (0, 0), mask)
    rim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(rim).line(pts + [pts[0]], fill=(255, 255, 255, 240), width=max(2, int(w * 0.018)))
    out.alpha_composite(rim)
    return out


def font(size):
    for name in ("seguisb.ttf", "segoeuib.ttf", "arialbd.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            continue
    return ImageFont.load_default()


def banner():
    w, h = 320 * SCALE, 180 * SCALE
    img = gradient(w, h, (246, 220, 216), (217, 226, 243)).convert("RGBA")
    pw, ph = int(w * 0.40), int(h * 0.62)
    photo = framed_photo(pw, ph)
    shadow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle((int(w * 0.06), int(h * 0.21), int(w * 0.06) + pw, int(h * 0.21) + ph), radius=30, fill=(120, 100, 150, 70))
    img.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(20)))
    img.alpha_composite(photo, (int(w * 0.05), int(h * 0.19)))
    d = ImageDraw.Draw(img)
    d.text((int(w * 0.52), int(h * 0.30)), "DLNA TV", font=font(int(h * 0.20)), fill=INK)
    d.text((int(w * 0.525), int(h * 0.56)), "Photos · clock · weather", font=font(int(h * 0.075)), fill=(91, 100, 128))
    return img.resize((320, 180), Image.LANCZOS)


def icon(size):
    s = size * SCALE
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    bg = gradient(s, s, (246, 220, 216), (217, 226, 243)).convert("RGBA")
    mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, s - 1, s - 1), radius=int(s * 0.22), fill=255)
    img.paste(bg, (0, 0), mask)
    photo = framed_photo(int(s * 0.80), int(s * 0.62))
    img.alpha_composite(photo, (int(s * 0.10), int(s * 0.19)))
    return img.resize((size, size), Image.LANCZOS)


if __name__ == "__main__":
    (RES / "drawable-xhdpi").mkdir(parents=True, exist_ok=True)
    banner().save(RES / "drawable-xhdpi" / "banner.png")
    for folder, size in (("mipmap-mdpi", 48), ("mipmap-hdpi", 72), ("mipmap-xhdpi", 96), ("mipmap-xxhdpi", 144), ("mipmap-xxxhdpi", 192)):
        (RES / folder).mkdir(parents=True, exist_ok=True)
        icon(size).save(RES / folder / "ic_launcher.png")
    print("done")
