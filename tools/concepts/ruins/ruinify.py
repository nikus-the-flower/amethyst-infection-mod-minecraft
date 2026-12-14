"""Generate 3 distinct ruined variants for every extracted server structure
and rebuild tools/concepts/ruins/index.html with an instant 4-way switcher
(Original / Variant 1 / Variant 2 / Variant 3).

Usage:
    python tools/concepts/ruins/ruinify.py
"""
import hashlib
import json
import math
import random
from collections import Counter, deque
from pathlib import Path

from extract import (
    COPPER_ANCHOR,
    ELVAL_ANCHOR,
    ESPADA_ANCHOR,
    FILAN_ANCHOR,
    HUB_ANCHOR,
    NATURAL_TERRAIN,
    PRISMARINE_IDS,
    STRUCTURES,
    base_id,
    block_kind,
    build_mesh_payload,
    state_props,
)

HERE = Path(__file__).resolve().parent
STRUCT_DIR = HERE / "structures"
VARIANTS_DIR = HERE / "variants"

# ---------------------------------------------------------------------------
# Deterministic smooth 3D value noise (pure Python, zero extra deps)
# ---------------------------------------------------------------------------

def _hash3(ix: int, iy: int, iz: int, seed: int) -> float:
    n = (ix * 374761393 + iy * 668265263 + iz * 2147483647 + seed * 1274126177) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFFFF) / 0x1000000


def _fade(t: float) -> float:
    return t * t * (3.0 - 2.0 * t)


def noise3(x: float, y: float, z: float, seed: int) -> float:
    ix, iy, iz = math.floor(x), math.floor(y), math.floor(z)
    fx, fy, fz = _fade(x - ix), _fade(y - iy), _fade(z - iz)
    c000 = _hash3(ix, iy, iz, seed)
    c100 = _hash3(ix + 1, iy, iz, seed)
    c010 = _hash3(ix, iy + 1, iz, seed)
    c110 = _hash3(ix + 1, iy + 1, iz, seed)
    c001 = _hash3(ix, iy, iz + 1, seed)
    c101 = _hash3(ix + 1, iy, iz + 1, seed)
    c011 = _hash3(ix, iy + 1, iz + 1, seed)
    c111 = _hash3(ix + 1, iy + 1, iz + 1, seed)
    x00 = c000 + (c100 - c000) * fx
    x10 = c010 + (c110 - c010) * fx
    x01 = c001 + (c101 - c001) * fx
    x11 = c011 + (c111 - c011) * fx
    y0 = x00 + (x10 - x00) * fy
    y1 = x01 + (x11 - x01) * fy
    return y0 + (y1 - y0) * fz


def fbm3(x: float, y: float, z: float, seed: int) -> float:
    return 0.65 * noise3(x, y, z, seed) + 0.35 * noise3(x * 2.1, y * 2.1, z * 2.1, seed + 97)


# ---------------------------------------------------------------------------
# Block material categories & realistic Minecraft weathering maps
# ---------------------------------------------------------------------------

def is_wood(bid: str) -> bool:
    s = bid.replace("minecraft:", "")
    return any(k in s for k in ("planks", "_log", "_wood", "oak_", "spruce_", "birch_", "dark_oak_", "jungle_", "acacia_", "mangrove_", "cherry_", "bookshelf", "lectern", "barrel", "chest", "crafting_table", "ladder", "sign", "fence", "door", "trapdoor"))


def is_stone_like(bid: str) -> bool:
    s = bid.replace("minecraft:", "")
    return any(k in s for k in ("stone", "deepslate", "tuff", "brick", "blackstone", "basalt", "andesite", "diorite", "granite", "cobble", "quartz", "sandstone", "concrete", "terracotta"))


def is_glass(bid: str) -> bool:
    return "glass" in bid


def is_light(bid: str) -> bool:
    s = bid.replace("minecraft:", "")
    return any(k in s for k in ("torch", "lantern", "glowstone", "shroomlight", "campfire", "candle", "redstone_lamp")) and s != "sea_lantern"


def is_fragile_decor(bid: str) -> bool:
    s = bid.replace("minecraft:", "")
    return any(k in s for k in (
        "sign", "banner", "button", "lever", "pressure_plate", "carpet",
        "flower_pot", "candle", "torch", "lantern", "rail", "ladder",
        "redstone_wire", "repeater", "comparator", "painting", "item_frame",
        "bell", "tripwire", "snow", "vine", "bed", "door", "trapdoor",
    ))


def needs_floor_support(bid: str) -> bool:
    s = bid.replace("minecraft:", "")
    return any(k in s for k in (
        "carpet", "pressure_plate", "rail", "redstone_wire", "repeater", "comparator",
        "flower_pot", "candle", "bed", "lectern", "brewing_stand", "anvil", "campfire",
        "sapling", "sugar_cane", "azalea",
    )) or s in ("minecraft:torch", "minecraft:soul_torch", "minecraft:redstone_torch")


def needs_any_neighbor(bid: str) -> bool:
    s = bid.replace("minecraft:", "")
    return any(k in s for k in ("wall_torch", "wall_sign", "wall_banner", "ladder", "button", "lever", "vine", "tripwire_hook", "lantern", "chain", "bell"))


def is_solid_structural(bid: str) -> bool:
    if bid in NATURAL_TERRAIN and bid in ("minecraft:water", "minecraft:lava"):
        return False
    if is_fragile_decor(bid):
        return False
    if "_leaves" in bid or bid == "minecraft:cobweb":
        return False
    return True


def weather_block(st: str, rng: random.Random, intensity: float, is_bunker: bool) -> str:
    """Apply realistic material weathering while preserving BlockState properties where possible."""
    bid = base_id(st)
    props_str = "[" + st.split("[", 1)[1] if "[" in st else ""
    s = bid.replace("minecraft:", "")

    # Keep water/air/leaves/cobweb/redstone_block mostly intact
    if s in ("water", "lava", "cobweb", "moss_block", "moss_carpet"):
        return st

    # Bunker prismarine weathering (durable!)
    if is_bunker and bid in PRISMARINE_IDS:
        if s == "sea_lantern":
            if rng.random() < intensity * 0.45:
                return "minecraft:dark_prismarine"
            return st
        if s == "prismarine_bricks":
            r = rng.random()
            if r < intensity * 0.28:
                return "minecraft:prismarine"
            if r < intensity * 0.42:
                return "minecraft:dark_prismarine"
            if r < intensity * 0.50:
                return "minecraft:cracked_deepslate_bricks"
        elif s == "prismarine":
            if rng.random() < intensity * 0.22:
                return "minecraft:mossy_cobblestone"
        return st

    # Stone bricks
    if s == "stone_bricks":
        r = rng.random()
        if r < intensity * 0.35:
            return "minecraft:cracked_stone_bricks"
        if r < intensity * 0.62:
            return "minecraft:mossy_stone_bricks"
        if r < intensity * 0.78:
            return "minecraft:cobblestone"
        if r < intensity * 0.88:
            return "minecraft:mossy_cobblestone"
        return st

    if s in ("stone_brick_stairs", "stone_brick_slab", "stone_brick_wall"):
        r = rng.random()
        if r < intensity * 0.38:
            return st.replace("stone_brick_", "mossy_stone_brick_")
        if r < intensity * 0.60:
            return st.replace("stone_brick_", "cobblestone_")
        return st

    if s == "cobblestone":
        if rng.random() < intensity * 0.45:
            return "minecraft:mossy_cobblestone"
        if rng.random() < intensity * 0.20:
            return "minecraft:andesite"
        return st

    if s in ("cobblestone_stairs", "cobblestone_slab", "cobblestone_wall"):
        if rng.random() < intensity * 0.40:
            return st.replace("cobblestone_", "mossy_cobblestone_")
        return st

    if s == "stone":
        r = rng.random()
        if r < intensity * 0.25:
            return "minecraft:cobblestone"
        if r < intensity * 0.40:
            return "minecraft:andesite"
        return st

    # Deepslate bricks & tiles
    if s == "deepslate_bricks":
        r = rng.random()
        if r < intensity * 0.45:
            return "minecraft:cracked_deepslate_bricks"
        if r < intensity * 0.65:
            return "minecraft:cobbled_deepslate"
        return st

    if s == "deepslate_tiles":
        r = rng.random()
        if r < intensity * 0.45:
            return "minecraft:cracked_deepslate_tiles"
        if r < intensity * 0.65:
            return "minecraft:cobbled_deepslate"
        return st

    # Tuff bricks (Filan Archive basement!)
    if s == "tuff_bricks":
        r = rng.random()
        if r < intensity * 0.30:
            return "minecraft:tuff"
        if r < intensity * 0.46:
            return "minecraft:polished_tuff"
        if r < intensity * 0.56:
            return "minecraft:mossy_cobblestone"
        return st

    # Red bricks / terracotta
    if s == "bricks":
        r = rng.random()
        if r < intensity * 0.28:
            return "minecraft:granite"
        if r < intensity * 0.44:
            return "minecraft:terracotta"
        if r < intensity * 0.54:
            return "minecraft:cobblestone"
        return st

    # Copper oxidation weathering (after centuries even waxed copper loses wax and develops patina!)
    if "copper" in s and "ore" not in s and "raw_" not in s:
        base_s = s.replace("waxed_", "")
        unwaxed_st = st.replace("minecraft:waxed_", "minecraft:")
        def ox(stage: str) -> str:
            if base_s == "copper_block":
                return f"minecraft:{stage}_copper"
            return unwaxed_st.replace("minecraft:", f"minecraft:{stage}_")
        if not any(p in base_s for p in ("exposed_", "weathered_", "oxidized_")):
            r = rng.random()
            if r < intensity * 0.35:
                return ox("exposed")
            if r < intensity * 0.65:
                return ox("weathered")
            if r < intensity * 0.85:
                return ox("oxidized")
        elif "exposed_" in base_s and rng.random() < intensity * 0.55:
            return unwaxed_st.replace("exposed_", rng.choice(("weathered_", "oxidized_")))
        elif "weathered_" in base_s and rng.random() < intensity * 0.45:
            return unwaxed_st.replace("weathered_", "oxidized_")
        return st

    # Planks aging slightly
    if s == "oak_planks":
        if rng.random() < intensity * 0.22:
            return "minecraft:spruce_planks"
        return st
    if s == "spruce_planks":
        if rng.random() < intensity * 0.18:
            return "minecraft:dark_oak_planks"
        return st

    # Bookshelves decaying into empty planks / cobweb
    if s in ("bookshelf", "chiseled_bookshelf"):
        r = rng.random()
        if r < intensity * 0.24:
            return "minecraft:oak_planks"
        if r < intensity * 0.34:
            return "minecraft:cobweb"
        return st

    # Grass turning patchy with coarse dirt / moss
    if s == "grass_block":
        r = rng.random()
        if r < intensity * 0.22:
            return "minecraft:moss_block"
        if r < intensity * 0.34:
            return "minecraft:coarse_dirt"
        return st

    return st


def broken_edge_variant(st: str, rng: random.Random) -> str:
    """Turn a newly exposed top-of-wall full cube into a slab/stairs/wall for jagged ruins."""
    bid = base_id(st)
    s = bid.replace("minecraft:", "")
    d = rng.choice(("north", "south", "east", "west"))
    if "stone_brick" in s:
        return rng.choice((
            "minecraft:stone_brick_slab[type=bottom]",
            "minecraft:mossy_stone_brick_slab[type=bottom]",
            f"minecraft:stone_brick_stairs[facing={d},half=bottom]",
            "minecraft:stone_brick_wall[up=true]",
        ))
    if "cobblestone" in s or s == "stone" or s == "andesite":
        return rng.choice((
            "minecraft:cobblestone_slab[type=bottom]",
            "minecraft:mossy_cobblestone_slab[type=bottom]",
            f"minecraft:cobblestone_stairs[facing={d},half=bottom]",
            "minecraft:cobblestone_wall[up=true]",
        ))
    if "deepslate" in s:
        return rng.choice((
            "minecraft:cobbled_deepslate_slab[type=bottom]",
            "minecraft:deepslate_brick_slab[type=bottom]",
            f"minecraft:cobbled_deepslate_stairs[facing={d},half=bottom]",
        ))
    if "tuff" in s:
        return rng.choice((
            "minecraft:tuff_brick_slab[type=bottom]",
            "minecraft:polished_tuff_slab[type=bottom]",
        ))
    if s == "bricks":
        return rng.choice((
            "minecraft:brick_slab[type=bottom]",
            f"minecraft:brick_stairs[facing={d},half=bottom]",
        ))
    if "spruce" in s and "planks" in s:
        return rng.choice((
            "minecraft:spruce_slab[type=bottom]",
            f"minecraft:spruce_stairs[facing={d},half=bottom]",
        ))
    if "dark_oak" in s and "planks" in s:
        return "minecraft:dark_oak_slab[type=bottom]"
    if "oak" in s and "planks" in s:
        return "minecraft:oak_slab[type=bottom]"
    return st


def debris_from_block(st: str, rng: random.Random) -> str:
    """Turn a fallen building block into realistic ground rubble."""
    bid = base_id(st)
    if bid in PRISMARINE_IDS:
        return rng.choice(("minecraft:prismarine_slab[type=bottom]", "minecraft:prismarine", "minecraft:cobbled_deepslate_slab[type=bottom]"))
    if is_wood(bid):
        if "dark_oak" in bid:
            return rng.choice(("minecraft:dark_oak_slab[type=bottom]", "minecraft:dark_oak_planks"))
        if "spruce" in bid:
            return rng.choice(("minecraft:spruce_slab[type=bottom]", "minecraft:spruce_planks"))
        return rng.choice(("minecraft:oak_slab[type=bottom]", "minecraft:spruce_slab[type=bottom]"))
    if "deepslate" in bid or "blackstone" in bid:
        return rng.choice(("minecraft:cobbled_deepslate_slab[type=bottom]", "minecraft:cobbled_deepslate", "minecraft:gravel"))
    if "tuff" in bid:
        return rng.choice(("minecraft:tuff_slab[type=bottom]", "minecraft:tuff", "minecraft:cobblestone_slab[type=bottom]"))
    if "brick" in bid and "stone" not in bid:
        return rng.choice(("minecraft:brick_slab[type=bottom]", "minecraft:cobblestone_slab[type=bottom]", "minecraft:gravel"))
    return rng.choice((
        "minecraft:cobblestone_slab[type=bottom]",
        "minecraft:mossy_cobblestone_slab[type=bottom]",
        "minecraft:stone_brick_slab[type=bottom]",
        "minecraft:cobblestone",
        "minecraft:mossy_cobblestone",
        "minecraft:gravel",
    ))


# ---------------------------------------------------------------------------
# Core ruinification engine (3 artistic variants!)
# ---------------------------------------------------------------------------

VARIANT_META = {
    1: {
        "short": "Вариант 1: Заброшенные",
        "desc": "Умеренное обветшание (~70–80% целостности): силуэт здания легко узнаётся, крыша пробита в 1–2 местах с осыпями на полу, выбиты стёкла, мох, трещины и паутина.",
    },
    2: {
        "short": "Вариант 2: Разрушенные",
        "desc": "Сильный обвал (~45–60%): крыша и верхняя часть снесены волной разрушения, широкие проломы в стенах с рваными краями, крупные завалы щебня внутри и снаружи.",
    },
    3: {
        "short": "Вариант 3: Остов руин",
        "desc": "Глубокий распад (~25–40%): от деревянных частей остались лишь каркас и балки, уцелели каменные основания, колонны, башни и подземные этажи (подвал-архив и бункер).",
    },
}


def ruinify_structure(struct_id: str, blocks_world: dict, spec: dict, variant: int) -> dict:
    """Deterministically transform a structure dict {(wx,wy,wz): state} into ruined variant 1, 2, or 3."""
    x0, x1, y0, y1, z0, z1 = spec["box"]
    ground_y = spec["ground_y"]
    is_bunker = struct_id.startswith("filan_bunker")
    is_archive = ("archive" in struct_id) or struct_id in ("poi_radio_bunker", "copper_under_temple")
    is_hub = spec["group"] == "Центр (Хаб)" or struct_id == "rift_zero"
    is_factory = struct_id in ("poi_copper_factory", "rift_zero")

    # Deterministic seed from structure id + variant
    h = int(hashlib.md5(f"{struct_id}:v{variant}".encode()).hexdigest()[:8], 16)
    rng = random.Random(h)
    nseed = h & 0x7FFFFFFF

    # Variant parameters (tuned after visual QA for unmistakable V1 / V2 / V3 progression)
    if variant == 1:
        decay_base = 0.30
        wood_mult = 1.28
        stone_mult = 0.78
        weather_int = 0.50
        overgrow = 0.20
        cobweb_p = 0.10
        rubble_stone_keep = 0.24
        rubble_wood_keep = 0.08
        glass_break = 0.65
        light_kill = 0.80
        edge_sculpt = 0.48
        amethyst_p = 0.0
    elif variant == 2:
        decay_base = 0.54
        wood_mult = 1.48
        stone_mult = 0.92
        weather_int = 0.76
        overgrow = 0.34
        cobweb_p = 0.15
        rubble_stone_keep = 0.26
        rubble_wood_keep = 0.07
        glass_break = 0.90
        light_kill = 0.94
        edge_sculpt = 0.66
        amethyst_p = 0.028 if is_hub else 0.0
    else:  # variant 3: dramatic skeleton / deep decay
        decay_base = 0.76
        wood_mult = 1.75
        stone_mult = 1.05
        weather_int = 0.94
        overgrow = 0.46
        cobweb_p = 0.16
        rubble_stone_keep = 0.22
        rubble_wood_keep = 0.05
        glass_break = 0.98
        light_kill = 0.98
        edge_sculpt = 0.80
        amethyst_p = 0.05 if is_hub else 0.0

    # Random slant direction for asymmetric broken skyline (differs per variant!)
    ang = rng.uniform(0, math.tau)
    dir_x, dir_z = math.cos(ang), math.sin(ang)
    cx = (x0 + x1) * 0.5
    cz = (z0 + z1) * 0.5
    span = max(10.0, max(x1 - x0, z1 - z0) * 0.5)

    # Find actual building blocks above ground so breaches ALWAYS hit the structure!
    bldg_coords = [
        (x, y, z) for (x, y, z), st in blocks_world.items()
        if block_kind(base_id(st)) != 1 and y > ground_y
    ]
    bldg_ys = [p[1] for p in bldg_coords]
    min_by = min(bldg_ys) if bldg_ys else ground_y
    max_by = max(bldg_ys) if bldg_ys else ground_y + 10
    h_above = max(3.0, max_by - ground_y)

    # Pick 2–4 localized collapse/breach centers directly on upper building blocks!
    upper_coords = [p for p in bldg_coords if p[1] >= ground_y + max(1, int(h_above * 0.35))] or bldg_coords
    n_breaches = variant + 1
    breaches = []
    if upper_coords:
        for _ in range(n_breaches):
            bx, by, bz = rng.choice(upper_coords)
            br = rng.uniform(3.2 + variant * 0.7, 5.2 + variant * 1.9)
            breaches.append((bx, by, bz, br))

    # Step 1: Decide which blocks survive vs. collapse, keeping fallen blocks for debris!
    out = {}
    fallen = []  # (x, y, z, state)

    for (x, y, z), st in blocks_world.items():
        bid = base_id(st)
        kind = block_kind(bid)

        # Strip server player signs (leave structures clean of OOC text)
        if "sign" in bid:
            continue

        # In Copper Factory and Rift (0, 0), preserve the iconic amethyst / obsidian core even in v2/v3
        if is_factory and ("amethyst" in bid or (struct_id == "rift_zero" and "obsidian" in bid)):
            if variant == 3 and rng.random() < 0.12:
                continue
            out[(x, y, z)] = st
            continue

        # In Dark Cottage, remove vanilla obsidian nether portal frame in ruined variants
        if struct_id == "poi_dark_cottage" and bid in ("minecraft:obsidian", "minecraft:nether_portal"):
            continue

        # Natural terrain (grass, dirt, water, stone foundation) stays intact & keeps kind == 1
        if kind == 1:
            if "_leaves" in bid:
                # Trim/thin some old trees on edges in v2/v3, keep most
                if rng.random() < 0.08 * variant:
                    continue
            elif bid == "minecraft:grass_block":
                r_g = rng.random()
                if r_g < weather_int * 0.14:
                    out[(x, y, z)] = "minecraft:coarse_dirt"
                    continue
                if r_g < weather_int * 0.22:
                    out[(x, y, z)] = "minecraft:podzol"
                    continue
            out[(x, y, z)] = st
            continue

        # --- SPECIAL CASE: PRISMARINE BUNKER (all 3 floors) ---
        if is_bunker or (y < ground_y - 3 and bid in PRISMARINE_IDS):
            # Prismarine is ancient & resilient!
            # Keep structural shell intact; instead add targeted ceiling/wall breaches,
            # cave-in debris, water leaks, and dimmed lanterns.
            if bid in PRISMARINE_IDS:
                # Only breach small localized spots on walls/ceilings (not floors!)
                n_val = fbm3(x * 0.14, y * 0.18, z * 0.14, nseed)
                # Detect if it's a floor (solid below or y at floor levels) vs ceiling/wall
                has_air_below = (x, y - 1, z) not in blocks_world
                has_air_above = (x, y + 1, z) not in blocks_world
                # Floor blocks stay walkable; ceiling/wall can crack or sprout cave-in stone
                if not has_air_above and has_air_below and variant >= 2 and n_val > (0.76 - variant * 0.06):
                    # Ceiling collapse chunk: replace prismarine with hanging deepslate/cobble & drop rubble below
                    out[(x, y, z)] = rng.choice(("minecraft:cobbled_deepslate", "minecraft:mossy_cobblestone", "minecraft:stone"))
                    fallen.append((x, y - 1, z, "minecraft:cobbled_deepslate"))
                    continue
                if variant == 3 and has_air_below and n_val > 0.74:
                    # Open small skylight/cave fissure in v3
                    fallen.append((x, y, z, st))
                    continue
                out[(x, y, z)] = weather_block(st, rng, weather_int, True)
                continue

            # Non-prismarine inside bunker (redstone, doors, decor, stone)
            if "redstone" in bid:
                # Keep most redstone wiring/blocks intact; break a few in v2/v3
                if rng.random() < (variant - 1) * 0.14:
                    continue
                out[(x, y, z)] = st
                continue
            if is_light(bid) and rng.random() < light_kill * 0.7:
                continue
            out[(x, y, z)] = weather_block(st, rng, weather_int, True)
            continue

        # --- SPECIAL CASE: FILAN UNDERGROUND ARCHIVE (under library, y < ground_y - 3) ---
        if y < ground_y - 3:
            # Underground archive survives much better than the surface building!
            arch_decay = decay_base * 0.25
            n_val = fbm3(x * 0.16, y * 0.16, z * 0.16, nseed)
            if is_light(bid) and rng.random() < light_kill * 0.65:
                continue
            if is_glass(bid) and rng.random() < glass_break * 0.6:
                continue
            # Preserve floors and stairways; only chip upper walls/ceiling slightly
            if y > min_by + 2 and n_val > (0.86 - arch_decay * 0.5) and (x, y - 1, z) not in blocks_world:
                fallen.append((x, y, z, st))
                continue
            out[(x, y, z)] = weather_block(st, rng, weather_int * 0.75, False)
            continue

        # --- SURFACE BUILDINGS ---
        # Glass shatters first
        if is_glass(bid):
            if rng.random() < glass_break:
                continue
            out[(x, y, z)] = st
            continue

        # Lights mostly go out
        if is_light(bid):
            if rng.random() < light_kill:
                continue
            out[(x, y, z)] = st
            continue

        # Ground floor foundation (y <= ground_y): stays mostly intact so footprint is readable!
        if y <= ground_y:
            n_g = fbm3(x * 0.18, y * 0.18, z * 0.18, nseed)
            if variant == 3 and is_wood(bid) and n_g > 0.58:
                # Rotted floorboards in v3 -> moss/dirt/hole
                if rng.random() < 0.45:
                    out[(x, y, z)] = rng.choice(("minecraft:moss_block", "minecraft:coarse_dirt"))
                continue
            out[(x, y, z)] = weather_block(st, rng, weather_int, False)
            continue

        # Height factor above ground (0 at y=ground_y+1 -> 1 at roof)
        hf = max(0.0, min(1.0, (y - ground_y) / h_above))

        # Directional slant across building (-1..+1): makes one side taller, other side more collapsed!
        slant = ((x - cx) * dir_x + (z - cz) * dir_z) / span  # approx -1..1

        # Smooth 3D structural noise
        n_struct = fbm3(x * 0.13, y * 0.11, z * 0.13, nseed)

        # Material durability factor
        mat_mult = wood_mult if is_wood(bid) else (stone_mult if is_stone_like(bid) else 1.1)

        # Breach proximity (localized collapse craters in roof/walls)
        breach_boost = 0.0
        for bx, by, bz, br in breaches:
            d = math.sqrt((x - bx) ** 2 + ((y - by) * 1.1) ** 2 + (z - bz) ** 2)
            if d < br:
                breach_boost = max(breach_boost, (1.0 - d / br) * 0.78)

        # Combined collapse score: higher up + slant side + noise + breaches + material fragility
        collapse_score = (
            hf * (0.58 + 0.36 * variant * 0.45)
            + slant * 0.24
            + (n_struct - 0.45) * 0.56
            + breach_boost
        ) * mat_mult

        # Protect structural corners slightly (stone columns / corner pillars stand longer!)
        near_corner = (min(x - x0, x1 - x) <= 2 and min(z - z0, z1 - z) <= 2)
        if near_corner and is_stone_like(bid):
            collapse_score -= 0.14

        # On taller buildings, protect the very first course above ground in v1/v2 so room footprints stay readable
        if h_above >= 7.0 and y == ground_y + 1 and is_stone_like(bid) and variant <= 2:
            collapse_score -= 0.18

        threshold = 1.04 - decay_base * 0.92
        if collapse_score > threshold:
            fallen.append((x, y, z, st))
            continue

        out[(x, y, z)] = weather_block(st, rng, weather_int, False)

    # Step 2: Gravity / Connected-Component pass (eliminates ALL floating roof/wall chunks!)
    if not is_bunker and not is_archive:
        grounded = set()
        q = deque()
        for pos, st in out.items():
            x, y, z = pos
            bid = base_id(st)
            # Grounded if at/below ground_y or on lowest layer of box
            if y <= ground_y or y <= y0 + 1:
                grounded.add(pos)
                q.append(pos)

        while q:
            x, y, z = q.popleft()
            for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)):
                np = (x + dx, y + dy, z + dz)
                if np in out and np not in grounded:
                    grounded.add(np)
                    q.append(np)

        # Drop any disconnected floating islands into fallen rubble!
        floating = [pos for pos in out if pos not in grounded]
        for pos in floating:
            st = out.pop(pos)
            fallen.append((pos[0], pos[1], pos[2], st))

    # Step 3: Sculpt ragged broken edges on newly exposed tops of walls
    to_sculpt = []
    for (x, y, z), st in out.items():
        if y <= ground_y or (x, y + 1, z) in out:
            continue
        # Was there a block above in the original structure (meaning this edge was broken)?
        if (x, y + 1, z) in blocks_world:
            bid = base_id(st)
            if is_solid_structural(bid) and block_kind(bid) == 0 and rng.random() < edge_sculpt:
                to_sculpt.append(((x, y, z), st))
    for pos, st in to_sculpt:
        out[pos] = broken_edge_variant(st, rng)

    # Step 4: Drop fallen blocks onto the floor below as realistic rubble piles!
    # Stone falls into durable rubble piles; wood rots away mostly over a century (keeps interiors walkable!)
    rng.shuffle(fallen)
    for fx, fy, fz, fst in fallen:
        fbid = base_id(fst)
        if is_fragile_decor(fbid) or is_glass(fbid) or block_kind(fbid) == 1:
            continue
        keep_p = rubble_wood_keep if is_wood(fbid) else rubble_stone_keep
        if rng.random() >= keep_p:
            continue
        # Slight horizontal scatter (±1 block) when falling
        rx = fx + rng.choice((-1, 0, 0, 0, 1))
        rz = fz + rng.choice((-1, 0, 0, 0, 1))
        if not (x0 <= rx <= x1 and z0 <= rz <= z1):
            continue
        # Drop straight down until hitting a solid block
        land_y = None
        min_drop_y = max(y0, ground_y - 1) if not is_bunker else max(y0, fy - 12)
        for ty in range(fy - 1, min_drop_y - 1, -1):
            below = out.get((rx, ty, rz))
            if below is not None:
                bbid = base_id(below)
                if bbid == "minecraft:water" or bbid == "minecraft:lava":
                    break
                if is_solid_structural(bbid) and "_slab" not in bbid and "_stairs" not in bbid:
                    if (rx, ty + 1, rz) not in out:
                        land_y = ty + 1
                break
        if land_y is not None:
            out[(rx, land_y, rz)] = debris_from_block(fst, rng)

    # Step 5: Bunker-specific atmospheric ruin touches (water puddles, cave-in moss/cobble, cobwebs)
    if is_bunker:
        puddle_chance = 0.015 * variant
        rubble_chance = 0.012 * variant
        bunker_add = {}
        for (x, y, z), st in list(out.items()):
            bid = base_id(st)
            if bid in PRISMARINE_IDS and (x, y + 1, z) not in out and (x, y + 2, z) not in out:
                # Walkable bunker floor block!
                n_p = fbm3(x * 0.22, y * 0.22, z * 0.22, nseed + 313)
                if variant >= 2 and n_p > (0.78 - variant * 0.04) and rng.random() < 0.35:
                    # Shallow moss/debris on floor
                    bunker_add[(x, y + 1, z)] = rng.choice((
                        "minecraft:moss_carpet",
                        "minecraft:cobbled_deepslate_slab[type=bottom]",
                        "minecraft:prismarine_slab[type=bottom]",
                    ))
                elif n_p < 0.22 and variant >= 2 and rng.random() < puddle_chance * 4:
                    # Damp floor block
                    out[(x, y, z)] = "minecraft:dark_prismarine"
                elif rng.random() < rubble_chance * 0.4:
                    bunker_add[(x, y + 1, z)] = "minecraft:cobblestone_slab[type=bottom]"
        for p, s in bunker_add.items():
            if p not in out:
                out[p] = s

    # Step 6: Overgrowth (moss, bushes/leaves creeping along damp walls) & Cobwebs in corners
    extras = {}
    for (x, y, z), st in out.items():
        bid = base_id(st)
        if block_kind(bid) == 1:
            continue

        # Cobwebs in shaded corners (touching >= 2 solid walls/ceiling)
        if not is_bunker or variant >= 1:
            if (x, y - 1, z) not in out and y > ground_y + 1:
                adj = sum(1 for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)) if (x + dx, y - 1, z + dz) in out)
                if adj >= 2 and rng.random() < cobweb_p:
                    extras[(x, y - 1, z)] = "minecraft:cobweb"

        # Moss & creeping foliage on outdoor damp surfaces (not inside deep bunker)
        if not is_bunker and y >= ground_y:
            if (x, y + 1, z) not in out and is_solid_structural(bid) and "_slab" not in bid and "_stairs" not in bid:
                n_m = fbm3(x * 0.25, y * 0.25, z * 0.25, nseed + 521)
                if n_m > (0.76 - overgrow * 0.55) and rng.random() < overgrow:
                    if y <= ground_y + 2:
                        extras[(x, y + 1, z)] = rng.choice(("minecraft:moss_carpet", "minecraft:oak_leaves[persistent=true]", "minecraft:azalea_leaves[persistent=true]"))
                    else:
                        extras[(x, y + 1, z)] = rng.choice(("minecraft:moss_carpet", "minecraft:moss_carpet", "minecraft:oak_leaves[persistent=true]"))
            # Subtle amethyst clusters ONLY in Center (Hub) v2/v3, strictly never in Filan!
            if amethyst_p > 0 and y >= ground_y and (x, y + 1, z) not in out and is_stone_like(bid):
                n_a = fbm3(x * 0.2, y * 0.2, z * 0.2, nseed + 777)
                if n_a > 0.72 and rng.random() < amethyst_p:
                    extras[(x, y + 1, z)] = rng.choice((
                        "minecraft:amethyst_cluster[facing=up]",
                        "minecraft:large_amethyst_bud[facing=up]",
                        "minecraft:amethyst_block",
                    ))

    for pos, st in extras.items():
        if pos not in out and (x0 <= pos[0] <= x1 and y0 <= pos[1] <= y1 and z0 <= pos[2] <= z1):
            out[pos] = st

    # Step 7: Cleanup unsupported decor & broken half-doors/beds
    for _ in range(2):
        bad = []
        for (x, y, z), st in out.items():
            bid = base_id(st)
            props = state_props(st)
            # Doors: require both lower & upper halves
            if "_door" in bid and "trapdoor" not in bid:
                half = props.get("half", "lower")
                partner = (x, y + 1, z) if half == "lower" else (x, y - 1, z)
                if partner not in out or base_id(out[partner]) != bid:
                    bad.append((x, y, z))
                    continue
                if half == "lower" and (x, y - 1, z) not in out:
                    bad.append((x, y, z))
                    continue
            # Floor-supported decor
            if needs_floor_support(bid):
                below = out.get((x, y - 1, z))
                if below is None or not is_solid_structural(base_id(below)):
                    bad.append((x, y, z))
                    continue
            # Wall/ceiling attached decor
            if needs_any_neighbor(bid):
                has_sup = any(
                    (x + dx, y + dy, z + dz) in out and is_solid_structural(base_id(out[(x + dx, y + dy, z + dz)]))
                    for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))
                )
                if not has_sup:
                    bad.append((x, y, z))
                    continue
        for pos in bad:
            out.pop(pos, None)

    return out


# ---------------------------------------------------------------------------
# Load extracted originals, generate 3 ruined variants each, rebuild index.html
# ---------------------------------------------------------------------------

def load_original_world_blocks(struct_id: str) -> tuple[dict, dict]:
    data = json.loads((STRUCT_DIR / f"{struct_id}.json").read_text("utf-8"))
    x0, x1, y0, y1, z0, z1 = data["world_box"]
    gy = data["ground_y"]
    pal = data["palette"]
    blocks = {}
    for lx, ly_rel, lz, si in data["blocks"]:
        blocks[(x0 + lx, gy + ly_rel, z0 + lz)] = pal[si]
    return data, blocks


def save_variant_json(struct_id: str, variant: int, orig_meta: dict, blocks_world: dict):
    vdir = VARIANTS_DIR / f"v{variant}"
    vdir.mkdir(parents=True, exist_ok=True)
    x0, x1, y0, y1, z0, z1 = orig_meta["world_box"]
    gy = orig_meta["ground_y"]

    pal = []
    pidx = {}
    entries = []
    for (wx, wy, wz), st in sorted(blocks_world.items()):
        si = pidx.get(st)
        if si is None:
            si = len(pal)
            pidx[st] = si
            pal.append(st)
        entries.append([wx - x0, wy - gy, wz - z0, si])

    out_obj = dict(orig_meta)
    out_obj["variant"] = variant
    out_obj["variant_name"] = VARIANT_META[variant]["short"]
    out_obj["palette"] = pal
    out_obj["blocks"] = entries
    (vdir / f"{struct_id}.json").write_text(
        json.dumps(out_obj, ensure_ascii=False, separators=(",", ":")),
        encoding="utf-8",
    )


def main():
    palette_map = {}
    palette_list = []

    spec_by_id = {s["id"]: s for s in STRUCTURES}
    all_variants_blocks = {}  # (struct_id, variant) -> world_blocks_dict
    catalogue_items = []

    for spec in STRUCTURES:
        sid = spec["id"]
        orig_meta, orig_blocks = load_original_world_blocks(sid)
        x0, x1, y0, y1, z0, z1 = spec["box"]
        ax, ay, az = spec["anchor"]
        cx_mid = (x0 + x1) // 2
        cz_mid = (z0 + z1) // 2
        rel_dx = cx_mid - ax
        rel_dz = cz_mid - az

        variants_payload = {}
        orig_bldg_count = max(1, sum(1 for st in orig_blocks.values() if block_kind(base_id(st)) != 1))

        for v in (0, 1, 2, 3):
            if v == 0:
                bdict = orig_blocks
            else:
                bdict = ruinify_structure(sid, orig_blocks, spec, v)
                save_variant_json(sid, v, orig_meta, bdict)

            all_variants_blocks[(sid, v)] = bdict
            local_blocks = {(wx - x0, wy - y0, wz - z0): st for (wx, wy, wz), st in bdict.items()}
            b64_mesh, n_quads = build_mesh_payload(local_blocks, palette_map, palette_list)
            bldg_cnt = sum(1 for st in bdict.values() if block_kind(base_id(st)) != 1)
            pct = 100 if v == 0 else min(100, round(100 * bldg_cnt / orig_bldg_count))
            variants_payload[str(v)] = {
                "mesh": b64_mesh,
                "quads": n_quads,
                "blocks": len(bdict),
                "bldg_blocks": bldg_cnt,
                "pct": pct,
            }

        mat_cnt = Counter(
            base_id(st).replace("minecraft:", "")
            for st in orig_blocks.values()
            if block_kind(base_id(st)) != 1
        )
        top_mats = [f"{k} ({v})" for k, v in mat_cnt.most_common(6)]

        catalogue_items.append({
            "id": sid,
            "group": spec["group"],
            "name": spec["name"],
            "desc": spec["desc"],
            "size": [x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1],
            "world_y_min": y0,
            "world_y_max": y1,
            "ground_y": spec["ground_y"],
            "world_center": [cx_mid, cz_mid],
            "offset": [rel_dx, rel_dz],
            "materials": top_mats,
            "variants": variants_payload,
            "footprints": [],
        })
        p1 = variants_payload["1"]["pct"]
        p2 = variants_payload["2"]["pct"]
        p3 = variants_payload["3"]["pct"]
        print(f"Ruinified {sid:22s}: orig=100% | v1={p1:3d}% | v2={p2:3d}% | v3={p3:3d}%")

    # Composite scenes in all 4 variants!
    composites = [
        (
            "composite_filan",
            "Композиции (паттерн сервера)",
            "Филан — комплексная схема",
            "Все выбранные постройки Филана на их реальных взаимных смещениях от якоря (яма + алтарь + бункер). Переключай варианты 0–3, чтобы сравнить целый город и три степени разрушения!",
            "filan",
            FILAN_ANCHOR,
        ),
        (
            "composite_hub",
            "Композиции (паттерн сервера)",
            "Центр (Хаб) — комплексная схема",
            "Отобранные постройки Центра (Церковь, форт, северные ворота с мостом и 4 обычных домика) на их реальных позициях сервера в оригинале и в 3 вариантах разрушения.",
            "hub",
            HUB_ANCHOR,
        ),
        (
            "composite_elval",
            "Композиции (паттерн сервера)",
            "Эльваль — комплексная схема",
            "Горный город Эльваль: все 8 ключевых построек (Великий зал, усадьба-архив, рынок, южные ворота с мостом, речной дом и усадьбы) на реальных взаимных позициях сервера, в оригинале и 3 вариантах руин!",
            "elval",
            ELVAL_ANCHOR,
        ),
        (
            "composite_espada",
            "Композиции (паттерн сервера)",
            "Эспада — комплексная схема",
            "Город Эспада: все 6 ключевых построек (Готический особняк, северный фахверковый дом, каменная ротонда, белокаменный дом, набережная стена и южная застава) на реальных позициях сервера, в оригинале и 3 вариантах руин!",
            "espada",
            ESPADA_ANCHOR,
        ),
        (
            "composite_copper_cult",
            "Композиции (паттерн сервера)",
            "Медная гора (Культ Бога Меди) — комплексная схема",
            "Весь регион Культа Бога Меди в искусственной Медной горе: Медная цитадель, подземный храм Бога Меди с детектором аметиста, база Ами на утёсе и северная терраса, в оригинале и 3 вариантах окисления и разрушения!",
            "copper",
            COPPER_ANCHOR,
        ),
    ]

    comp_entries = []
    for cid, cgroup, cname, cdesc, ctag, anchor in composites:
        members = [s for s in STRUCTURES if s.get("in_composite") == ctag]
        # Fixed global bounds from original so camera & footprints never jump across variants!
        min_x = min(s["box"][0] for s in members)
        max_x = max(s["box"][1] for s in members)
        min_y = min(s["box"][2] for s in members)
        max_y = max(s["box"][3] for s in members)
        min_z = min(s["box"][4] for s in members)
        max_z = max(s["box"][5] for s in members)

        ax, ay, az = anchor
        footprints = []
        for s in members:
            x0, x1, y0, y1, z0, z1 = s["box"]
            cx_m, cz_m = (x0 + x1) // 2, (z0 + z1) // 2
            footprints.append({
                "name": s["name"],
                "box": [x0 - min_x, y0 - min_y, z0 - min_z, x1 - min_x + 1, y1 - min_y + 1, z1 - min_z + 1],
                "offset": [cx_m - ax, cz_m - az],
            })

        variants_payload = {}
        orig_bldg_count = 1
        for v in (0, 1, 2, 3):
            merged = {}
            for s in members:
                for pos, st in all_variants_blocks[(s["id"], v)].items():
                    merged[pos] = st
            local_blocks = {(wx - min_x, wy - min_y, wz - min_z): st for (wx, wy, wz), st in merged.items()}
            b64_mesh, n_quads = build_mesh_payload(local_blocks, palette_map, palette_list)
            bldg_cnt = sum(1 for st in merged.values() if block_kind(base_id(st)) != 1)
            if v == 0:
                orig_bldg_count = max(1, bldg_cnt)
            variants_payload[str(v)] = {
                "mesh": b64_mesh,
                "quads": n_quads,
                "blocks": len(merged),
                "bldg_blocks": bldg_cnt,
                "pct": 100 if v == 0 else min(100, round(100 * bldg_cnt / orig_bldg_count)),
            }

        comp_entries.append({
            "id": cid,
            "group": cgroup,
            "name": cname,
            "desc": cdesc,
            "size": [max_x - min_x + 1, max_y - min_y + 1, max_z - min_z + 1],
            "world_y_min": min_y,
            "world_y_max": max_y,
            "ground_y": anchor[1],
            "world_center": [anchor[0], anchor[2]],
            "offset": [0, 0],
            "materials": [f"{f['name']} ({f['offset'][0]:+d}, {f['offset'][1]:+d})" for f in footprints],
            "variants": variants_payload,
            "footprints": footprints,
            "anchor_local": [ax - min_x, ay - min_y, az - min_z],
        })
        print(f"Composite {cid:20s}: v1={variants_payload['1']['pct']}% | v2={variants_payload['2']['pct']}% | v3={variants_payload['3']['pct']}%")

    payload = {
        "palette": palette_list,
        "variant_meta": {
            "0": {"short": "Оригинал (сервер)", "desc": "Исходная постройка 1-в-1 из мира 2-го сезона (без табличек)."},
            "1": VARIANT_META[1],
            "2": VARIANT_META[2],
            "3": VARIANT_META[3],
        },
        "items": comp_entries + catalogue_items,
    }

    tpl = (HERE / "viewer.html.in").read_text("utf-8")
    html = tpl.replace("__DATA__", json.dumps(payload, ensure_ascii=False, separators=(",", ":")))
    out_html = HERE / "index.html"
    out_html.write_text(html, encoding="utf-8")
    print(f"\nWrote {out_html} ({out_html.stat().st_size / 1024:.1f} KB, {len(palette_list)} palette colors, {len(payload['items']) * 4} meshes)")


if __name__ == "__main__":
    main()
