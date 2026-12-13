"""The Amethyst Heart (tools/mobs.py exports it as "heart"), designed on the preview page in
tools/concepts/heart (variant A). Its animation (anim family "heart") is the "ritual" style of that page:
the keys come from assets/amethystmod/anim/amethyst_heart.json, the rig is HeartAnimator.java.

The parts the fight depends on keep their names and places: the armour plates (plate_f_k / plate_b_k; k0 and
k5 break off in phase 2), the weak points of each phase (node_i with node_shell_i at the HeartNodeEntity
offsets, weak2_i and weak3_i with their caps at HeartEntity.WEAK), the rings of shards, the runes, the
aortas and the root veins. Painted without white sparkles."""
import math

from geo import Model


# ---------------------------------------------------------------- parts the fight depends on
def plates(m, outer="crystal", alt="bright", rim=None, thick=1.6):
    """Eight armour plates front and back, over a layer of light that shows through the seams."""
    for z in (-1, 1):
        zin, zout = (9.0, 9.6) if z > 0 else (-9.6, -9.0)
        m.cube("core", (-9.5, -10.5, zin), (9.5, 9.5, zout), "glow")
        k = 0
        for (x0, x1) in ((-9.5, -3.5), (-2.5, 2.5), (3.5, 9.5)):
            for (y0, y1) in ((-10.5, -4.5), (-3.5, 2.5), (3.5, 9.5)):
                if x0 == -2.5 and y0 == -3.5:
                    continue
                p0, p1 = (9.6, 9.6 + thick) if z > 0 else (-9.6 - thick, -9.6)
                cx, cy, cz = (x0 + x1) / 2, (y0 + y1) / 2, (p0 + p1) / 2
                part = f"plate_{'b' if z > 0 else 'f'}_{k}"
                m.part(part, "core", (cx, cy, cz))
                m.cube(part, (x0 - cx, y0 - cy, p0 - cz), (x1 - cx, y1 - cy, p1 - cz), outer if (x0 + y0) % 2 else alt)
                if rim:
                    # a thin rim standing proud of the plate
                    e0, e1 = (p1 - cz, p1 - cz + 0.8) if z > 0 else (p0 - cz - 0.8, p0 - cz)
                    m.cube(part, (x0 - cx, y0 - cy, e0), (x1 - cx, y0 - cy + 1, e1), rim)
                    m.cube(part, (x0 - cx, y1 - cy - 1, e0), (x1 - cx, y1 - cy, e1), rim)
                k += 1
        g0, g1 = (9.6, 12.4) if z > 0 else (-12.4, -9.6)
        m.cube("core", (-3, -3.5, g0), (3, 2.5, g1), "bright")
        h0, h1 = (12.4, 13.6) if z > 0 else (-13.6, -12.4)
        m.cube("core", (-2, -2.5, h0), (2, 1.5, h1), "glow")


def nodes(m, shell="crystal"):
    for i, (x, z) in enumerate(((18.4, 0), (-18.4, 0), (0, 18.4), (0, -18.4))):
        sh = f"node_shell_{i}"
        m.part(sh, None, (x, 4, z))
        m.cube(sh, (-3.5, -3.5, -3.5), (3.5, 3.5, 3.5), shell)
        m.cube(sh, (-2.5, 3.5, -2.5), (2.5, 5.5, 2.5), "bright")
        m.cube(sh, (-1, 5.5, -1), (1, 8.5, 1), "bright")
        n_ = f"node_{i}"
        m.part(n_, None, (x, 4, z))
        m.cube(n_, (-2.5, -2.5, -2.5), (2.5, 2.5, 2.5), "glow")
        m.cube(n_, (-3, -3, -1), (3, -2, 1), "bright")
        m.cube(n_, (-1, -3, -3), (1, -2, 3), "bright")
        m.cube(n_, (-1, 2.5, -1), (1, 4.5, 1), "bright")


def weak_points(m, cap="crystal"):
    for i, (x, z) in enumerate(((6.5, -1), (-6.5, -1), (6.5, 1), (-6.5, 1))):
        n_ = f"weak2_{i}"
        m.part(n_, "core", (x, -7.5, z * 9.0))
        m.cube(n_, (-2.8, -2.8, -1.6), (2.8, 2.8, 1.6), "glow")
        e0, e1 = sorted((z * 1.0, z * 2.0))
        m.cube(n_, (-1.2, -1.2, e0), (1.2, 1.2, e1), "eye")
        for (cx, cy) in ((-2.4, 2.0), (2.0, -2.4)):
            m.cube(n_, (cx, cy, -1.8), (cx + 0.8, cy + 0.8, 1.8), "bright")
        c_ = f"weak2_cap_{i}"
        m.part(c_, "core", (x, -7.5, z * 10.4))
        m.cube(c_, (-3.0, -3.0, -0.8), (3.0, 3.0, 0.8), cap)
    for i, (x, z) in enumerate(((9.6, 0), (-9.6, 0), (0, 8), (0, -8))):
        n_ = f"weak3_{i}"
        m.part(n_, "core", (x, -15.6, z))
        m.cube(n_, (-1.6, 0, -1.6), (1.6, 6, 1.6), "dark")
        m.cube(n_, (-2.2, -2.4, -2.2), (2.2, 1.6, 2.2), "glow")
        m.cube(n_, (-1.0, -4.4, -1.0), (1.0, -2.4, 1.0), "eye")
        c_ = f"weak3_cap_{i}"
        m.part(c_, "core", (x, -15.6, z))
        m.cube(c_, (-2.8, -3.0, -2.8), (2.8, 2.2, 2.8), cap)


def rings(m, shard="bright", tip="glow", butt="crystal", big=1.0, n1=10, n2=7):
    m.part("spin_ring2", None, (0, 26, 0), (0, 0, 18))
    for i in range(n2):
        a = i * 2 * math.pi / n2
        n_ = f"ring2_shard_{i}"
        m.part(n_, "spin_ring2", (38 * math.cos(a), 0, 38 * math.sin(a)), (0, i * 51, 30))
        m.cube(n_, (-1.5 * big, -5 * big, -1.5 * big), (1.5 * big, 5 * big, 1.5 * big), butt)
        m.cube(n_, (-0.5, 5 * big, -0.5), (0.5, 9 * big, 0.5), tip)
    m.part("spin_ring", None, (0, 26, 0))
    for i in range(n1):
        a = i * 2 * math.pi / n1
        n_ = f"ring_shard_{i}"
        m.part(n_, "spin_ring", (30 * math.cos(a), (i % 3 - 1) * 6, 30 * math.sin(a)), (20 * (i % 3), i * 36, 0))
        m.cube(n_, (-2 * big, -7 * big, -2 * big), (2 * big, 7 * big, 2 * big), shard)
        m.cube(n_, (-1, 7 * big, -1), (1, 13 * big, 1), tip)
        m.cube(n_, (-1, -12 * big, -1), (1, -7 * big, 1), butt)


def runes(m, plate="dark", eye_style="glow"):
    for i in range(4):
        a = i * math.pi / 2 + math.pi / 4
        n_ = f"rune_{i}"
        m.part(n_, None, (22 * math.cos(a), 46, 22 * math.sin(a)), (0, -math.degrees(a) + 90, 0))
        m.cube(n_, (-4, -6, -0.5), (4, 6, 0.5), plate)
        for (x0, y0) in ((-0.5, 3), (-1.5, 2), (0.5, 2), (-2.5, 1), (1.5, 1), (-3, 0), (2, 0),
                         (-2.5, -1), (1.5, -1), (-1.5, -2), (0.5, -2), (-0.5, -3)):
            m.cube(n_, (x0, y0, -0.8), (x0 + 1, y0 + 1, 0.8), eye_style)
        m.cube(n_, (-0.5, -0.5, -1.0), (0.5, 0.5, 1.0), "eye")


def roots(m, thick=4, style="dark", claws=False):
    for i in range(6):
        a = math.radians(i * 60 + 30)
        n_ = f"sway_vein_{i}"
        m.part(n_, None, (math.cos(a) * 8, 12, math.sin(a) * 8), (math.sin(a) * 38, 0, -math.cos(a) * 38))
        h = thick / 2
        m.cube(n_, (-h, -12, -h), (h, 0, h), style)
        m.cube(n_, (-0.5, -12, -h - 0.4), (0.5, 0, -h), "glow")
        m.part(n_ + "_b", n_, (0, -12, 0))
        m.cube(n_ + "_b", (-h + 0.5, -9, -h + 0.5), (h - 0.5, 0, h - 0.5), style)
        if claws:
            m.cube(n_ + "_b", (-h + 1, -12, -h + 1), (h - 1, -9, h - 1), "crystal")


# ---------------------------------------------------------------- bodies
def blob(m, part, cx, cy, cz, rx, ry, rz, step=4, styles=("rock", "crystal"), off=0, segs=3):
    """An ellipsoid of stacked slabs; each slab is split in `segs` pieces, the middle ones deeper."""
    n = max(2, round(2 * ry / step))
    for i in range(n):
        y0 = cy - ry + i * 2 * ry / n
        y1 = y0 + 2 * ry / n
        f = math.sqrt(max(0.0, 1 - (((y0 + y1) / 2 - cy) / ry) ** 2))
        w, d = rx * f, rz * f
        if w < 1.5:
            continue
        cuts = [-w + 2 * w * k / segs for k in range(segs + 1)]
        for k in range(segs):
            mid = 1 - abs((k + 0.5) / segs - 0.5) * 2
            dd = d * (0.8 + 0.2 * mid)
            m.cube(part, (cx + cuts[k], y0, cz - dd), (cx + cuts[k + 1], y1, cz + dd), styles[(i + k + off) % len(styles)])


def vessel(m, name, parent, at, rot, h, w, tip=True, band="bright"):
    m.part(name, parent, at, rot)
    m.cube(name, (-w / 2, 0, -w / 2), (w / 2, h * 0.6, w / 2), "dark")
    m.cube(name, (-w / 2 - 0.5, h * 0.6, -w / 2 - 0.5), (w / 2 + 0.5, h * 0.6 + 1.5, w / 2 + 0.5), band)
    m.cube(name, (-w / 2 + 0.5, h * 0.6 + 1.5, -w / 2 + 0.5), (w / 2 - 0.5, h, w / 2 - 0.5), "crystal")
    if tip:
        m.cube(name, (-1, h, -1), (1, h + 3, 1), "glow")


def heart():
    """The Amethyst Heart, drawn at 4x scale in game (1 px here = 1/4 block). Feet are 1 block above the arena
    floor. A living heart: two chambers of crystal muscle (the left one bigger, the apex leaning down-left),
    atria on top, an aortic arch curving over, a pulmonary trunk and a vena cava; seams of light run between
    the chambers. The roots end in crystal claws."""
    m = Model("amethyst_heart", "heart", seed=18, sparkles=False)
    m.part("core", None, (0, 26, 0))
    blob(m, "core", -4, -2, 0, 16, 17, 9.2, styles=("rock", "rock", "crystal"))
    blob(m, "core", 9, 3, 0.4, 11.5, 13, 8.6, styles=("crystal", "rock"), off=1)
    blob(m, "core", -8, 14.5, 0, 8, 4.5, 6.5, step=3, styles=("dark", "rock"))
    blob(m, "core", 9, 15, 0, 6.5, 4, 5.5, step=3, styles=("dark", "rock"), off=1)
    blob(m, "core", -7, -17, 0, 6, 4, 5.5, step=3, styles=("crystal", "bright"))
    # the groove between the chambers glows, on both sides and over the top
    for z in (-1, 1):
        for (x, y) in ((5.5, 13), (6.5, 10.5), (10.5, -11), (9.5, -13.5), (7.5, -15.5)):
            m.cube("core", (x - 0.6, y - 1.5, z * 8.2 - 0.6), (x + 0.6, y + 1.5, z * 8.2 + 0.6), "glow")
    for sx in (-1, 1):
        m.cube("core", (sx * 19.5 - 0.5 if sx > 0 else -20.5, -6, -5), (sx * 19.5 + 0.5 if sx > 0 else -19.5, 6, 5), "glow")
    plates(m, outer="crystal", alt="bright", rim="dark")
    m.cluster("core", -15, 10, 0, 3, 6, 11, 3, lean=(0, -50), w=(2, 4))
    m.cluster("core", 17, 4, 0, 3, 6, 12, 3, lean=(0, 70), w=(2, 4))
    m.cluster("core", -10, -14, 0, 2, 5, 9, 2, lean=(0, -110), w=(2,))
    # aorta: rises from the middle and arches over to the left; pulmonary trunk to the right; vena cava behind
    vessel(m, "aorta_0", "core", (-2, 17, 0), (-6, 0, -8), 14, 7, tip=False)
    m.part("aorta_0_arch", "aorta_0", (0, 14, 0), (0, 0, -60))
    m.cube("aorta_0_arch", (-3, 0, -3), (3, 9, 3), "dark")
    m.cube("aorta_0_arch", (-3.5, 9, -3.5), (3.5, 10.5, 3.5), "bright")
    m.cube("aorta_0_arch", (-2.5, 10.5, -2.5), (2.5, 14, 2.5), "crystal")
    m.cube("aorta_0_arch", (-1, 14, -1), (1, 17, 1), "glow")
    vessel(m, "aorta_1", "core", (8, 16, 3), (-10, 0, 16), 18, 6)
    vessel(m, "aorta_2", "core", (-11, 15, -3), (10, 0, -22), 11, 5)
    roots(m, thick=5, style="dark", claws=True)
    nodes(m)
    weak_points(m)
    rings(m)
    runes(m)
    return m
