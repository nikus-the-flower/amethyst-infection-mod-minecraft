"""Amitariel's two forms (phase 1 and his true form in phase 2), designed on the preview page in
tools/concepts/amitariel. Both are painted without the white sparkles of the other crystal mobs.
Their animations (anim family "amitariel") come from assets/amethystmod/anim/amitariel.json."""
from geo import Model


# ---------------------------------------------------------------- shared upper body
def hips(m, y):
    m.part("torso", None, (0, y, 0))
    m.cube("torso", (-5, 0, -3), (5, 7, 3), "cloth")
    m.cube("torso", (-5.6, 0, -3.5), (5.6, 2, 3.5), "gold")
    m.cube("torso", (-1.5, 0.2, -4.0), (1.5, 1.8, -3.5), "glow")


def chest(m):
    m.part("chest", "torso", (0, 7, 0))
    m.cube("chest", (-5.5, 0, -3), (5.5, 10, 3), "cloth")
    m.cube("chest", (-5.8, 1, -3.6), (5.8, 9.5, -2.9), "armor")
    m.cube("chest", (-4.5, 2, -4.2), (4.5, 8.5, -3.6), "armor")
    m.cube("chest", (-2.2, 3.5, -4.8), (2.2, 7.5, -4.1), "bright")
    m.cube("chest", (-1.2, 4.3, -5.2), (1.2, 6.8, -4.7), "glow")
    m.cube("chest", (-5.8, 1, 2.9), (5.8, 9.5, 3.6), "armor")
    m.cube("chest", (-4.6, 9, -3.9), (4.6, 10.5, 3.9), "gold")
    m.cube("chest", (-5.9, 0.4, -3.8), (5.9, 1.2, 3.8), "gold")
    m.cluster("chest", 0, 6, 3, 5, 5, 11, 3, lean=(-30, 0), w=(2, 3))
    m.spike("chest", -4, 5, -3, 5, w=2, fwd=35, left=-25)
    m.spike("chest", -3, 7, -3, 4, w=1.5, fwd=40, left=-10)


def head(m, halo=False):
    m.part("head", "chest", (0, 10, 0))
    m.cube("head", (-5, 0, -5), (5, 10, 5), "skin")
    m.cube("head", (-5.3, 7.5, -5.3), (5.3, 10.6, 5.3), "hair")
    m.cube("head", (-5.3, 2, 3.6), (5.3, 10.6, 5.6), "hair")
    m.cube("head", (-5.3, 3, -2), (-4.8, 8, 3.6), "hair")
    m.cube("head", (4.8, 3, -2), (5.3, 8, 3.6), "hair")
    m.cube("head", (-5.4, 7, -5.4), (5.4, 7.9, 5.4), "gold")
    m.cube("head", (-1, 6.9, -5.9), (1, 8.6, -5.3), "glow")
    m.cube("head", (-3.6, 4.4, -5.4), (-1.4, 5.4, -5.0), "eye")
    m.cube("head", (1.4, 4.4, -5.4), (3.6, 5.4, -5.0), "eye")
    m.cube("head", (-3.8, 5.8, -5.3), (-1.2, 6.3, -5.0), "dark")
    m.cube("head", (1.2, 5.8, -5.3), (3.8, 6.3, -5.0), "dark")
    m.cube("head", (-1.2, 2.2, -5.2), (1.2, 2.6, -5.0), "rock")
    m.cube("head", (-0.6, 3, -5.6), (0.6, 4.4, -5.0), "skin")
    m.cube("head", (3.2, 1.5, -5.4), (4.8, 3.6, -4.2), "bright")
    # glowing tear-lines under the eyes: the Amethyst in his face
    m.cube("head", (-3.0, 2.6, -5.2), (-2.0, 4.4, -5.0), "glow")
    crown = ((0, -12, 0, 8), (2.6, -5, 22, 6), (-2.6, -5, -22, 6), (4.6, 10, 40, 5), (-4.6, 10, -40, 5))
    for x, fwd, left, h in crown:
        m.spike("head", x, 7.9, -3.5 if abs(x) < 3 else -1, h, w=1.5, fwd=fwd, left=left)
    # long hair falling down the back in two hinged strands
    m.part("hair", "head", (0, 3, 4.6))
    m.cube("hair", (-5, -8, -1), (5, 0, 1), "hair")
    m.part("hair_2", "hair", (0, -8, 0))
    m.cube("hair_2", (-4, -6, -1), (4, 0, 0.8), "hair")
    m.cube("hair_2", (-4.2, -1.5, -1.2), (4.2, -0.5, 1), "gold")
    if halo:
        m.part("halo", "head", (0, 7, 7.5))
        import math
        for i in range(12):
            a = i / 12 * 2 * math.pi
            x, y = math.cos(a) * 8, math.sin(a) * 8
            st = "glow" if i % 3 == 0 else "bright"
            m.cube("halo", (x - 1, y - 1, -0.5), (x + 1, y + 1, 0.5), st)


def arm(m, side, sx, claws=False):
    a = f"arm_{side}"
    m.part(a, "chest", (sx * 8, 8, 0))
    m.cube(a, (-2.6, -9, -2.6), (2.6, 1, 2.6), "cloth")
    # layered pauldron: a crowned top plate, a tilted second plate, gold rims, crystals
    pa = f"pauldron_{side}"
    m.part(pa, a, (0, 1.5, 0))
    m.cube(pa, (-4, -1, -4), (4, 2.5, 4), "armor")
    m.cube(pa, (-4.2, -1.4, -4.2), (4.2, -0.8, 4.2), "gold")
    m.cube(pa, (-2.5, 2.5, -2.5), (2.5, 3.2, 2.5), "armor")
    m.spike(pa, sx * 1.5, 3, 0, 7, w=2.5, left=sx * 25)
    m.spike(pa, sx * 2.5, 2.5, 1.5, 5, w=1.5, left=sx * 45, fwd=-20)
    m.spike(pa, sx * 0.5, 3, -1.5, 3, w=1.5, left=sx * 10, fwd=25)
    pb = f"pauldron_{side}2"
    m.part(pb, pa, (sx * 3.6, -1.2, 0), (0, 0, sx * 18))
    m.cube(pb, (-1, -3.2, -4.1), (1, 0, 4.1), "armor")
    m.cube(pb, (-1.1, -3.8, -4.2), (1.1, -3.2, 4.2), "gold")
    low = a + "_low"
    m.part(low, a, (0, -9, 0))
    m.cube(low, (-2.9, -6.5, -2.9), (2.9, 0, 2.9), "armor")
    m.cube(low, (-3, -4, -3), (3, -3.3, 3), "glow")
    m.cube(low, (-3.1, -7, -3.1), (3.1, -6.3, 3.1), "gold")
    m.spike(low, sx * 3, -2, 0, 5, w=1.5, left=sx * 60, fwd=180)
    hand = f"hand_{side}"
    m.part(hand, low, (0, -7, 0))
    m.cube(hand, (-2.2, -3, -2.2), (2.2, 0, 2.2), "skin")
    m.cube(hand, (-2.2, -4.2, -2.2), (2.2, -3, 0.5), "skin")
    if claws:
        for i, x in enumerate((-1.5, 0, 1.5)):
            m.spike(hand, x, -3.5, -1.5, 5 + (i == 1) * 2, w=1, fwd=200, style="bright", tip="glow")


def legs(m, divine=False):
    """Armoured legs with knees. In his true form he never stands on them: the greaves end in pointed crystal
    sabatons, a glowing gem sits on each knee and the fins on the shins are longer."""
    for side, sx in (("l", 1), ("r", -1)):
        leg = f"leg_{side}"
        m.part(leg, "torso", (sx * 2.8, 0, 0))
        m.cube(leg, (-2.7, -8, -2.7), (2.7, 0, 2.7), "cloth")
        low = leg + "_low"
        m.part(low, leg, (0, -8, 0))
        m.cube(low, (-2.9, -7, -2.9), (2.9, 0, 2.9), "armor")
        if not divine:
            m.cube(low, (-1.8, -2.2, -3.6), (1.8, 1, -2.8), "crystal")
            m.cube(low, (-3.1, -9, -3.9), (3.1, -6.6, 3.1), "dark")
            m.cube(low, (-3.2, -6.9, -4.0), (3.2, -6.3, 3.2), "gold")
            m.spike(low, sx * 3, -4, 0, 4, w=1.5, left=sx * 60)
            continue
        m.cube(leg, (-2.9, -1.2, -2.9), (2.9, 0, 2.9), "gold")
        m.cube(low, (-1.4, -1.6, -3.7), (1.4, 1.2, -2.9), "glow")
        m.cube(low, (-1.9, -2.2, -3.3), (1.9, 1.6, -2.9), "gold")
        m.cube(low, (-3.1, -7.6, -3.1), (3.1, -6.8, 3.1), "gold")
        m.cube(low, (-2.4, -10, -3.4), (2.4, -7.6, 2.4), "armor")
        m.spike(low, 0, -9.6, -1.4, 6, w=2.4, fwd=160, style="crystal", tip="glow")
        m.spike(low, sx * 3, -3, 0.5, 6, w=1.5, fwd=-20, left=sx * 70, style="crystal", tip="bright")


def skirt(m, long=0):
    """Front and back panels and side plates; long lengthens the panels (his true form trails them)."""
    m.part("skirt_f", "torso", (0, 0.5, -3.5))
    m.cube("skirt_f", (-3.2, -11 - long, -0.6), (3.2, 0, 0.2), "cloth")
    m.cube("skirt_f", (-3.2, -11.7 - long, -0.7), (3.2, -11 - long, 0.3), "glow")
    m.cube("skirt_f", (-1, -5, -0.9), (1, -2, -0.5), "gold")
    m.part("skirt_b", "torso", (0, 0.5, 3.5))
    m.cube("skirt_b", (-4.6, -12 - long * 1.5, -0.2), (4.6, 0, 0.6), "cloth")
    m.cube("skirt_b", (-4.6, -12.7 - long * 1.5, -0.3), (4.6, -12 - long * 1.5, 0.7), "glow")
    for side, sx in (("l", 1), ("r", -1)):
        n = f"skirt_{side}"
        m.part(n, "torso", (sx * 5.6, 0.5, 0), (0, 0, sx * 8))
        m.cube(n, (-0.6, -6.5, -3.3), (0.6, 0, 3.3), "armor")
        m.cube(n, (-0.7, -7.1, -3.4), (0.7, -6.5, 3.4), "gold")


def cape(m, wide=0.0):
    m.part("cape", "chest", (0, 9.5, 3.7), (8, 0, 0))
    m.cube("cape", (-5.6 - wide, -9, 0), (5.6 + wide, 0, 0.8), "cloth")
    m.cube("cape", (-6.2, -1, -0.2), (6.2, 0.4, 1.2), "gold")
    m.part("cape_2", "cape", (0, -9, 0))
    m.cube("cape_2", (-5.9 - wide, -9, 0), (5.9 + wide, 0, 0.8), "cloth")
    m.part("cape_3", "cape_2", (0, -9, 0))
    m.cube("cape_3", (-6.2 - wide, -9, 0), (6.2 + wide, 0, 0.8), "cloth")
    m.cube("cape_3", (-6.2 - wide, -10, 0), (6.2 + wide, -9, 0.9), "glow")


def spear(m, double=False):
    m.part("spear", "hand_r", (0, -1.5, -1), (-70, 0, 0))
    G = 14  # grip near the butt, so the spear can stand planted
    if double:
        G = 0  # a glaive is held in the middle
    lo_end, hi_end = (-16, 18) if double else (-24 + G, 31 + G)
    m.cube("spear", (-0.6, lo_end, -0.6), (0.6, hi_end, 0.6), "dark")
    for y in ((-12, 6, 14) if double else (-14, -2, 10, 22)):
        m.cube("spear", (-0.9, y + G, -0.9), (0.9, y + 1 + G, 0.9), "gold")
    m.cube("spear", (-0.8, -4, -0.8), (0.8, 4, 0.8), "cloth")

    def blade(sign, base):
        def c(lo, hi, st):
            if sign > 0:
                m.cube("spear", (lo[0], base + lo[1], lo[2]), (hi[0], base + hi[1], hi[2]), st)
            else:
                m.cube("spear", (lo[0], base - hi[1], lo[2]), (hi[0], base - lo[1], hi[2]), st)
        c((-1.2, -1, -1.2), (1.2, 1.5, 1.2), "gold")
        c((-4.5, 0.5, -0.6), (4.5, 1.8, 0.6), "bright")
        c((-5.5, 1.8, -0.5), (-3.8, 5, 0.5), "bright")
        c((3.8, 1.8, -0.5), (5.5, 5, 0.5), "bright")
        c((-6.2, 4.5, -0.4), (-5.2, 7, 0.4), "glow")
        c((5.2, 4.5, -0.4), (6.2, 7, 0.4), "glow")
        c((-3, 1.5, -0.7), (3, 10, 0.7), "crystal")
        c((-2, 10, -0.7), (2, 15, 0.7), "bright")
        c((-1, 15, -0.6), (1, 19, 0.6), "bright")
        c((-0.6, 2.5, -1), (0.6, 14, 1), "glow")
    blade(1, hi_end)
    if double:
        blade(-1, lo_end)
    else:
        m.cube("spear", (-0.9, -27 + G, -0.9), (0.9, -24 + G, 0.9), "gold")
        m.cube("spear", (-0.5, -30 + G, -0.5), (0.5, -27 + G, 0.5), "bright")
    # a ribbon tied under the blade
    m.part("tassel", "spear", (0.9, hi_end - 1, 0))
    m.cube("tassel", (-0.4, -8, -0.4), (0.4, 0, 0.4), "glow")
    m.cube("tassel", (-0.7, -9.5, -0.7), (0.7, -8, 0.7), "gold")


def orbit(m, y, n=3, r=13):
    import math
    m.part("orbit", None, (0, y, 0))
    for i in range(n):
        a = i / n * 2 * math.pi
        x, z = math.cos(a) * r, math.sin(a) * r
        name = f"orbit_{i}"
        m.part(name, "orbit", (x, 0, z))
        m.cube(name, (-1, 0, -1), (1, 4, 1), "crystal")
        m.cube(name, (-0.5, 4, -0.5), (0.5, 6, 0.5), "bright")
        m.cube(name, (-1, -3, -1), (1, 0, 1), "crystal")
        m.cube(name, (-0.5, -4.5, -0.5), (0.5, -3, 0.5), "glow")


def wing(m, side, sx):
    w = f"wing_{side}"
    m.part(w, "chest", (sx * 3, 8, 3.8), (-8, sx * -30, sx * -10))
    m.cube(w, (min(0, sx * 14), -1, -1), (max(0, sx * 14), 1.2, 1), "armor")
    m.cube(w, (sx * 13.5 - 1.3, -1.5, -1.5), (sx * 13.5 + 1.3, 1.5, 1.5), "gold")
    for i, x in enumerate((2.5, 6, 9.5, 12.5)):
        m.spike(w, sx * x, -0.5, 0, 8 + i * 3, w=2, fwd=180, left=sx * (-4 + i * 6), style="crystal", tip="bright")
    w2 = w + "_2"
    m.part(w2, w, (sx * 14, 0, 0), (0, 0, sx * -40))
    m.cube(w2, (min(0, sx * 15), -0.8, -0.8), (max(0, sx * 15), 0.8, 0.8), "armor")
    for i, x in enumerate((2, 5.5, 9, 12.5)):
        m.spike(w2, sx * x, -0.5, 0, 18 + i * 3, w=2, fwd=180, left=sx * (-10 + i * 8), style="crystal", tip="bright")
    m.spike(w2, sx * 15, 0, 0, 7, w=1.5, left=sx * -90, style="bright", tip="glow")


def robe_tail(m):
    m.part("robe", "torso", (0, 0.5, 0))
    m.cube("robe", (-5.6, -8, -3.6), (5.6, 0, 3.6), "cloth")
    m.cube("robe", (-1, -7, -4.0), (1, -1, -3.6), "gold")
    m.part("robe_2", "robe", (0, -8, 0))
    m.cube("robe_2", (-4.8, -7, -3.1), (4.8, 0, 3.1), "cloth")
    m.part("robe_3", "robe_2", (0, -7, 0))
    m.cube("robe_3", (-3.6, -5, -2.4), (3.6, 0, 2.4), "cloth")
    m.cube("robe_3", (-3.8, -5.8, -2.6), (3.8, -5, 2.6), "glow")
    m.spike("robe_3", 0, -5.5, 0, 6, w=2, fwd=180, style="crystal", tip="glow")


# ---------------------------------------------------------------- the two forms
def amitariel():
    """Phase 1, the apostle: spine split in two, knees, layered pauldrons, a hinged robe, a three-piece cape,
    long hair, a ribbon on the spear and three shards circling him."""
    m = Model("amitariel", "amitariel", seed=17, sparkles=False)
    hips(m, 17)
    chest(m)
    head(m)
    for side, sx in (("l", 1), ("r", -1)):
        arm(m, side, sx)
    legs(m)
    skirt(m)
    cape(m)
    spear(m)
    orbit(m, 30)
    return m


def amitariel_p2():
    """Phase 2, his true form: he no longer walks but floats, legs hanging and long panels trailing; crystal wings, a halo of light,
    claws of crystal on his free hand and a two-bladed glaive."""
    m = Model("amitariel_p2", "amitariel", seed=23, sparkles=False)
    hips(m, 24)
    chest(m)
    head(m, halo=True)
    arm(m, "l", 1, claws=True)
    arm(m, "r", -1)
    legs(m, divine=True)
    skirt(m, long=4)
    cape(m, wide=0.6)
    for side, sx in (("l", 1), ("r", -1)):
        wing(m, side, sx)
    spear(m, double=True)
    orbit(m, 30, n=4, r=15)
    return m
