"""Build and export all production site blueprints for the mod into
src/main/resources/data/amethystmod/sites/*.json.gz.

Produces:
  - house.json.gz                 (Upgraded Cottage spawn house, Variant 1)
  - filan_pit_bunker.json.gz      (Altar + Ricardo pit + fully rebuilt 300-year weathered 3-floor Prismarine Bunker w/ Purity Shard)
  - filan_*.json.gz               (6 cleaned, grounded, overgrown Filan ruins + fully furnished ruined underground Library Archive)
  - hub_*.json.gz                 (Central square + 7 cleaned, grounded, overgrown Hub ruins w/ Chaos Flask)
  - emperor_palace.json.gz        (Deepslate Gothic ruined Imperial Palace — zero copper, sculpted cruciform silhouette, Emperor's Crown)

Also runs built-in 3D BFS walkability verification for the Bunker & Library Archive and renders QA previews into scratch/.
"""
from __future__ import annotations

import gzip
import json
import math
import random
import sys
from collections import Counter, deque
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONCEPTS = ROOT / "tools" / "concepts"
RUINS_V2 = CONCEPTS / "ruins" / "variants" / "v2"
HOUSES_DIR = CONCEPTS / "spawn_house" / "houses"
OUT_DIR = ROOT / "src" / "main" / "resources" / "data" / "amethystmod" / "sites"

sys.path.insert(0, str(CONCEPTS / "ruins"))
sys.path.insert(0, str(CONCEPTS / "spawn_house"))
from extract import base_id, block_kind
from build_houses import HouseBuilder


# Server-only / player-contraption / meme / sign / broken-chest blocks to ALWAYS strip from imported ruins
BANNED_SUBSTRINGS = (
    "_sign", "scaffolding", "command_block", "structure_block", "jigsaw", "barrier",
    "nether_portal", "end_portal", "obsidian", "piston", "redstone_wire", "repeater",
    "comparator", "observer", "slime_block", "honey_block", "hopper", "dropper",
    "dispenser", "tnt", "note_block", "jukebox", "farmland", "wheat", "carrots",
    "potatoes", "beetroots", "composter", "melon_stem", "pumpkin_stem", "ender_chest",
    "trapped_chest", "shulker_box", "beacon", "conduit", "respawn_anchor", "lodestone",
    "spawner", "bell", "lectern", "enchanting_table", "brewing_stand", "item_frame",
)

BANNED_EXACT = {
    "minecraft:chest", "minecraft:light", "minecraft:water", "minecraft:lava", "minecraft:kelp",
    "minecraft:seagrass", "minecraft:tall_seagrass", "minecraft:bubble_column",
    "minecraft:torch", "minecraft:wall_torch", "minecraft:soul_torch", "minecraft:soul_wall_torch",
    "minecraft:redstone_torch", "minecraft:redstone_wall_torch", "minecraft:lever",
    "minecraft:tripwire", "minecraft:tripwire_hook", "minecraft:string",
}

def chiseled_shelf(facing: str, rng: random.Random, fill_prob: float = 0.58) -> str:
    """Chiseled bookshelf facing inward toward the aisle with randomized half-looted book slots."""
    slots = ",".join(
        f"slot_{i}_occupied={'true' if rng.random() < fill_prob else 'false'}"
        for i in range(6)
    )
    return f"minecraft:chiseled_bookshelf[facing={facing},{slots}]"

FRAGILE_FLOOR_NEEDED = (
    "_carpet", "_pressure_plate", "_button", "_rail", "rail", "flower_pot",
    "snow", "candle", "lantern", "azalea", "sapling", "fern", "grass", "flower",
    "dandelion", "poppy", "tulip", "daisy", "cornflower", "allium", "orchid",
    "dead_bush", "mushroom", "rose_bush", "lilac", "peony", "sunflower",
)

NON_SOLID_SUPPORT = {
    "minecraft:air", "minecraft:water", "minecraft:lava", "minecraft:cobweb",
    "minecraft:vine", "minecraft:glow_lichen", "minecraft:moss_carpet",
    "minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern",
    "minecraft:ladder", "minecraft:chain", "minecraft:iron_bars",
}


def load_ruin_v2(struct_id: str) -> tuple[dict, dict[tuple[int, int, int], str]]:
    """Load a Variant 2 ruin JSON in coordinates relative to (center_x, ground_y, center_z)."""
    d = json.loads((RUINS_V2 / f"{struct_id}.json").read_text("utf-8"))
    x0, x1, y0, y1, z0, z1 = d["world_box"]
    cx = (x0 + x1) // 2
    cz = (z0 + z1) // 2
    pal = d["palette"]
    blocks: dict[tuple[int, int, int], str] = {}
    for lx, ly_rel, lz, si in d["blocks"]:
        wx = x0 + lx
        wz = z0 + lz
        blocks[(wx - cx, ly_rel, wz - cz)] = pal[si]
    return d, blocks


def is_banned_server_block(bid: str, no_amethyst: bool) -> bool:
    if no_amethyst and "amethyst" in bid:
        return True
    if bid in BANNED_EXACT:
        return True
    name = bid.split(":", 1)[-1]
    if any(sub in name for sub in BANNED_SUBSTRINGS):
        return True
    # Drop player beds/doors from imported ruins (half-broken doors/beds drop items on placement!)
    if name.endswith("_bed") or name.endswith("_door") or name.endswith("_banner") or name.endswith("_wall_banner"):
        return True
    return False


def strip_exterior_terrain(
    blocks: dict[tuple[int, int, int], str],
    keep_below_y: int = -999,
    no_amethyst: bool = False,
) -> dict[tuple[int, int, int], str]:
    """Keep architectural blocks while stripping raw natural terrain and all server-player junk."""
    out: dict[tuple[int, int, int], str] = {}
    bldg_xz = {
        (x, z)
        for (x, y, z), st in blocks.items()
        if block_kind(base_id(st)) != 1 and y >= 0 and not is_banned_server_block(base_id(st), no_amethyst)
    }
    if not bldg_xz:
        bldg_xz = {(x, z) for (x, y, z) in blocks}
    bx0 = min(p[0] for p in bldg_xz)
    bx1 = max(p[0] for p in bldg_xz)
    bz0 = min(p[1] for p in bldg_xz)
    bz1 = max(p[1] for p in bldg_xz)

    for (x, y, z), st in blocks.items():
        bid = base_id(st)
        if is_banned_server_block(bid, no_amethyst):
            continue
        if y < keep_below_y:
            continue
        kind = block_kind(bid)
        if kind == 1:
            if bid == "minecraft:moss_carpet" and y >= 1:
                if (x, y - 1, z) in blocks and block_kind(base_id(blocks[(x, y - 1, z)])) != 1:
                    out[(x, y, z)] = st
            continue
        if x < bx0 - 2 or x > bx1 + 2 or z < bz0 - 2 or z > bz1 + 2:
            continue
        out[(x, y, z)] = st
    return out


def prune_floating_and_ground(
    blocks: dict[tuple[int, int, int], str],
    foundation: str = "minecraft:stone_bricks",
    auto_shift_y: bool = True,
    seed: int = 101,
    allow_vines: bool = True,
) -> dict[tuple[int, int, int], str]:
    """1) Auto-normalize building Y so its actual main floor rests at y=0 (never levitating!).
    2) Delete disconnected floating debris/trapdoors via 3D connected-component BFS from ground.
    3) Fill solid masonry foundation columns down to y=-1 under any remaining y=1 wall overhangs.
    4) Drop unsupported fragile floor blocks (carpets/buttons/lanterns) so zero items drop on spawn.
    5) Add subtle native ruin overgrowth (vines, moss_carpet, cobwebs)."""
    rng = random.Random(seed)
    work = dict(blocks)
    if not work:
        return work

    # 1) Auto-normalize Y ONLY when the entire structure genuinely hovers above y=0 (p10 > 0),
    # so yards/fences already at y=0 NEVER get sunk 1 block into the ground!
    if auto_shift_y:
        col_min: dict[tuple[int, int], int] = {}
        for (x, y, z), st in work.items():
            bid = base_id(st)
            if y < -2 or y > 5:
                continue
            if "leaves" in bid or "trapdoor" in bid or "vine" in bid or "carpet" in bid:
                continue
            prev = col_min.get((x, z))
            if prev is None or y < prev:
                col_min[(x, z)] = y
        if col_min:
            vals = sorted(col_min.values())
            p10 = vals[max(0, int(len(vals) * 0.10))]
            if p10 > 0:
                work = {(x, y - p10, z): st for (x, y, z), st in work.items() if y - p10 >= -2}

    # Drop stray dirt/grass/sand/trapdoor stacks floating high without architectural wall attachment
    def is_structural(st: str) -> bool:
        bid = base_id(st)
        return not any(k in bid for k in ("trapdoor", "vine", "carpet", "cobweb", "leaves", "flower", "grass", "fern", "banner"))

    # Pre-ground columns hovering at y=1 BEFORE floating-island BFS so legitimate 1-block-elevated walls
    # (like a house beside a y=0 yard) get solid foundations instead of being pruned!
    pre_min: dict[tuple[int, int], int] = {}
    for (x, y, z), st in work.items():
        if y >= -2 and is_structural(st):
            prev = pre_min.get((x, z))
            if prev is None or y < prev:
                pre_min[(x, z)] = y
    weathered_found = [foundation, "minecraft:mossy_cobblestone", "minecraft:cracked_stone_bricks", "minecraft:cobblestone"]
    if "deepslate" in foundation:
        weathered_found = ["minecraft:deepslate_bricks", "minecraft:cracked_deepslate_bricks", "minecraft:cobbled_deepslate", "minecraft:mossy_cobblestone"]
    elif "tuff" in foundation:
        weathered_found = ["minecraft:tuff_bricks", "minecraft:polished_tuff", "minecraft:mossy_cobblestone", "minecraft:cobblestone"]
    for (x, z), my in pre_min.items():
        if my == 1:
            work[(x, 0, z)] = rng.choice(weathered_found)
            work[(x, -1, z)] = foundation
        elif my == 0 and (x, -1, z) not in work:
            work[(x, -1, z)] = foundation

    # 2) 3D connected-component BFS from ground (y <= 0)
    # Use 6-neighbors everywhere, plus 18-neighbors (edge-diagonal) ONLY between solid structural blocks (stairs/roofs)
    seeds = [p for p in work if p[1] <= 0]
    if not seeds:
        min_y = min(p[1] for p in work)
        seeds = [p for p in work if p[1] <= min_y + 1]
    visited = set(seeds)
    q = deque(seeds)
    nb6 = ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1))
    nb_diag = (
        (1, 1, 0), (-1, 1, 0), (0, 1, 1), (0, 1, -1),
        (1, -1, 0), (-1, -1, 0), (0, -1, 1), (0, -1, -1),
    )
    while q:
        x, y, z = q.popleft()
        cur_struct = is_structural(work[(x, y, z)])
        for dx, dy, dz in nb6:
            np = (x + dx, y + dy, z + dz)
            if np in work and np not in visited:
                visited.add(np)
                q.append(np)
        if cur_struct:
            for dx, dy, dz in nb_diag:
                np = (x + dx, y + dy, z + dz)
                if np in work and np not in visited and is_structural(work[np]):
                    visited.add(np)
                    q.append(np)

    work = {p: st for p, st in work.items() if p in visited}

    # Remove dangling trapdoor chimneys/pillars (trapdoors with no solid structural 6-neighbor)
    for _ in range(3):
        to_drop = []
        for (x, y, z), st in work.items():
            bid = base_id(st)
            if "trapdoor" in bid and y >= 1:
                has_solid_adj = any(
                    (x + dx, y + dy, z + dz) in work and is_structural(work[(x + dx, y + dy, z + dz)])
                    for dx, dy, dz in nb6
                )
                if not has_solid_adj:
                    to_drop.append((x, y, z))
        if not to_drop:
            break
        for p in to_drop:
            del work[p]

    # 3) Fill solid masonry foundation columns down to y=-1 under any wall column hovering at y=1 (or y=2 overhang)
    col_mins: dict[tuple[int, int], int] = {}
    col_has_wall: dict[tuple[int, int], bool] = {}
    for (x, y, z), st in work.items():
        if y < -2:
            continue
        prev = col_mins.get((x, z))
        if prev is None or y < prev:
            col_mins[(x, z)] = y
        if is_structural(st) and y >= 0:
            col_has_wall[(x, z)] = True

    weathered_found = [foundation, "minecraft:mossy_cobblestone", "minecraft:cracked_stone_bricks", "minecraft:cobblestone"]
    if "deepslate" in foundation:
        weathered_found = ["minecraft:deepslate_bricks", "minecraft:cracked_deepslate_bricks", "minecraft:cobbled_deepslate", "minecraft:mossy_cobblestone"]
    elif "tuff" in foundation:
        weathered_found = ["minecraft:tuff_bricks", "minecraft:polished_tuff", "minecraft:mossy_cobblestone", "minecraft:cobblestone"]

    for (x, z), my in col_mins.items():
        if not col_has_wall.get((x, z)):
            continue
        # If column starts at y=1, ALWAYS support it down to y=-1 so nothing ever hovers 1 block off the floor!
        if my == 1:
            work[(x, 0, z)] = rng.choice(weathered_found)
            work[(x, -1, z)] = foundation
        elif my == 0 and (x, -1, z) not in work:
            work[(x, -1, z)] = foundation

    # 4) Drop any unsupported fragile floor blocks / hanging lanterns so zero items pop off on world load
    clean_final = dict(work)
    for (x, y, z), st in list(clean_final.items()):
        bid = base_id(st)
        name = bid.split(":", 1)[-1]
        if bid == "minecraft:lantern" or bid == "minecraft:soul_lantern":
            if "hanging=true" in st:
                if (x, y + 1, z) not in clean_final:
                    del clean_final[(x, y, z)]
            else:
                if (x, y - 1, z) not in clean_final or base_id(clean_final[(x, y - 1, z)]) in NON_SOLID_SUPPORT:
                    del clean_final[(x, y, z)]
            continue
        if any(name.endswith(sfx) or sfx == name for sfx in FRAGILE_FLOOR_NEEDED):
            if (x, y - 1, z) not in clean_final or base_id(clean_final[(x, y - 1, z)]) in NON_SOLID_SUPPORT:
                del clean_final[(x, y, z)]

    # 5) Subtle baked-in ruin overgrowth: vines hanging down outer masonry walls & moss_carpet on ledges
    if allow_vines:
        wall_candidates = [
            (x, y, z) for (x, y, z), st in clean_final.items()
            if 2 <= y <= 9 and is_structural(st)
            and any(k in base_id(st) for k in ("stone", "brick", "cobble", "tuff", "deepslate", "log", "planks"))
        ]
        rng.shuffle(wall_candidates)
        vine_count = 0
        max_vines = max(6, len(wall_candidates) // 45)
        dir_map = ((1, 0, "west"), (-1, 0, "east"), (0, 1, "north"), (0, -1, "south"))
        for x, y, z in wall_candidates:
            if vine_count >= max_vines:
                break
            dx, dz, face = rng.choice(dir_map)
            vx, vz = x + dx, z + dz
            if (vx, y, vz) in clean_final:
                continue
            length = rng.randint(2, min(5, y))
            placed = False
            for dy in range(length):
                vy = y - dy
                if vy < 0 or (vx, vy, vz) in clean_final:
                    break
                # Stop if adjacent block on wall side disappeared
                if dy == 0 or (x, vy, z) in clean_final:
                    clean_final[(vx, vy, vz)] = f"minecraft:vine[{face}=true]"
                    placed = True
            if placed:
                vine_count += 1

        # Moss carpets on broken wall tops and ground corners
        for (x, y, z), st in list(clean_final.items()):
            if 0 <= y <= 5 and is_structural(st) and (x, y + 1, z) not in clean_final:
                if "slab" not in st and "stairs" not in st and "wall" not in st and "fence" not in st:
                    if rng.random() < 0.07:
                        clean_final[(x, y + 1, z)] = "minecraft:moss_carpet"

    return clean_final


def feather_road_edges(blocks: dict[tuple[int, int, int], str], seed: int = 808) -> dict[tuple[int, int, int], str]:
    """Break up ruler-straight extracted road/paving cutoff edges into natural irregular stone tapers."""
    rng = random.Random(seed)
    work = dict(blocks)
    ground_pts = [(x, z) for (x, y, z), st in work.items() if -2 <= y <= 0]
    if not ground_pts:
        return work
    x0 = min(p[0] for p in ground_pts); x1 = max(p[0] for p in ground_pts)
    z0 = min(p[1] for p in ground_pts); z1 = max(p[1] for p in ground_pts)

    for (x, y, z), st in list(work.items()):
        if y > 0:
            continue
        # Only feather flat road/paving columns with NO wall above (y=1..4 empty)
        if any((x, ay, z) in work for ay in (1, 2, 3)):
            continue
        edge_d = min(x - x0, x1 - x, z - z0, z1 - z)
        if edge_d > 3:
            continue
        # Smooth organic wave so the road ends in natural irregular fingers instead of a straight box cut
        wave = math.sin(x * 0.45 + z * 0.35) * 1.1 + math.cos(x * 0.25 - z * 0.55) * 0.8
        drop_prob = max(0.0, (2.6 - edge_d + wave * 0.65) * 0.34)
        if rng.random() < drop_prob:
            work.pop((x, y, z), None)
            work.pop((x, y - 1, z), None)
        elif edge_d <= 2 and (x, y, z) in work and rng.random() < 0.45:
            work[(x, y, z)] = rng.choice(["minecraft:mossy_cobblestone", "minecraft:cobblestone", "minecraft:gravel", "minecraft:cracked_stone_bricks"])
    return work


def is_full_solid_floor(st: str | None) -> bool:
    if not st:
        return False
    bid = base_id(st)
    if bid in NON_SOLID_SUPPORT:
        return False
    name = bid.split(":", 1)[-1]
    bad_shapes = ("_slab", "_stairs", "_wall", "_fence", "fence_gate", "_trapdoor", "_pane", "_bars", "_carpet", "chest", "barrel", "bed", "door", "button", "plate", "rail", "lantern", "campfire", "cauldron", "anvil", "grindstone", "lectern")
    if any(k in name for k in bad_shapes):
        return False
    return True


def find_safe_floor_spot(
    blocks: dict[tuple[int, int, int], str],
    pref_x: int,
    pref_y: int,
    pref_z: int,
    max_r: int = 8,
) -> tuple[int, int, int]:
    """Find a solid full-block walkable floor spot (NEVER on a half-slab or wall top!) closest to pref."""
    best = None
    best_d = 10**9
    for dy in range(-2, 3):
        y = pref_y + dy
        for dx in range(-max_r, max_r + 1):
            for dz in range(-max_r, max_r + 1):
                x, z = pref_x + dx, pref_z + dz
                below = blocks.get((x, y - 1, z))
                if not is_full_solid_floor(below):
                    continue
                if (x, y, z) in blocks or (x, y + 1, z) in blocks:
                    continue
                d = dx * dx + dz * dz + dy * dy * 6
                if d < best_d:
                    best_d = d
                    best = (x, y, z)
    if best is not None:
        return best
    # Fallback: guarantee a solid foundation block directly beneath pref so chests NEVER float!
    blocks[(pref_x, pref_y - 1, pref_z)] = "minecraft:mossy_cobblestone"
    blocks.pop((pref_x, pref_y + 1, pref_z), None)
    return (pref_x, pref_y, pref_z)


def verify_walkable_bfs(
    blocks: dict[tuple[int, int, int], str],
    explicit_air: set[tuple[int, int, int]],
    start: tuple[int, int, int],
    targets: list[tuple[str, tuple[int, int, int]]],
    label: str,
) -> None:
    """Verify a 2-block-tall player can walk (stepping +-1 in Y) from start to within 2 blocks of every target!"""
    passable_non_air = {
        "minecraft:air", "minecraft:cobweb", "minecraft:vine", "minecraft:moss_carpet",
        "minecraft:red_carpet", "minecraft:orange_carpet", "minecraft:short_grass",
        "minecraft:fern", "minecraft:glow_lichen", "minecraft:ladder",
    }

    def is_passable(p: tuple[int, int, int]) -> bool:
        st = blocks.get(p)
        if st is None:
            return p in explicit_air or p[1] >= 0
        bid = base_id(st)
        return bid in passable_non_air

    def is_standable(p: tuple[int, int, int]) -> bool:
        x, y, z = p
        below = blocks.get((x, y - 1, z))
        if below is None:
            return False
        bid = base_id(below)
        if bid in passable_non_air or bid in ("minecraft:water", "minecraft:lava"):
            return False
        return is_passable((x, y, z)) and is_passable((x, y + 1, z))

    # Snap start to nearest standable within 2 blocks
    sx, sy, sz = start
    if not is_standable(start):
        found = None
        for dy in range(-2, 3):
            for dx in range(-2, 3):
                for dz in range(-2, 3):
                    cand = (sx + dx, sy + dy, sz + dz)
                    if is_standable(cand):
                        found = cand
                        break
                if found:
                    break
            if found:
                break
        if not found:
            raise RuntimeError(f"[{label}] Start {start} is not standable!")
        start = found

    visited = {start}
    q = deque([start])
    while q:
        x, y, z = q.popleft()
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            for dy in (-1, 0, 1):
                np = (x + dx, y + dy, z + dz)
                if np in visited:
                    continue
                if is_standable(np):
                    # When stepping up, check headroom above current tile
                    if dy == 1 and not is_passable((x, y + 2, z)):
                        continue
                    visited.add(np)
                    q.append(np)

    missing = []
    for name, tp in targets:
        tx, ty, tz = tp
        reached = any(
            (tx + dx, ty + dy, tz + dz) in visited
            for dx in range(-2, 3) for dy in range(-2, 3) for dz in range(-2, 3)
        )
        if not reached:
            missing.append((name, tp))
    if missing:
        raise RuntimeError(f"[{label}] BFS walkability FAILED! Unreachable targets from {start}: {missing}")
    print(f"  [BFS OK] {label}: {len(visited)} walkable tiles; all {len(targets)} targets reachable!")


def save_site_gz(
    filename: str,
    blocks: dict[tuple[int, int, int], str],
    chests: list[dict],
    markers: list[dict],
    blend_mode: str = "level",
    foundation: str = "minecraft:stone_bricks",
    clear_pad: int = 1,
    explicit_air: list[tuple[int, int, int]] | None = None,
) -> Path:
    """Serialize a structure into compact gzipped JSON for SiteLoader."""
    pal: list[str] = []
    pidx: dict[str, int] = {}

    def idx_of(st: str) -> int:
        if st.startswith("minecraft:amethystmod:"):
            st = st[len("minecraft:"):]
        if ":" not in st.split("[", 1)[0]:
            st = "minecraft:" + st
        i = pidx.get(st)
        if i is None:
            i = len(pal)
            pidx[st] = i
            pal.append(st)
        return i

    entries = []
    for (x, y, z), st in sorted(blocks.items(), key=lambda kv: (kv[0][1], kv[0][0], kv[0][2])):
        entries.append([x, y, z, idx_of(st)])

    if explicit_air:
        air_i = idx_of("minecraft:air")
        for (x, y, z) in sorted(set(explicit_air)):
            if (x, y, z) not in blocks:
                entries.append([x, y, z, air_i])

    solid_coords = list(blocks.keys())
    if solid_coords:
        x0 = min(p[0] for p in solid_coords)
        x1 = max(p[0] for p in solid_coords)
        y0 = min(p[1] for p in solid_coords)
        y1 = max(p[1] for p in solid_coords)
        z0 = min(p[2] for p in solid_coords)
        z1 = max(p[2] for p in solid_coords)
    else:
        x0 = x1 = y0 = y1 = z0 = z1 = 0

    obj = {
        "blend": blend_mode,
        "foundation": foundation,
        "clear_pad": clear_pad,
        "bounds": [x0, y0, z0, x1, y1, z1],
        "palette": pal,
        "blocks": entries,
        "chests": chests,
        "markers": markers,
    }
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out_path = OUT_DIR / filename
    raw = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    with gzip.open(out_path, "wb", compresslevel=9) as f:
        f.write(raw)
    print(f"Exported {filename:28s}: {x1-x0+1:3d}x{y1-y0+1:2d}x{z1-z0+1:3d} | {len(entries):6d} entries | {len(chests)} chests | {len(markers)} markers | {out_path.stat().st_size/1024:5.1f} KB")
    return out_path


# ===========================================================================
# 1. UPGRADED COTTAGE SPAWN HOUSE
# ===========================================================================

def export_spawn_house():
    d = json.loads((HOUSES_DIR / "house_1_upgraded.json").read_text("utf-8"))
    pal = d["palette"]
    blocks: dict[tuple[int, int, int], str] = {}
    for x, y, z, si in d["blocks"]:
        st = pal[si]
        bid = base_id(st)
        if bid == "minecraft:grass_block" and y == -1:
            continue
        if x <= -10 or x >= 10 or z <= -7:
            continue
        blocks[(x, y, z)] = st
    for x in range(2, 7):
        for z in (7, 8):
            if blocks.get((x, -1, z)) == "minecraft:farmland":
                blocks[(x, 0, z)] = "minecraft:potatoes[age=5]"

    chests = [
        {"pos": [-6, 0, 3], "facing": "east", "loot": "house", "extras": ["item:amethystmod:country_potatoes:3", "item:amethystmod:guide_book:1"]},
        {"pos": [4, 0, -4], "facing": "south", "loot": "house", "extras": []},
        {"pos": [2, 0, 4], "facing": "north", "loot": "house", "extras": ["item:minecraft:baked_potato:8", "item:amethystmod:country_potatoes:2"]},
    ]
    for c in chests:
        p = tuple(c["pos"])
        blocks[p] = f"minecraft:chest[facing={c['facing']}]"
    if (3, 0, 4) in blocks and base_id(blocks[(3, 0, 4)]) == "minecraft:chest":
        blocks[(3, 0, 4)] = "minecraft:barrel[facing=up]"
    blocks[(-1, 0, -4)] = "minecraft:lectern[facing=south]"
    blocks[(-6, 0, -4)] = "minecraft:campfire[lit=true]"
    blocks[(-7, 12, -4)] = "minecraft:campfire[lit=true]"
    blocks[(-6, 0, -1)] = "minecraft:furnace[facing=east]"
    blocks[(-6, 0, 0)] = "minecraft:smoker[facing=east]"

    markers = [{"pos": [-1, 0, -4], "kind": "note"}]
    save_site_gz("house.json.gz", blocks, chests, markers, blend_mode="level", foundation="minecraft:stone_bricks", clear_pad=2)


# ===========================================================================
# 2. FILAN PIT (RICARDO + ALTAR) + 300-YEAR WEATHERED 3-FLOOR PRISMARINE BUNKER
# ===========================================================================

def export_filan_pit_and_bunker() -> HouseBuilder:
    b = HouseBuilder(seed=2026)
    rng = b.rng
    explicit_air: set[tuple[int, int, int]] = set()
    protected_walk: set[tuple[int, int, int]] = set()  # voxels weathering must never block

    def carve(x0: int, y0: int, z0: int, x1: int, y1: int, z1: int, protect: bool = False):
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                for z in range(min(z0, z1), max(z0, z1) + 1):
                    b.blocks.pop((x, y, z), None)
                    explicit_air.add((x, y, z))
                    if protect:
                        protected_walk.add((x, y, z))

    def p_wall() -> str:
        return rng.choices(
            ["prismarine_bricks", "prismarine", "cracked_deepslate_bricks", "mossy_cobblestone", "tuff_bricks"],
            weights=[54, 18, 12, 9, 7], k=1
        )[0]

    def p_dark() -> str:
        return rng.choices(
            ["dark_prismarine", "polished_deepslate", "deepslate_bricks", "cracked_deepslate_bricks"],
            weights=[65, 15, 12, 8], k=1
        )[0]

    def p_floor() -> str:
        return rng.choices(
            ["prismarine_bricks", "prismarine", "polished_deepslate", "cobbled_deepslate", "mossy_cobblestone"],
            weights=[58, 18, 10, 7, 7], k=1
        )[0]

    def build_room(x0: int, y0: int, z0: int, x1: int, y1: int, z1: int):
        """Carve an enclosed bunker room with weathered prismarine shell (floor=y0, ceil=y1)."""
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                edge = x in (x0, x1) or z in (z0, z1)
                b.set(x, y0, z, p_dark() if edge else p_floor())
                b.set(x, y1, z, p_dark())
                if edge:
                    for y in range(y0 + 1, y1):
                        b.set(x, y, z, p_dark() if y == y0 + 1 or (x in (x0, x1) and z in (z0, z1)) else p_wall())
                else:
                    for y in range(y0 + 1, y1):
                        b.blocks.pop((x, y, z), None)
                        explicit_air.add((x, y, z))

    def doorway(x0: int, y0: int, z0: int, x1: int, y1: int, z1: int):
        """Open a guaranteed walkable doorway/corridor with dark prismarine threshold."""
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for z in range(min(z0, z1), max(z0, z1) + 1):
                b.set(x, y0 - 1, z, "dark_prismarine")
                for y in range(y0, y1 + 1):
                    b.blocks.pop((x, y, z), None)
                    explicit_air.add((x, y, z))
                    protected_walk.add((x, y, z))

    def lamp_or_dead(x: int, y: int, z: int, alive_chance: float = 0.58):
        """300-year-old bunker lighting: some sea lanterns still glow, others are cracked & dead."""
        if rng.random() < alive_chance:
            b.set(x, y, z, "sea_lantern")
        else:
            b.set(x, y, z, rng.choice(["polished_deepslate", "dark_prismarine", "iron_bars"]))

    def rubble_pile(cx: int, y: int, cz: int, r: int = 2):
        for dx in range(-r, r + 1):
            for dz in range(-r, r + 1):
                if dx * dx + dz * dz <= r * r + 1 and (cx + dx, y, cz + dz) not in protected_walk:
                    if rng.random() < 0.72:
                        mat = rng.choice(["cobbled_deepslate", "mossy_cobblestone", "prismarine_brick_slab[type=bottom]", "cobbled_deepslate_slab[type=bottom]", "moss_block"])
                        b.set(cx + dx, y, cz + dz, mat)
                        if dx == 0 and dz == 0 and (cx, y + 1, cz) not in protected_walk:
                            b.set(cx, y + 1, cz, rng.choice(["cobbled_deepslate", "mossy_cobblestone", "prismarine_bricks"]))

    # =========================================================================
    # A. SURFACE CRATER PIT WITH ALTAR & RICARDO (floor_y = -10, Altar = (0,-9,0))
    # =========================================================================
    floor_y = -10
    floor_r = 12
    rim_r = 16
    for x in range(-rim_r, rim_r + 1):
        for z in range(-rim_r, rim_r + 1):
            dist = math.hypot(x, z)
            if dist > rim_r:
                continue
            depth = 10 if dist <= floor_r else int(round(10 * ((rim_r - dist) / (rim_r - floor_r)) ** 2.0))
            carve(x, -depth, z, x, 9, z)
            if dist <= floor_r:
                if dist < 6:
                    mat = "stone_bricks" if (x + z) % 2 == 0 else "polished_andesite"
                else:
                    mat = rng.choice(["stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks", "cobblestone", "tuff_bricks", "moss_block"])
                b.set(x, floor_y - 1, z, mat)
                if dist > 6.5 and rng.random() < 0.14:
                    b.set(x, floor_y, z, rng.choice(["moss_carpet", "short_grass", "fern"]))

    # Ruined circular retaining wall along pit rim (opening on west wall z=-2..4 for bunker blast door!)
    for a in range(88):
        ang = a * math.tau / 88
        wx = int(round(math.cos(ang) * (floor_r + 0.5)))
        wz = int(round(math.sin(ang) * (floor_r + 0.5)))
        if wx <= -8 and -3 <= wz <= 5:
            continue
        for dy in range(0, 3 + (a % 3)):
            b.set(wx, floor_y + dy, wz, rng.choice(["stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks", "tuff_bricks"]))

    # Broad spiral stone stair down pit wall (SW -> S -> E -> N)
    steps = 44
    for i in range(steps + 1):
        deg = 45 + i * 235.0 / steps
        ang = math.radians(deg)
        sy = -int(round(i * 10.0 / steps))
        rad = floor_r - 0.5 + 2.2 * (1.0 - i / steps)
        for w in (-0.8, 0.0, 0.8):
            sx = int(round(math.cos(ang) * (rad + w)))
            sz = int(round(math.sin(ang) * (rad + w)))
            for yy in range(floor_y, sy):
                if (sx, yy, sz) not in b.blocks:
                    b.set(sx, yy, sz, "cobblestone" if yy < sy - 1 else "stone_bricks")
            b.set(sx, sy - 1, sz, "stone_bricks" if i % 3 != 0 else "mossy_stone_bricks")
            carve(sx, sy, sz, sx, sy + 4, sz, protect=True)

    # Purification Altar dais centered at (0, -9, 0) (exact SelfTest contract!)
    for x in range(-5, 6):
        for z in range(-5, 6):
            d2 = x * x + z * z
            if d2 <= 25:
                b.set(x, floor_y, z, "dark_prismarine" if d2 <= 9 else "stone_brick_slab[type=bottom]")
            if d2 <= 9:
                b.set(x, floor_y + 1, z, "polished_andesite_slab[type=bottom]")
    for ox, oz in ((-2, 0), (2, 0), (0, -2), (0, 2)):
        b.set(ox, floor_y, oz, "redstone_block")
    b.set(0, floor_y + 1, 0, "amethystmod:purification_altar")
    for i in range(3):
        ang = math.radians(90 + i * 120)
        px = int(round(math.cos(ang) * 3))
        pz = int(round(math.sin(ang) * 3))
        b.set(px, floor_y + 1, pz, "amethystmod:altar_pedestal")

    # Broken imperial columns around altar with hanging vines
    for i in range(6):
        ang = math.radians(i * 60 + 25)
        cx = int(round(math.cos(ang) * 7.8))
        cz = int(round(math.sin(ang) * 7.8))
        if cx < -5 and -3 <= cz <= 5:
            continue
        h = 2 + (i % 3) * 2
        for dy in range(h):
            b.set(cx, floor_y + dy, cz, "chiseled_stone_bricks" if dy == h - 1 else rng.choice(["stone_bricks", "mossy_stone_bricks"]))
        b.set(cx, floor_y + h, cz, "moss_carpet")

    # Ricardo's camp on SE side of pit floor
    rcx, rcz = 6, 5
    for dx in range(-1, 2):
        b.set(rcx + dx, floor_y + 2, rcz, "white_wool")
        b.set(rcx + dx, floor_y + 1, rcz - 1, "white_wool")
        b.set(rcx + dx, floor_y + 1, rcz + 1, "white_wool")
    b.set(rcx - 1, floor_y, rcz - 1, "spruce_fence")
    b.set(rcx + 1, floor_y, rcz + 1, "spruce_fence")
    b.bed(rcx, floor_y, rcz, "east", "brown")
    b.set(rcx - 2, floor_y, rcz - 2, "campfire[lit=true]")
    b.set(rcx - 3, floor_y, rcz - 2, "barrel")
    b.set(rcx - 2, floor_y, rcz - 3, "crafting_table")
    b.set(rcx - 1, floor_y, rcz - 3, "lantern[hanging=false]")

    # =========================================================================
    # B. FLOOR 1 (f1 = -24, ceil = -18): AIRLOCK, BARRACKS, QUARANTINE LAB
    #    (Built BEFORE the descending entrance stair so the stair carves cleanly into Floor 1!)
    # =========================================================================
    f1 = -24
    f2 = -46
    f3 = -72

    # Main Spine Hallway + West Turnaround Landing (x = -29..14, z = -2..7)
    build_room(-29, f1, -2, 14, f1 + 6, 4)
    build_room(-29, f1, -2, -23, f1 + 6, 7)
    build_room(-29, f1, 2, 14, f1 + 6, 7)
    doorway(-28, f1 + 1, 0, -24, f1 + 4, 5)
    doorway(-27, f1 + 1, 3, 14, f1 + 4, 5)
    doorway(8, f1 + 1, -1, 14, f1 + 4, 5)
    doorway(-8, f1 + 1, 0, 13, f1 + 4, 5)

    # Transverse prismarine arch ribs & recessed dry drainage grates along spine
    for x in (-18, -12, -6, 0, 6, 11):
        for y in range(f1 + 1, f1 + 6):
            b.set(x, y, 2, p_dark()); b.set(x, y, 6, p_dark())
        for z in range(2, 7):
            b.set(x, f1 + 5, z, p_dark())
        lamp_or_dead(x, f1 + 5, 4, 0.55)
        b.set(x, f1 - 1, 4, "dark_prismarine")
        b.set(x, f1, 4, "iron_bars" if rng.random() < 0.35 else "polished_deepslate")

    # =========================================================================
    # B2. DRAMATIC BREACHED BUNKER BLAST ENTRANCE (Pit y=-10 -> Floor 1 y=-24)
    # =========================================================================
    # Heavy reinforced blast bulkhead embedded into west crater wall (x = -10, z = -3..5, y = -10..-3)
    for z in range(-3, 6):
        for y in range(floor_y, floor_y + 7):
            is_opening = (-1 <= z <= 3) and (y <= floor_y + 4)
            if not is_opening:
                mat = "polished_deepslate" if z in (-3, 5) or y == floor_y + 6 else "dark_prismarine"
                b.set(-10, y, z, mat)
                if z in (-3, 5):
                    b.set(-9, y, z, "deepslate_bricks" if y < floor_y + 5 else "deepslate_brick_wall")
    # Breached massive blast door (half jammed open on north side, shattered bars & rubble on south!)
    for y in range(floor_y, floor_y + 4):
        b.set(-10, y, -1, "iron_block" if y in (floor_y + 1, floor_y + 2) else "polished_deepslate")
        b.set(-10, y, 3, "iron_bars" if y >= floor_y + 2 else "cracked_deepslate_bricks")
    b.set(-10, floor_y + 4, 1, "sea_lantern")
    b.set(-9, floor_y + 5, 0, "vine[west=true]"); b.set(-9, floor_y + 4, 0, "vine[west=true]"); b.set(-9, floor_y + 3, 0, "vine[west=true]")
    b.set(-9, floor_y + 5, 2, "vine[west=true]"); b.set(-9, floor_y + 4, 2, "vine[west=true]")
    # Clear vestibule approach from pit floor (y=-11) right into blast door threshold
    doorway(-11, floor_y, 0, -7, floor_y + 3, 2)

    # Wide 3-block descending prismarine stairway (x = -11..-24, z = -1..3, stepping from y=-11 down to f1=-24)
    for step in range((floor_y - 1) - f1 + 1):  # 0..13 -> sx = -11..-24, sy = -11..-24
        sx = -11 - step
        sy = (floor_y - 1) - step
        for sz in range(-1, 4):
            wall = sz in (-1, 3)
            b.set(sx, sy - 1, sz, p_dark())
            b.set(sx, sy - 2, sz, "deepslate_bricks")
            if wall:
                for wy in range(sy, sy + 6):
                    b.set(sx, wy, sz, p_dark() if wy in (sy, sy + 5) else p_wall())
            else:
                b.stairs(sx, sy, sz, "dark_prismarine_stairs", "east", "bottom")
                carve(sx, sy + 1, sz, sx, sy + 5, sz, protect=True)
            b.set(sx, sy + 6, sz, p_dark())
        if step % 4 == 2:
            lamp_or_dead(sx, sy + 5, 1, 0.7)
            if rng.random() < 0.45:
                b.set(sx, sy + 4, 0, "cobweb")
    # Guarantee clean open transition from stair bottom (x=-24, z=0..2) into west turnaround landing (x=-28..-25) & south spine (z=3..5)!
    for x in range(-28, -24):
        for z in range(0, 6):
            b.set(x, f1, z, "prismarine_bricks")
    carve(-28, f1 + 1, 0, -25, f1 + 4, 5, protect=True)
    for sz in (0, 1, 2):
        b.stairs(-24, f1, sz, "dark_prismarine_stairs", "east", "bottom")
        carve(-24, f1 + 1, sz, -24, f1 + 5, sz, protect=True)

    # Security Checkpoint Alcove (x = -21..-13, z = 7..13) — breached iron-bar booth right off the entrance hall!
    build_room(-21, f1, 7, -13, f1 + 6, 13)
    doorway(-18, f1 + 1, 5, -16, f1 + 4, 8)
    for x in range(-20, -14):
        b.set(x, f1 + 1, 10, "dark_prismarine_slab[type=top]")
        if x != -17:
            b.set(x, f1 + 2, 10, "iron_bars")
    b.set(-19, f1 + 1, 12, "lectern[facing=north]")
    b.set(-15, f1 + 1, 12, "barrel")
    b.set(-20, f1 + 4, 12, "cobweb")

    # Room 1A (North Wing): Guard Barracks & Armory (x = -9..9, z = -20..-4)
    build_room(-9, f1, -20, 9, f1 + 6, -4)
    # Connect Main Spine (z=0..5) to Barracks (z=-4) via wide 3-block hallway (x=-1..1)
    build_room(-3, f1, -5, 3, f1 + 6, 1)
    doorway(-1, f1 + 1, -5, 1, f1 + 4, 4)
    # Barracks interior: bunks, footlockers, armory workbench, corner cave-in!
    for bx in (-7, -4, 3, 6):
        b.bed(bx, f1 + 1, -18, "north", "cyan" if bx < 0 else "gray")
        b.set(bx, f1 + 1, -15, "barrel")
    for z in (-12, -9):
        b.set(-8, f1 + 1, z, "chiseled_deepslate")
        b.set(-8, f1 + 2, z, "iron_bars")
        b.set(8, f1 + 1, z, "bookshelf")
        b.set(8, f1 + 2, z, chiseled_shelf("west", rng))
    b.set(6, f1 + 1, -7, "smithing_table"); b.set(7, f1 + 1, -7, "grindstone[face=floor,facing=west]")
    b.set(-6, f1 + 1, -7, "spruce_slab[type=top]"); b.set(-5, f1 + 1, -7, "spruce_slab[type=top]")
    b.set(-5, f1 + 2, -7, "lantern[hanging=false]")
    for lx in (-4, 4):
        for lz in (-15, -9):
            lamp_or_dead(lx, f1 + 6, lz, 0.5)
    # 300-year rock cave-in in NW corner of barracks
    rubble_pile(-7, f1 + 1, -11, 2)
    b.set(-8, f1 + 5, -18, "cobweb"); b.set(8, f1 + 5, -18, "cobweb")

    # Room 1B (South Wing): Quarantine & Alchemical Research Lab (x = -9..9, z = 9..22)
    build_room(-9, f1, 9, 9, f1 + 6, 22)
    build_room(-3, f1, 6, 3, f1 + 6, 10)
    doorway(-1, f1 + 1, 5, 1, f1 + 4, 10)
    # 3 Containment Bays along south wall (one visibly shattered & overgrown!)
    for idx, bx in enumerate((-6, 0, 6)):
        for ox in (-2, 2):
            for z in range(17, 22):
                for y in range(f1 + 1, f1 + 5):
                    b.set(bx + ox, y, z, "dark_prismarine")
        for ox in (-1, 0, 1):
            for y in range(f1 + 1, f1 + 4):
                # Middle bay shattered open!
                if idx == 1 and (ox == 0 or y == f1 + 2):
                    continue
                if rng.random() < 0.78:
                    b.set(bx + ox, y, 17, "cyan_stained_glass_pane")
        b.set(bx, f1 + 1, 20, "moss_block" if idx == 1 else "polished_diorite")
    # Lab benches, brewing stands, cauldrons, specimen bookshelves
    b.fill(-7, f1 + 1, 11, -4, f1 + 1, 11, "polished_diorite_slab[type=top]")
    b.set(-6, f1 + 2, 11, "brewing_stand"); b.set(-4, f1 + 2, 11, "flower_pot")
    b.set(-7, f1 + 1, 13, "cauldron")
    b.fill(4, f1 + 1, 11, 7, f1 + 1, 11, "dark_prismarine_slab[type=top]")
    b.set(5, f1 + 2, 11, "lantern[hanging=false]"); b.set(7, f1 + 1, 13, "bookshelf"); b.set(7, f1 + 2, 13, "bookshelf")
    for lx in (-4, 4):
        for lz in (12, 18):
            lamp_or_dead(lx, f1 + 6, lz, 0.5)
    rubble_pile(1, f1 + 1, 18, 1)

    # =========================================================================
    # D. GRAND 7x7 CONTINUOUS STAIRWELL ATRIUM (x=14..22, z=-4..4, y=f3..f1+6)
    # =========================================================================
    # Outer walls at x in (14,22) or z in (-4,4); central lit core at x in 17..19, z in -1..1;
    # Wide 2-block continuous walkable perimeter stair wrapping clockwise around core!
    # Ring path of 16 step-pairs around center (18, 0):
    # Inner ring r=2, outer ring r=3 (both placed at same Y -> 2-block-wide solid stair!)
    ring_steps = [
        # Going clockwise starting from West side (heading North -> East -> South -> West)
        ((15, -1), (16, -1)), ((15, -2), (16, -2)), ((15, -3), (16, -3)),  # W -> NW corner
        ((17, -3), (17, -2)), ((18, -3), (18, -2)), ((19, -3), (19, -2)),  # N side
        ((20, -3), (20, -2)), ((21, -3), (21, -2)), ((21, -1), (20, -1)),  # NE -> E
        ((21, 0), (20, 0)),   ((21, 1), (20, 1)),   ((21, 2), (20, 2)),    # E side
        ((21, 3), (20, 3)),   ((19, 3), (19, 2)),   ((18, 3), (18, 2)),    # SE -> S
        ((17, 3), (17, 2)),   ((16, 3), (16, 2)),   ((15, 3), (15, 2)),    # S -> SW
        ((15, 1), (16, 1)),   ((15, 0), (16, 0)),                          # W side
    ]
    n_ring = len(ring_steps)  # 20 steps per full revolution -> super gentle, zero head-bumps (5 blocks headroom!)

    # Build full stairwell shaft shell + core pillar
    for y in range(f3, f1 + 7):
        for x in range(14, 23):
            for z in range(-4, 5):
                outer = x in (14, 22) or z in (-4, 4)
                core = 17 <= x <= 19 and -1 <= z <= 1
                if outer:
                    b.set(x, y, z, p_dark() if y % 6 == 0 else p_wall())
                elif core:
                    is_core_lamp = (x == 18 or z == 0) and not (x == 18 and z == 0) and (y % 6 == 3)
                    b.set(x, y, z, "sea_lantern" if is_core_lamp else p_dark())
                else:
                    b.blocks.pop((x, y, z), None)
                    explicit_air.add((x, y, z))
    # Cap roof & floor of shaft
    for x in range(14, 23):
        for z in range(-4, 5):
            b.set(x, f1 + 6, z, p_dark())
            b.set(x, f3, z, "dark_prismarine")

    # Place continuous 2-block-wide perimeter staircase from f3 up to f1!
    for idx, y in enumerate(range(f3, f1 + 1)):
        p1, p2 = ring_steps[idx % n_ring]
        for (sx, sz) in (p1, p2):
            b.set(sx, y, sz, "prismarine_bricks" if y % 4 != 0 else "dark_prismarine")
            # Guarantee 4 blocks of open headroom above EVERY step!
            for hy in range(y + 1, min(f1 + 6, y + 5)):
                b.blocks.pop((sx, hy, sz), None)
                explicit_air.add((sx, hy, sz))
                protected_walk.add((sx, hy, sz))

    # Full flat landings at Floor 1 (f1), Floor 2 (f2), and Floor 3 (f3) — keeping BOTH descending hole AND ascending steps intact!
    for landing_y, exits in [
        (f1, [("W",)]),
        (f2, [("E",), ("N",), ("S",), ("W",)]),
        (f3, [("W",)]),
    ]:
        hole_cells = set()
        above_cells = set()
        if landing_y > f3:
            for k in range(1, 5):
                p1, p2 = ring_steps[(landing_y - k - f3) % n_ring]
                hole_cells.add(p1); hole_cells.add(p2)
        if landing_y < f1:
            for k in range(1, 5):
                p1, p2 = ring_steps[(landing_y + k - f3) % n_ring]
                above_cells.add(p1); above_cells.add(p2)
        for x in range(15, 22):
            for z in range(-3, 4):
                if 17 <= x <= 19 and -1 <= z <= 1:
                    continue
                if (x, z) in hole_cells:
                    continue
                b.set(x, landing_y, z, "prismarine_bricks")
                if (x, z) not in above_cells:
                    for hy in range(landing_y + 1, landing_y + 5):
                        b.blocks.pop((x, hy, z), None)
                        explicit_air.add((x, hy, z))
                        protected_walk.add((x, hy, z))
        # Open 3x4 archways through the 1-block shaft outer wall only (never erasing interior steps!)
        for (side,) in exits:
            if side == "W":
                doorway(13, landing_y + 1, -1, 14, landing_y + 4, 1)
            elif side == "E":
                doorway(22, landing_y + 1, -1, 23, landing_y + 4, 1)
            elif side == "N":
                doorway(17, landing_y + 1, -5, 19, landing_y + 4, -4)
            elif side == "S":
                doorway(17, landing_y + 1, 4, 19, landing_y + 4, 5)

    # =========================================================================
    # E. FLOOR 2 (f2 = -46, ceil = -40): CENTRAL HUB GALLERY + 4 CONNECTED WINGS
    # =========================================================================
    # Central Floor 2 Hub Gallery wrapping around the stairwell (x=11..25, z=-7..7, strictly preserving stairwell 14..22, -4..4!)
    for x in range(10, 27):
        for z in range(-8, 9):
            if 14 <= x <= 22 and -4 <= z <= 4:
                continue  # leave stairwell shaft untouched!
            outer = x in (10, 26) or z in (-8, 8)
            b.set(x, f2, z, p_dark() if outer else p_floor())
            b.set(x, f2 + 6, z, p_dark())
            if outer:
                for y in range(f2 + 1, f2 + 6):
                    b.set(x, y, z, p_dark() if y == f2 + 1 else p_wall())
            else:
                carve(x, f2 + 1, z, x, f2 + 5, z, protect=True)
    for lx, lz in ((12, -6), (24, -6), (12, 6), (24, 6)):
        lamp_or_dead(lx, f2 + 6, lz, 0.7)
    # Re-open stairwell North exit cleanly into Hub Gallery!
    doorway(17, f2 + 1, -5, 19, f2 + 4, -4)

    # --- Wing 2A (EAST): Evacuation Quarters, Mess Hall & Command Archive (x=25..52, z=-16..16) ---
    build_room(25, f2, -16, 52, f2 + 6, 16)
    doorway(24, f2 + 1, -2, 27, f2 + 4, 2)
    # Partition wall dividing South Dorms/Mess (z=2..15) and North Command Archive (z=-15..-2), with wide central arch!
    for x in range(26, 52):
        if 35 <= x <= 40:
            continue
        for y in range(f2 + 1, f2 + 6):
            b.set(x, y, -3, p_dark() if x % 5 == 0 else p_wall())
    doorway(35, f2 + 1, -4, 40, f2 + 4, -2)

    # South Dormitories & Ruined Mess Hall (z=2..15)
    for bx in (28, 32, 44, 48):
        b.bed(bx, f2 + 1, 14, "south", "cyan")
        b.set(bx + 1, f2 + 1, 14, "barrel")
        b.bed(bx, f2 + 1, 9, "north", "light_blue")
        b.set(bx + 1, f2 + 1, 9, "spruce_planks")
    # Mess hall tables & ruined galley kitchen (x=35..41, z=5..13)
    for tz in (6, 10):
        b.fill(35, f2 + 1, tz, 41, f2 + 1, tz, "spruce_slab[type=top]")
        b.set(38, f2 + 2, tz, "lantern[hanging=false]" if tz == 6 else "flower_pot")
    b.set(50, f2 + 1, 3, "smoker[facing=west]"); b.set(50, f2 + 1, 4, "cauldron"); b.set(50, f2 + 1, 5, "barrel")
    rubble_pile(49, f2 + 1, 12, 2)

    # North Command Archive & Medical Bay (z=-15..-4)
    # Central War-Map Table
    b.fill(35, f2 + 1, -11, 41, f2 + 1, -8, "dark_prismarine_slab[type=top]")
    b.set(38, f2 + 2, -10, "lantern[hanging=false]"); b.set(36, f2 + 2, -9, "flower_pot")
    # Tall bookshelves lining north wall
    for x in range(27, 51):
        if x % 4 == 0:
            for y in range(f2 + 1, f2 + 5):
                b.set(x, y, -15, "dark_prismarine")
        elif x not in (38, 39):
            for y in range(f2 + 1, f2 + 5):
                if rng.random() < 0.82:
                    b.set(x, y, -15, chiseled_shelf("south", rng) if (x + y) % 3 == 0 else "bookshelf")
    # Medical bay cots on west wall (x=27..31, z=-13..-6)
    b.bed(27, f2 + 1, -12, "west", "white"); b.bed(27, f2 + 1, -8, "west", "white")
    b.set(27, f2 + 1, -10, "brewing_stand"); b.set(27, f2 + 1, -6, "cauldron")
    b.set(50, f2 + 1, -10, "cartography_table"); b.set(50, f2 + 1, -9, "lectern[facing=west]")
    for lx in (30, 38, 46):
        for lz in (-11, -6, 4, 11):
            lamp_or_dead(lx, f2 + 6, lz, 0.55)
    b.set(26, f2 + 5, -15, "cobweb"); b.set(51, f2 + 5, 15, "cobweb")

    # --- Wing 2B (NORTH): Redstone-Iron Shield Generator Hall (x=10..26, z=-28..-8) ---
    build_room(10, f2, -28, 26, f2 + 6, -8)
    doorway(17, f2 + 1, -9, 19, f2 + 4, -7)
    # Recessed glowing redstone bus under glass along center spine
    for z in range(-25, -8):
        b.set(18, f2 - 1, z, "redstone_block")
        b.set(18, f2, z, "cyan_stained_glass")
    # 4 Massive Shield Coils — NE coil visibly blown out & collapsed into rubble!
    for idx, (cx, cz) in enumerate(((13, -12), (23, -12), (13, -22), (23, -22))):
        if idx == 3:
            # Shattered exploded coil!
            rubble_pile(cx, f2 + 1, cz, 2)
            b.set(cx, f2 + 1, cz, "cobbled_deepslate")
            b.set(cx, f2 + 2, cz, "iron_bars")
            b.set(cx, f2 + 5, cz, "cobweb")
        else:
            for dy in range(1, 6):
                b.set(cx, f2 + dy, cz, "redstone_block" if dy in (2, 3) else "polished_deepslate")
            for ox, oz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                b.set(cx + ox, f2 + 1, cz + oz, "dark_prismarine_slab[type=bottom]")
                b.set(cx + ox, f2 + 4, cz + oz, "iron_bars")
            lamp_or_dead(cx, f2 + 6, cz, 0.65)
    # Control console at north end
    b.fill(16, f2 + 1, -26, 20, f2 + 1, -26, "polished_deepslate")
    b.set(17, f2 + 2, -26, "lectern[facing=south]"); b.set(19, f2 + 2, -26, "lantern[hanging=false]")

    # --- Wing 2C (SOUTH): Underground Hydroponics & Ration Vault (x=10..26, z=8..26) ---
    build_room(10, f2, 8, 26, f2 + 6, 26)
    doorway(17, f2 + 1, 7, 19, f2 + 4, 9)
    # PROPERLY RECESSED irrigation channels BELOW floor level (y = f2 - 1) so ZERO water EVER spills!
    for tx in (12, 22):
        # Sunken water channel at tx+1, y = f2 (completely walled on all 4 sides by stone & farmland!)
        # Actually put water at y = f2 - 1 directly UNDER mossy trapdoors/slabs and farmland at y = f2 -> 100% leak-proof!
        for tz in range(10, 21):
            b.set(tx, f2 - 1, tz, "dark_prismarine")
            b.set(tx + 1, f2 - 1, tz, "dark_prismarine")
            b.set(tx + 2, f2 - 1, tz, "dark_prismarine")
            # Left & right strips = farmland/moss at floor level f2; center strip = recessed water at f2 with dark_prismarine borders!
            b.set(tx, f2, tz, "farmland" if rng.random() < 0.72 else "moss_block")
            b.set(tx + 2, f2, tz, "farmland" if rng.random() < 0.72 else "moss_block")
            b.set(tx + 1, f2, tz, "water")
            b.set(tx + 1, f2 + 1, tz, "spruce_trapdoor[facing=north,half=bottom,open=false]")
            # Overgrown / surviving crops on farmland & moss!
            for px in (tx, tx + 2):
                if b.blocks.get((px, f2, tz)) == "minecraft:farmland":
                    if rng.random() < 0.75:
                        b.set(px, f2 + 1, tz, "wheat[age=6]" if tz % 2 == 0 else "potatoes[age=5]")
                else:
                    if rng.random() < 0.55:
                        b.set(px, f2 + 1, tz, rng.choice(["fern", "azalea", "moss_carpet"]))
        # Solid end-caps sealing the recessed water trough at tz=9 and tz=21!
        for end_z in (9, 21):
            for px in (tx, tx + 1, tx + 2):
                b.set(px, f2, end_z, "dark_prismarine")
        lamp_or_dead(tx + 1, f2 + 6, 12, 0.75)
        lamp_or_dead(tx + 1, f2 + 6, 18, 0.55)
    # Ration barrels, hay bales, & moss overgrowth at south end
    b.fill(15, f2 + 1, 24, 21, f2 + 1, 25, "barrel")
    b.set(16, f2 + 2, 25, "hay_block"); b.set(20, f2 + 2, 25, "hay_block")
    b.set(11, f2 + 5, 25, "cobweb"); b.set(25, f2 + 5, 25, "cobweb")

    # --- Wing 2D (WEST): Filtration Cistern & Collapsed Vault (x=-4..10, z=-8..8) ---
    build_room(-4, f2, -8, 10, f2 + 6, 8)
    doorway(9, f2 + 1, -1, 11, f2 + 4, 1)
    # Deep recessed cistern basin (y = f2 - 3..f2 - 1, safely BELOW floor!) with central prismarine walkway
    for x in range(-2, 10):
        for z in range(-6, 7):
            if -1 <= z <= 1:
                b.set(x, f2, z, "prismarine_bricks" if x % 3 != 0 else "mossy_cobblestone")
                continue
            b.set(x, f2 - 3, z, "dark_prismarine")
            b.set(x, f2 - 2, z, "water")
            b.set(x, f2 - 1, z, "water")
            b.blocks.pop((x, f2, z), None)
            explicit_air.add((x, f2, z))
    # Mossy cistern columns & hanging chains
    for cx in (0, 7):
        for cz in (-4, 4):
            for y in range(f2 - 3, f2 + 6):
                b.set(cx, y, cz, p_dark())
    b.set(-3, f2 + 1, 0, "barrel"); b.set(-3, f2 + 1, 1, "barrel"); b.set(-3, f2 + 2, 0, "lantern[hanging=false]")
    lamp_or_dead(3, f2 + 6, 0, 0.5)

    # =========================================================================
    # F. FLOOR 3 (f3 = -72, ceil = -51): RUINED SANCTUM OF THE PURITY SHARD
    # =========================================================================
    # Direct connector from stairwell west outer wall x=14 into Sanctum Cathedral
    build_room(11, f3, -2, 14, f3 + 6, 2)
    build_room(-12, f3, -30, 12, f3 + 21, 22)
    doorway(10, f3 + 1, -1, 14, f3 + 4, 1)

    # Recessed glowing redstone & cyan-glass floor conduits converging on Sanctum Dais (0, f3, -4)
    for z in range(-26, 18):
        b.set(0, f3 - 1, z, "redstone_block")
        b.set(0, f3, z, "cyan_stained_glass")
    for x in range(-9, 10):
        b.set(x, f3 - 1, -4, "redstone_block")
        b.set(x, f3, -4, "cyan_stained_glass")

    # Side recessed drainage channels along x = +-10 (water safely at f3 - 1 covered by slabs!)
    for z in range(-27, 19):
        for dx in (-10, 10):
            b.set(dx, f3 - 1, z, "dark_prismarine")
            b.set(dx, f3, z, "dark_prismarine_slab[type=bottom]" if z % 2 == 0 else "moss_block")

    # Two rows of monumental 20-block columns & overhead arches (with 2 fractured columns + snapped chains!)
    for idx, cz in enumerate((-22, -14, -6, 2, 10, 16)):
        for cx in (-7, 7):
            cracked_col = (idx == 1 and cx == 7) or (idx == 4 and cx == -7)
            col_top = f3 + (11 if cracked_col else 21)
            for y in range(f3 + 1, col_top):
                is_lamp = (y - f3) in (5, 11, 17)
                if is_lamp:
                    lamp_or_dead(cx, y, cz, 0.65)
                else:
                    b.set(cx, y, cz, p_dark())
                if y in (f3 + 1, f3 + 20):
                    for ox, oz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                        b.set(cx + ox, y, cz + oz, "prismarine_brick_slab[type=bottom]" if y == f3 + 1 else "prismarine_brick_slab[type=top]")
            if cracked_col:
                rubble_pile(cx + (-1 if cx > 0 else 1), f3 + 1, cz, 2)
        # Overhead transverse vaulted arch
        for x in range(-6, 7):
            arch_y = f3 + 20 - int(round((abs(x) / 6.0) ** 2 * 3))
            for yy in range(arch_y, f3 + 21):
                b.set(x, yy, cz, p_dark() if yy == arch_y else p_wall())
        # Hanging chandelier (2 snapped & fallen for 300-year age!)
        if idx in (1, 4):
            for cy in range(f3 + 17, f3 + 20):
                b.set(0, cy, cz, "chain")
        else:
            for cy in range(f3 + 14, f3 + 20):
                b.set(0, cy, cz, "chain")
            lamp_or_dead(0, f3 + 13, cz, 0.78)

    # Upper observation galleries (y = f3 + 9) with broken railings & cobwebs
    for z in range(-28, 20):
        for gx in (-11, -10, -9, 9, 10, 11):
            if rng.random() < 0.88:
                b.set(gx, f3 + 9, z, p_dark())
        if rng.random() < 0.78:
            b.set(-9, f3 + 10, z, "prismarine_wall")
        if rng.random() < 0.78:
            b.set(9, f3 + 10, z, "prismarine_wall")
        if z % 7 == 0:
            b.set(-11, f3 + 10, z, "cobweb"); b.set(11, f3 + 10, z, "cobweb")

    # Monumental Stepped Sanctum Dais for THE SHARD OF PURITY at (0, f3 + 3, -4)!
    for dx in range(-4, 5):
        for dz in range(-4, 5):
            d2 = dx * dx + dz * dz
            if d2 <= 18:
                b.set(dx, f3 + 1, -4 + dz, "polished_diorite" if d2 <= 9 else "dark_prismarine_slab[type=bottom]")
            if d2 <= 8:
                b.set(dx, f3 + 2, -4 + dz, "prismarine_bricks" if d2 <= 2 else "polished_diorite_slab[type=bottom]")
    for ox, oz in ((-3, -3), (3, -3), (-3, 3), (3, 3)):
        b.set(ox, f3 + 2, -4 + oz, "dark_prismarine")
        b.set(ox, f3 + 3, -4 + oz, "sea_lantern")
        b.set(ox, f3 + 4, -4 + oz, "dark_prismarine_slab[type=bottom]")
    b.set(0, f3 + 2, -4, "redstone_block")
    b.set(0, f3 + 3, -6, "dark_prismarine"); b.set(0, f3 + 4, -6, "sea_lantern"); b.set(0, f3 + 5, -6, "dark_prismarine_slab[type=bottom]")
    # Moss & rubble touches in corners of cathedral
    rubble_pile(-9, f3 + 1, -24, 2); rubble_pile(9, f3 + 1, 16, 2)

    # Chests across Pit + ALL 3 Bunker Floors!
    chests = [
        # Pit: Ricardo's camp chest
        {"pos": [rcx + 2, floor_y, rcz - 1], "facing": "west", "loot": "crater", "extras": []},
        # Floor 1: Security reception chest
        {"pos": [-17, f1 + 1, 12], "facing": "north", "loot": "crater", "extras": ["item:amethystmod:purified_crystal_bread:6"]},
        # Floor 1: Barracks armory chest
        {"pos": [0, f1 + 1, -18], "facing": "south", "loot": "crater", "extras": []},
        # Floor 2: Command Archive chest
        {"pos": [38, f2 + 1, -14], "facing": "south", "loot": "crater", "extras": ["lore:crater_room"]},
        # Floor 2: Generator technical chest
        {"pos": [18, f2 + 1, -25], "facing": "south", "loot": "crater", "extras": ["lore:crater_diary"]},
        # Floor 2: Hydroponics ration chest
        {"pos": [18, f2 + 1, 23], "facing": "north", "loot": "crater", "extras": ["item:amethystmod:purified_crystal_apple:2"]},
        # Floor 3 Sanctum: THE SHARD OF PURITY!
        {"pos": [0, f3 + 3, -4], "facing": "south", "loot": "crater", "extras": ["artifact:purity_shard", "lore:crater_secret"]},
    ]
    for c in chests:
        b.set(c["pos"][0], c["pos"][1], c["pos"][2], f"chest[facing={c['facing']}]")

    markers = [
        {"pos": [rcx - 1, floor_y, rcz - 1], "kind": "ricardo"},
    ]

    b.finalize_connections()

    # Verify 100% 3D BFS walkability from Crater Pit to EVERY SINGLE ROOM & CHEST across all 3 floors!
    verify_walkable_bfs(
        b.blocks,
        explicit_air,
        start=(0, floor_y + 1, 4),
        targets=[
            ("pit_ricardo_chest", (rcx + 2, floor_y, rcz - 1)),
            ("f1_security_chest", (-17, f1 + 1, 12)),
            ("f1_barracks_chest", (0, f1 + 1, -18)),
            ("f1_quarantine_lab", (0, f1 + 1, 13)),
            ("f2_command_chest", (38, f2 + 1, -14)),
            ("f2_dorms", (38, f2 + 1, 8)),
            ("f2_generator_chest", (18, f2 + 1, -25)),
            ("f2_hydroponics_chest", (18, f2 + 1, 23)),
            ("f2_cistern", (3, f2 + 1, 0)),
            ("f3_purity_shard_chest", (0, f3 + 3, -4)),
        ],
        label="Filan 3-Floor Bunker",
    )

    save_site_gz(
        "filan_pit_bunker.json.gz",
        b.blocks,
        chests,
        markers,
        blend_mode="crater",
        foundation="minecraft:stone_bricks",
        clear_pad=0,
        explicit_air=list(explicit_air),
    )
    return b


# ===========================================================================
# 3. FILAN SURFACE BUILDINGS (6 cleaned, grounded ruins + FURNISHED ARCHIVE!)
# ===========================================================================

def build_filan_library_archive(
    clean: dict[tuple[int, int, int], str],
    orig_raw: dict[tuple[int, int, int], str],
) -> tuple[dict[tuple[int, int, int], str], list[tuple[int, int, int]], list[dict]]:
    """Keep the authentic 4x4 spiral tuff stairwell (x=-6..-3, z=14..17, y=-30..0) and build a
    richly furnished, 300-year-weathered 2-level Ruined Great Library Archive below (zero obsidian/command blocks!)."""
    rng = random.Random(707)
    explicit_air: set[tuple[int, int, int]] = set()

    # 1) Keep ONLY the real Library surface building (z >= 8); strip the player farm & zig-zag log fence at z < 8!
    surface = {
        (x, y, z): st for (x, y, z), st in clean.items()
        if y >= -2 and z >= 8
    }
    surface = prune_floating_and_ground(surface, foundation="minecraft:tuff_bricks", auto_shift_y=False, seed=701)

    # 2) Build a guaranteed walkable, weathered 4x4 tuff spiral stairwell (x=-7..-2, z=13..18, y=-31..0)
    work = dict(surface)
    # Start ring at (-3,15) so the north doorway z=13..14 stays 100% open at bottom (y=-30..-27)!
    shaft_ring = [
        (-3, 15), (-3, 16), (-3, 17), (-4, 17),
        (-5, 17), (-6, 17), (-6, 16), (-6, 15),
        (-6, 14), (-5, 14), (-4, 14), (-3, 14),
    ]
    for y in range(-31, 0):
        for x in range(-7, -1):
            for z in range(13, 19):
                outer = x in (-7, -2) or z in (13, 18)
                center = x in (-5, -4) and z in (15, 16)
                if outer:
                    work[(x, y, z)] = rng.choice(["minecraft:tuff_bricks", "minecraft:tuff_bricks", "minecraft:polished_tuff", "minecraft:cracked_stone_bricks", "minecraft:mossy_cobblestone"])
                elif center:
                    work[(x, y, z)] = "minecraft:polished_tuff" if y % 4 == 0 else "minecraft:tuff_bricks"
                else:
                    work.pop((x, y, z), None)
                    explicit_air.add((x, y, z))
    # Clear open top entry at y=0..2 right above the stairwell so players spot & descend into it easily!
    for x in range(-6, -2):
        for z in range(14, 18):
            for y in range(0, 3):
                work.pop((x, y, z), None)
                explicit_air.add((x, y, z))
    # Place continuous orthogonal spiral steps from y=-31 up to y=-1!
    for idx, y in enumerate(range(-31, 0)):
        sx, sz = shaft_ring[idx % len(shaft_ring)]
        work[(sx, y, sz)] = "minecraft:polished_tuff" if y % 3 == 0 else "minecraft:tuff_bricks"
        for hy in range(y + 1, min(2, y + 4)):
            work.pop((sx, hy, sz), None)
            explicit_air.add((sx, hy, sz))
    # Solid floor landing at bottom of stairwell (y=-31) + open doorway at z=13, x=-6..-3 into Archive Hall!
    for x in range(-6, -2):
        for z in range(14, 18):
            work[(x, -31, z)] = "minecraft:tuff_bricks"
    for x in (-6, -5, -4, -3):
        work[(x, -31, 13)] = "minecraft:tuff_bricks"
        for y in range(-30, -26):
            work.pop((x, y, 13), None)
            explicit_air.add((x, y, 13))
            work.pop((x, y, 14), None)
            explicit_air.add((x, y, 14))

    # 3) Build the Grand 2-Level Ruined Underground Tuff Archive (x=-13..4, z=-30..12, y=-31..-18)!
    ax0, ax1, az0, az1 = -13, 4, -30, 12
    fy, my, cy = -31, -24, -18  # ground floor=-31, mezzanine=-24, ceiling=-18

    def a_tuff() -> str:
        return rng.choices(
            ["minecraft:tuff_bricks", "minecraft:polished_tuff", "minecraft:cracked_stone_bricks", "minecraft:mossy_cobblestone", "minecraft:cobbled_deepslate"],
            weights=[55, 16, 13, 9, 7], k=1
        )[0]

    for x in range(ax0, ax1 + 1):
        for z in range(az0, az1 + 1):
            edge = x in (ax0, ax1) or z in (az0, az1)
            work[(x, fy, z)] = a_tuff()
            work[(x, cy, z)] = "minecraft:tuff_bricks" if rng.random() < 0.75 else "minecraft:polished_tuff"
            if edge:
                for y in range(fy + 1, cy):
                    if z == az1 and x in (-5, -4) and fy + 1 <= y <= fy + 4:
                        work.pop((x, y, z), None)
                        explicit_air.add((x, y, z))
                        continue  # doorway from spiral stairwell!
                    work[(x, y, z)] = "minecraft:polished_tuff" if y in (fy + 1, my, cy - 1) else a_tuff()
            else:
                for y in range(fy + 1, cy):
                    work.pop((x, y, z), None)
                    explicit_air.add((x, y, z))

    # Tall vaulted arches & hanging chains/lanterns down the central nave (x=-6..-3)
    for z in (-25, -18, -11, -4, 3, 9):
        for x in (-7, -2):
            for y in range(fy + 1, cy):
                work[(x, y, z)] = "minecraft:polished_tuff" if y % 3 == 0 else "minecraft:tuff_bricks"
        for x in range(-6, -2):
            work[(x, cy - 1, z)] = "minecraft:tuff_bricks"
        if z in (-25, -11, 3):
            for ly in range(cy - 3, cy - 1):
                work[(-5, ly, z)] = "minecraft:chain"
            work[(-5, cy - 4, z)] = "minecraft:lantern[hanging=true]"
        else:
            work[(-5, cy - 2, z)] = "minecraft:chain"  # snapped dark chain!

    # Tall 5-block-high Wall Bookcase Stacks lining East & West walls (all chiseled shelves face INWARD!)
    for z in range(az0 + 1, az1):
        if z % 7 == 0:
            continue  # alcove pilasters
        for x, face in ((ax0 + 1, "east"), (ax1 - 1, "west")):
            # Lower floor tall shelves (y = -30..-26)
            for y in range(fy + 1, fy + 6):
                if x == ax0 + 1 and -15 <= z <= -11 and y >= fy + 3:
                    continue
                if rng.random() < 0.84:
                    work[(x, y, z)] = chiseled_shelf(face, rng) if (y + z) % 3 == 0 else "minecraft:bookshelf"
                elif y == fy + 1:
                    work[(x, y, z)] = "minecraft:spruce_planks"
            # Upper mezzanine shelves (y = -23..-19)
            for y in range(my + 1, cy):
                if rng.random() < 0.78:
                    work[(x, y, z)] = chiseled_shelf(face, rng) if (y + z) % 2 == 0 else "minecraft:bookshelf"

    # 4 Double-Sided Tall Free-Standing Archive Stacks (chiseled shelves face north/south into aisles!)
    for idx, sz in enumerate((-23, -15, -7, 1)):
        for sx_range in (range(-11, -7), range(-1, 3)):
            for x in sx_range:
                collapsed = (idx == 2 and x < -7)  # visibly collapsed bookcase stack!
                top_y = fy + (3 if collapsed else 6)
                for y in range(fy + 1, top_y):
                    if x in (-11, -8, -1, 2):
                        work[(x, y, sz)] = "minecraft:stripped_spruce_log[axis=y]" if y < fy + 5 else "minecraft:spruce_planks"
                    else:
                        if rng.random() < 0.85:
                            face = "south" if (x + y) % 2 == 0 else "north"
                            work[(x, y, sz)] = chiseled_shelf(face, rng) if (x + y) % 3 == 0 else "minecraft:bookshelf"
            # Bookcase ladder on one end
            if not (idx == 2 and sx_range.start < 0):
                for y in range(fy + 1, fy + 5):
                    work[(sx_range.start + 1, y, sz + 1)] = "minecraft:ladder[facing=south]"

    # Mezzanine Catwalk Gallery (y = my = -24) around West (x=-12..-9), East (x=0..3), and North (z=-29..-26)
    for z in range(az0 + 1, az1 - 2):
        for x in (-12, -11, -10, -9, 0, 1, 2, 3):
            if rng.random() < 0.92:
                work[(x, my, z)] = "minecraft:spruce_planks" if (x + z) % 2 == 0 else "minecraft:dark_oak_planks"
        if rng.random() < 0.85:
            work[(-9, my + 1, z)] = "minecraft:spruce_fence"
        if rng.random() < 0.85:
            work[(0, my + 1, z)] = "minecraft:spruce_fence"
    for x in range(-12, 4):
        for z in (-29, -28, -27):
            work[(x, my, z)] = "minecraft:spruce_planks"
        if -8 <= x <= -1:
            work[(x, my + 1, -27)] = "minecraft:spruce_fence"

    # Walkable wooden staircase from ground floor (fy=-31) up to East Mezzanine (my=-24) along z=5..11, x=2
    for step in range(7):
        sy = fy + 1 + step
        sz = 11 - step
        work[(2, sy, sz)] = "minecraft:spruce_stairs[facing=north,half=bottom]"
        work[(1, sy, sz)] = "minecraft:spruce_stairs[facing=north,half=bottom]"
        if step >= 1:
            work[(2, sy - 1, sz)] = "minecraft:spruce_planks"
            work[(1, sy - 1, sz)] = "minecraft:spruce_planks"
        for hy in range(sy + 1, sy + 5):
            work.pop((2, hy, sz), None); work.pop((1, hy, sz), None)
            explicit_air.add((2, hy, sz)); explicit_air.add((1, hy, sz))

    # Central Grand Scholar's Reading Podium & Archive Chests!
    for x in range(-6, -2):
        work[(x, fy + 1, -19)] = "minecraft:spruce_slab[type=top]"
    work[(-4, fy + 2, -19)] = "minecraft:lantern[hanging=false]"
    work[(-6, fy + 1, -20)] = "minecraft:lectern[facing=south]"
    work[(-3, fy + 1, -20)] = "minecraft:barrel"
    work[(-11, fy + 1, -27)] = "minecraft:barrel"; work[(2, fy + 1, -27)] = "minecraft:barrel"

    # 300-year decay: collapsed bookcase rubble pile, damp moss patches & cobwebs!
    for rx, rz in ((-10, -8), (-9, -6), (-10, -13), (1, -19), (-11, 5)):
        work[(rx, fy + 1, rz)] = rng.choice(["minecraft:spruce_slab[type=bottom]", "minecraft:tuff_bricks", "minecraft:moss_block", "minecraft:cobbled_deepslate"])
    for _ in range(28):
        cx = rng.randint(ax0 + 1, ax1 - 1)
        cz = rng.randint(az0 + 1, az1 - 1)
        cy_web = rng.choice([cy - 1, my - 1, fy + 4])
        if (cx, cy_web, cz) not in work and not (-6 <= cx <= -3 and cy_web <= fy + 3):
            work[(cx, cy_web, cz)] = "minecraft:cobweb"
    for _ in range(22):
        mx = rng.randint(ax0 + 1, ax1 - 1)
        mz = rng.randint(az0 + 1, az1 - 1)
        if (mx, fy + 1, mz) not in work:
            work[(mx, fy + 1, mz)] = "minecraft:moss_carpet"

    # Archive chests: main Lore chest on central reading podium + secondary archive storage chests!
    archive_chests = [
        {"pos": [-5, fy + 1, -20], "facing": "south", "loot": "crater", "extras": ["lore:crater_library"]},
        {"pos": [2, fy + 1, -26], "facing": "west", "loot": "crater", "extras": []},
        {"pos": [-11, my + 1, -28], "facing": "south", "loot": "crater", "extras": []},
    ]
    for c in archive_chests:
        work[tuple(c["pos"])] = f"minecraft:chest[facing={c['facing']}]"

    # Verify BFS walkability from top of spiral stairs down to Archive Lore Chest & Mezzanine!
    top_sx, top_sz = shaft_ring[(30) % len(shaft_ring)]
    verify_walkable_bfs(
        work,
        explicit_air,
        start=(top_sx, 0, top_sz),
        targets=[
            ("archive_entry", (-5, fy + 1, 10)),
            ("archive_lore_chest", (-5, fy + 1, -20)),
            ("archive_east_chest", (2, fy + 1, -26)),
            ("archive_mezzanine_chest", (-11, my + 1, -28)),
        ],
        label="Filan Library Underground Archive",
    )

    return work, list(explicit_air), archive_chests


def build_silver_order_underground(
    surface: dict[tuple[int, int, int], str],
) -> tuple[dict[tuple[int, int, int], str], list[tuple[int, int, int]], list[dict]]:
    """Build the authentic ruined 3-room Silver Order underground lab/base beneath Filan Embassy!
    Vertical polished_diorite ladder shaft from Embassy floor down to y=-22 (safely above Bunker F2 at y=-46),
    opening into:
      1) Central Weathered Copper & Diorite Workshop/Forge
      2) NW White Diorite Sanctum & Briefing Archive
      3) East Smooth-Basalt Shattered Containment Lab (zero amethyst!)."""
    rng = random.Random(909)
    work = dict(surface)
    explicit_air: set[tuple[int, int, int]] = set()

    # Place vertical 3x3 diorite ladder shaft at a clean interior spot inside the Embassy: (sx=2, sz=-2)
    sx, sz = 2, -2
    fy = -22  # floor at y=-22, ceiling at y=-16 (20+ blocks above Filan Bunker F2!)
    cy = -16

    def so_copper() -> str:
        return rng.choices(
            ["minecraft:waxed_weathered_cut_copper", "minecraft:waxed_oxidized_cut_copper", "minecraft:waxed_exposed_cut_copper", "minecraft:cracked_deepslate_bricks"],
            weights=[40, 35, 15, 10], k=1
        )[0]

    def so_diorite() -> str:
        return rng.choices(
            ["minecraft:polished_diorite", "minecraft:diorite", "minecraft:calcite", "minecraft:cracked_stone_bricks"],
            weights=[55, 18, 15, 12], k=1
        )[0]

    def so_basalt() -> str:
        return rng.choices(
            ["minecraft:smooth_basalt", "minecraft:polished_basalt", "minecraft:basalt", "minecraft:cobbled_deepslate"],
            weights=[55, 20, 15, 10], k=1
        )[0]

    def carve_so_room(x0: int, z0: int, x1: int, z1: int, wall_fn, floor_fn):
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                edge = x in (x0, x1) or z in (z0, z1)
                work[(x, fy, z)] = floor_fn()
                work[(x, cy, z)] = wall_fn()
                if edge:
                    for y in range(fy + 1, cy):
                        work[(x, y, z)] = wall_fn()
                else:
                    for y in range(fy + 1, cy):
                        work.pop((x, y, z), None)
                        explicit_air.add((x, y, z))

    # 1) Room 1: Central Copper & Diorite Workshop/Forge (x=-2..8, z=-8..4)
    carve_so_room(-2, -8, 8, 4, so_copper, lambda: rng.choice(["minecraft:polished_diorite", "minecraft:deepslate_bricks", "minecraft:cracked_deepslate_bricks", "minecraft:mossy_cobblestone"]))
    # 2) Room 2: NW White Diorite Sanctum & Briefing Room (x=-9..-2, z=-10..-3)
    carve_so_room(-9, -10, -2, -3, so_diorite, lambda: rng.choice(["minecraft:polished_diorite", "minecraft:calcite", "minecraft:polished_andesite"]))
    # 3) Room 3: East Smooth-Basalt Shattered Containment Lab (x=8..16, z=-6..2)
    carve_so_room(8, -6, 16, 2, so_basalt, lambda: rng.choice(["minecraft:polished_basalt", "minecraft:smooth_basalt", "minecraft:cobbled_deepslate"]))

    # Open wide doorways between Room 1 <-> Room 2 (x=-2, z=-6..-4) and Room 1 <-> Room 3 (x=8, z=-3..-1)
    for z in (-6, -5, -4):
        for y in range(fy + 1, fy + 4):
            work.pop((-2, y, z), None); explicit_air.add((-2, y, z))
    for z in (-3, -2, -1):
        for y in range(fy + 1, fy + 4):
            work.pop((8, y, z), None); explicit_air.add((8, y, z))

    # Vertical Polished Diorite Ladder Shaft concealed 1 block beneath Embassy floor (y=-2..-21)!
    for y in range(fy + 1, -1):
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                wx, wz = sx + dx, sz + dz
                if dx == 0 and dz == 0:
                    work[(wx, y, wz)] = "minecraft:ladder[facing=south]"
                elif abs(dx) + abs(dz) == 1:
                    if y <= fy + 3 and dz == 1:
                        # Open bottom exit south into Room 1!
                        work.pop((wx, y, wz), None)
                        explicit_air.add((wx, y, wz))
                    else:
                        work[(wx, y, wz)] = so_diorite()
    # Hidden floor plug at y=-1 (player digs 1 block to break into the secret ladder shaft!)
    # Framed subtly by polished diorite floor blocks + moss carpet hint on top!
    work[(sx, -1, sz)] = "minecraft:cracked_stone_bricks"
    work[(sx, 0, sz)] = "minecraft:moss_carpet"
    for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
        work[(sx + dx, -1, sz + dz)] = "minecraft:polished_diorite"
    for y in (1, 2):
        work.pop((sx, y, sz), None); explicit_air.add((sx, y, sz))
    # Clear around bottom of ladder inside Room 1
    for dx in (-1, 0, 1):
        for dz in (1, 2):
            for y in range(fy + 1, fy + 4):
                work.pop((sx + dx, y, sz + dz), None)
                explicit_air.add((sx + dx, y, sz + dz))

    # --- Furnish Room 1 (Workshop & Forge) ---
    work[(6, fy + 1, 3)] = "minecraft:smithing_table"
    work[(5, fy + 1, 3)] = "minecraft:crafting_table"
    work[(4, fy + 1, 3)] = "minecraft:damaged_anvil[facing=north]"
    work[(3, fy + 1, 3)] = "minecraft:stonecutter[facing=north]"
    work[(0, fy + 1, 2)] = "minecraft:soul_campfire[lit=true]"
    work[(-1, fy + 1, 3)] = "minecraft:barrel"; work[(0, fy + 1, 3)] = "minecraft:barrel"
    work[(6, fy + 1, -7)] = "minecraft:cartography_table"
    work[(4, cy - 1, -2)] = "minecraft:lantern[hanging=true]"
    work[(4, cy, -2)] = "minecraft:chain"

    # --- Furnish Room 2 (White Diorite Sanctum & Archive) ---
    for z in (-9, -8, -7, -6):
        for y in range(fy + 1, fy + 4):
            if rng.random() < 0.8:
                work[(-8, y, z)] = chiseled_shelf("east", rng) if (y + z) % 2 == 0 else "minecraft:bookshelf"
    work[(-5, fy + 1, -9)] = "minecraft:lectern[facing=south]"
    work[(-6, fy + 1, -5)] = "minecraft:polished_diorite_slab[type=top]"
    work[(-5, fy + 1, -5)] = "minecraft:polished_diorite_slab[type=top]"
    work[(-5, fy + 2, -5)] = "minecraft:lantern[hanging=false]"

    # --- Furnish Room 3 (Smooth-Basalt Shattered Containment Chamber — ZERO amethyst!) ---
    # Central half-shattered glass & iron-bar containment cell (x=11..14, z=-4..0)
    for x in range(11, 15):
        for z in range(-4, 1):
            cell_edge = x in (11, 14) or z in (-4, 0)
            if cell_edge:
                work[(x, fy + 1, z)] = "minecraft:polished_basalt" if (x in (11, 14) and z in (-4, 0)) else "minecraft:smooth_basalt"
                for y in (fy + 2, fy + 3):
                    # Shattered breach on west side of cage!
                    if x == 11 and z == -2:
                        continue
                    if rng.random() < 0.72:
                        work[(x, y, z)] = "minecraft:glass_pane" if rng.random() < 0.7 else "minecraft:iron_bars"
            else:
                work[(x, fy, z)] = "minecraft:polished_deepslate"
    work[(12, fy + 1, -2)] = "minecraft:moss_block"
    work[(15, fy + 1, 1)] = "minecraft:cauldron"; work[(15, fy + 1, -5)] = "minecraft:brewing_stand"
    work[(12, cy - 1, -2)] = "minecraft:sea_lantern"

    # 300-year ruin weathering across all 3 rooms (cobwebs, moss, fallen rubble!)
    for rx, rz in ((-1, -7), (7, -6), (9, 1), (14, -5), (-7, -4)):
        if (rx, fy + 1, rz) not in work:
            work[(rx, fy + 1, rz)] = rng.choice(["minecraft:cobbled_deepslate_slab[type=bottom]", "minecraft:mossy_cobblestone", "minecraft:moss_carpet", "minecraft:waxed_oxidized_cut_copper_slab[type=bottom]"])
    for _ in range(18):
        wx = rng.randint(-8, 15)
        wz = rng.randint(-9, 3)
        if (wx, cy - 1, wz) not in work and (wx, cy - 1, wz) in explicit_air:
            work[(wx, cy - 1, wz)] = "minecraft:cobweb"

    so_chests = [
        {"pos": [-4, fy + 1, -9], "facing": "south", "loot": "crater", "extras": ["item:amethystmod:purified_crystal_bread:4"]},
        {"pos": [15, fy + 1, -2], "facing": "west", "loot": "crater", "extras": ["item:amethystmod:purified_crystal_apple:1"]},
    ]
    for c in so_chests:
        work[tuple(c["pos"])] = f"minecraft:chest[facing={c['facing']},type=single]"

    # Verify 3D BFS walkability across all 3 Silver Order rooms from bottom of ladder!
    verify_walkable_bfs(
        work,
        explicit_air,
        start=(sx, fy + 1, sz + 1),
        targets=[
            ("so_workshop", (4, fy + 1, 0)),
            ("so_sanctum_chest", (-4, fy + 1, -9)),
            ("so_containment_chest", (15, fy + 1, -2)),
        ],
        label="Silver Order Underground Lab",
    )

    return work, list(explicit_air), so_chests


def export_filan_surface():
    specs = [
        # (ruin_v2_id, out_filename, keep_below_y, foundation, extra_chests_spec, guards)
        ("filan_library_full", "filan_library.json.gz", -36, "minecraft:tuff_bricks",
         [("surface", 0, 1, 18, "crater", [])],
         [("amethystmod:amethyst_stalker", 0, 1, 14)]),
        ("filan_dark_hall", "filan_dark_hall.json.gz", -2, "minecraft:deepslate_bricks",
         [("hall", 0, 1, 0, "crater", [])],
         []),
        ("filan_dragon_lair", "filan_dragon_lair.json.gz", -2, "minecraft:stone_bricks",
         [],
         [("amethystmod:void_lurker", 0, 1, 0)]),
        ("filan_embassy", "filan_embassy.json.gz", -2, "minecraft:stone_bricks",
         [("embassy", 0, 1, 0, "crater", ["item:amethystmod:purified_crystal_bread:4"])],
         [("amethystmod:amethyst_stalker", 0, 1, 0)]),
        ("filan_south_gate", "filan_south_gate.json.gz", -3, "minecraft:stone_bricks",
         [],
         [("amethystmod:amethyst_stalker", 0, 1, 0)]),
        ("filan_outer_wall", "filan_outer_wall.json.gz", -3, "minecraft:stone_bricks",
         [],
         []),
    ]

    for idx, (sid, out_name, keep_y, found, chest_specs, guard_specs) in enumerate(specs):
        _, raw = load_ruin_v2(sid)
        clean = strip_exterior_terrain(raw, keep_below_y=keep_y, no_amethyst=True)
        explicit_air: list[tuple[int, int, int]] = []
        chests: list[dict] = []

        if sid == "filan_library_full":
            orig_d = json.loads((CONCEPTS / "ruins" / "structures" / "filan_library_full.json").read_text("utf-8"))
            ox0, ox1, _, _, oz0, oz1 = orig_d["world_box"]
            ocx, ocz = (ox0 + ox1) // 2, (oz0 + oz1) // 2
            opal = orig_d["palette"]
            orig_raw = {(ox0 + lx - ocx, ly, oz0 + lz - ocz): opal[si] for lx, ly, lz, si in orig_d["blocks"]}
            clean, explicit_air, archive_chests = build_filan_library_archive(clean, orig_raw)
            chests.extend(archive_chests)
        elif sid == "filan_embassy":
            clean = prune_floating_and_ground(clean, foundation=found, auto_shift_y=True, seed=500 + idx)
            clean, explicit_air, so_chests = build_silver_order_underground(clean)
            chests.extend(so_chests)
        else:
            clean = prune_floating_and_ground(clean, foundation=found, auto_shift_y=True, seed=500 + idx)
            if sid in ("filan_south_gate", "filan_outer_wall"):
                clean = feather_road_edges(clean, seed=810 + idx)

        for _, px, py, pz, loot, extras in chest_specs:
            cx, cy, cz = find_safe_floor_spot(clean, px, py, pz, max_r=9)
            clean[(cx, cy, cz)] = "minecraft:chest[facing=south,type=single]"
            chests.append({"pos": [cx, cy, cz], "facing": "south", "loot": loot, "extras": extras})

        markers = []
        for ent, gx, gy, gz in guard_specs:
            mx, my, mz = find_safe_floor_spot(clean, gx, gy, gz, max_r=8)
            markers.append({"pos": [mx, my, mz], "kind": f"guard:{ent}"})

        save_site_gz(out_name, clean, chests, markers, blend_mode="level", foundation=found, clear_pad=1, explicit_air=explicit_air or None)


# ===========================================================================
# 4. HUB / CENTRE RUINS (Plaza + 7 cleaned, grounded ruins w/ Chaos Flask!)
# ===========================================================================

def export_hub_ruins():
    # Central ruined square anchor at (0, 0) with mossy fountain, amethyst crystal outbreak & chest
    b = HouseBuilder(seed=303)
    for x in range(-10, 11):
        for z in range(-10, 11):
            d2 = x * x + z * z
            if d2 <= 105:
                if d2 <= 75 or b.rng.random() < 0.48:
                    b.set(x, -1, z, b.rng.choice(["stone_bricks", "mossy_stone_bricks", "cobblestone", "cracked_stone_bricks", "gravel", "moss_block"]))
                    if d2 > 36 and b.rng.random() < 0.16:
                        b.set(x, 0, z, b.rng.choice(["moss_carpet", "short_grass"]))
    # Ruined central fountain/well + amethyst outcrop
    for x in range(-2, 3):
        for z in range(-2, 3):
            if abs(x) == 2 or abs(z) == 2:
                b.set(x, 0, z, b.rng.choice(["stone_bricks", "mossy_stone_bricks", "cobblestone"]))
            else:
                b.set(x, -2, z, "stone_bricks")
                b.set(x, -1, z, "water")
    b.set(-2, 1, -2, "stone_brick_wall"); b.set(2, 1, 2, "stone_brick_wall"); b.set(2, 2, 2, "stone_brick_wall")
    b.set(-3, 0, -2, "amethyst_block"); b.set(-3, 1, -2, "amethyst_cluster[facing=up]")
    b.set(3, 0, -3, "amethyst_block"); b.set(4, 0, -3, "large_amethyst_bud[facing=up]")
    b.set(0, 0, 5, "chest[facing=north]")
    b.finalize_connections()
    save_site_gz(
        "hub_plaza.json.gz",
        b.blocks,
        [{"pos": [0, 0, 5], "facing": "north", "loot": "ruins", "extras": []}],
        [{"pos": [4, 0, 3], "kind": "guard:amethystmod:amethyst_stalker"}],
        blend_mode="level",
        foundation="minecraft:cobblestone",
        clear_pad=1,
    )

    specs = [
        ("hub_church", "hub_church.json.gz", "minecraft:stone_bricks",
         [(0, 1, -4, "ruins", ["artifact:chaos_flask", "lore:ruins_tower"])],
         [("amethystmod:crystal_weaver", 0, 1, 2)]),
        ("hub_coast_fort", "hub_coast_fort.json.gz", "minecraft:cobblestone",
         [(0, 1, 0, "ruins", ["lore:ruins_house"])],
         [("amethystmod:amethyst_stalker", 0, 1, 4)]),
        ("hub_north_gate", "hub_north_gate.json.gz", "minecraft:stone_bricks",
         [],
         [("amethystmod:amethyst_stalker", 0, 1, 0)]),
        ("hub_house_west", "hub_house_west.json.gz", "minecraft:cobblestone",
         [(0, 1, 0, "ruins", [])],
         []),
        ("hub_hotel", "hub_hotel.json.gz", "minecraft:cobblestone",
         [(0, 1, 0, "ruins", [])],
         []),
        ("hub_gazebo", "hub_gazebo.json.gz", "minecraft:stone_bricks",
         [],
         []),
        ("hub_beach_house", "hub_beach_house.json.gz", "minecraft:cobblestone",
         [],
         []),
    ]

    for idx, (sid, out_name, found, chest_specs, guard_specs) in enumerate(specs):
        _, raw = load_ruin_v2(sid)
        clean = strip_exterior_terrain(raw, keep_below_y=-2, no_amethyst=False)
        clean = prune_floating_and_ground(clean, foundation=found, auto_shift_y=True, seed=600 + idx)
        if sid == "hub_north_gate":
            clean = feather_road_edges(clean, seed=850)
        chests = []
        for px, py, pz, loot, extras in chest_specs:
            cx, cy, cz = find_safe_floor_spot(clean, px, py, pz, max_r=8)
            clean[(cx, cy, cz)] = "minecraft:chest[facing=south,type=single]"
            chests.append({"pos": [cx, cy, cz], "facing": "south", "loot": loot, "extras": extras})
        markers = []
        for ent, gx, gy, gz in guard_specs:
            mx, my, mz = find_safe_floor_spot(clean, gx, gy, gz, max_r=8)
            markers.append({"pos": [mx, my, mz], "kind": f"guard:{ent}"})
        save_site_gz(out_name, clean, chests, markers, blend_mode="level", foundation=found, clear_pad=1)


# ===========================================================================
# 5. BRAND-NEW EMPEROR'S PALACE — DEEPSLATE GOTHIC RUINED CITADEL (ZERO COPPER!)
# ===========================================================================

def export_emperor_palace() -> HouseBuilder:
    b = HouseBuilder(seed=4040)
    rng = b.rng

    def ds_brick() -> str:
        return rng.choices(
            ["deepslate_bricks", "cracked_deepslate_bricks", "polished_deepslate", "deepslate_tiles", "cobbled_deepslate"],
            weights=[46, 20, 14, 12, 8], k=1
        )[0]

    def ds_tile() -> str:
        return rng.choices(
            ["deepslate_tiles", "cracked_deepslate_tiles", "polished_blackstone_bricks", "deepslate_bricks"],
            weights=[55, 22, 13, 10], k=1
        )[0]

    def bs_trim() -> str:
        return rng.choices(
            ["polished_blackstone_bricks", "cracked_polished_blackstone_bricks", "polished_blackstone", "gilded_blackstone"],
            weights=[55, 22, 16, 7], k=1
        )[0]

    def court_stone() -> str:
        return rng.choices(
            ["deepslate_bricks", "cracked_deepslate_bricks", "cobbled_deepslate", "tuff_bricks", "mossy_cobblestone", "moss_block"],
            weights=[35, 20, 16, 12, 10, 7], k=1
        )[0]

    def oct_tower(cx: int, cz: int, radius: int, height: int, spire_h: int, ruined_top: bool = False):
        """Sculpted octagonal Gothic turret in deepslate bricks + deepslate tile spire."""
        for dx in range(-radius, radius + 1):
            for dz in range(-radius, radius + 1):
                if abs(dx) == radius and abs(dz) == radius:
                    continue
                edge = abs(dx) == radius or abs(dz) == radius or (abs(dx) + abs(dz) == 2 * radius - 1)
                b.set(cx + dx, -2, cz + dz, "deepslate_bricks")
                b.set(cx + dx, -1, cz + dz, "polished_deepslate")
                if edge:
                    top = height if not ruined_top else max(5, height - rng.randint(1, 6))
                    for y in range(0, top):
                        is_slit = (dx == 0 or dz == 0) and (y % 5 in (2, 3)) and y < top - 2
                        if is_slit:
                            if rng.random() < 0.55:
                                b.set(cx + dx, y, cz + dz, "orange_stained_glass_pane")
                        elif y in (0, 6, 12, top - 1):
                            b.set(cx + dx, y, cz + dz, bs_trim())
                        else:
                            b.set(cx + dx, y, cz + dz, ds_brick())
                else:
                    b.clear(cx + dx, 0, cz + dz, cx + dx, height + spire_h, cz + dz)
        if not ruined_top and spire_h > 0:
            # Corbelled crenellation ring + conical deepslate-tile spire!
            for y_s in range(spire_h):
                r_s = radius * (1.0 - y_s / float(spire_h))
                for dx in range(-radius, radius + 1):
                    for dz in range(-radius, radius + 1):
                        d = math.hypot(dx, dz)
                        if r_s - 0.9 <= d <= r_s + 0.35:
                            b.set(cx + dx, height + y_s, cz + dz, ds_tile())
            b.set(cx, height + spire_h, cz, "polished_blackstone_wall")
            b.set(cx, height + spire_h + 1, cz, "iron_bars")

    # =========================================================================
    # 1. SCULPTED STEPPED STYLOBATE (Cruciform + Forecourt — NOT a plain box!)
    # =========================================================================
    def in_palace_footprint(x: int, z: int) -> bool:
        # Forecourt & Triumphal Gatehouse: x=-20..20, z=4..25
        if abs(x) <= 20 and 4 <= z <= 25:
            return True
        # Main Basilica Keep: x=-14..14, z=-25..4
        if abs(x) <= 14 and -25 <= z <= 4:
            return True
        # Cruciform East & West Royal Wings: x=-24..24, z=-18..-3
        if abs(x) <= 24 and -18 <= z <= -3:
            return True
        # Northern Apse behind the Throne: semicircular extension z=-28..-25
        if math.hypot(x, z + 24) <= 7.5:
            return True
        return False

    for x in range(-26, 27):
        for z in range(-31, 29):
            if in_palace_footprint(x, z):
                b.set(x, -2, z, "deepslate_bricks")
                b.set(x, -1, z, court_stone())
    # Grand wide ceremonial front stair leading up to the Southern Gatehouse (z = 26..28)
    for x in range(-6, 7):
        b.set(x, -2, 26, "deepslate_bricks"); b.set(x, -1, 26, "polished_deepslate")
        b.stairs(x, -1, 27, "deepslate_brick_stairs", "north", "bottom")
        b.set(x, -2, 27, "deepslate_bricks")

    # Central Imperial Processional Avenue (redstone inlays + weathered crimson carpet)
    for z in range(-23, 27):
        for x in range(-2, 3):
            if x == 0 and z <= 23:
                b.set(x, -1, z, "redstone_block" if z <= 3 else "polished_blackstone")
                if z <= 3 and rng.random() < 0.85:
                    b.set(x, 0, z, "red_carpet")
            else:
                b.set(x, -1, z, "polished_blackstone" if abs(x) == 2 else "deepslate_bricks")

    # =========================================================================
    # 2. OPEN VAULTED GOTHIC COLONNADE CLOISTERS (NO BLANK BOX WALLS!)
    # =========================================================================
    # Flanking the forecourt (x = +-19, z = 6..22): open pointed gothic arches & buttresses,
    # with several bays dramatically collapsed so nature frames the courtyard!
    for side in (-1, 1):
        wx = side * 19
        for z in range(6, 23):
            bay = (z - 6) % 4
            collapsed_bay = (side == 1 and 10 <= z <= 14) or (side == -1 and 14 <= z <= 17)
            if collapsed_bay:
                # Ruined low base + mossy rubble instead of blank wall
                if bay == 0:
                    for y in range(0, rng.randint(2, 4)):
                        b.set(wx, y, z, ds_brick())
                elif rng.random() < 0.6:
                    b.set(wx, 0, z, "deepslate_brick_slab[type=bottom]")
                continue
            if bay == 0:
                # Sculpted gothic pier + exterior stepped flying buttress!
                for y in range(0, 9):
                    b.set(wx, y, z, bs_trim() if y in (0, 4, 8) else ds_brick())
                b.set(wx, 9, z, "deepslate_brick_wall")
                # Exterior buttress projection
                bx = wx + side
                for y in range(0, 5):
                    b.set(bx, y, z, ds_brick())
                b.stairs(bx, 5, z, "deepslate_brick_stairs", "west" if side > 0 else "east", "bottom")
            else:
                # Low carved parapet wall (y=0..1) + open gothic arch overhead (y=6..8)!
                b.set(wx, 0, z, bs_trim())
                b.set(wx, 1, z, "deepslate_brick_wall")
                if bay in (1, 3):
                    b.stairs(wx, 5, z, "deepslate_brick_stairs", "south" if bay == 1 else "north", "top")
                    b.set(wx, 6, z, ds_brick())
                else:
                    b.set(wx, 6, z, "deepslate_brick_slab[type=top]")
                b.set(wx, 7, z, ds_tile())
                if bay == 2:
                    b.set(wx, 8, z, "deepslate_brick_slab[type=bottom]")

    # Low sculpted south balustrade connecting colonnades to the Twin Gate Towers (z = 24, x = +-8..+-18)
    for side in (-1, 1):
        for x in range(8, 19):
            px = side * x
            if x % 3 == 0:
                for y in range(0, 5):
                    b.set(px, y, 24, bs_trim() if y in (0, 4) else ds_brick())
                b.set(px, 5, 24, "deepslate_brick_wall")
            else:
                b.set(px, 0, 24, bs_trim())
                b.set(px, 1, 24, "deepslate_brick_wall")
                b.set(px, 2, 24, "iron_bars" if rng.random() < 0.7 else "air")

    # =========================================================================
    # 3. GRAND SOUTHERN TRIUMPHAL GATEHOUSE (Twin Octagonal Towers + Gothic Arch)
    # =========================================================================
    oct_tower(-6, 24, radius=3, height=13, spire_h=6, ruined_top=False)
    oct_tower(6, 24, radius=3, height=12, spire_h=5, ruined_top=True)
    # Pointed Gothic Gate Arch spanning x = -3..3, z = 23..25
    b.clear(-3, 0, 22, 3, 6, 26)
    for z in (23, 24, 25):
        for x in range(-3, 4):
            arch_min = 6 if abs(x) <= 1 else (5 if abs(x) == 2 else 4)
            for y in range(arch_min, 10):
                b.set(x, y, z, bs_trim() if y == 9 else ds_brick())
        b.stairs(-2, 5, z, "deepslate_brick_stairs", "west", "top")
        b.stairs(2, 5, z, "deepslate_brick_stairs", "east", "top")
        # Raised iron portcullis teeth
        for x in (-2, 0, 2):
            b.set(x, 5 if abs(x) == 0 else 4, 24, "iron_bars")
    # Crenellated crest over gatehouse
    for x in (-3, -1, 1, 3):
        b.set(x, 10, 25, "deepslate_tile_wall")
    b.set(0, 7, 25, "redstone_block")
    b.set(-4, 2, 26, "soul_lantern[hanging=false]"); b.set(4, 2, 26, "soul_lantern[hanging=false]")

    # Ruined Octagonal Imperial Monument / Dry Fountain in Forecourt Center (0, 0, 14)
    for dx in range(-3, 4):
        for dz in range(-3, 4):
            d2 = dx * dx + dz * dz
            if 5 <= d2 <= 10:
                b.set(dx, 0, 14 + dz, "polished_blackstone_slab[type=bottom]" if d2 > 8 else "polished_blackstone_bricks")
            elif d2 < 5:
                b.set(dx, -1, 14 + dz, "polished_deepslate")
                b.set(dx, 0, 14 + dz, "moss_block" if (dx + dz) % 2 == 0 else "moss_carpet")
    b.fill(0, 0, 14, 0, 3, 14, "chiseled_polished_blackstone")
    b.set(0, 4, 14, "deepslate_brick_wall")

    # =========================================================================
    # 4. CRUCIFORM MULTI-TIERED IMPERIAL PALACE KEEP (z = -25..4)
    # =========================================================================
    px0, px1, pz0, pz1 = -13, 13, -24, 4
    # Raised polished deepslate & blackstone nave floor (y = 0)
    for x in range(px0, px1 + 1):
        for z in range(pz0, pz1 + 1):
            b.set(x, -1, z, "polished_deepslate" if (x + z) % 2 == 0 else "deepslate_bricks")
            b.clear(x, 0, z, x, 24, z)
    # Stepped grand entrance stairs into Basilica at z = 5..6
    for x in range(-4, 5):
        b.stairs(x, 0, 5, "polished_blackstone_brick_stairs", "north", "bottom")

    # 4 Soaring Octagonal Corner Turrets framing the Keep!
    oct_tower(-13, 4, radius=3, height=17, spire_h=7, ruined_top=False)
    oct_tower(13, 4, radius=3, height=17, spire_h=7, ruined_top=False)
    oct_tower(-13, -24, radius=3, height=18, spire_h=8, ruined_top=False)
    oct_tower(13, -24, radius=3, height=14, spire_h=0, ruined_top=True)  # NE turret dramatically shattered!

    # Grand South Basilica Facade (z = 4, x = -10..10) with recessed gothic portal, tall lancets & ROSE WINDOW!
    for x in range(-10, 11):
        # Stepped triangular gothic gable height peaking at x=0 (y=22)
        gable_h = 16 + max(0, 6 - abs(x) // 2)
        for y in range(0, gable_h):
            # Grand pointed entrance portal (x=-3..3, y=0..6)
            if abs(x) <= 3 and y <= 6:
                if y == 6 and abs(x) == 3:
                    b.set(x, y, 4, bs_trim())
                continue
            # Gothic Rose Window centered at (0, 13, 4), radius 3.2!
            rd = math.hypot(x, y - 13)
            if rd <= 3.3:
                if rd <= 1.2:
                    b.set(x, y, 4, "redstone_block" if (x == 0 and y == 13) else "orange_stained_glass")
                elif rd <= 2.5:
                    b.set(x, y, 4, "red_stained_glass_pane" if (x + y) % 2 == 0 else "orange_stained_glass_pane")
                else:
                    b.set(x, y, 4, "chiseled_polished_blackstone")
                continue
            # Tall twin stained-glass lancet windows at x in (-7, -6, 6, 7), y=2..12
            if abs(x) in (6, 7) and 2 <= y <= 12:
                if y == 12 and abs(x) == 7:
                    b.set(x, y, 4, bs_trim())
                elif rng.random() < 0.72:
                    b.set(x, y, 4, "orange_stained_glass_pane" if y % 3 != 0 else "red_stained_glass_pane")
                continue
            # Sculpted vertical buttress pilasters at x in (-9, -4, 4, 9)
            if abs(x) in (4, 9):
                b.set(x, y, 4, bs_trim() if y % 4 == 0 else ds_brick())
                if y < 14:
                    b.set(x, y, 5, ds_brick() if y % 4 != 0 else bs_trim())
            elif y in (0, 8, gable_h - 1):
                b.set(x, y, 4, bs_trim())
            else:
                b.set(x, y, 4, ds_brick())
    b.stairs(-3, 5, 4, "deepslate_brick_stairs", "west", "top")
    b.stairs(3, 5, 4, "deepslate_brick_stairs", "east", "top")
    b.set(0, 22, 4, "polished_blackstone_wall"); b.set(0, 23, 4, "iron_bars")

    # Side Nave Walls (x = +-13, z = -21..1) with wide vaulted openings into East & West Cruciform Wings (z=-16..-5)!
    for side in (-1, 1):
        wx = side * 13
        for z in range(-21, 2):
            in_wing_arch = (-15 <= z <= -6)
            breach = (side == 1 and z <= -12)
            wall_h = 16 if not breach else rng.randint(9, 13)
            for y in range(0, wall_h):
                if in_wing_arch and y <= 7:
                    continue  # open grand arch into cruciform side wing!
                if z in (-19, -2) and 2 <= y <= 11:
                    if rng.random() < 0.68:
                        b.set(wx, y, z, "orange_stained_glass_pane")
                elif z in (-21, -16, -5, 1):
                    b.set(wx, y, z, bs_trim() if y % 4 == 0 else ds_brick())
                else:
                    b.set(wx, y, z, bs_trim() if y in (0, 8, wall_h - 1) else ds_brick())

    # Semicircular Northern Throne Apse (centered at (0, -24), radius 7.5, height 16 with tall stained-glass lancets!)
    for x in range(-9, 10):
        for z in range(-31, -22):
            d = math.hypot(x, z + 24)
            if 5.8 <= d <= 7.4 and z <= -24:
                breach = (x > 2)
                ah = 16 if not breach else rng.randint(10, 14)
                ang = math.degrees(math.atan2(z + 24, x))
                is_lancet = (abs((ang + 90) % 30) < 6) and (abs(x) <= 6)
                for y in range(0, ah):
                    if is_lancet and 3 <= y <= 12:
                        if rng.random() < 0.72:
                            b.set(x, y, z, "red_stained_glass_pane" if y % 2 == 0 else "orange_stained_glass_pane")
                    else:
                        b.set(x, y, z, bs_trim() if y in (0, 7, ah - 1) else ds_brick())
            elif d < 5.8 and z <= -24:
                b.set(x, -1, z, "polished_blackstone_bricks")
                b.clear(x, 0, z, x, 16, z)

    # =========================================================================
    # 5. CRUCIFORM EAST & WEST ROYAL WINGS (x = +-14..+-23, z = -17..-4)
    # =========================================================================
    for side in (-1, 1):
        wx0, wx1 = (-23, -14) if side < 0 else (14, 23)
        for x in range(wx0, wx1 + 1):
            for z in range(-17, -3):
                b.set(x, -1, z, "polished_deepslate" if (x + z) % 2 == 0 else "deepslate_bricks")
                b.clear(x, 0, z, x, 16, z)
                outer = (x == (wx0 if side < 0 else wx1)) or z in (-17, -4)
                if outer:
                    wing_breach = (side > 0 and z <= -12)
                    wh = 10 if not wing_breach else rng.randint(5, 8)
                    is_win = (x == (wx0 if side < 0 else wx1) and z in (-13, -11, -9, -8)) or (z in (-17, -4) and abs(x) in (17, 19, 20))
                    for y in range(0, wh):
                        if is_win and 2 <= y <= 7:
                            if rng.random() < 0.68:
                                b.set(x, y, z, "orange_stained_glass_pane")
                        elif y in (0, 5, wh - 1):
                            b.set(x, y, z, bs_trim())
                        else:
                            b.set(x, y, z, ds_brick())
        # Pitched dark deepslate-tile gable roof over each cruciform wing (y = 10..15)
        for step in range(7):
            z_lo, z_hi = -17 + step, -4 - step
            if z_lo > z_hi:
                break
            ry = 10 + step
            for x in range(wx0, wx1 + 1):
                if side > 0 and x >= 19 and step >= 3:
                    continue  # weathered roof breach on east wing!
                b.stairs(x, ry, z_lo, "deepslate_tile_stairs", "south", "bottom")
                b.stairs(x, ry, z_hi, "deepslate_tile_stairs", "north", "bottom")
                # Fill gable end wall at outer x
                end_x = wx0 if side < 0 else wx1
                if x == end_x:
                    for gz in range(z_lo + 1, z_hi):
                        b.set(end_x, ry, gz, ds_brick())

    # West Wing Interior: Imperial War Council Hall (shattered map table, collapsed bookshelves, lore:castle_letter!)
    b.fill(-20, 0, -12, -16, 0, -9, "dark_oak_slab[type=top]")
    b.set(-18, 1, -11, "lantern[hanging=false]")
    for z in (-16, -15, -14, -6, -5):
        for y in range(0, 4):
            if rng.random() < 0.8:
                b.set(-22, y, z, chiseled_shelf("east", rng) if y % 2 == 0 else "bookshelf")
    b.set(-21, 0, -10, "lectern[facing=east]")

    # East Wing Interior: Imperial Reliquary & Chapel (shattered altar niche, pillars, lore:castle_parchment!)
    for z in (-15, -6):
        for y in range(0, 6):
            b.set(17, y, z, bs_trim())
    b.fill(21, 0, -12, 21, 0, -9, "polished_blackstone_bricks")
    b.set(22, 1, -11, "gilded_blackstone"); b.set(22, 1, -10, "gilded_blackstone")
    b.set(21, 1, -12, "soul_lantern[hanging=false]")

    # =========================================================================
    # 6. INNER NAVE COLONNADE & BREACHED DEEPSLATE-TILE GOTHIC ROTUNDA (ZERO COPPER!)
    # =========================================================================
    for cz in (-20, -14, -8, -2):
        for cx in (-6, 6):
            ph = 15 if not (cx > 0 and cz <= -14) else rng.randint(8, 12)
            for y in range(0, ph):
                b.set(cx, y, cz, "chiseled_polished_blackstone" if y in (0, 7, 14) else bs_trim())
            if ph >= 14:
                # Gothic ribbed ceiling arch linking columns!
                for ax in range(-5, 6):
                    ay = 16 + int(round((1.0 - (ax / 6.0) ** 2) * 3))
                    if not (ax > 2 and cz <= -14):
                        b.set(ax, ay, cz, ds_tile())

    # Grand Ribbed Gothic Rotunda & Pitched Nave Roof in DEEPSLATE TILES + BLACKSTONE (ZERO COPPER!)
    for x in range(px0, px1 + 1):
        for z in range(pz0, pz1 + 1):
            dist_rot = math.hypot(x, z + 10)
            # Dramatic roof collapse breach on NE quadrant letting sky light hit the Emperor's Throne!
            if math.hypot(x - 5, z + 14) < 6.8:
                continue
            if dist_rot <= 10.5:
                # Pointed Gothic lantern dome profile in deepslate tiles with blackstone ribs!
                dome_y = 16 + int(round(((1.0 - dist_rot / 10.8) ** 0.72) * 10.5))
                is_rib = (abs(x) <= 1 or abs(z + 10) <= 1 or abs(abs(x) - abs(z + 10)) <= 1)
                b.set(x, dome_y, z, bs_trim() if is_rib else ds_tile())
                if dist_rot > 8.6:
                    for yy in range(16, dome_y):
                        b.set(x, yy, z, ds_brick())
            elif abs(x) >= 6 or z >= -1:
                if rng.random() < 0.85:
                    b.set(x, 16, z, bs_trim() if (abs(x) == 13 or z in (pz0, pz1)) else "deepslate_tile_slab[type=bottom]")

    # =========================================================================
    # 7. THE EMPEROR'S THRONE DAIS & CROWN CHEST (z = -24..-17)
    # =========================================================================
    for x in range(-4, 5):
        for z in range(-24, -16):
            b.set(x, 0, z, "polished_blackstone_bricks")
    for x in range(-3, 4):
        for z in range(-24, -18):
            b.set(x, 1, z, "gilded_blackstone" if (abs(x) == 3 or z == -18) else "polished_blackstone")
    for x in range(-4, 5):
        b.stairs(x, 0, -16, "polished_blackstone_brick_stairs", "north", "bottom")
    for x in range(-3, 4):
        b.stairs(x, 1, -18, "polished_blackstone_brick_stairs", "north", "bottom")
    for z in range(-23, -15):
        b.set(0, 0, z, "redstone_block")
    for z in range(-16, 4):
        if rng.random() < 0.85:
            b.set(0, 0, z, "red_carpet")
    # The Imperial Throne (blackstone + gilded blackstone + dark oak, ZERO copper!)
    b.stairs(0, 2, -20, "polished_blackstone_brick_stairs", "north", "bottom")
    b.set(-1, 2, -20, "chiseled_polished_blackstone"); b.set(1, 2, -20, "chiseled_polished_blackstone")
    b.fill(-1, 2, -21, 1, 5, -21, "polished_blackstone_bricks")
    b.set(0, 4, -21, "gilded_blackstone"); b.set(0, 6, -21, "polished_blackstone_wall")
    b.set(-3, 2, -21, "soul_lantern[hanging=false]"); b.set(3, 2, -21, "soul_lantern[hanging=false]")

    # 300-Year Ruin Weathering: fallen deepslate rubble, vines on exterior walls, moss & cobwebs!
    for _ in range(75):
        rx = rng.randint(-21, 21)
        rz = rng.randint(-20, 22)
        if not in_palace_footprint(rx, rz):
            continue
        if abs(rx) <= 2 and rz <= 24:
            continue  # keep central processional avenue walkable
        if abs(rx) <= 4 and -24 <= rz <= -16:
            continue  # keep throne dais clear
        if (rx, 0, rz) not in b.blocks:
            b.set(rx, 0, rz, rng.choice(["cobbled_deepslate_slab[type=bottom]", "deepslate_brick_slab[type=bottom]", "mossy_cobblestone", "moss_carpet", "cobbled_deepslate"]))

    # Drape hanging vines down weathered outer walls & gatehouse
    for _ in range(38):
        vx = rng.choice([-20, 20, -14, 14, -24, 24])
        vz = rng.randint(-20, 24)
        vy = rng.randint(4, 12)
        face = "east" if vx < 0 else "west"
        if (vx, vy, vz) not in b.blocks and (vx + (1 if vx < 0 else -1), vy, vz) in b.blocks:
            for dy in range(rng.randint(2, 5)):
                if vy - dy >= 1 and (vx, vy - dy, vz) not in b.blocks:
                    b.set(vx, vy - dy, vz, f"vine[{face}=true]")

    # Chests: Crown behind throne + West War Council + East Reliquary + Courtyard Gatehouse!
    chests = [
        {"pos": [0, 2, -23], "facing": "south", "loot": "castle", "extras": ["artifact:emperor_crown", "lore:castle_throne"]},
        {"pos": [-21, 0, -12], "facing": "east", "loot": "castle", "extras": ["lore:castle_letter"]},
        {"pos": [21, 1, -10], "facing": "west", "loot": "castle", "extras": ["lore:castle_parchment"]},
        {"pos": [-11, 0, 18], "facing": "east", "loot": "castle", "extras": []},
    ]
    for c in chests:
        b.set(c["pos"][0], c["pos"][1], c["pos"][2], f"chest[facing={c['facing']}]")

    markers = [
        {"pos": [0, 0, 19], "kind": "guard:amethystmod:geode_colossus"},
        {"pos": [-4, 0, -6], "kind": "guard:amethystmod:shard_walker"},
        {"pos": [4, 0, -10], "kind": "guard:amethystmod:shard_walker"},
        {"pos": [-12, 0, 11], "kind": "guard:amethystmod:amethyst_stalker"},
        {"pos": [12, 0, 11], "kind": "guard:amethystmod:amethyst_stalker"},
    ]

    b.finalize_connections()

    # Assert strictly ZERO copper anywhere in the Emperor's Palace!
    copper_found = [st for st in b.blocks.values() if "copper" in st]
    if copper_found:
        raise RuntimeError(f"Emperor's Palace contains banned copper blocks: {set(copper_found)}")

    save_site_gz("emperor_palace.json.gz", b.blocks, chests, markers, blend_mode="level", foundation="minecraft:deepslate_bricks", clear_pad=2)
    return b


def main():
    export_spawn_house()
    b_bunker = export_filan_pit_and_bunker()
    export_filan_surface()
    export_hub_ruins()
    b_palace = export_emperor_palace()

    # Render QA isometric previews into scratch/ so we can visually inspect Palace & Bunker!
    scratch = Path(r"C:\Users\JossttreiT\.gemini\antigravity\brain\20ae91ea-6ba3-4983-909b-8a1c1228b4f4\scratch")
    if scratch.exists():
        sys.path.insert(0, str(scratch))
        from inspect_buildings import render_iso
        pb = {p: base_id(st) for p, st in b_palace.blocks.items()}
        xs = [p[0] for p in pb]; ys = [p[1] for p in pb]; zs = [p[2] for p in pb]
        render_iso(pb, min(xs), max(xs), min(ys), max(ys), min(zs), max(zs), scratch / "qa_emperor_palace_v2_ext.png", "Emperor's Palace (Deepslate Gothic)")
        pb_cut = {p: bid for p, bid in pb.items() if p[1] <= 7}
        render_iso(pb_cut, min(xs), max(xs), min(ys), 7, min(zs), max(zs), scratch / "qa_emperor_palace_v2_cut.png", "Emperor's Palace - Interior Cutaway")
        fb = {p: base_id(st) for p, st in b_bunker.blocks.items()}
        pit = {p: bid for p, bid in fb.items() if -16 <= p[1] <= 2 and -17 <= p[0] <= 17 and -17 <= p[2] <= 17}
        render_iso(pit, -17, 17, -16, 2, -17, 17, scratch / "qa_filan_pit_v2.png", "Filan Pit + Breached Blast Door")
        f2 = {p: bid for p, bid in fb.items() if -47 <= p[1] <= -42 and -6 <= p[0] <= 53 and -29 <= p[2] <= 27}
        render_iso(f2, -6, 53, -47, -42, -29, 27, scratch / "qa_filan_bunker_f2_v2.png", "Filan Bunker Floor 2 - All 4 Wings")


if __name__ == "__main__":
    main()
