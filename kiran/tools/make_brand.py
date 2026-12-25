#!/usr/bin/env python3
"""
Generates KiranChorati's original brand images (icon, TV banner, wordmark, splash logo)
for the default saffron look and the five colour variants the app's icon picker offers.

usage: python3 kiran/tools/make_brand.py <res-output-dir>      e.g. kiran/overlay/app/src/main/res
Needs Pillow and the Poppins Bold font.
"""
import math
import os
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

OUT = sys.argv[1]
FONT = next(p for p in [
    "/usr/share/fonts/truetype/google-fonts/Poppins-Bold.ttf",
    "/usr/share/fonts/truetype/poppins/Poppins-Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
] if os.path.exists(p))

BG = (9, 8, 7)
CREAM = (255, 243, 221)
INK = (26, 15, 0)

# name -> (light, deep) accent
PALETTES = {
    "": ((255, 176, 46), (222, 110, 0)),
    "arctic_blue": ((110, 205, 255), (21, 101, 192)),
    "copper": ((240, 156, 104), (160, 72, 30)),
    "emerald": ((80, 224, 166), (5, 115, 84)),
    "graphite": ((176, 188, 206), (55, 65, 81)),
    "rose_gold": ((248, 180, 186), (185, 92, 118)),
}
# wordmark file suffixes differ from the icon ones in the app
WORDMARK_SUFFIX = {"": "", "arctic_blue": "_arctic_blue", "copper": "_gold", "emerald": "_jade",
                   "graphite": "_graphite", "rose_gold": "_rose_gold"}


def font(px):
    return ImageFont.truetype(FONT, px)


def lerp(a, b, t):
    return tuple(int(a[i] * (1 - t) + b[i] * t) for i in range(3))


def tile(size, pal, radius_frac=0.225):
    """Rounded saffron tile with a glass sheen, a bold K and a small ray-sun. RGBA, transparent outside."""
    light, deep = pal
    S = size * 3
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    # vertical gradient
    g = Image.new("RGB", (S, S))
    gd = ImageDraw.Draw(g)
    for y in range(S):
        gd.line([(0, y), (S, y)], fill=lerp(light, deep, (y / S) ** 1.1))
    mask = Image.new("L", (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * radius_frac), fill=255)
    img.paste(g, (0, 0), mask)

    # soft glow from the lower edge (the "rising light")
    glow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    gdr = ImageDraw.Draw(glow)
    gdr.ellipse([S * 0.05, S * 0.62, S * 0.95, S * 1.5], fill=lerp(light, (255, 255, 255), 0.45) + (110,))
    glow = glow.filter(ImageFilter.GaussianBlur(S * 0.07))
    img = Image.alpha_composite(img, Image.composite(glow, Image.new("RGBA", (S, S), (0, 0, 0, 0)), mask))

    d = ImageDraw.Draw(img)
    # glass sheen: soft pale diagonal wash in the top-left (blurred so it has no hard edge)
    sheen = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    sd = ImageDraw.Draw(sheen)
    sd.polygon([(0, 0), (S * 0.70, 0), (0, S * 0.70)], fill=(255, 255, 255, 52))
    sheen = sheen.filter(ImageFilter.GaussianBlur(S * 0.03))
    img = Image.alpha_composite(img, Image.composite(sheen, Image.new("RGBA", (S, S), (0, 0, 0, 0)), mask))
    d = ImageDraw.Draw(img)

    # the K
    f = font(int(S * 0.60))
    bb = d.textbbox((0, 0), "K", font=f)
    w, h = bb[2] - bb[0], bb[3] - bb[1]
    kx, ky = (S - w) / 2 - bb[0] - S * 0.02, (S - h) / 2 - bb[1] + S * 0.035
    d.text((kx, ky), "K", font=f, fill=INK)

    # a small sun with eight rays above the K's upper arm ("kiran" = ray of light)
    sx, sy = S * 0.755, S * 0.265
    sun_r = S * 0.052
    d.ellipse([sx - sun_r, sy - sun_r, sx + sun_r, sy + sun_r], fill=CREAM + (255,))
    cap = S * 0.0115
    for k in range(8):
        ang = math.radians(k * 45 + 22.5)
        r1, r2 = S * 0.088, S * 0.132
        x1, y1 = sx + math.cos(ang) * r1, sy + math.sin(ang) * r1
        x2, y2 = sx + math.cos(ang) * r2, sy + math.sin(ang) * r2
        d.line([(x1, y1), (x2, y2)], fill=CREAM + (235,), width=int(cap * 2))
        for (px, py) in ((x1, y1), (x2, y2)):
            d.ellipse([px - cap, py - cap, px + cap, py + cap], fill=CREAM + (235,))
    return img.resize((size, size), Image.LANCZOS)


def on_bg(im, size, bg=BG):
    base = Image.new("RGB", (size, size), bg)
    base.paste(im, (0, 0), im)
    return base


def wordmark(w, h, accent):
    S = 3
    img = Image.new("RGBA", (w * S, h * S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    text = "KiranChorati"
    px = int(h * S * 0.62)
    f = font(px)
    while d.textlength(text, font=f) > w * S * 0.94 and px > 12:
        px -= 4
        f = font(px)
    bb = d.textbbox((0, 0), text, font=f)
    tw, th = bb[2] - bb[0], bb[3] - bb[1]
    x, y = (w * S - tw) / 2 - bb[0], (h * S - th) / 2 - bb[1]
    kw = d.textlength("Kiran", font=f)
    d.text((x, y), "Kiran", font=f, fill=accent + (255,))
    d.text((x + kw, y), "Chorati", font=f, fill=CREAM + (255,))
    return img.resize((w, h), Image.LANCZOS)


def banner(w, h, pal):
    light, deep = pal
    S = 2
    W, H = w * S, h * S
    im = Image.new("RGB", (W, H), BG)
    # warm sunrise glow from the lower right
    glow = Image.new("RGB", (W, H), BG)
    gd = ImageDraw.Draw(glow)
    cx, cy = int(W * 0.80), int(H * 1.12)
    for i in range(64, 0, -1):
        t = i / 64
        r = int(H * 1.35 * t)
        gd.ellipse([cx - r, cy - r, cx + r, cy + r],
                   fill=lerp(BG, deep, 0.62 * (1 - t) ** 1.7))
    im = glow
    # faint rays fanning out from behind the mark
    ray = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    rd = ImageDraw.Draw(ray)
    ox, oy = W * 0.30, H * 0.5
    for k in range(-5, 6):
        ang = math.radians(k * 11)
        ex, ey = ox + math.cos(ang) * W, oy + math.sin(ang) * W
        rd.line([(ox, oy), (ex, ey)], fill=lerp(light, (255, 255, 255), 0.2) + (16,), width=max(2, int(H * 0.012)))
    im = Image.alpha_composite(im.convert("RGBA"), ray)
    # mark + wordmark, side by side
    th = int(H * 0.46)
    t = tile(th, pal)
    wm_w = int(W * 0.46)
    wm_h = int(th * 0.62)
    wm = wordmark(wm_w, wm_h, light)
    gap = int(W * 0.03)
    total = th + gap + wm_w
    x0 = (W - total) // 2
    y0 = (H - th) // 2
    im.alpha_composite(t, (x0, y0))
    im.alpha_composite(wm, (x0 + th + gap, y0 + (th - wm_h) // 2))
    return im.convert("RGB").resize((w, h), Image.LANCZOS)


def save(img, rel, **kw):
    path = os.path.join(OUT, rel)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, **kw)


DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

for name, pal in PALETTES.items():
    sfx = f"_{name}" if name else ""
    for dens, px in DENSITIES.items():
        save(on_bg(tile(px, pal), px), f"mipmap-{dens}/ic_launcher{sfx}.png")
    save(banner(320, 180, pal), f"mipmap-xhdpi/banner{sfx}.png")
    # splash logo: transparent background, tile centred with room around it for the system's icon mask
    sp = Image.new("RGBA", (770, 770), (0, 0, 0, 0))
    mark_px = int(770 * 0.62)
    sp.alpha_composite(tile(mark_px, pal), ((770 - mark_px) // 2, (770 - mark_px) // 2))
    save(sp, f"drawable-nodpi/ic_splash_logo{sfx}.webp", quality=95, method=6)
    save(wordmark(1085, 344, pal[0]), f"drawable-nodpi/app_logo_wordmark{WORDMARK_SUFFIX[name]}.png")

# in-app logo mark (square, no rounding: the app clips it itself) and TV banners
mk = tile(1080, PALETTES[""], radius_frac=0.0)
save(on_bg(mk, 1080), "drawable-nodpi/app_logo_mark.png")
save(on_bg(mk, 1080), "drawable/ic_launcher.png")   # used by notifications; Nuvio ships its own copy here
save(banner(1920, 1080, PALETTES[""]), "drawable-nodpi/tv_banner.png")
save(banner(1280, 720, PALETTES[""]), "drawable/tv_banner.png")
print("brand images written to", OUT)
