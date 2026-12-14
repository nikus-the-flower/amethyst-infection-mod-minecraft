"""Build 3D showcase of the current starting house + 4 redesigned spawn house concepts.

Outputs:
  tools/concepts/spawn_house/houses/*.json   (full 1.21.1 BlockState blueprints + markers)
  tools/concepts/spawn_house/index.html      (standalone offline WebGL 2 viewer)

Usage:
  python tools/concepts/spawn_house/build_houses.py
"""
from __future__ import annotations

import json
import random
import sys
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
RUINS_DIR = HERE.parent / "ruins"
HOUSES_DIR = HERE / "houses"
sys.path.insert(0, str(RUINS_DIR))

from extract import base_id, block_kind, build_mesh_payload, state_props


# ---------------------------------------------------------------------------
# Lightweight 1.21.1 Blueprint builder with auto-connecting fences/walls/panes
# ---------------------------------------------------------------------------

class HouseBuilder:
    def __init__(self, seed: int = 42):
        self.blocks: dict[tuple[int, int, int], str] = {}
        self.rng = random.Random(seed)
        self.labels: list[dict] = []  # {"name": str, "pos": [x,y,z], "kind": "spawn"|"note"|"room"}
        self.spawn: tuple[int, int, int] = (0, 0, 0)
        self.note_pos: tuple[int, int, int] = (0, 0, 0)
        self.beds_count: int = 0

    def set(self, x: int, y: int, z: int, state: str):
        if state == "minecraft:air":
            self.blocks.pop((x, y, z), None)
        else:
            if ":" not in state.split("[", 1)[0]:
                state = "minecraft:" + state
            self.blocks[(x, y, z)] = state

    def get(self, x: int, y: int, z: int) -> str | None:
        return self.blocks.get((x, y, z))

    def clear(self, x0: int, y0: int, z0: int, x1: int, y1: int, z1: int):
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                for z in range(min(z0, z1), max(z0, z1) + 1):
                    self.blocks.pop((x, y, z), None)

    def fill(self, x0: int, y0: int, z0: int, x1: int, y1: int, z1: int, state: str):
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                for z in range(min(z0, z1), max(z0, z1) + 1):
                    self.set(x, y, z, state)

    def fill_mix(self, x0: int, y0: int, z0: int, x1: int, y1: int, z1: int, choices: list[tuple[str, float]]):
        items = [c[0] for c in choices]
        weights = [c[1] for c in choices]
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                for z in range(min(z0, z1), max(z0, z1) + 1):
                    self.set(x, y, z, self.rng.choices(items, weights=weights, k=1)[0])

    def stairs(self, x: int, y: int, z: int, mat: str, facing: str, half: str = "bottom"):
        self.set(x, y, z, f"{mat}[facing={facing},half={half}]")

    def slab(self, x: int, y: int, z: int, mat: str, stype: str = "bottom"):
        self.set(x, y, z, f"{mat}[type={stype}]")

    def door(self, x: int, y: int, z: int, mat: str, facing: str):
        self.set(x, y, z, f"{mat}[facing={facing},half=lower]")
        self.set(x, y + 1, z, f"{mat}[facing={facing},half=upper]")

    def trapdoor(self, x: int, y: int, z: int, mat: str, facing: str = "north", half: str = "bottom", open_flag: bool = False):
        self.set(x, y, z, f"{mat}[facing={facing},half={half},open={'true' if open_flag else 'false'}]")

    def bed(self, hx: int, y: int, hz: int, head_facing: str, color: str = "red"):
        """Place 2-block bed; head_facing = direction head points toward (foot is opposite)."""
        d = {"north": (0, -1), "south": (0, 1), "east": (1, 0), "west": (-1, 0)}[head_facing]
        fx, fz = hx - d[0], hz - d[1]
        self.set(hx, y, hz, f"{color}_bed[facing={head_facing},part=head]")
        self.set(fx, y, fz, f"{color}_bed[facing={head_facing},part=foot]")
        self.beds_count += 1

    def lantern(self, x: int, y: int, z: int, hanging: bool = False):
        self.set(x, y, z, f"lantern[hanging={'true' if hanging else 'false'}]")

    def label(self, name: str, x: float, y: float, z: float, kind: str = "room"):
        self.labels.append({"name": name, "pos": [x, y, z], "kind": kind})

    def lawn(self, x0: int, z0: int, x1: int, z1: int, y: int = -1, border_fade: bool = True):
        """Natural grass pad under the house (kind=1 so 'Земля и деревья' hides it cleanly)."""
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                if border_fade:
                    edge = min(x - x0, x1 - x, z - z0, z1 - z)
                    if edge == 0 and self.rng.random() < 0.35:
                        continue
                self.set(x, y, z, "grass_block")

    def small_tree(self, tx: int, ty: int, tz: int, kind: str = "spruce"):
        if kind == "spruce":
            h = 6
            for dy in range(h):
                self.set(tx, ty + dy, tz, "spruce_log")
            for dy, rad in ((2, 2), (3, 1), (4, 2), (5, 1), (6, 0)):
                for dx in range(-rad, rad + 1):
                    for dz in range(-rad, rad + 1):
                        if abs(dx) == rad and abs(dz) == rad and rad > 0:
                            continue
                        if dx == 0 and dz == 0 and dy < h:
                            continue
                        self.set(tx + dx, ty + dy, tz + dz, "spruce_leaves[persistent=true]")
            self.set(tx, ty + 6, tz, "spruce_leaves[persistent=true]")
        else:
            for dy in range(4):
                self.set(tx, ty + dy, tz, "oak_log")
            for dy in (3, 4):
                for dx in range(-2, 3):
                    for dz in range(-2, 3):
                        if abs(dx) == 2 and abs(dz) == 2 and self.rng.random() < 0.6:
                            continue
                        if dx == 0 and dz == 0 and dy == 3:
                            continue
                        self.set(tx + dx, ty + dy, tz + dz, "oak_leaves[persistent=true]")
            for dx in range(-1, 2):
                for dz in range(-1, 2):
                    if abs(dx) + abs(dz) <= 1:
                        self.set(tx + dx, ty + 5, tz + dz, "oak_leaves[persistent=true]")

    def finalize_connections(self):
        """Auto-connect fences, walls, glass panes, and iron bars to solid/matching neighbors."""
        def is_connectable_solid(st: str | None) -> bool:
            if not st:
                return False
            b = base_id(st)
            if any(k in b for k in ("lantern", "torch", "carpet", "pressure_plate", "flower", "pot", "potato", "wheat", "cobweb", "chain", "sign", "ladder", "button", "lever", "campfire", "chest", "bed", "lectern", "slab", "stairs", "door", "trapdoor")):
                return False
            return True

        updated = {}
        dirs = (("north", 0, -1), ("south", 0, 1), ("west", -1, 0), ("east", 1, 0))
        for (x, y, z), st in self.blocks.items():
            bid = base_id(st)
            s = bid.replace("minecraft:", "")
            if ("_fence" in s and "_gate" not in s) or "_pane" in s or s == "iron_bars":
                props = []
                for dn, dx, dz in dirs:
                    nb = self.blocks.get((x + dx, y, z + dz))
                    if is_connectable_solid(nb):
                        props.append(f"{dn}=true")
                if props:
                    updated[(x, y, z)] = f"{bid}[{','.join(props)}]"
            elif "_wall" in s and not any(k in s for k in ("sign", "torch", "banner", "head", "skull")):
                props = ["up=true"]
                for dn, dx, dz in dirs:
                    nb = self.blocks.get((x + dx, y, z + dz))
                    if is_connectable_solid(nb):
                        props.append(f"{dn}=low")
                updated[(x, y, z)] = f"{bid}[{','.join(props)}]"
        self.blocks.update(updated)


# ===========================================================================
# 0. CURRENT HOUSE IN MOD (exact 1:1 recreation of SiteDesigns.house())
# ===========================================================================

def build_current() -> tuple[HouseBuilder, dict]:
    b = HouseBuilder(seed=100)
    b.lawn(-10, -8, 10, 10, y=-1, border_fade=True)

    # Exact SiteDesigns.house() geometry
    b.fill(-7, -1, -5, 7, -1, 5, "cobblestone")
    b.fill(-6, -1, -4, 6, -1, 4, "spruce_planks")
    for x in range(-7, 8):
        for z in range(-5, 6):
            if not (abs(x) == 7 or abs(z) == 5):
                continue
            for y in range(0, 5):
                corner = abs(x) == 7 and abs(z) == 5
                post = corner or (abs(z) == 5 and x % 4 == 1) or (abs(x) == 7 and z == 0)
                if post:
                    s = "spruce_log"
                elif y <= 1:
                    s = "mossy_cobblestone" if b.rng.randint(0, 4) == 0 else "cobblestone"
                elif y == 4:
                    s = "stripped_spruce_log"
                else:
                    s = "oak_planks"
                b.set(x, y, z, s)

    for wx, wz in [(-5, 5), (-1, 5), (5, 5), (-5, -5), (3, -5), (5, -5), (-7, -2), (7, -3), (7, 3)]:
        for y in (2, 3):
            b.set(wx, y, wz, "glass_pane")

    b.door(-3, 0, 5, "spruce_door", "north")
    b.fill(1, 0, -4, 1, 4, 4, "oak_planks")
    b.fill(1, 0, 0, 1, 4, 0, "spruce_log")
    b.door(1, 0, -2, "spruce_door", "east")
    b.door(1, 0, 2, "spruce_door", "east")
    b.fill(2, 0, 0, 6, 4, 0, "oak_planks")

    # Ceiling & gable roof
    b.fill(-6, 5, -4, 6, 5, 4, "spruce_planks")
    for k in range(0, 7):
        y = 5 + k
        zn, zs = -6 + k, 6 - k
        for x in range(-8, 9):
            if zn < zs:
                b.stairs(x, y, zn, "spruce_stairs", "south", "bottom")
                b.stairs(x, y, zs, "spruce_stairs", "north", "bottom")
            else:
                b.slab(x, y, zn, "spruce_slab", "bottom")
        for z in range(zn + 1, zs):
            b.set(-7, y, z, "oak_planks")
            b.set(7, y, z, "oak_planks")
    b.set(-7, 7, 0, "glass_pane")
    b.set(7, 7, 0, "glass_pane")

    # Chimney
    b.fill(-6, 0, -4, -6, 12, -4, "cobblestone")
    b.set(-6, 0, -3, "campfire")
    b.set(-6, 12, -4, "campfire")

    # Main room
    b.set(-6, 0, -1, "furnace")
    b.set(-6, 0, 0, "smoker")
    b.set(-6, 0, 1, "crafting_table")
    b.set(-6, 0, 2, "barrel")
    b.set(-6, 0, 3, "chest")
    b.set(-6, 0, 4, "composter")
    b.set(-3, 0, -1, "oak_fence"); b.set(-3, 1, -1, "oak_pressure_plate")
    b.set(-2, 0, -1, "oak_fence"); b.set(-2, 1, -1, "oak_pressure_plate")
    b.stairs(-4, 0, -1, "oak_stairs", "west")
    b.stairs(-1, 0, -1, "oak_stairs", "east")
    b.stairs(-3, 0, -3, "oak_stairs", "north")
    b.set(-1, 0, -4, "lectern")
    b.set(-4, 0, -4, "barrel")
    b.set(-5, 0, -4, "flower_pot")
    b.fill(-5, -1, 1, -2, -1, 3, "brown_wool")
    b.lantern(-3, 4, 0, True)
    b.lantern(-3, 4, 3, True)

    # Bedroom (4 beds)
    for x in (2, 3, 5, 6):
        b.bed(x, 0, -4, "north", "red" if x < 4 else "blue")
    b.set(4, 0, -4, "chest")
    b.lantern(4, 4, -2, True)
    b.set(6, 0, -1, "bookshelf")

    # Storeroom
    b.set(6, 0, 4, "hay_block"); b.set(6, 1, 4, "hay_block")
    b.set(5, 0, 4, "barrel"); b.set(6, 0, 3, "barrel")
    b.set(2, 0, 4, "chest")
    b.lantern(4, 4, 2, True)
    b.set(2, 0, 1, "smithing_table")

    # Outside
    for z in range(6, 9):
        b.set(-3, -1, z, "dirt_path"); b.set(-4, -1, z, "dirt_path")
    for x in range(1, 7):
        b.set(x, 0, 7, "oak_fence")
    b.fill(2, -1, 6, 5, -1, 6, "farmland")
    b.set(-6, 0, 7, "oak_fence"); b.lantern(-6, 1, 7, False)

    b.spawn = (-3, 0, 1)
    b.note_pos = (-1, 0, -4)
    b.label("Спавн игрока", -3, 2.2, 1, "spawn")
    b.label("Кафедра (Записка)", -1, 2.0, -4, "note")
    b.label("Спальня (4 кровати)", 4, 2.2, -3, "room")
    b.label("Кладовка + кузница", 4, 2.2, 3, "room")

    meta = {
        "id": "house_0_current",
        "key": "0",
        "short": "0 · Текущий дом (как сейчас)",
        "name": "Текущий стартовый дом из мода (SiteDesigns.java)",
        "tag": "Базовая точка сравнения",
        "desc": "Точная 1-в-1 копия дома, который сейчас генерируется при создании нового мира. Очень удобная и быстрая постройка, но простая прямоугольная «коробка» без объёма и связи со стилем Мисарии.",
        "pros": [
            "Компактный (17×13), мгновенно строится при старте мира",
            "Уже есть 4 кровати для коопа, кухня, кузница и кафедра прямо на виду",
            "Не требует переделки, если хочется оставить спавн максимально простым"
        ],
        "presets": [
            {"label": "Снаружи", "top": 99, "bot": 0},
            {"label": "1-й этаж (интерьер)", "top": 4, "bot": 0},
        ],
    }
    return b, meta


# ===========================================================================
# 1. VARIANT 1: UPGRADED TIMBER-FRAMED COTTAGE (classic evolution, rich depth)
# ===========================================================================

def build_variant_1() -> tuple[HouseBuilder, dict]:
    b = HouseBuilder(seed=101)
    b.lawn(-12, -10, 12, 12, y=-1, border_fade=True)

    # Raised stone-brick foundation + warm spruce interior floor
    b.fill_mix(-8, -1, -6, 8, -1, 6, [("stone_bricks", 5), ("mossy_stone_bricks", 2), ("cobblestone", 2)])
    b.fill(-7, -1, -5, 7, -1, 5, "spruce_planks")
    # Cozy woven carpet in living area
    b.fill(-5, -1, 0, -2, -1, 3, "red_wool")
    b.fill(-4, -1, 1, -3, -1, 2, "brown_wool")

    # Outer recessed walls (x = -7..7, z = -5..5) with proud timber frame on +/-8 and +/-6!
    for x in range(-7, 8):
        for z in range(-5, 6):
            if not (abs(x) == 7 or abs(z) == 5):
                continue
            for y in range(0, 5):
                if y == 0:
                    s = b.rng.choice(["stone_bricks", "stone_bricks", "mossy_stone_bricks", "tuff_bricks"])
                elif y == 1:
                    s = "polished_andesite" if (x + z) % 2 == 0 else "stone_bricks"
                elif y == 4:
                    s = "stripped_spruce_log"
                else:
                    # Warm timber/plaster upper wall
                    s = "stripped_oak_wood" if (abs(x) in (3, 7) or abs(z) == 5 and x in (-3, 0, 3)) else "oak_planks"
                b.set(x, y, z, s)

    # Proud exterior timber columns (depth!) at corners & bays
    posts_xz = [(-8, -6), (-8, 0), (-8, 6), (8, -6), (8, 0), (8, 6), (-3, -6), (2, -6), (2, 6), (-6, 6)]
    for px, pz in posts_xz:
        b.set(px, 0, pz, "stone_bricks")
        for y in range(1, 5):
            b.set(px, y, pz, "dark_oak_log")
        # Bracket under roof eave
        if pz == -6:
            b.stairs(px, 4, pz - 1, "spruce_stairs", "south", "top")
        elif pz == 6:
            b.stairs(px, 4, pz + 1, "spruce_stairs", "north", "top")

    # Horizontal stone plinth & top timber beam along outer perimeter for crisp 3D depth
    for x in range(-7, 8):
        for pz in (-6, 6):
            if (x, pz) not in posts_xz:
                b.stairs(x, 0, pz, "stone_brick_stairs", "south" if pz == -6 else "north", "bottom")
                b.slab(x, 4, pz, "spruce_slab", "top")
    for z in range(-5, 6):
        for px in (-8, 8):
            if (px, z) not in posts_xz:
                b.stairs(px, 0, z, "stone_brick_stairs", "east" if px == -8 else "west", "bottom")

    # Windows with shutters (trapdoors) & flower boxes
    win_s = [(-5, 5), (0, 5), (5, 5)]
    win_n = [(-5, -5), (0, -5), (4, -5), (5, -5)]
    win_w = [(-7, -2), (-7, 2)]
    win_e = [(7, -3), (7, -2), (7, 2), (7, 3)]
    for wx, wz in win_s + win_n + win_w + win_e:
        b.set(wx, 2, wz, "glass_pane")
        b.set(wx, 3, wz, "glass_pane")
    # Shutters & sills on south/north windows
    for wx, wz in [(-5, 5), (5, 5)]:
        b.trapdoor(wx - 1, 2, wz + 1, "spruce_trapdoor", "south", "bottom", True)
        b.trapdoor(wx + 1, 2, wz + 1, "spruce_trapdoor", "south", "bottom", True)
        b.set(wx, 1, wz + 1, "grass_block")
        b.trapdoor(wx, 1, wz + 2, "spruce_trapdoor", "south", "bottom", True)

    # Covered welcoming front porch (south, x=-5..-1, z=6..8)
    b.fill(-5, -1, 6, -1, -1, 8, "cobblestone")
    b.fill(-4, -1, 6, -2, -1, 8, "stone_bricks")
    b.clear(-5, 0, 6, -1, 4, 8)
    b.set(-5, 0, 8, "stone_brick_wall"); b.fill(-5, 1, 8, -5, 3, 8, "spruce_fence")
    b.set(-1, 0, 8, "stone_brick_wall"); b.fill(-1, 1, 8, -1, 3, 8, "spruce_fence")
    b.set(-5, 0, 6, "dark_oak_log"); b.set(-1, 0, 6, "dark_oak_log")
    b.fill(-5, 1, 6, -5, 3, 6, "dark_oak_log"); b.fill(-1, 1, 6, -1, 3, 6, "dark_oak_log")
    # Porch pitched canopy roof
    for z_off, y_off in ((6, 5), (7, 4), (8, 4)):
        for x in range(-6, 1):
            b.stairs(x, y_off, z_off, "deepslate_tile_stairs" if x in (-6, 0) else "spruce_stairs", "north", "bottom")
    b.slab(-4, 4, 6, "spruce_slab", "top"); b.slab(-3, 4, 6, "spruce_slab", "top"); b.slab(-2, 4, 6, "spruce_slab", "top")
    b.lantern(-3, 3, 7, True)
    b.set(-4, 0, 7, "barrel")
    b.stairs(-2, 0, 7, "spruce_stairs", "east", "bottom")  # porch bench!
    b.door(-3, 0, 5, "spruce_door", "north")
    b.set(-3, 2, 5, "oak_planks")

    # Inner partition walls (living west, bedroom NE, workshop/storage SE)
    b.fill(1, 0, -4, 1, 4, 4, "oak_planks")
    b.fill(1, 0, 0, 1, 4, 0, "dark_oak_log")
    b.fill(1, 0, -4, 1, 4, -4, "dark_oak_log")
    b.fill(1, 0, 4, 1, 4, 4, "dark_oak_log")
    b.door(1, 0, -2, "spruce_door", "east")
    b.door(1, 0, 2, "spruce_door", "east")
    b.fill(2, 0, 0, 6, 4, 0, "oak_planks")
    # Exposed ceiling beams on y=4
    for x in (-3, 4):
        b.fill(x, 4, -4, x, 4, 4, "stripped_spruce_log")

    # Ceiling & rich gable roof with deepslate tile trim + spruce center + dormer!
    b.fill(-6, 5, -4, 6, 5, 4, "spruce_planks")
    for k in range(0, 7):
        y = 5 + k
        zn, zs = -6 + k, 6 - k
        for x in range(-9, 10):
            is_trim = (abs(x) >= 8)
            st_mat = "deepslate_tile_stairs" if is_trim else "spruce_stairs"
            sl_mat = "deepslate_tile_slab" if is_trim else "spruce_slab"
            if zn < zs:
                b.stairs(x, y, zn, st_mat, "south", "bottom")
                b.stairs(x, y, zs, st_mat, "north", "bottom")
                # Under-eave upside-down trim on gable edges
                if abs(x) == 9 and k < 6:
                    b.stairs(x, y - 1, zn, "deepslate_tile_stairs", "north", "top")
                    b.stairs(x, y - 1, zs, "deepslate_tile_stairs", "south", "top")
            else:
                b.slab(x, y, zn, sl_mat, "bottom")
        # Gable end walls (timber framed!)
        for z in range(zn + 1, zs):
            mat = "stripped_spruce_log" if z == 0 else "oak_planks"
            b.set(-7, y, z, mat)
            b.set(7, y, z, mat)

    # Gable attic windows + copper lightning rod (lore nod to anti-amethyst folk charm!)
    b.set(-7, 7, 0, "glass_pane"); b.set(-7, 8, 0, "glass_pane")
    b.set(7, 7, 0, "glass_pane"); b.set(7, 8, 0, "glass_pane")
    b.set(0, 12, 0, "lightning_rod")

    # South dormer window (x=2..5, adds strong silhouette!)
    for dx in range(2, 6):
        b.fill(dx, 6, 3, dx, 8, 5, "air")
    b.fill(2, 6, 5, 2, 8, 5, "dark_oak_log")
    b.fill(5, 6, 5, 5, 8, 5, "dark_oak_log")
    b.set(3, 6, 5, "oak_planks"); b.set(4, 6, 5, "oak_planks")
    b.set(3, 7, 5, "glass_pane"); b.set(4, 7, 5, "glass_pane")
    for z in range(2, 7):
        b.stairs(1, 8, z, "deepslate_tile_stairs", "east", "bottom")
        b.stairs(6, 8, z, "deepslate_tile_stairs", "west", "bottom")
        b.stairs(2, 9, z, "deepslate_tile_stairs", "east", "bottom")
        b.stairs(5, 9, z, "deepslate_tile_stairs", "west", "bottom")
        b.slab(3, 9, z, "deepslate_tile_slab", "top")
        b.slab(4, 9, z, "deepslate_tile_slab", "top")

    # Proper stone-brick fireplace & stepped chimney (west-north)
    b.fill(-7, 0, -4, -6, 2, -4, "cobblestone")
    b.fill(-7, 3, -4, -7, 12, -4, "stone_bricks")
    b.set(-7, 13, -4, "cobblestone_wall")
    b.set(-7, 12, -4, "campfire")
    b.set(-6, 0, -4, "campfire")
    b.stairs(-6, 2, -4, "stone_brick_stairs", "west", "top")
    b.set(-6, 0, -3, "iron_bars")

    # Interior: kitchen & main hall (west)
    b.set(-6, 0, -1, "furnace")
    b.set(-6, 0, 0, "smoker")
    b.set(-6, 0, 1, "crafting_table")
    b.set(-6, 0, 2, "barrel")
    b.set(-6, 0, 3, "chest")
    b.set(-6, 0, 4, "barrel")
    b.set(-6, 1, 2, "flower_pot")
    # Dining table
    b.set(-3, 0, -1, "spruce_fence"); b.set(-3, 1, -1, "spruce_pressure_plate")
    b.set(-2, 0, -1, "spruce_fence"); b.set(-2, 1, -1, "spruce_pressure_plate")
    b.stairs(-4, 0, -1, "spruce_stairs", "west")
    b.stairs(-1, 0, -1, "spruce_stairs", "east")
    # Lectern spotlight!
    b.set(-1, 0, -4, "lectern")
    b.set(-2, 0, -4, "bookshelf"); b.set(-3, 0, -4, "bookshelf")
    b.set(-2, 1, -4, "bookshelf")
    b.lantern(-1, 3, -3, True)
    b.lantern(-3, 3, 2, True)

    # Bedroom (NE): 4 cozy beds + nightstands + shelves
    for x, col in ((2, "red"), (3, "red"), (5, "blue"), (6, "blue")):
        b.bed(x, 0, -4, "north", col)
    b.set(4, 0, -4, "chest")
    b.set(4, 1, -4, "lantern")
    b.set(6, 0, -1, "bookshelf"); b.set(5, 0, -1, "barrel")
    b.lantern(4, 3, -2, True)

    # Storeroom & craft nook (SE)
    b.set(2, 0, 1, "smithing_table")
    b.set(2, 0, 4, "chest"); b.set(3, 0, 4, "chest")
    b.set(5, 0, 4, "barrel"); b.set(6, 0, 4, "hay_block"); b.set(6, 1, 4, "hay_block")
    b.set(6, 0, 3, "barrel"); b.set(6, 0, 1, "cartography_table")
    b.lantern(4, 3, 2, True)

    # Front yard: winding path, fenced potato garden, lantern post & spruce tree
    for z in range(9, 13):
        b.set(-3, -1, z, "dirt_path"); b.set(-4, -1, z, "dirt_path")
        if z % 2 == 0:
            b.set(-2, -1, z, "cobblestone")
    for x in range(1, 8):
        b.set(x, 0, 9, "spruce_fence")
    for z in range(7, 10):
        b.set(7, 0, z, "spruce_fence")
    b.fill(2, -1, 7, 6, -1, 8, "farmland")
    b.set(4, -1, 7, "water")
    b.set(1, 0, 9, "spruce_log"); b.lantern(1, 1, 9, False)
    b.set(-6, 0, 9, "spruce_fence"); b.set(-6, 1, 9, "spruce_fence"); b.lantern(-6, 2, 9, False)
    b.small_tree(-11, 0, -7, "spruce")
    b.small_tree(10, 0, -8, "oak")

    b.spawn = (-3, 0, 1)
    b.note_pos = (-1, 0, -4)
    b.label("Спавн игрока", -3, 2.2, 1, "spawn")
    b.label("Кафедра (Записка)", -1, 2.0, -4, "note")
    b.label("Крытое крыльцо", -3, 3.0, 7.5, "room")
    b.label("Спальня (4 кровати)", 4, 2.2, -3, "room")
    b.label("Мастерская и склад", 4, 2.2, 3, "room")

    meta = {
        "id": "house_1_upgraded",
        "key": "1",
        "short": "1 · Улучшенный коттедж",
        "name": "Вариант 1: Улучшенный коттедж (апгрейд текущего)",
        "tag": "Эволюция текущего дома",
        "desc": "Та же понятная планировка (гостиная, спальня на 4 кровати, мастерская), но с настоящей глубиной стен: вынесенный каркас из тёмного дуба, каменный цоколь, крытое крыльцо со скамейкой, слуховое окно на сланцево-еловой крыше и медный громоотвод.",
        "pros": [
            "Сразу узнаётся как «родной стартовый дом», но выглядит на уровне построек сервера",
            "Компактный (21×15×22 с двориком), легко садится на любой равнинный/лесной биом",
            "Всё необходимое для старта и коопа на 4 игроков на одном этаже — удобно и без беготни"
        ],
        "presets": [
            {"label": "Снаружи", "top": 99, "bot": 0},
            {"label": "1-й этаж (интерьер)", "top": 4, "bot": 0},
        ],
    }
    return b, meta


# ===========================================================================
# 2. VARIANT 2: CHRONICLER'S TOWER HOUSE (2 floors + watchtower + cellar!)
# ===========================================================================

def build_variant_2() -> tuple[HouseBuilder, dict]:
    b = HouseBuilder(seed=102)
    b.lawn(-11, -11, 11, 11, y=-1, border_fade=True)

    # --- SUBTERRANEAN CELLAR / ARCHIVE STUDY (y = -5..-1, x = -6..4, z = -4..4) ---
    b.fill_mix(-6, -5, -4, 4, -5, 4, [("tuff_bricks", 4), ("polished_tuff", 3), ("deepslate_tiles", 2)])
    b.clear(-5, -4, -3, 3, -2, 3)
    for x in range(-6, 5):
        for z in range(-4, 5):
            if abs(x + 1) == 5 or abs(z) == 4:
                for y in range(-4, -1):
                    b.set(x, y, z, "tuff_bricks" if y != -3 else "polished_tuff")
    # Cellar study decor: bookshelves, cartography desk, copper/redstone anti-amethyst talisman wall!
    b.fill(-5, -4, -3, -5, -2, 1, "bookshelf")
    b.set(-5, -4, 2, "barrel"); b.set(-5, -3, 2, "barrel")
    b.set(-3, -4, -3, "cartography_table")
    b.set(-2, -4, -3, "chest")
    b.set(-1, -4, -3, "lectern")  # research desk
    # Copper & redstone ward inset on east cellar wall (subtle lore hint!)
    b.set(3, -3, -1, "exposed_copper"); b.set(3, -3, 1, "exposed_copper")
    b.set(3, -3, 0, "redstone_lamp"); b.set(4, -3, 0, "redstone_block")
    b.set(3, -4, 0, "chiseled_tuff_bricks")
    b.lantern(-1, -2, 0, True)
    b.lantern(-4, -2, 0, True)

    # --- GROUND FLOOR (y = 0..4): Main hall (x=-6..4, z=-5..4) + Stone Watchtower (x=3..8, z=-6..-1) ---
    b.fill(-6, -1, -5, 4, -1, 4, "spruce_planks")
    # Stairs down into cellar (x=1..2, z=2..3)
    b.clear(0, -4, 3, 2, -1, 3)
    b.stairs(2, -1, 3, "tuff_brick_stairs", "east", "bottom")
    b.stairs(1, -2, 3, "tuff_brick_stairs", "east", "bottom")
    b.stairs(0, -3, 3, "tuff_brick_stairs", "east", "bottom")
    b.stairs(-1, -4, 3, "tuff_brick_stairs", "east", "bottom")
    b.set(0, 0, 2, "spruce_fence"); b.set(1, 0, 2, "spruce_fence"); b.set(2, 0, 2, "spruce_fence")

    # Main 1st floor heavy stone/tuff walls
    for x in range(-6, 5):
        for z in range(-5, 5):
            if not (x in (-6, 4) or z in (-5, 4)):
                continue
            for y in range(0, 5):
                corner = x in (-6, 4) and z in (-5, 4)
                if corner:
                    s = "deepslate_bricks"
                elif y == 0:
                    s = "tuff_bricks"
                elif y == 4:
                    s = "dark_oak_log"
                else:
                    s = b.rng.choice(["stone_bricks", "stone_bricks", "mossy_stone_bricks", "tuff_bricks"])
                b.set(x, y, z, s)

    # Main entrance (south, x=-2, z=4) + stone arch porch
    b.door(-2, 0, 4, "dark_oak_door", "north")
    b.fill(-4, -1, 5, 0, -1, 7, "cobblestone")
    b.fill(-3, -1, 5, -1, -1, 7, "stone_bricks")
    b.set(-4, 0, 6, "stone_brick_wall"); b.fill(-4, 1, 6, -4, 2, 6, "dark_oak_fence")
    b.set(0, 0, 6, "stone_brick_wall"); b.fill(0, 1, 6, 0, 2, 6, "dark_oak_fence")
    for x in range(-4, 1):
        b.stairs(x, 3, 6, "deepslate_tile_stairs", "north", "bottom")
        b.slab(x, 3, 5, "deepslate_tile_slab", "top")
    b.lantern(-2, 2, 5, True)

    # Windows on 1st floor
    for wx, wz in [(-4, 4), (1, 4), (-6, -2), (-6, 1), (-3, -5), (0, -5)]:
        b.set(wx, 1, wz, "deepslate_brick_slab[type=top]")
        b.set(wx, 2, wz, "glass_pane")
        b.set(wx, 3, wz, "glass_pane")

    # 1st floor interior: cozy scholar's hearth, lectern centerpiece, crafting & food
    b.set(-5, 0, -4, "campfire"); b.fill(-6, 0, -4, -6, 12, -4, "deepslate_bricks")
    b.set(-6, 13, -4, "deepslate_brick_wall"); b.set(-6, 12, -4, "campfire")
    b.set(-5, 0, -2, "furnace"); b.set(-5, 0, -1, "smoker")
    b.set(-5, 0, 0, "crafting_table"); b.set(-5, 0, 1, "smithing_table")
    b.set(-5, 0, 2, "chest"); b.set(-5, 0, 3, "barrel")
    b.set(-2, 0, -3, "lectern")  # Note right in front of the player upon spawning!
    b.set(-3, 0, -4, "bookshelf"); b.set(-2, 0, -4, "bookshelf"); b.set(-1, 0, -4, "bookshelf")
    b.set(-3, 1, -4, "bookshelf"); b.set(-1, 1, -4, "bookshelf")
    b.fill(-3, -1, -1, -1, -1, 1, "purple_wool")
    b.set(-2, -1, 0, "gray_wool")
    b.lantern(-2, 4, 0, True)
    b.lantern(1, 4, -2, True)

    # --- 2ND FLOOR (y = 5..9): Half-timbered bedroom overhanging by 1 block! ---
    b.fill(-6, 4, -5, 4, 4, 4, "spruce_planks")
    # Overhanging timber-frame walls (x=-7..4, z=-6..5)
    for x in range(-7, 5):
        for z in range(-6, 6):
            if not (x in (-7, 4) or z in (-6, 5)):
                continue
            for y in range(5, 9):
                frame = (x in (-7, -3, 1, 4) and z in (-6, 5)) or (z in (-6, -1, 5) and x in (-7, 4)) or y in (5, 8)
                s = "dark_oak_log" if frame else "calcite"
                b.set(x, y, z, s)
    b.fill(-6, 5, -5, 3, 5, 4, "air")  # ensure open bedroom interior
    # 2nd floor windows
    for wx, wz in [(-5, 5), (-1, 5), (-5, -6), (-1, -6), (-7, -3), (-7, 2)]:
        b.set(wx, 6, wz, "glass_pane")
        b.set(wx, 7, wz, "glass_pane")
    # 4 cozy beds upstairs
    b.bed(-6, 5, -5, "north", "blue")
    b.bed(-4, 5, -5, "north", "blue")
    b.bed(-6, 5, 4, "south", "red")
    b.bed(-4, 5, 4, "south", "red")
    b.set(-5, 5, -5, "barrel"); b.set(-5, 6, -5, "lantern")
    b.set(-5, 5, 4, "chest")
    b.set(0, 5, -5, "bookshelf"); b.set(1, 5, -5, "chest")
    b.lantern(-2, 8, 0, True)

    # Steep deepslate-tile gable roof over 2nd floor (y = 9..15, ridge along X at z=-0.5)
    for k in range(0, 7):
        y = 9 + k
        zn, zs = -7 + k, 6 - k
        for x in range(-8, 6):
            mat = "polished_deepslate_stairs" if x in (-8, 5) else "deepslate_tile_stairs"
            if zn < zs:
                b.stairs(x, y, zn, mat, "south", "bottom")
                b.stairs(x, y, zs, mat, "north", "bottom")
        for z in range(zn + 1, zs):
            if -7 <= -7:
                b.set(-7, y, z, "dark_oak_log" if z == 0 else "calcite")
                b.set(4, y, z, "dark_oak_log" if z == 0 else "calcite")
    b.fill(-8, 15, -1, 5, 15, 0, "deepslate_tile_slab[type=bottom]")

    # --- OCTAGONAL STONE WATCHTOWER (east wing, center (6, -2), radius 3, y = 0..19) ---
    tcx, tcz = 6, -2
    tower_ring = set()
    tower_floor = set()
    for dx in range(-3, 4):
        for dz in range(-3, 4):
            d2 = dx * dx + dz * dz
            if d2 <= 10:
                tower_floor.add((tcx + dx, tcz + dz))
                if d2 >= 6:
                    tower_ring.add((tcx + dx, tcz + dz))

    # Clear tower interior & build stone walls up to lookout (y=13)
    for x, z in tower_floor:
        b.set(x, -1, z, "tuff_bricks")
        b.clear(x, 0, z, x, 14, z)
    for y in range(0, 14):
        for x, z in tower_ring:
            if y in (11, 12) and (x == tcx or z == tcz):
                # Lookout arched openings!
                if y == 12:
                    b.slab(x, y, z, "stone_brick_slab", "top")
                continue
            is_slit = (x == tcx + 3 and z == tcz) or (x == tcx and z in (tcz - 3, tcz + 3))
            if y in (2, 3, 6, 7) and is_slit:
                b.set(x, y, z, "glass_pane")
            else:
                b.set(x, y, z, b.rng.choice(["stone_bricks", "stone_bricks", "tuff_bricks", "cracked_stone_bricks"]))
    # Tower floors (y=4 for 2nd floor landing, y=10 for lookout deck)
    for x, z in tower_floor - tower_ring:
        b.set(x, 4, z, "spruce_planks")
        b.set(x, 10, z, "spruce_planks")
    # Doorways linking house <-> tower on 1st floor (y=0..1) and 2nd floor (y=5..6)
    b.clear(3, 0, -2, 4, 2, -2)
    b.clear(3, 5, -2, 4, 7, -2)
    # Central pillar & spiral ladder / steps inside tower
    b.fill(tcx, 0, tcz, tcx, 12, tcz, "dark_oak_log")
    for y in range(0, 11):
        b.set(tcx + 1, y, tcz, "ladder")
    b.clear(tcx + 1, 4, tcz, tcx + 1, 4, tcz)
    b.clear(tcx + 1, 10, tcz, tcx + 1, 10, tcz)
    b.lantern(tcx, 13, tcz, True)

    # Conical dark-slate spire + oxidized copper finial & lightning rod (y = 14..19)
    for dy, r2 in ((14, 13), (15, 10), (16, 6), (17, 3), (18, 1)):
        for dx in range(-4, 5):
            for dz in range(-4, 5):
                if dx * dx + dz * dz <= r2:
                    b.set(tcx + dx, dy, tcz + dz, "deepslate_tile_slab[type=bottom]" if dy == 14 and dx * dx + dz * dz > 10 else "deepslate_tiles")
    b.set(tcx, 18, tcz, "oxidized_copper")
    b.set(tcx, 19, tcz, "lightning_rod")

    # Yard details: path, small herb/potato patch, spruce trees
    for z in range(8, 12):
        b.set(-2, -1, z, "dirt_path"); b.set(-1, -1, z, "dirt_path")
    b.fill(3, -1, 5, 7, -1, 7, "farmland")
    for x in range(2, 9):
        b.set(x, 0, 8, "spruce_fence")
    for z in range(5, 9):
        b.set(8, 0, z, "spruce_fence")
    b.set(5, -1, 6, "water")
    b.small_tree(-10, 0, -8, "spruce")
    b.small_tree(-10, 0, 6, "spruce")

    b.spawn = (-2, 0, 1)
    b.note_pos = (-2, 0, -3)
    b.label("Спавн игрока", -2, 2.2, 1, "spawn")
    b.label("Кафедра (Записка)", -2, 2.0, -3, "note")
    b.label("Спальня 2-й эт. (4 кровати)", -3, 7.2, 0, "room")
    b.label("Смотровая башня", 6, 12.2, -2, "room")
    b.label("Погреб-архив", -2, -2.5, 0, "room")

    meta = {
        "id": "house_2_chronicler",
        "key": "2",
        "short": "2 · Сторожка летописца",
        "name": "Вариант 2: Сторожка старого летописца (башня + погреб)",
        "tag": "Сюжетный / атмосферный",
        "desc": "Двухэтажный каменный дом с фахверковым верхним ярусом, круглой смотровой башней из тёмного сланца и подземным погребом-архивом (там на стене старый медно-редстоуновый «оберег»). Сразу объясняет, кто оставил записку с координатами руин.",
        "pros": [
            "Яркий силуэт с башней — дом легко найти издалека, а сверху удобно осматривать биом",
            "Подземный погреб-кабинет создаёт интригу и вводит тему меди/редстоуна с первой минуты",
            "Просторная спальня на 4 кровати наверху и полноценная мастерская внизу"
        ],
        "presets": [
            {"label": "Снаружи", "top": 99, "bot": 0},
            {"label": "2-й этаж (спальня)", "top": 13, "bot": 9},
            {"label": "1-й этаж (зал)", "top": 8, "bot": 4},
            {"label": "Подвал-архив", "top": 3, "bot": 0},
        ],
    }
    return b, meta


# ===========================================================================
# 3. VARIANT 3: PATCHED-UP WEATHERED REFUGE (lived-in ruin feel from minute 1!)
# ===========================================================================

def build_variant_3() -> tuple[HouseBuilder, dict]:
    b = HouseBuilder(seed=103)
    b.lawn(-11, -9, 11, 11, y=-1, border_fade=True)

    # Mossy old stone yard & ruined perimeter low wall
    for x in range(-10, 11):
        for z in range(-8, 10):
            if abs(x) == 10 or z in (-8, 9):
                if abs(x + 2) <= 2 and z == 9:
                    continue  # broken gate gap
                h = b.rng.choice([0, 1, 1, 2])
                for dy in range(h):
                    b.set(x, dy, z, b.rng.choice(["cobblestone_wall", "mossy_cobblestone_wall", "stone_brick_wall"]))
    # Creeping moss & weathered path
    for z in range(6, 11):
        b.set(-2, -1, z, b.rng.choice(["dirt_path", "coarse_dirt", "cobblestone"]))
        b.set(-3, -1, z, b.rng.choice(["dirt_path", "gravel", "mossy_cobblestone"]))

    # Old stone house body (x = -7..7, z = -5..5)
    b.fill_mix(-7, -1, -5, 7, -1, 5, [("stone_bricks", 4), ("cracked_stone_bricks", 3), ("mossy_stone_bricks", 2)])
    b.fill(-6, -1, -4, 6, -1, 4, "spruce_planks")
    # Patched floorboards inside
    for px, pz in [(-4, 2), (-1, 3), (3, -2), (5, 2)]:
        b.set(px, -1, pz, "dark_oak_planks")

    for x in range(-7, 8):
        for z in range(-5, 6):
            if not (abs(x) == 7 or abs(z) == 5):
                continue
            for y in range(0, 5):
                corner = abs(x) == 7 and abs(z) == 5
                if corner:
                    s = b.rng.choice(["stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks"])
                elif x >= 4 and y >= 2 and z == 5:
                    # Patched-up breach on SE wall with makeshift spruce planks!
                    s = "spruce_planks" if (x + y) % 2 == 0 else "oak_planks"
                else:
                    s = b.rng.choice(["stone_bricks", "cracked_stone_bricks", "mossy_stone_bricks", "cobblestone", "tuff_bricks"])
                b.set(x, y, z, s)

    # Half-boarded windows (some panes intact, some boarded with spruce trapdoors!)
    for wx, wz in [(-5, 5), (-1, 5), (-5, -5), (3, -5), (-7, -2), (7, -2)]:
        b.set(wx, 2, wz, "glass_pane")
        b.set(wx, 3, wz, "glass_pane")
    # Boarded-up broken windows on east/south
    b.trapdoor(5, 2, 5, "spruce_trapdoor", "south", "bottom", True)
    b.set(5, 3, 5, "spruce_fence")
    b.trapdoor(7, 2, 2, "spruce_trapdoor", "east", "bottom", True)
    b.trapdoor(7, 3, 2, "spruce_trapdoor", "east", "bottom", True)

    # Entrance (south, x=-3, z=5) with makeshift weathered copper protective arch!
    b.door(-3, 0, 5, "spruce_door", "north")
    b.set(-4, 0, 6, "oxidized_copper"); b.set(-2, 0, 6, "weathered_copper")
    b.fill(-4, 1, 6, -4, 3, 6, "spruce_fence"); b.fill(-2, 1, 6, -2, 3, 6, "spruce_fence")
    b.slab(-4, 3, 6, "oxidized_cut_copper_slab", "top")
    b.slab(-3, 3, 6, "weathered_cut_copper_slab", "top")
    b.slab(-2, 3, 6, "exposed_cut_copper_slab", "top")
    b.lantern(-3, 2, 6, True)

    # Inner partition + weathered ceiling
    b.fill(1, 0, -4, 1, 4, 4, "spruce_planks")
    b.door(1, 0, -2, "spruce_door", "east")
    b.door(1, 0, 2, "spruce_door", "east")
    b.fill(2, 0, 0, 6, 4, 0, "stone_bricks")

    # Roof: dark slate/stone original roof on west, PATCHED with spruce planks & tarp wool on east!
    b.fill(-6, 5, -4, 6, 5, 4, "spruce_planks")
    for k in range(0, 7):
        y = 5 + k
        zn, zs = -6 + k, 6 - k
        for x in range(-8, 9):
            # East roof (x >= 3, z > 0) was damaged and patched with spruce planks & gray/white canvas tarp!
            patched_s = (x >= 2 and x <= 6 and k <= 4)
            if zn < zs:
                b.stairs(x, y, zn, "cobbled_deepslate_stairs" if (x + k) % 3 else "deepslate_brick_stairs", "south", "bottom")
                if patched_s:
                    b.stairs(x, y, zs, "spruce_stairs", "north", "bottom")
                else:
                    b.stairs(x, y, zs, "cobbled_deepslate_stairs" if (x + k) % 3 else "deepslate_brick_stairs", "north", "bottom")
            else:
                b.slab(x, y, zn, "cobbled_deepslate_slab", "bottom")
        for z in range(zn + 1, zs):
            b.set(-7, y, z, b.rng.choice(["stone_bricks", "cracked_stone_bricks", "mossy_cobblestone"]))
            b.set(7, y, z, "spruce_planks" if (z > 0 and y <= 8) else b.rng.choice(["stone_bricks", "cracked_stone_bricks"]))

    # Canvas tarp draped over the patched SE roof section + copper lightning rods along ridge
    for tx in range(3, 6):
        b.set(tx, 8, 4, "light_gray_carpet")
        b.set(tx, 9, 3, "white_carpet")
    b.set(-4, 12, 0, "lightning_rod")
    b.set(4, 12, 0, "lightning_rod")

    # Cracked chimney + overgrown ivy/leaves creeping up NW corner!
    b.fill(-6, 0, -4, -6, 12, -4, "cobblestone")
    b.set(-6, 4, -4, "mossy_cobblestone"); b.set(-6, 8, -4, "mossy_cobblestone")
    b.set(-6, 0, -3, "campfire"); b.set(-6, 12, -4, "campfire")
    for lx, ly, lz in [(-8, 0, -5), (-8, 1, -5), (-8, 2, -5), (-8, 3, -4), (-7, 4, -6), (-6, 5, -6), (8, 0, -5), (8, 1, -5), (8, 2, -4)]:
        b.set(lx, ly, lz, "oak_leaves[persistent=true]")
    b.set(-8, 0, -4, "moss_block"); b.set(-8, 0, -3, "moss_carpet")

    # Warm, dry, functional interior (survivor's haven!)
    b.set(-6, 0, -1, "furnace"); b.set(-6, 0, 0, "smoker")
    b.set(-6, 0, 1, "crafting_table"); b.set(-6, 0, 2, "barrel"); b.set(-6, 0, 3, "chest")
    b.set(-1, 0, -4, "lectern")  # Survivor's final note!
    b.set(-2, 0, -4, "barrel"); b.set(-3, 0, -4, "bookshelf")
    b.set(-3, 0, -1, "spruce_fence"); b.set(-3, 1, -1, "spruce_pressure_plate")
    b.set(-2, 0, -1, "spruce_fence"); b.set(-2, 1, -1, "spruce_pressure_plate")
    b.stairs(-4, 0, -1, "spruce_stairs", "west")
    b.set(-5, 4, 4, "cobweb")  # subtle cobweb in high corner!
    b.lantern(-3, 3, 1, True); b.lantern(-1, 3, -3, True)

    # Bedroom (NE): 4 beds (mismatched survival colors!)
    for x, col in ((2, "gray"), (3, "brown"), (5, "red"), (6, "gray")):
        b.bed(x, 0, -4, "north", col)
    b.set(4, 0, -4, "chest")
    b.set(6, 4, -4, "cobweb")
    b.lantern(4, 3, -2, True)

    # Storeroom (SE)
    b.set(2, 0, 1, "smithing_table")
    b.set(2, 0, 4, "chest"); b.set(3, 0, 4, "barrel")
    b.set(5, 0, 4, "hay_block"); b.set(6, 0, 4, "hay_block"); b.set(6, 1, 4, "hay_block")
    b.set(6, 0, 2, "composter")
    b.lantern(4, 3, 2, True)

    # Overgrown small garden outside
    b.fill(2, -1, 6, 5, -1, 7, "farmland")
    b.set(4, -1, 6, "water")
    b.set(-7, 0, 7, "cobblestone_wall"); b.set(-7, 1, 7, "spruce_fence"); b.lantern(-7, 2, 7, False)
    b.small_tree(9, 0, 6, "oak")

    b.spawn = (-3, 0, 1)
    b.note_pos = (-1, 0, -4)
    b.label("Спавн игрока", -3, 2.2, 1, "spawn")
    b.label("Кафедра (Записка)", -1, 2.0, -4, "note")
    b.label("Залатанная крыша", 4, 10.2, 3.5, "room")
    b.label("Медный «оберег» входа", -3, 4.4, 6, "room")
    b.label("Спальня (4 кровати)", 4, 2.2, -3, "room")

    meta = {
        "id": "house_3_weathered",
        "key": "3",
        "short": "3 · Подлатанный дом-убежище",
        "name": "Вариант 3: Подлатанный дом-убежище (в духе руин)",
        "tag": "Максимальное погружение",
        "desc": "Старый каменный дом на окраине, переживший столетие упадка: трещины, мох, полуразбитая ограда, заколоченные окна и наспех залатанный досками и брезентом скат крыши, но внутри — сухо, тепло, горящий очаг и всё для старта.",
        "pros": [
            "Идеально вписывается в мир спустя 100–300 лет после катастрофы (нет резкого контраста с руинами)",
            "Даёт игроку естественную мотивацию отремонтировать и обжить стартовый дом как свою базу",
            "На входе и крыше — кустарная медь, тонко подсказывающая атмосферу эпохи"
        ],
        "presets": [
            {"label": "Снаружи", "top": 99, "bot": 0},
            {"label": "1-й этаж (интерьер)", "top": 4, "bot": 0},
        ],
    }
    return b, meta


# ===========================================================================
# 4. VARIANT 4: IMPERIAL BORDER WAYSTATION (stone + copper + orange glass + prismarine shelter!)
# ===========================================================================

def build_variant_4() -> tuple[HouseBuilder, dict]:
    b = HouseBuilder(seed=104)
    b.lawn(-12, -11, 12, 12, y=-1, border_fade=True)

    # --- SUBTERRANEAN IMPERIAL PRISMARINE EMERGENCY SHELTER (y = -5..-1, x = -4..4, z = -4..3) ---
    b.fill(-4, -5, -4, 4, -5, 3, "dark_prismarine")
    b.fill(-3, -5, -3, 3, -5, 2, "prismarine_bricks")
    b.clear(-3, -4, -3, 3, -2, 2)
    for x in range(-4, 5):
        for z in range(-4, 4):
            if abs(x) == 4 or z in (-4, 3):
                for y in range(-4, -1):
                    b.set(x, y, z, "dark_prismarine" if y in (-4, -2) else "prismarine_bricks")
    # Redstone-powered imperial heart lamp + emergency chest (lore foreshadowing of Filan's bunker!)
    b.set(0, -3, -3, "redstone_lamp"); b.set(0, -3, -4, "redstone_block")
    b.set(-1, -4, -3, "chiseled_stone_bricks"); b.set(1, -4, -3, "chiseled_stone_bricks")
    b.set(0, -4, -3, "chest")
    b.set(-3, -4, -2, "barrel"); b.set(-3, -4, -1, "barrel")
    b.set(3, -4, -2, "bookshelf"); b.set(3, -3, -2, "bookshelf")
    b.set(0, -2, 0, "sea_lantern")  # iconic dimmed prismarine shelter light!

    # --- IMPERIAL STONE PLATFORM & COURTYARD (x = -9..9, z = -7..8) ---
    b.fill_mix(-9, -1, -7, 9, -1, 8, [("stone_bricks", 5), ("polished_andesite", 3), ("mossy_stone_bricks", 2)])
    b.fill(-7, -1, -6, 7, -1, 4, "polished_andesite")
    # Inner carpet runner leading to imperial lectern
    b.fill(-1, -1, -4, 1, -1, 4, "orange_wool")
    b.fill(0, -1, -4, 0, -1, 4, "red_wool")

    # Ladder hatch down to prismarine shelter (at x=5, z=2)
    b.clear(3, -4, 1, 3, -1, 1)
    for y in range(-4, 0):
        b.set(3, y, 1, "ladder")
    b.trapdoor(3, 0, 1, "iron_trapdoor", "north", "bottom", False)

    # --- MAIN IMPERIAL WAYSTATION KEEP (x = -8..8, z = -6..4, height y = 0..6) ---
    for x in range(-8, 9):
        for z in range(-6, 5):
            if not (abs(x) == 8 or z in (-6, 4)):
                continue
            for y in range(0, 6):
                pillar = (abs(x) in (8, 4) and z in (-6, 4)) or (abs(x) == 8 and z == -1)
                if pillar:
                    s = "chiseled_stone_bricks" if y in (0, 5) else "stone_bricks"
                elif y == 0:
                    s = "polished_andesite"
                elif y == 5:
                    s = "weathered_cut_copper" if (x + z) % 2 == 0 else "exposed_cut_copper"
                else:
                    s = b.rng.choice(["stone_bricks", "stone_bricks", "cracked_stone_bricks", "mossy_stone_bricks"])
                b.set(x, y, z, s)

    # Signature Imperial Orange Stained-Glass Pilasters (nod to Northern Mountain Fort!)
    for wx, wz in [(-6, 4), (6, 4), (-6, -6), (0, -6), (6, -6), (-8, -3), (-8, 1), (8, -3), (8, 1)]:
        for y in (1, 2, 3, 4):
            b.set(wx, y, wz, "orange_stained_glass_pane")
        b.set(wx, 1, wz, "orange_stained_glass")

    # Monumental arched south entrance (x = -2..2, z = 4..5)
    b.clear(-1, 0, 4, 1, 3, 4)
    b.door(0, 0, 4, "dark_oak_door", "north")
    b.set(-1, 0, 4, "stone_bricks"); b.set(1, 0, 4, "stone_bricks")
    b.set(-1, 1, 4, "iron_bars"); b.set(1, 1, 4, "iron_bars")
    b.set(-1, 2, 4, "iron_bars"); b.set(1, 2, 4, "iron_bars")
    b.stairs(-1, 3, 4, "stone_brick_stairs", "west", "top")
    b.stairs(1, 3, 4, "stone_brick_stairs", "east", "top")
    b.slab(0, 3, 4, "stone_brick_slab", "top")
    # Flanking copper-accented gate pilasters (z=5)
    for gx in (-2, 2):
        b.fill(gx, 0, 5, gx, 5, 5, "stone_bricks")
        b.set(gx, 2, 5, "exposed_copper"); b.set(gx, 3, 5, "weathered_copper")
        b.lantern(gx, 6, 5, False)

    # 4 corner crenellated mini-bastions (y = 6..8) + battlement parapet around roof
    b.fill(-7, 5, -5, 7, 5, 3, "stone_brick_slab[type=top]")
    for x in range(-8, 9):
        for z in range(-6, 5):
            if abs(x) == 8 or z in (-6, 4):
                if (x + z) % 2 == 0:
                    b.set(x, 6, z, "stone_bricks")
                else:
                    b.slab(x, 6, z, "stone_brick_slab", "bottom")
    for cx, cz in ((-8, -6), (8, -6), (-8, 4), (8, 4)):
        for dx in range(-1, 2):
            for dz in range(-1, 2):
                tx, tz = cx + dx, cz + dz
                if abs(tx) <= 9 and -7 <= tz <= 5:
                    b.set(tx, 6, tz, "stone_bricks")
                    if abs(dx) == 1 and abs(dz) == 1:
                        b.set(tx, 7, tz, "stone_brick_wall")
        b.set(cx, 7, cz, "oxidized_cut_copper_slab[type=bottom]")
        b.lantern(cx, 8, cz, False)

    # Central raised copper-domed lantern cupola on the roof (x = -3..3, z = -3..1, y = 6..10)
    for x in range(-3, 4):
        for z in range(-3, 2):
            if abs(x) == 3 or z in (-3, 1):
                b.set(x, 6, z, "stone_bricks")
                b.set(x, 7, z, "orange_stained_glass_pane" if (x == 0 or z == -1) else "stone_brick_wall")
                b.set(x, 8, z, "exposed_cut_copper")
    b.fill(-2, 9, -2, 2, 9, 0, "weathered_cut_copper")
    b.fill(-1, 10, -1, 1, 10, -1, "oxidized_copper")
    b.set(0, 11, -1, "lightning_rod")

    # Interior layout: grand imperial post hall + barracks wing (4 beds) + quartermaster craft area
    # Left wing (west, x=-7..-3): Barracks with 4 beds separated by stone arches
    b.fill(-3, 0, -5, -3, 4, 3, "stone_bricks")
    b.clear(-3, 0, -1, -3, 2, 1)  # wide archway into barracks
    b.bed(-7, 0, -5, "north", "red")
    b.bed(-5, 0, -5, "north", "red")
    b.bed(-7, 0, 3, "south", "orange")
    b.bed(-5, 0, 3, "south", "orange")
    b.set(-6, 0, -5, "chest"); b.set(-6, 0, 3, "barrel")
    b.lantern(-5, 4, -1, True)

    # Central hall (x=-2..2): Imperial lectern + banners/bookshelves + hearth
    b.set(0, 0, -4, "lectern")
    b.set(-1, 0, -5, "bookshelf"); b.set(1, 0, -5, "bookshelf")
    b.set(-1, 1, -5, "bookshelf"); b.set(1, 1, -5, "bookshelf")
    b.set(0, 0, -5, "chiseled_stone_bricks"); b.set(0, 1, -5, "lantern")
    b.lantern(0, 4, 0, True)

    # Right wing (east, x=3..7): Quartermaster / craft & food + hatch down to prismarine shelter
    b.fill(3, 0, -5, 3, 4, -2, "stone_bricks")
    b.set(7, 0, -4, "furnace"); b.set(7, 0, -3, "smoker")
    b.set(7, 0, -2, "crafting_table"); b.set(7, 0, -1, "smithing_table")
    b.set(7, 0, 0, "chest"); b.set(7, 0, 1, "chest")
    b.set(7, 0, 2, "barrel"); b.set(7, 0, 3, "barrel")
    b.set(5, 0, -4, "cartography_table"); b.set(5, 0, -3, "anvil")
    b.lantern(5, 4, -1, True)

    # Front walled courtyard (z = 5..8) with low parapet, gate, small ration garden & road
    for x in range(-9, 10):
        if abs(x) >= 3:
            b.set(x, 0, 8, "stone_bricks")
            b.set(x, 1, 8, "stone_brick_wall")
    for z in range(5, 9):
        b.set(-9, 0, z, "stone_bricks"); b.set(-9, 1, z, "stone_brick_wall")
        b.set(9, 0, z, "stone_bricks"); b.set(9, 1, z, "stone_brick_wall")
    b.set(-3, 0, 8, "stone_bricks"); b.set(-3, 1, 8, "stone_bricks"); b.lantern(-3, 2, 8, False)
    b.set(3, 0, 8, "stone_bricks"); b.set(3, 1, 8, "stone_bricks"); b.lantern(3, 2, 8, False)
    # Courtyard garden (west) & stone well (east)
    b.fill(-8, -1, 6, -5, -1, 7, "farmland")
    b.set(-6, -1, 6, "water")
    b.fill(5, 0, 6, 7, 0, 7, "stone_brick_slab[type=bottom]")
    b.set(6, -1, 6, "water"); b.set(6, 0, 6, "air")
    for z in range(9, 13):
        b.set(-1, -1, z, "cobblestone"); b.set(0, -1, z, "stone_bricks"); b.set(1, -1, z, "cobblestone")

    b.spawn = (0, 0, 1)
    b.note_pos = (0, 0, -4)
    b.label("Спавн игрока", 0, 2.2, 1, "spawn")
    b.label("Кафедра (Донесение)", 0, 2.0, -4, "note")
    b.label("Казарма (4 койки)", -5.5, 2.2, -1, "room")
    b.label("Люк в призмариновое убежище", 3, 1.8, 1, "room")
    b.label("Призмариновое убежище", 0, -2.5, -1, "room")

    meta = {
        "id": "house_4_outpost",
        "key": "4",
        "short": "4 · Имперская застава",
        "name": "Вариант 4: Приграничный пост-убежище Империи",
        "tag": "Другой замысел / имперский стиль",
        "desc": "Совершенно другой старт: вместо деревенского домика — компактный каменный блокпост Империи с оранжевыми витражами и окисленной медью (в стиле Северного горного форта), а под железным люком — крошечная резервная камера из призмарина и редстоуна.",
        "pros": [
            "С первой секунды знакомит игрока с визуальным кодом Империи (камень + медь + оранжевое стекло + призмарин)",
            "Готовая защищённая крепость-база с зубцами, двориком, казармой на 4 койки и подземной комнатой",
            "Призмариновый погребок мягко предвещает гигантский бункер Филана без спойлеров и лишнего лута"
        ],
        "presets": [
            {"label": "Снаружи", "top": 99, "bot": 0},
            {"label": "Главный зал (1-й эт.)", "top": 4, "bot": 0},
            {"label": "Призмариновый подвал", "top": 3, "bot": 0},
        ],
    }
    return b, meta


# ===========================================================================
# Pack all 5 houses into JSON blueprints + standalone WebGL 2 index.html
# ===========================================================================

def main():
    HOUSES_DIR.mkdir(parents=True, exist_ok=True)
    builders = [
        build_current,
        build_variant_1,
        build_variant_2,
        build_variant_3,
        build_variant_4,
    ]

    palette_map: dict[tuple[int, int, int], int] = {}
    palette_list: list[list[int]] = []
    items_payload = []

    for fn in builders:
        b, meta = fn()
        b.finalize_connections()
        coords = list(b.blocks.keys())
        x0 = min(p[0] for p in coords)
        x1 = max(p[0] for p in coords)
        y0 = min(p[1] for p in coords)
        y1 = max(p[1] for p in coords)
        z0 = min(p[2] for p in coords)
        z1 = max(p[2] for p in coords)

        # Normalize presets to local Y indices (where local_y = world_y - y0)
        # In build_variant_2 & 4, ground floor is y=0, cellar is y=-5..-1 -> fix presets cleanly!
        presets = []
        if meta["id"] == "house_2_chronicler":
            presets = [
                {"label": "Снаружи", "top": y1 - y0, "bot": 0},
                {"label": "2-й этаж (спальня)", "top": 8 - y0, "bot": 4 - y0},
                {"label": "1-й этаж (зал)", "top": 3 - y0, "bot": -1 - y0},
                {"label": "Погреб-архив", "top": -2 - y0, "bot": 0},
            ]
        elif meta["id"] == "house_4_outpost":
            presets = [
                {"label": "Снаружи", "top": y1 - y0, "bot": 0},
                {"label": "Главный зал (1-й эт.)", "top": 4 - y0, "bot": -1 - y0},
                {"label": "Призмариновый подвал", "top": -2 - y0, "bot": 0},
            ]
        else:
            presets = [
                {"label": "Снаружи", "top": y1 - y0, "bot": 0},
                {"label": "1-й этаж (интерьер)", "top": 4 - y0, "bot": 0},
            ]

        # Save JSON blueprint (origin-relative coords!)
        pal: list[str] = []
        pidx: dict[str, int] = {}
        entries = []
        for (wx, wy, wz), st in sorted(b.blocks.items()):
            si = pidx.get(st)
            if si is None:
                si = len(pal)
                pidx[st] = si
                pal.append(st)
            entries.append([wx, wy, wz, si])

        bp_json = {
            "id": meta["id"],
            "name": meta["name"],
            "bounds": [x0, x1, y0, y1, z0, z1],
            "size": [x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1],
            "spawn": list(b.spawn),
            "note": list(b.note_pos),
            "beds": b.beds_count,
            "palette": pal,
            "blocks": entries,
        }
        (HOUSES_DIR / f"{meta['id']}.json").write_text(
            json.dumps(bp_json, ensure_ascii=False, separators=(",", ":")),
            encoding="utf-8",
        )

        # Build WebGL 2 mesh payload
        local_blocks = {(wx - x0, wy - y0, wz - z0): st for (wx, wy, wz), st in b.blocks.items()}
        b64_mesh, n_quads = build_mesh_payload(local_blocks, palette_map, palette_list)

        mat_cnt = Counter(
            base_id(st).replace("minecraft:", "")
            for st in b.blocks.values()
            if block_kind(base_id(st)) != 1
        )
        top_mats = [f"{k} ({v})" for k, v in mat_cnt.most_common(7)]
        bldg_blocks = sum(1 for st in b.blocks.values() if block_kind(base_id(st)) != 1)

        labels_local = [
            {"name": lb["name"], "kind": lb["kind"], "pos": [lb["pos"][0] - x0 + 0.5, lb["pos"][1] - y0, lb["pos"][2] - z0 + 0.5]}
            for lb in b.labels
        ]

        items_payload.append({
            "id": meta["id"],
            "key": meta["key"],
            "short": meta["short"],
            "name": meta["name"],
            "tag": meta["tag"],
            "desc": meta["desc"],
            "pros": meta["pros"],
            "size": [x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1],
            "y_min": y0,
            "y_max": y1,
            "blocks": len(b.blocks),
            "bldg_blocks": bldg_blocks,
            "beds": b.beds_count,
            "quads": n_quads,
            "materials": top_mats,
            "presets": presets,
            "labels": labels_local,
            "mesh": b64_mesh,
        })
        print(f"Built {meta['id']:20s}: {x1-x0+1:2d}x{y1-y0+1:2d}x{z1-z0+1:2d} (y={y0}..{y1}) | {bldg_blocks:4d} bldg blocks | {b.beds_count} beds | {n_quads:5d} quads")

    payload = {"palette": palette_list, "items": items_payload}
    tpl = (HERE / "viewer.html.in").read_text("utf-8")
    out_html = HERE / "index.html"
    out_html.write_text(
        tpl.replace("__DATA__", json.dumps(payload, ensure_ascii=False, separators=(",", ":"))),
        encoding="utf-8",
    )
    print(f"\nWrote {out_html} ({out_html.stat().st_size / 1024:.1f} KB, palette={len(palette_list)} colors, {len(items_payload)} houses)")


if __name__ == "__main__":
    main()
