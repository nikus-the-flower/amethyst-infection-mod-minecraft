"""Textures of the light effects drawn by code (not by cube models): rune circles and faceted crystals.

Run after gen_textures.py (it wipes textures/). Writes textures/effect/:
  rune.png         256x128: left half the outer rune ring, right half the inner geode pattern (both glow, additive)
  rune_fill.png    128x128: the zone under the runes, blended (not premultiplied)
  crystal_glow.png 32x64:   the glowing edges, vein and tip of a faceted crystal (rows 0-15 the tip);
                            its body wears the vanilla amethyst block

Glow textures are premultiplied (colour already multiplied by alpha): the effects are drawn additively,
where black adds nothing.
"""
import math
import random
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "src/main/resources/assets/amethystmod/textures/effect"
OUT.mkdir(parents=True, exist_ok=True)

GLOW = (255, 95, 235)
CORE = (255, 225, 255)
LINE = (255, 190, 250)
CRYSTAL = (146, 86, 212)
BRIGHT = (200, 146, 252)
DARK = (84, 60, 128)

random.seed(91)

# stroke width of the rune lines: thick enough to read on the floor from across the arena
W = 2.0


def premultiply(img):
    px = img.load()
    for y in range(img.height):
        for x in range(img.width):
            r, g, b, a = px[x, y]
            px[x, y] = (r * a // 255, g * a // 255, b * a // 255, a)
    return img


def glow_layer(size, draw_fn, blur):
    """Draws white shapes at 4x, scales down (smooth edges), then adds a soft coloured halo."""
    big = size * 4
    mask = Image.new("L", (big, big), 0)
    draw_fn(ImageDraw.Draw(mask), big)
    mask = mask.resize((size, size), Image.LANCZOS)
    halo = mask.filter(ImageFilter.GaussianBlur(blur))
    img = Image.new("RGBA", (size, size))
    px = img.load()
    m = mask.load()
    h = halo.load()
    for y in range(size):
        for x in range(size):
            line = m[x, y] / 255.0
            soft = min(1.0, h[x, y] / 255.0 * 2.2)
            a = max(line, soft * 0.85)
            if a <= 0.004:
                continue
            # the lines themselves are near white, the halo around them pink-violet
            t = line / a if a > 0 else 0
            col = tuple(int(GLOW[i] * (1 - t) + LINE[i] * t) for i in range(3))
            px[x, y] = col + (int(a * 255),)
    return img


def ring(d, c, r, width):
    d.ellipse((c - r, c - r, c + r, c + r), outline=255, width=width)


def outer_rune(d, s):
    c = s / 2
    u = s / 128
    ring(d, c, 61 * u, int(2.2 * W * u))
    ring(d, c, 47 * u, int(1.6 * W * u))
    # runes between the two circles: small angular glyphs, each different
    count = 16
    for i in range(count):
        a = i * 2 * math.pi / count
        gx, gy = c + 54 * u * math.cos(a), c + 54 * u * math.sin(a)
        # glyph axes: along the ring (t) and outward (n)
        tx, ty = -math.sin(a), math.cos(a)
        nx, ny = math.cos(a), math.sin(a)
        strokes = random.choice([
            [(-1, -1, -1, 1), (-1, 0, 1, 1)],
            [(0, -1, 0, 1), (-1, -0.2, 1, -0.2)],
            [(-1, 1, 0, -1), (0, -1, 1, 1)],
            [(-1, -1, 1, -1), (0, -1, 0, 1), (-1, 1, 1, 1)],
            [(-1, 0, 1, 0), (1, -1, 1, 1)],
            [(-1, -1, 1, 1), (1, -1, -1, 1)],
        ])
        for (t0, n0, t1, n1) in strokes:
            k = 3.6 * u
            p0 = (gx + (tx * t0 + nx * n0) * k, gy + (ty * t0 + ny * n0) * k)
            p1 = (gx + (tx * t1 + nx * n1) * k, gy + (ty * t1 + ny * n1) * k)
            d.line((p0, p1), fill=255, width=int(1.5 * W * u))
    # short ticks inside the inner circle
    for i in range(48):
        a = i * 2 * math.pi / 48
        r0, r1 = (41 if i % 4 == 0 else 44) * u, 46 * u
        d.line(((c + r0 * math.cos(a), c + r0 * math.sin(a)), (c + r1 * math.cos(a), c + r1 * math.sin(a))),
               fill=255, width=int(1.2 * W * u))


def crystal_shape(d, cx, cy, ax, ay, length, width, u, filled=False):
    """A crystal drawn flat: a long diamond from (cx, cy) along (ax, ay), widest a third of the way."""
    px, py = -ay, ax
    base = (cx, cy)
    mid = (cx + ax * length * 0.33, cy + ay * length * 0.33)
    tip = (cx + ax * length, cy + ay * length)
    pts = [base, (mid[0] + px * width, mid[1] + py * width), tip, (mid[0] - px * width, mid[1] - py * width)]
    if filled:
        d.polygon(pts, fill=255)
    else:
        d.polygon(pts, outline=255, width=int(1.5 * W * u))


def inner_rune(d, s):
    """A geode seen from above: a ring of crystals growing inward, and an amethyst cluster in the middle."""
    c = s / 2
    u = s / 128
    ring(d, c, 60 * u, int(1.6 * W * u))
    # eight crystals growing from the rim toward the middle, with a bead between each two
    for i in range(8):
        a = i * 2 * math.pi / 8
        ax, ay = -math.cos(a), -math.sin(a)
        crystal_shape(d, c + 57 * u * math.cos(a), c + 57 * u * math.sin(a), ax, ay, 22 * u, 4.2 * u, u)
        b = a + math.pi / 8
        r = 2.6 * u
        bx, by = c + 52 * u * math.cos(b), c + 52 * u * math.sin(b)
        d.ellipse((bx - r, by - r, bx + r, by + r), fill=255)
    # an inner circle broken into four arcs
    r = 29 * u
    for k in range(4):
        a0 = k * 90 + 12
        d.arc((c - r, c - r, c + r, c + r), a0, a0 + 66, fill=255, width=int(1.5 * W * u))
    # the cluster: a tall crystal with two smaller ones leaning out of its foot
    foot = c + 13 * u
    crystal_shape(d, c, foot, 0, -1, 30 * u, 5.5 * u, u, filled=True)
    for side in (-1, 1):
        ang = math.radians(32) * side
        crystal_shape(d, c + side * 3 * u, foot, math.sin(ang), -math.cos(ang), 19 * u, 3.6 * u, u, filled=True)


def runes():
    img = Image.new("RGBA", (256, 128))
    img.paste(glow_layer(128, outer_rune, 3.2), (0, 0))
    img.paste(glow_layer(128, inner_rune, 3.2), (128, 0))
    premultiply(img).save(OUT / "rune.png")
    rune_fill()


def rune_fill():
    """The marked zone under the runes: a disc of colour, clearer toward its rim, drawn blended (not added)
    so it shows on light floors too, where added light is lost."""
    size = 128
    img = Image.new("RGBA", (size, size))
    px = img.load()
    c = (size - 1) / 2
    for y in range(size):
        for x in range(size):
            r = math.hypot(x - c, y - c) / (size / 2)
            if r > 1.0:
                continue
            if r > 0.94:
                a = 0.85 * (1.0 - (r - 0.94) / 0.06)  # a crisp rim
            else:
                a = 0.18 + 0.32 * (r / 0.94) ** 2   # the inside, stronger toward the rim
            px[x, y] = (205, 40, 190, int(255 * a))
    img.save(OUT / "rune_fill.png")


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def crystal():
    body = Image.new("RGBA", (32, 64))
    glow = Image.new("RGBA", (32, 64))
    bp = body.load()
    gp = glow.load()
    for y in range(64):
        for x in range(32):
            edge = min(x, 31 - x) / 15.5  # 0 at a facet's edge, 1 in its middle
            if y < 16:
                # tip: from the shaft's colour up to near white at the point
                t = 1 - y / 16
                col = lerp(BRIGHT, CORE, 0.35 + 0.5 * (1 - t))
            else:
                t = (y - 16) / 47  # 0 at the top of the shaft, 1 at its foot
                col = lerp(BRIGHT, DARK, t * 0.85)
                # a faint lighter streak down each facet
                if 11 <= x <= 13:
                    col = lerp(col, BRIGHT, 0.35)
            shade = 0.82 + 0.18 * edge
            noise = random.randint(-7, 7)
            bp[x, y] = tuple(max(0, min(255, int(v * shade) + noise)) for v in col) + (255,)
            # glow: the facet's edges, a vein up the middle, and the tip
            a = 0.0
            if x in (0, 31):
                a = 0.55 if y >= 16 else 0.9
            elif x in (1, 30):
                a = 0.2
            if y >= 16 and 15 <= x <= 16:
                a = max(a, 0.25 + 0.55 * (1 - (y - 16) / 47))
            if y < 16:
                a = max(a, 0.35 + 0.65 * (1 - y / 16) * (1 - abs(x - 15.5) / 16))
            if a > 0:
                c = lerp(GLOW, CORE, min(1.0, a))
                gp[x, y] = c + (int(255 * min(1.0, a)),)
    premultiply(glow).save(OUT / "crystal_glow.png")


runes()
crystal()
print("effect textures written")
