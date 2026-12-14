"""Extract candidate structures and books from the Season 2 server world (read-only)
and build an offline WebGL2 3D viewer in tools/concepts/ruins/index.html.

Usage:
    python tools/concepts/ruins/extract.py
    python tools/concepts/ruins/extract.py --world "path/to/saves/world"
"""
import argparse
import base64
import gzip
import json
import struct
import zlib
from collections import Counter, defaultdict
from pathlib import Path

DEFAULT_WORLD = Path(r"C:\Users\JossttreiT\AppData\Roaming\ModrinthApp\profiles\1.21.1\saves\world")
HERE = Path(__file__).resolve().parent
STRUCT_DIR = HERE / "structures"

# ---------------------------------------------------------------------------
# Fast read-only NBT + Anvil (.mca) reader for Minecraft 1.21.1
# ---------------------------------------------------------------------------

SKIP_BLOCK_KEYS = {
    "BlockLight", "SkyLight", "Heightmaps", "biomes", "block_ticks",
    "fluid_ticks", "PostProcessing", "structures", "CarvingMasks",
    "blending_data", "Lights",
}


class NbtReader:
    __slots__ = ("buf", "pos", "skip_keys")

    def __init__(self, buf: bytes, skip_keys=None):
        self.buf = buf
        self.pos = 0
        self.skip_keys = skip_keys or set()

    def u8(self):
        v = self.buf[self.pos]
        self.pos += 1
        return v

    def i16(self):
        v = struct.unpack_from(">h", self.buf, self.pos)[0]
        self.pos += 2
        return v

    def u16(self):
        v = struct.unpack_from(">H", self.buf, self.pos)[0]
        self.pos += 2
        return v

    def i32(self):
        v = struct.unpack_from(">i", self.buf, self.pos)[0]
        self.pos += 4
        return v

    def i64(self):
        v = struct.unpack_from(">q", self.buf, self.pos)[0]
        self.pos += 8
        return v

    def read_str(self):
        n = self.u16()
        s = self.buf[self.pos : self.pos + n].decode("utf-8", "replace")
        self.pos += n
        return s

    def skip(self, tag: int):
        if tag == 1:
            self.pos += 1
        elif tag == 2:
            self.pos += 2
        elif tag in (3, 5):
            self.pos += 4
        elif tag in (4, 6):
            self.pos += 8
        elif tag == 7:
            n = self.i32()
            self.pos += n
        elif tag == 8:
            n = self.u16()
            self.pos += n
        elif tag == 9:
            elem = self.u8()
            n = self.i32()
            if n <= 0:
                return
            if elem == 1:
                self.pos += n
            elif elem == 2:
                self.pos += n * 2
            elif elem in (3, 5):
                self.pos += n * 4
            elif elem in (4, 6):
                self.pos += n * 8
            else:
                for _ in range(n):
                    self.skip(elem)
        elif tag == 10:
            while True:
                t = self.u8()
                if t == 0:
                    break
                n = self.u16()
                self.pos += n
                self.skip(t)
        elif tag == 11:
            n = self.i32()
            self.pos += n * 4
        elif tag == 12:
            n = self.i32()
            self.pos += n * 8

    def read(self, tag: int):
        if tag == 1:
            v = struct.unpack_from(">b", self.buf, self.pos)[0]
            self.pos += 1
            return v
        if tag == 2:
            return self.i16()
        if tag == 3:
            return self.i32()
        if tag == 4:
            return self.i64()
        if tag == 5:
            v = struct.unpack_from(">f", self.buf, self.pos)[0]
            self.pos += 4
            return v
        if tag == 6:
            v = struct.unpack_from(">d", self.buf, self.pos)[0]
            self.pos += 8
            return v
        if tag == 7:
            n = self.i32()
            v = self.buf[self.pos : self.pos + n]
            self.pos += n
            return v
        if tag == 8:
            return self.read_str()
        if tag == 9:
            elem = self.u8()
            n = self.i32()
            if n <= 0:
                return []
            return [self.read(elem) for _ in range(n)]
        if tag == 10:
            d = {}
            while True:
                t = self.u8()
                if t == 0:
                    break
                name = self.read_str()
                if name in self.skip_keys:
                    self.skip(t)
                else:
                    d[name] = self.read(t)
            return d
        if tag == 11:
            n = self.i32()
            self.pos += n * 4
            return None
        if tag == 12:
            n = self.i32()
            vals = struct.unpack_from(f">{n}Q", self.buf, self.pos)
            self.pos += n * 8
            return vals
        raise ValueError(f"Unknown NBT tag {tag}")


def parse_nbt(buf: bytes, skip_keys=None):
    r = NbtReader(buf, skip_keys)
    if r.u8() != 10:
        return None
    r.read_str()
    return r.read(10)


class WorldReader:
    def __init__(self, world_dir: Path):
        self.reg_dir = world_dir / "region"
        self.reg_cache = {}
        self.chunk_cache = {}

    def get_region(self, rx: int, rz: int):
        key = (rx, rz)
        if key not in self.reg_cache:
            p = self.reg_dir / f"r.{rx}.{rz}.mca"
            self.reg_cache[key] = p.read_bytes() if p.exists() else None
        return self.reg_cache[key]

    def get_chunk(self, cx: int, cz: int):
        key = (cx, cz)
        if key in self.chunk_cache:
            return self.chunk_cache[key]
        data = self.get_region(cx >> 5, cz >> 5)
        if not data:
            self.chunk_cache[key] = None
            return None
        idx = (cx & 31) + (cz & 31) * 32
        entry = struct.unpack_from(">I", data, idx * 4)[0]
        if entry == 0:
            self.chunk_cache[key] = None
            return None
        offset = (entry >> 8) * 4096
        if offset == 0 or offset + 5 > len(data):
            self.chunk_cache[key] = None
            return None
        length = struct.unpack_from(">I", data, offset)[0]
        comp = data[offset + 4]
        raw = data[offset + 5 : offset + 4 + length]
        if comp == 2:
            nbt_bytes = zlib.decompress(raw)
        elif comp == 1:
            nbt_bytes = gzip.decompress(raw)
        elif comp == 3:
            nbt_bytes = raw
        else:
            self.chunk_cache[key] = None
            return None
        chunk = parse_nbt(nbt_bytes, SKIP_BLOCK_KEYS)
        secs = {}
        for sec in (chunk.get("sections", []) or []):
            if not isinstance(sec, dict):
                continue
            sy = sec.get("Y")
            bs = sec.get("block_states")
            if sy is None or not isinstance(bs, dict):
                continue
            raw_pal = bs.get("palette", []) or []
            if not raw_pal:
                continue
            pal = []
            for p in raw_pal:
                name = p.get("Name", "minecraft:air")
                props = p.get("Properties")
                if props:
                    # Canonical string form "minecraft:oak_stairs[facing=north,half=bottom,...]"
                    ps = ",".join(f"{k}={v}" for k, v in sorted(props.items()))
                    pal.append(f"{name}[{ps}]")
                else:
                    pal.append(name)
            packed = bs.get("data")
            bits = max(4, (len(pal) - 1).bit_length()) if len(pal) > 1 else 0
            secs[sy] = (pal, packed, bits)
        res = {"sections": secs, "block_entities": chunk.get("block_entities", []) or []}
        self.chunk_cache[key] = res
        return res

    @staticmethod
    def unpack_section(sec_tuple):
        pal, packed, bits = sec_tuple
        if len(pal) == 1 or not packed:
            return [pal[0]] * 4096
        per_long = 64 // bits
        mask = (1 << bits) - 1
        out = [None] * 4096
        i = 0
        for val in packed:
            for _ in range(per_long):
                if i >= 4096:
                    break
                idx = val & mask
                out[i] = pal[idx] if idx < len(pal) else "minecraft:air"
                val >>= bits
                i += 1
            if i >= 4096:
                break
        while i < 4096:
            out[i] = "minecraft:air"
            i += 1
        return out

    def extract_box(self, x0, x1, y0, y1, z0, z1):
        """Returns dict (x, y, z) -> full blockstate string (excluding pure air)."""
        blocks = {}
        cx0, cx1 = x0 >> 4, x1 >> 4
        cz0, cz1 = z0 >> 4, z1 >> 4
        sy0, sy1 = y0 >> 4, y1 >> 4
        for cx in range(cx0, cx1 + 1):
            for cz in range(cz0, cz1 + 1):
                ch = self.get_chunk(cx, cz)
                if not ch:
                    continue
                secs = ch["sections"]
                for sy in range(sy0, sy1 + 1):
                    if sy not in secs:
                        continue
                    pal, packed, bits = secs[sy]
                    if len(pal) == 1 and pal[0] in ("minecraft:air", "minecraft:cave_air", "minecraft:void_air"):
                        continue
                    arr = self.unpack_section((pal, packed, bits))
                    bx0, bz0, by0 = cx * 16, cz * 16, sy * 16
                    for ly in range(16):
                        wy = by0 + ly
                        if wy < y0 or wy > y1:
                            continue
                        roff = ly * 256
                        for lz in range(16):
                            wz = bz0 + lz
                            if wz < z0 or wz > z1:
                                continue
                            zoff = roff + lz * 16
                            for lx in range(16):
                                wx = bx0 + lx
                                if wx < x0 or wx > x1:
                                    continue
                                b = arr[zoff + lx]
                                if b not in ("minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:barrier", "minecraft:light"):
                                    blocks[(wx, wy, wz)] = b
        return blocks


# ---------------------------------------------------------------------------
# Block classification, colors, and box geometry for crisp 3D voxel rendering
# ---------------------------------------------------------------------------

def base_id(state: str) -> str:
    return state.split("[", 1)[0]


def state_props(state: str) -> dict:
    if "[" not in state:
        return {}
    inner = state.split("[", 1)[1].rstrip("]")
    out = {}
    for pair in inner.split(","):
        if "=" in pair:
            k, v = pair.split("=", 1)
            out[k] = v
    return out


NATURAL_TERRAIN = {
    "minecraft:stone", "minecraft:deepslate", "minecraft:dirt", "minecraft:coarse_dirt",
    "minecraft:rooted_dirt", "minecraft:grass_block", "minecraft:podzol", "minecraft:mycelium",
    "minecraft:sand", "minecraft:red_sand", "minecraft:gravel", "minecraft:clay",
    "minecraft:granite", "minecraft:diorite", "minecraft:andesite", "minecraft:tuff",
    "minecraft:calcite", "minecraft:dripstone_block", "minecraft:pointed_dripstone",
    "minecraft:coal_ore", "minecraft:iron_ore", "minecraft:copper_ore", "minecraft:gold_ore",
    "minecraft:redstone_ore", "minecraft:lapis_ore", "minecraft:diamond_ore", "minecraft:emerald_ore",
    "minecraft:deepslate_coal_ore", "minecraft:deepslate_iron_ore", "minecraft:deepslate_copper_ore",
    "minecraft:deepslate_gold_ore", "minecraft:deepslate_redstone_ore", "minecraft:deepslate_lapis_ore",
    "minecraft:deepslate_diamond_ore", "minecraft:raw_iron_block", "minecraft:raw_copper_block",
    "minecraft:bedrock", "minecraft:water", "minecraft:lava", "minecraft:mud",
    "minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern", "minecraft:large_fern",
    "minecraft:seagrass", "minecraft:tall_seagrass", "minecraft:kelp", "minecraft:kelp_plant",
    "minecraft:dandelion", "minecraft:poppy", "minecraft:blue_orchid", "minecraft:allium",
    "minecraft:azure_bluet", "minecraft:red_tulip", "minecraft:orange_tulip", "minecraft:white_tulip",
    "minecraft:pink_tulip", "minecraft:oxeye_daisy", "minecraft:cornflower", "minecraft:lily_of_the_valley",
    "minecraft:sunflower", "minecraft:lilac", "minecraft:rose_bush", "minecraft:peony",
    "minecraft:sugar_cane", "minecraft:vine", "minecraft:glow_lichen", "minecraft:moss_carpet",
    "minecraft:snow", "minecraft:brown_mushroom", "minecraft:red_mushroom", "minecraft:sweet_berry_bush",
}

FOLIAGE_SUBSTR = ("_leaves", "_sapling", "azalea", "bamboo")

PRISMARINE_IDS = {
    "minecraft:prismarine", "minecraft:prismarine_bricks", "minecraft:dark_prismarine",
    "minecraft:prismarine_stairs", "minecraft:prismarine_brick_stairs", "minecraft:dark_prismarine_stairs",
    "minecraft:prismarine_slab", "minecraft:prismarine_brick_slab", "minecraft:dark_prismarine_slab",
    "minecraft:prismarine_wall", "minecraft:sea_lantern",
}

SKIP_VISUAL = {
    "minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern", "minecraft:large_fern",
    "minecraft:seagrass", "minecraft:tall_seagrass", "minecraft:kelp", "minecraft:kelp_plant",
    "minecraft:vine", "minecraft:glow_lichen", "minecraft:snow", "minecraft:structure_void",
    "minecraft:dandelion", "minecraft:poppy", "minecraft:oxeye_daisy", "minecraft:cornflower",
    "minecraft:azure_bluet", "minecraft:lily_of_the_valley", "minecraft:allium",
    "minecraft:red_tulip", "minecraft:orange_tulip", "minecraft:white_tulip", "minecraft:pink_tulip",
    "minecraft:sunflower", "minecraft:lilac", "minecraft:rose_bush", "minecraft:peony",
}

EMISSIVE_SUBSTR = ("lantern", "torch", "glowstone", "shroomlight", "redstone_lamp", "campfire", "beacon", "amethyst_cluster", "sea_lantern", "end_rod", "froglight", "jack_o_lantern", "magma", "lava")


def block_kind(bid: str) -> int:
    """0 = building/architecture, 1 = terrain/water/foliage, 2 = prismarine/bunker."""
    if bid in PRISMARINE_IDS:
        return 2
    if bid in NATURAL_TERRAIN:
        return 1
    for sub in FOLIAGE_SUBSTR:
        if sub in bid:
            return 1
    return 0


def block_rgb_emissive(bid: str):
    """Returns (r, g, b, emissive_0_or_1)."""
    s = bid.replace("minecraft:", "")
    em = 1 if any(k in s for k in EMISSIVE_SUBSTR) else 0

    # Specific iconic blocks first
    if s == "sea_lantern": return (178, 245, 236, 1)
    if "dark_prismarine" in s: return (45, 98, 88, 0)
    if "prismarine_brick" in s: return (92, 178, 165, 0)
    if "prismarine" in s: return (86, 154, 146, 0)
    if "redstone_block" in s: return (196, 36, 28, 1)
    if "redstone_lamp" in s: return (216, 152, 76, 1)
    if "redstone" in s or "repeater" in s or "comparator" in s: return (184, 42, 34, 1)
    if "amethyst" in s: return (170, 92, 224, 1 if "cluster" in s or "bud" in s else 0)
    if "bookshelf" in s: return (136, 98, 58, 0)
    if "lectern" in s: return (174, 134, 78, 0)
    if "lantern" in s: return (252, 206, 96, 1)
    if "torch" in s or "glowstone" in s or "shroomlight" in s: return (255, 222, 118, 1)
    if "water" in s: return (46, 98, 198, 0)
    if "lava" in s: return (236, 98, 22, 1)
    if "grass_block" in s: return (94, 140, 68, 0)
    if "dirt_path" in s: return (166, 138, 86, 0)
    if "podzol" in s or "coarse_dirt" in s or "rooted_dirt" in s or s == "dirt" or "farmland" in s: return (126, 90, 60, 0)
    if "moss" in s: return (94, 136, 60, 0)
    if "spruce_leaves" in s: return (54, 88, 56, 0)
    if "birch_leaves" in s: return (92, 132, 64, 0)
    if "leaves" in s: return (64, 114, 48, 0)
    if "sandstone" in s: return (212, 198, 146, 0)
    if "red_sand" in s: return (192, 108, 48, 0)
    if "sand" in s: return (220, 208, 156, 0)
    if "tuff_brick" in s or "polished_tuff" in s: return (102, 108, 102, 0)
    if "tuff" in s: return (108, 108, 102, 0)
    if "deepslate_brick" in s or "deepslate_tile" in s: return (66, 68, 76, 0)
    if "cobbled_deepslate" in s or "deepslate" in s: return (74, 76, 84, 0)
    if "blackstone" in s or "basalt" in s: return (52, 50, 58, 0)
    if "obsidian" in s: return (36, 28, 52, 0)
    if "cobweb" in s: return (226, 232, 238, 0)
    if "cracked_stone_brick" in s: return (118, 120, 126, 0)
    if "cracked_deepslate" in s: return (54, 56, 64, 0)
    if "mossy_stone_brick" in s or "mossy_cobblestone" in s: return (104, 128, 92, 0)
    if "stone_brick" in s: return (136, 138, 144, 0)
    if "smooth_stone" in s: return (158, 160, 164, 0)
    if "cobblestone" in s or "andesite" in s or "gravel" in s or s == "stone": return (126, 128, 130, 0)
    if "diorite" in s or "calcite" in s: return (204, 204, 202, 0)
    if "granite" in s: return (156, 112, 94, 0)
    if "mud_brick" in s: return (142, 110, 82, 0)
    if "nether_brick" in s: return (74, 42, 48, 0)
    if "brick" in s: return (156, 84, 68, 0)
    if "quartz" in s: return (234, 230, 222, 0)
    if "dark_oak" in s: return (76, 52, 32, 0)
    if "spruce" in s: return (114, 82, 48, 0)
    if "birch" in s: return (204, 188, 136, 0)
    if "mangrove" in s: return (128, 58, 52, 0)
    if "crimson" in s: return (122, 54, 82, 0)
    if "warped" in s: return (48, 124, 118, 0)
    if "cherry" in s: return (218, 166, 162, 0)
    if "acacia" in s: return (178, 98, 54, 0)
    if "jungle" in s: return (166, 122, 86, 0)
    if "oak" in s or "barrel" in s or "chest" in s or "crafting_table" in s or "ladder" in s or "sign" in s or "planks" in s or "wood" in s or "log" in s:
        return (164, 128, 76, 0)
    if "oxidized_copper" in s or "oxidized_cut_copper" in s: return (84, 166, 136, 0)
    if "weathered_copper" in s or "weathered_cut_copper" in s: return (112, 156, 118, 0)
    if "exposed_copper" in s or "exposed_cut_copper" in s: return (162, 126, 104, 0)
    if "copper" in s or "lightning_rod" in s: return (196, 112, 74, 0)
    if "iron" in s or "anvil" in s or "chain" in s or "hopper" in s or "cauldron" in s: return (174, 178, 184, 0)
    if "gold" in s or "bell" in s: return (236, 198, 74, 0)
    if "diamond" in s: return (94, 218, 212, 0)
    if "emerald" in s: return (58, 204, 102, 0)
    if "lapis" in s: return (52, 88, 172, 0)
    if "glass" in s:
        if "purple" in s or "magenta" in s: return (168, 96, 206, 0)
        if "cyan" in s or "light_blue" in s: return (110, 194, 216, 0)
        if "red" in s: return (192, 82, 82, 0)
        if "black" in s or "gray" in s: return (92, 98, 108, 0)
        return (188, 218, 232, 0)
    if "white_" in s: return (232, 234, 236, 0)
    if "light_gray_" in s: return (166, 168, 168, 0)
    if "gray_" in s: return (92, 96, 100, 0)
    if "black_" in s or "coal" in s: return (42, 42, 48, 0)
    if "red_" in s: return (176, 54, 48, 0)
    if "orange_" in s: return (218, 122, 44, 0)
    if "yellow_" in s or "hay_" in s: return (226, 196, 68, 0)
    if "lime_" in s: return (122, 188, 52, 0)
    if "green_" in s: return (78, 116, 48, 0)
    if "cyan_" in s: return (48, 146, 152, 0)
    if "light_blue_" in s: return (102, 168, 216, 0)
    if "blue_" in s: return (58, 78, 172, 0)
    if "purple_" in s: return (132, 62, 178, 0)
    if "magenta_" in s: return (188, 78, 178, 0)
    if "pink_" in s: return (226, 142, 174, 0)
    if "brown_" in s or "terracotta" in s: return (148, 96, 68, 0)
    if "furnace" in s or "smoker" in s or "dispenser" in s or "dropper" in s or "observer" in s or "piston" in s:
        return (116, 118, 122, 0)
    return (152, 148, 144, em)


def is_full_cube(bid: str, props: dict) -> bool:
    s = bid.replace("minecraft:", "")
    if any(k in s for k in (
        "_slab", "_stairs", "_fence", "_wall", "_pane", "iron_bars", "torch", "lantern",
        "door", "trapdoor", "carpet", "button", "pressure_plate", "lever", "sign",
        "banner", "bed", "chain", "flower_pot", "candle", "amethyst_cluster", "amethyst_bud",
        "glass", "water", "lava", "leaves", "ladder", "rail", "campfire", "chest", "anvil",
        "lectern", "brewing_stand", "bell", "grindstone", "stonecutter", "end_rod", "lightning_rod", "head", "skull",
        "redstone_wire", "repeater", "comparator",
    )):
        if "_slab" in s and props.get("type") == "double":
            return True
        return False
    return True


def block_boxes(bid: str, props: dict):
    """Returns list of sub-boxes (x0,y0,z0, x1,y1,z1) in 0..4 quarter-block integer coords."""
    s = bid.replace("minecraft:", "")
    if "_slab" in s:
        t = props.get("type", "bottom")
        if t == "double":
            return [(0, 0, 0, 4, 4, 4)]
        if t == "top":
            return [(0, 2, 0, 4, 4, 4)]
        return [(0, 0, 0, 4, 2, 4)]
    if "_stairs" in s:
        half = props.get("half", "bottom")
        f = props.get("facing", "north")
        if half == "bottom":
            base = (0, 0, 0, 4, 2, 4)
            step = {
                "north": (0, 2, 0, 4, 4, 2),
                "south": (0, 2, 2, 4, 4, 4),
                "west":  (0, 2, 0, 2, 4, 4),
                "east":  (2, 2, 0, 4, 4, 4),
            }.get(f, (0, 2, 0, 4, 4, 2))
        else:
            base = (0, 2, 0, 4, 4, 4)
            step = {
                "north": (0, 0, 0, 4, 2, 2),
                "south": (0, 0, 2, 4, 2, 4),
                "west":  (0, 0, 0, 2, 2, 4),
                "east":  (2, 0, 0, 4, 2, 4),
            }.get(f, (0, 0, 0, 4, 2, 2))
        return [base, step]
    if "_carpet" in s or "pressure_plate" in s or "redstone_wire" in s or "repeater" in s or "comparator" in s:
        return [(0, 0, 0, 4, 1, 4)]
    if "_fence" in s and "_gate" not in s:
        boxes = [(1, 0, 1, 3, 4, 3)]
        if props.get("north") == "true": boxes.append((1, 1, 0, 3, 3, 1))
        if props.get("south") == "true": boxes.append((1, 1, 3, 3, 3, 4))
        if props.get("west") == "true":  boxes.append((0, 1, 1, 1, 3, 3))
        if props.get("east") == "true":  boxes.append((3, 1, 1, 4, 3, 3))
        return boxes
    if "_wall" in s and "sign" not in s and "torch" not in s and "banner" not in s and "head" not in s and "skull" not in s:
        boxes = [(1, 0, 1, 3, 4, 3)]
        if props.get("north", "none") != "none": boxes.append((1, 0, 0, 3, 3, 1))
        if props.get("south", "none") != "none": boxes.append((1, 0, 3, 3, 3, 4))
        if props.get("west", "none") != "none":  boxes.append((0, 0, 1, 1, 3, 3))
        if props.get("east", "none") != "none":  boxes.append((3, 0, 1, 4, 3, 3))
        return boxes
    if "_pane" in s or s == "iron_bars":
        boxes = [(1, 0, 1, 3, 4, 3)]
        if props.get("north") == "true": boxes.append((1, 0, 0, 3, 4, 1))
        if props.get("south") == "true": boxes.append((1, 0, 3, 3, 4, 4))
        if props.get("west") == "true":  boxes.append((0, 0, 1, 1, 4, 3))
        if props.get("east") == "true":  boxes.append((3, 0, 1, 4, 4, 3))
        return boxes
    if "lantern" in s and "sea_lantern" not in s and "jack_o_lantern" not in s:
        if props.get("hanging") == "true":
            return [(1, 1, 1, 3, 3, 3)]
        return [(1, 0, 1, 3, 2, 3)]
    if "torch" in s or "chain" in s or "end_rod" in s or "lightning_rod" in s or "candle" in s:
        return [(1, 0, 1, 3, 4 if "rod" in s else 3, 3)]
    if "_door" in s and "trapdoor" not in s:
        f = props.get("facing", "north")
        return [{
            "north": (0, 0, 3, 4, 4, 4),
            "south": (0, 0, 0, 4, 4, 1),
            "west":  (3, 0, 0, 4, 4, 4),
            "east":  (0, 0, 0, 1, 4, 4),
        }.get(f, (0, 0, 0, 4, 4, 1))]
    if "trapdoor" in s:
        if props.get("open") == "true":
            f = props.get("facing", "north")
            return [{
                "north": (0, 0, 3, 4, 4, 4),
                "south": (0, 0, 0, 4, 4, 1),
                "west":  (3, 0, 0, 4, 4, 4),
                "east":  (0, 0, 0, 1, 4, 4),
            }.get(f, (0, 0, 0, 4, 4, 1))]
        return [(0, 3, 0, 4, 4, 4)] if props.get("half") == "top" else [(0, 0, 0, 4, 1, 4)]
    if "chest" in s or "bed" in s:
        return [(0, 0, 0, 4, 3, 4)]
    if "sign" in s or "button" in s or "lever" in s or "ladder" in s or "banner" in s:
        return [(1, 1, 1, 3, 3, 3)]
    return [(0, 0, 0, 4, 4, 4)]


# 6 face directions: (nx, ny, nz), tangent1, tangent2, 4 quad vertices in local (x0,y0,z0,x1,y1,z1) indices
# For each face we record 4 corners in CCW order when viewed from outside.
FACE_DEFS = [
    # 0: +X (east)
    (1, 0, 0, (0, 1, 0), (0, 0, 1)),
    # 1: -X (west)
    (-1, 0, 0, (0, 1, 0), (0, 0, -1)),
    # 2: +Y (top)
    (0, 1, 0, (1, 0, 0), (0, 0, 1)),
    # 3: -Y (bottom)
    (0, -1, 0, (1, 0, 0), (0, 0, -1)),
    # 4: +Z (south)
    (0, 0, 1, (1, 0, 0), (0, 1, 0)),
    # 5: -Z (north)
    (0, 0, -1, (-1, 0, 0), (0, 1, 0)),
]


def build_mesh_payload(blocks_local: dict, palette_map: dict, palette_list: list):
    """Build compact binary quad list with baked voxel AO for WebGL2.

    blocks_local: {(lx, ly, lz): full_state_str} where lx, ly, lz >= 0.
    Each quad = 10 bytes:
      6 bytes: x0, y0, z0, x1, y1, z1 in quarter-blocks? No, buildings can be >63 blocks!
      Use uint16 for 3 origin coords (quarter-blocks: up to 16383 blocks!) + 3 bytes sizes (1..4 quarter-blocks) + 1 byte face_kind_em + 1 byte ao_4corners + 1 byte color_idx = 12 bytes/quad.
      Actually 3 uint16 (6B) + 1 byte size_packed (dx,dy,dz in 1..4 -> 2 bits each = 6 bits!) + 1 byte face_kind_em (face:3, kind:2, em:1) + 1 byte ao4 (4 corners × 2 bits) + 1 byte color_idx = 10 bytes/quad!!
    Wait: since dx, dy, dz are always 1..4 (values 0..3 after -1), 3 sizes fit in ONE byte!
    Let's pack:
      `<HHHBBBB` = 10 bytes per quad!
        qx, qy, qz: uint16 quarter-block min corner of the box (origin = lx*4 + bx0)
        sz_byte: (dx-1) | ((dy-1)<<2) | ((dz-1)<<4)   (dx,dy,dz in 1..4)
        fke_byte: face(0..5) | (kind(0..2) << 3) | (em(0..1) << 5)
        ao_byte: ao0 | (ao1<<2) | (ao2<<4) | (ao3<<6)   (each 0..3)
        col_idx: uint8 index into global palette_list
    """
    # Precompute solid occupancy set for fast face culling and AO
    solid = set()
    parsed = {}
    for pos, st in blocks_local.items():
        bid = base_id(st)
        if bid in SKIP_VISUAL:
            continue
        props = state_props(st)
        full = is_full_cube(bid, props)
        parsed[pos] = (bid, props, full)
        if full:
            solid.add(pos)

    quads = bytearray()
    pack = struct.Struct("<HHHBBBB").pack

    # Corner AO neighbor offsets per face (for the 4 quad corners in the exact order JS generates them!)
    # Let's define exact JS quad corner order for each face f in 0..5:
    # f=0 (+X): x=x1; corners (y0,z0), (y1,z0), (y1,z1), (y0,z1) -> signs in (Y,Z): (-,-), (+,-), (+,+), (-,+)
    # f=1 (-X): x=x0; corners (y0,z1), (y1,z1), (y1,z0), (y0,z0) -> signs in (Y,Z): (-,+), (+,+), (+,-), (-,-)
    # f=2 (+Y): y=y1; corners (x0,z0), (x0,z1), (x1,z1), (x1,z0) -> signs in (X,Z): (-,-), (-,+), (+,+), (+,-)
    # f=3 (-Y): y=y0; corners (x0,z1), (x0,z0), (x1,z0), (x1,z1) -> signs in (X,Z): (-,+), (-,-), (+,-), (+,+)
    # f=4 (+Z): z=z1; corners (x0,y0), (x1,y0), (x1,y1), (x0,y1) -> signs in (X,Y): (-,-), (+,-), (+,+), (-,+)
    # f=5 (-Z): z=z0; corners (x1,y0), (x0,y0), (x0,y1), (x1,y1) -> signs in (X,Y): (+,-), (-,-), (-,+), (+,+)
    CORNER_AXES = [
        # (n_vec, u_axis_vec, v_axis_vec, [(su, sv) for 4 corners])
        ((1, 0, 0),  (0, 1, 0), (0, 0, 1), [(-1, -1), (1, -1), (1, 1), (-1, 1)]),
        ((-1, 0, 0), (0, 1, 0), (0, 0, 1), [(-1, 1),  (1, 1),  (1, -1), (-1, -1)]),
        ((0, 1, 0),  (1, 0, 0), (0, 0, 1), [(-1, -1), (-1, 1), (1, 1), (1, -1)]),
        ((0, -1, 0), (1, 0, 0), (0, 0, 1), [(-1, 1),  (-1, -1), (1, -1), (1, 1)]),
        ((0, 0, 1),  (1, 0, 0), (0, 1, 0), [(-1, -1), (1, -1), (1, 1), (-1, 1)]),
        ((0, 0, -1), (1, 0, 0), (0, 1, 0), [(1, -1),  (-1, -1), (-1, 1), (1, 1)]),
    ]

    for (lx, ly, lz), (bid, props, full) in parsed.items():
        r, g, b, em = block_rgb_emissive(bid)
        kind = block_kind(bid)
        ckey = (r, g, b)
        cidx = palette_map.get(ckey)
        if cidx is None:
            cidx = len(palette_list)
            palette_map[ckey] = cidx
            palette_list.append([r, g, b])

        boxes = [(0, 0, 0, 4, 4, 4)] if full else block_boxes(bid, props)
        is_water = (bid == "minecraft:water")

        for (bx0, by0, bz0, bx1, by1, bz1) in boxes:
            qx = lx * 4 + bx0
            qy = ly * 4 + by0
            qz = lz * 4 + bz0
            sz_b = (bx1 - bx0 - 1) | ((by1 - by0 - 1) << 2) | ((bz1 - bz0 - 1) << 4)

            for f in range(6):
                (nx, ny, nz), (ux, uy, uz), (vx, vy, vz), signs = CORNER_AXES[f]
                # Cull outer face if flush with unit cube boundary and neighbor is solid (or same water)
                flush = (
                    (f == 0 and bx1 == 4) or (f == 1 and bx0 == 0)
                    or (f == 2 and by1 == 4) or (f == 3 and by0 == 0)
                    or (f == 4 and bz1 == 4) or (f == 5 and bz0 == 0)
                )
                npos = (lx + nx, ly + ny, lz + nz)
                if flush:
                    if npos in solid:
                        continue
                    if is_water and npos in parsed and parsed[npos][0] == "minecraft:water":
                        continue

                # Compute 4-corner voxel AO (0=brightest, 3=darkest)
                ao_byte = 0
                if flush and not em:
                    bx, by, bz = npos
                    for ci, (su, sv) in enumerate(signs):
                        s1 = 1 if (bx + ux * su, by + uy * su, bz + uz * su) in solid else 0
                        s2 = 1 if (bx + vx * sv, by + vy * sv, bz + vz * sv) in solid else 0
                        if s1 and s2:
                            ao = 3
                        else:
                            c = 1 if (bx + ux * su + vx * sv, by + uy * su + vy * sv, bz + uz * su + vz * sv) in solid else 0
                            ao = s1 + s2 + c
                        ao_byte |= (ao << (ci * 2))

                fke = f | (kind << 3) | (em << 5)
                quads.extend(pack(qx, qy, qz, sz_b, fke, ao_byte, cidx))

    raw_bytes = bytes(quads)
    co = zlib.compressobj(level=9, wbits=-15)
    deflate_raw = co.compress(raw_bytes) + co.flush()
    return base64.b64encode(deflate_raw).decode("ascii"), len(raw_bytes) // 10


# ---------------------------------------------------------------------------
# Structure definitions (all extracted cleanly from Season 2 server world)
# ---------------------------------------------------------------------------

# Anchor points for relative-pattern spawning!
FILAN_ANCHOR  = (545, 64, -372)    # Pit & Prismarine Bunker entrance (Altar + Ricardo)
HUB_ANCHOR    = (126, 64, -10)     # Central square between Church, Fort, Gate & Houses
ELVAL_ANCHOR  = (640, 104, -1575)  # Elval central market & square
ESPADA_ANCHOR = (-1032, 65, 650)   # Espada central courtyard in front of Gothic Mansion
COPPER_ANCHOR = (-415, 79, 635)    # Copper Mountain citadel & Emperor's decree chest
FORT_ANCHOR   = (556, 110, -1012)  # Unfinished Imperial Mountain Fort plateau & chests
TRACT_ANCHOR  = (268, 70, -245)    # Imperial Border Post / Wall of Honor on Hub-Filan road

STRUCTURES = [
    # --- FILAN ---
    {
        "id": "filan_library",
        "group": "Филан",
        "name": "Библиотека и Архив",
        "desc": "Двухэтажная библиотека Филана на поверхности (тёмная крыша, красный фасад, книжные полки и архив). Хорошо видна внутри со срезом по Y.",
        "anchor": FILAN_ANCHOR,
        "box": (475, 503, 61, 83, -386, -358),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "filan",
    },
    {
        "id": "filan_library_archive",
        "group": "Филан",
        "name": "Подвал-архив под библиотекой",
        "desc": "Скрытый туфовый подвал и архивный зал под библиотекой (y=30..62). Можно использовать для уцелевших сюжетных записей.",
        "anchor": FILAN_ANCHOR,
        "box": (473, 494, 30, 62, -425, -373),
        "ground_y": 64,
        "strip_underground_terrain": True,
        "in_composite": None,
    },
    {
        "id": "filan_library_full",
        "group": "Филан",
        "name": "Библиотека + Подвал-архив",
        "desc": "Библиотека вместе с её подземным туфовым подвалом (y=30..83). Используй срез Y, чтобы заглянуть и на этажи, и в подвал.",
        "anchor": FILAN_ANCHOR,
        "box": (473, 503, 30, 83, -425, -358),
        "ground_y": 64,
        "strip_underground_terrain": True,
        "in_composite": None,
    },
    {
        "id": "filan_dark_hall",
        "group": "Филан",
        "name": "Тёмный зал (дом игрока)",
        "desc": "Деревянно-сланцевый дом рядом с площадью и входом в бункер. Аккуратная форма, легко превращается в атмосферную руину.",
        "anchor": FILAN_ANCHOR,
        "box": (516, 537, 61, 80, -394, -364),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "filan",
    },
    {
        "id": "filan_dragon_lair",
        "group": "Филан",
        "name": "Круглая башня (логово драконорожденного)",
        "desc": "Каменная круглая постройка игрока-драконорожденного прямо перед ямой бункера.",
        "anchor": FILAN_ANCHOR,
        "box": (510, 529, 60, 75, -365, -347),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "filan",
    },
    {
        "id": "filan_embassy",
        "group": "Филан",
        "name": "Посольство Серебряного ордена",
        "desc": "Сторожка и каменный дворик со знамёнами ордена (в руинах станет отсылкой к Серебряному ордену).",
        "anchor": FILAN_ANCHOR,
        "box": (552, 585, 61, 78, -433, -402),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "filan",
    },
    {
        "id": "filan_south_gate",
        "group": "Филан",
        "name": "Южные ворота, мост и внешние стены",
        "desc": "Главный вход в Филан с юга: высокие внешние стены с арками и зубцами, ворота и короткий каменный мост к площади перед библиотекой.",
        "anchor": FILAN_ANCHOR,
        "box": (477, 514, 59, 77, -350, -327),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "strip_purple_markers": True,
        "in_composite": "filan",
    },
    {
        "id": "filan_outer_wall",
        "group": "Филан",
        "name": "Внешняя стена Филана (юг)",
        "desc": "Участок высокой внешней крепостной стены Филана с арками и угловым бастионом вдоль южного берега.",
        "anchor": FILAN_ANCHOR,
        "box": (515, 568, 59, 76, -346, -334),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "filan",
    },
    {
        "id": "filan_bunker_top",
        "group": "Бункер Филана",
        "name": "Яма + 1-й (верхний) этаж бункера",
        "desc": "Открытая яма перед призмариновыми воротами (место Рикардо и алтаря) и весь 1-й этаж бункера (y=47..63). Двигай ползунок Y вниз, чтобы срезать потолок!",
        "anchor": FILAN_ANCHOR,
        "box": (525, 607, 47, 63, -410, -356),
        "ground_y": 64,
        "strip_underground_terrain": True,
        "in_composite": "filan",
    },
    {
        "id": "filan_bunker_mid",
        "group": "Бункер Филана",
        "name": "2-й (средний) этаж бункера",
        "desc": "Второй ярус призмаринового бункера (y=18..32): коридоры и два крупных зала — заготовка под новые комнаты.",
        "anchor": FILAN_ANCHOR,
        "box": (528, 625, 18, 32, -426, -336),
        "ground_y": 64,
        "strip_underground_terrain": True,
        "in_composite": None,
    },
    {
        "id": "filan_bunker_deep",
        "group": "Бункер Филана",
        "name": "3-й (нижний) высокий зал бункера",
        "desc": "Глубокий призмариновый зал высотой 22 блока (y=-12..12) с редстоун-разводкой у шахты — заготовка под финальную комнату с Осколком чистоты.",
        "anchor": FILAN_ANCHOR,
        "box": (532, 575, -12, 12, -409, -351),
        "ground_y": 64,
        "strip_underground_terrain": True,
        "in_composite": None,
    },
    {
        "id": "filan_bunker_all",
        "group": "Бункер Филана",
        "name": "Весь бункер (все 3 этажа + шахта)",
        "desc": "Полный 3-уровневый комплекс из призмарина (y=-12..62) целиком, без лишней породы вокруг — крути и срезай этажи ползунком Y.",
        "anchor": FILAN_ANCHOR,
        "box": (525, 625, -12, 62, -426, -336),
        "ground_y": 64,
        "strip_underground_terrain": True,
        "in_composite": None,
    },

    # --- HUB / CENTER ---
    {
        "id": "hub_church",
        "group": "Центр (Хаб)",
        "name": "Церковь",
        "desc": "Средневековая церковь с каменным нефом и высокой деревянной колокольней (северо-запад Хаба).",
        "anchor": HUB_ANCHOR,
        "box": (67, 94, 61, 89, -43, -19),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "hub",
    },
    {
        "id": "hub_coast_fort",
        "group": "Центр (Хаб)",
        "name": "Башня-форт у берега",
        "desc": "Каменная береговая башня с площадкой между церковью и северными воротами.",
        "anchor": HUB_ANCHOR,
        "box": (95, 119, 61, 78, -39, -17),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "hub",
    },
    {
        "id": "hub_north_gate",
        "group": "Центр (Хаб)",
        "name": "Северные ворота и мост",
        "desc": "Надвратная башня со стенами и фрагментом деревянного моста на входе в Хаб.",
        "anchor": HUB_ANCHOR,
        "box": (129, 156, 60, 77, -46, -15),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "hub",
    },
    {
        "id": "hub_house_west",
        "group": "Центр (Хаб)",
        "name": "Деревянный дом у речки",
        "desc": "Обычный жилой дом в западной части Хаба (хорош как один из разрушенных домиков вокруг площади).",
        "anchor": HUB_ANCHOR,
        "box": (81, 100, 61, 82, -13, 8),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "hub",
    },
    {
        "id": "hub_hotel",
        "group": "Центр (Хаб)",
        "name": "Отель (дом в центре)",
        "desc": "Деревянное здание с плоской/двускатной крышей в центре Хаба.",
        "anchor": HUB_ANCHOR,
        "box": (111, 128, 61, 84, 15, 32),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "hub",
    },
    {
        "id": "hub_gazebo",
        "group": "Центр (Хаб)",
        "name": "Каменная беседка / павильон",
        "desc": "Небольшой каменный павильон с решётчатым сводом на востоке Хаба.",
        "anchor": HUB_ANCHOR,
        "box": (152, 167, 61, 78, 20, 39),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "hub",
    },
    {
        "id": "hub_beach_house",
        "group": "Центр (Хаб)",
        "name": "Домик у пристани",
        "desc": "Небольшой домик с пирамидальной крышей на восточном берегу Хаба.",
        "anchor": HUB_ANCHOR,
        "box": (162, 177, 61, 79, -3, 15),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "hub",
    },
    {
        "id": "hub_kuiper_belt",
        "group": "Центр (Хаб)",
        "name": "Усадьба «Пояс Койпера» (дом hazmas1)",
        "desc": "Укреплённая усадьба учёного hazmas1 на южном холме Хаба с прудиками и защитным периметром. Здесь найдены его 3 дневника об Аметисте (обрываются на 29-й день крестами ✘✘✘).",
        "anchor": HUB_ANCHOR,
        "box": (138, 186, 72, 104, 86, 125),
        "ground_y": 80,
        "strip_underground_terrain": False,
        "keep_amethyst": True,
        "in_composite": None,
    },

    # --- ELVAL (mountain city, 8 key buildings) ---
    {
        "id": "elval_hall",
        "group": "Эльваль",
        "name": "Великий зал Эльваля",
        "desc": "Главный северный зал / ратуша с двойным каменным дымоходом, верандой и дозорной башней на вершине Эльваля.",
        "anchor": ELVAL_ANCHOR,
        "box": (597, 661, 114, 149, -1677, -1643),
        "ground_y": 120,
        "strip_underground_terrain": False,
        "in_composite": "elval",
    },
    {
        "id": "elval_mid_house",
        "group": "Эльваль",
        "name": "Сланцевый дом с дымоходом",
        "desc": "Уютный горный дом с крышей из тёмного сланца и каменным дымоходом между Великим залом и площадью.",
        "anchor": ELVAL_ANCHOR,
        "box": (634, 659, 102, 128, -1613, -1590),
        "ground_y": 107,
        "strip_underground_terrain": False,
        "in_composite": "elval",
    },
    {
        "id": "elval_market",
        "group": "Эльваль",
        "name": "Центральная площадь и рынок",
        "desc": "Центр Эльваля: торговые ряды, каменная лестница, сланцевая лавка и мощёная площадь.",
        "anchor": ELVAL_ANCHOR,
        "box": (623, 671, 96, 125, -1592, -1550),
        "ground_y": 103,
        "strip_underground_terrain": False,
        "in_composite": "elval",
    },
    {
        "id": "elval_manor",
        "group": "Эльваль",
        "name": "Усадьба-архив на утёсе",
        "desc": "Тёмносланцевая усадьба на восточном краю Эльваля — именно здесь в бочке нашёлся потерянный 10-страничный дневник рыцаря Серебряного ордена!",
        "anchor": ELVAL_ANCHOR,
        "box": (672, 703, 97, 128, -1591, -1548),
        "ground_y": 103,
        "strip_underground_terrain": False,
        "in_composite": "elval",
    },
    {
        "id": "elval_south_gate",
        "group": "Эльваль",
        "name": "Южные ворота и мост через обрыв",
        "desc": "Двухбашенные деревянно-каменные ворота на въезде в Эльваль и высокий каменный мост.",
        "anchor": ELVAL_ANCHOR,
        "box": (643, 672, 88, 122, -1559, -1505),
        "ground_y": 102,
        "strip_underground_terrain": False,
        "in_composite": "elval",
    },
    {
        "id": "elval_river_house",
        "group": "Эльваль",
        "name": "Речной дом с башенкой у ручья",
        "desc": "Двухэтажный сланцевый дом с деревянной башенкой прямо на берегу горного ручья.",
        "anchor": ELVAL_ANCHOR,
        "box": (597, 624, 93, 124, -1569, -1543),
        "ground_y": 100,
        "strip_underground_terrain": False,
        "in_composite": "elval",
    },
    {
        "id": "elval_sw_manor",
        "group": "Эльваль",
        "name": "П-образная горная усадьба",
        "desc": "Просторная деревянно-каменная усадьба с внутренним двориком в юго-западной части Эльваля.",
        "anchor": ELVAL_ANCHOR,
        "box": (575, 601, 93, 122, -1555, -1524),
        "ground_y": 100,
        "strip_underground_terrain": False,
        "in_composite": "elval",
    },
    {
        "id": "elval_west_dome",
        "group": "Эльваль",
        "name": "Западный круглый дом-шале",
        "desc": "Небольшая круглая постройка с купольной деревянно-каменной крышей на западной окраине Эльваля.",
        "anchor": ELVAL_ANCHOR,
        "box": (550, 572, 95, 121, -1564, -1540),
        "ground_y": 101,
        "strip_underground_terrain": False,
        "in_composite": "elval",
    },

    # --- ESPADA (player nation from lore.md, 6 key buildings) ---
    {
        "id": "espada_mansion",
        "group": "Эспада",
        "name": "Готический особняк с башнями",
        "desc": "Главное здание Эспады: крупный двухэтажный особняк из тёмного сланца и дерева с башенками, балконами и двориком.",
        "anchor": ESPADA_ANCHOR,
        "box": (-1077, -1034, 62, 104, 646, 692),
        "ground_y": 65,
        "strip_underground_terrain": False,
        "in_composite": "espada",
    },
    {
        "id": "espada_north_house",
        "group": "Эспада",
        "name": "Северный фахверковый особняк",
        "desc": "Красивый двухэтажный дом с тёмной крышей, деревянной башенкой и колодцем на севере Эспады.",
        "anchor": ESPADA_ANCHOR,
        "box": (-1072, -1043, 62, 91, 583, 608),
        "ground_y": 65,
        "strip_underground_terrain": False,
        "in_composite": "espada",
    },
    {
        "id": "espada_pavilion",
        "group": "Эспада",
        "name": "Каменная арочная ротонда",
        "desc": "Симметричная открытая ротонда из каменных арок в центре Эспады — отличный ориентир на площади.",
        "anchor": ESPADA_ANCHOR,
        "box": (-1014, -992, 62, 80, 609, 631),
        "ground_y": 65,
        "strip_underground_terrain": False,
        "in_composite": "espada",
    },
    {
        "id": "espada_white_house",
        "group": "Эспада",
        "name": "Белокаменный дом",
        "desc": "Аккуратный средневековый дом с белыми стенами и светлой крышей на востоке Эспады.",
        "anchor": ESPADA_ANCHOR,
        "box": (-987, -964, 62, 79, 628, 649),
        "ground_y": 65,
        "strip_underground_terrain": False,
        "in_composite": "espada",
    },
    {
        "id": "espada_pier_gate",
        "group": "Эспада",
        "name": "Сланцевая стена и южные ворота",
        "desc": "Тёмносланцевая набережная стена с деревянными воротами и пристанью на южном берегу Эспады.",
        "anchor": ESPADA_ANCHOR,
        "box": (-1046, -1016, 60, 84, 686, 712),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": "espada",
    },
    {
        "id": "espada_south_fort",
        "group": "Эспада",
        "name": "Южная застава с круглой башней",
        "desc": "Укреплённая застава Эспады на южном холме (через залив): круглая башня, дом стражи и мост на склон.",
        "anchor": ESPADA_ANCHOR,
        "box": (-1035, -996, 63, 108, 796, 834),
        "ground_y": 72,
        "strip_underground_terrain": False,
        "in_composite": "espada",
    },

    # --- IMPERIAL NORTHERN MOUNTAIN FORT (unfinished fort-mine from lore.md!) ---
    {
        "id": "imperial_fort_gates",
        "group": "Империя — Северный горный форт",
        "name": "Ворота и бастион Имперского форта",
        "desc": "Монументальные южные ворота недостроенной горной крепости-шахты Империи (каменный кирпич, вощёная медь, оранжевые витражи, зубцы и внутренняя стена на перевале к северу от Филана).",
        "anchor": FORT_ANCHOR,
        "box": (520, 605, 80, 122, -1005, -942),
        "ground_y": 94,
        "strip_underground_terrain": False,
        "in_composite": None,
    },
    {
        "id": "imperial_fort_full",
        "group": "Империя — Северный горный форт",
        "name": "Имперский горный форт (весь комплекс)",
        "desc": "Полная недостроенная цитадель-шахта Империи на срезанной вершине горы (123×43×153, y=110): южные ворота, бастион, гигантское плато из каменного кирпича и 2 пустых строительных сундука.",
        "anchor": FORT_ANCHOR,
        "box": (498, 620, 80, 122, -1092, -940),
        "ground_y": 110,
        "strip_underground_terrain": False,
        "in_composite": None,
    },

    # --- CULT OF THE COPPER GOD (artificial Copper Mountain, 227k waxed copper!) ---
    {
        "id": "copper_citadel",
        "group": "Культ Бога Меди (Медная гора)",
        "name": "Медная цитадель и сундук Императора",
        "desc": "Главный монолит Культа Бога Меди посреди искусственной Медной горы (227 тыс. блоков меди!): пирамида-купол из окисленной меди, цветной фриз и сундук с указом «От Императора».",
        "anchor": COPPER_ANCHOR,
        "box": (-442, -388, 60, 108, 615, 665),
        "ground_y": 79,
        "strip_underground_terrain": False,
        "in_composite": "copper",
    },
    {
        "id": "copper_under_temple",
        "group": "Культ Бога Меди (Медная гора)",
        "name": "Подземный храм Бога Меди и детектор Аметиста",
        "desc": "Скрытое святилище глубоко под Медной горой (y=18..40): алтарь «Пожертвования Для Бога Меди», 109 громоотводов, 27 незеритовых блоков и схема детектора энергии аметиста. Режь ползунком Y!",
        "anchor": COPPER_ANCHOR,
        "box": (-422, -372, 18, 40, 660, 698),
        "ground_y": 26,
        "strip_underground_terrain": True,
        "strip_solid_copper_shell": True,
        "in_composite": "copper",
    },
    {
        "id": "copper_ami_outpost",
        "group": "Культ Бога Меди (Медная гора)",
        "name": "База Ами на медном утёсе",
        "desc": "Укреплённый каменный форпост на западном уступе Медной горы с табличками «БАЗА АМИ НЕ ВХОДИТ» и нотными блоками.",
        "anchor": COPPER_ANCHOR,
        "box": (-468, -445, 94, 118, 635, 658),
        "ground_y": 101,
        "strip_underground_terrain": False,
        "in_composite": "copper",
    },
    {
        "id": "copper_north_base",
        "group": "Культ Бога Меди (Медная гора)",
        "name": "Северная терраса Медной горы",
        "desc": "Северная производственная площадка культистов в Медной горе с рядами печей, складами и мощёной террасой.",
        "anchor": COPPER_ANCHOR,
        "box": (-438, -398, 86, 115, 498, 545),
        "ground_y": 97,
        "strip_underground_terrain": False,
        "in_composite": "copper",
    },

    # --- HUB–FILAN TRACT & RIFT (0, 0) ---
    {
        "id": "rift_zero",
        "group": "Тракт Хаб — Филан и Разлом",
        "name": "Разлом «Нулевые координаты» (0, 0)",
        "desc": "Изначальный эпицентр аметистового раскола прямо у ворот Хаба (0, 0): тёмный сланец, обсидиан, плачущий обсидиан, аметист, мох и табличка «Лишь Илюзия Возможности Победы».",
        "anchor": (0, 64, 0),
        "box": (-32, 20, 48, 84, -32, 30),
        "ground_y": 64,
        "strip_underground_terrain": False,
        "in_composite": None,
    },
    {
        "id": "tract_imperial_post",
        "group": "Тракт Хаб — Филан и Разлом",
        "name": "Имперская застава «Стена Почёта»",
        "desc": "Главный пограничный пост на развилке тракта между Вольным городом Хаб и Филаном: арки, списки «Элиты Империи», вишнёвая роща и вербовочный щит Серебряного ордена.",
        "anchor": TRACT_ANCHOR,
        "box": (256, 280, 64, 84, -264, -230),
        "ground_y": 70,
        "strip_underground_terrain": False,
        "in_composite": None,
    },
    {
        "id": "tract_lapsha_bunker",
        "group": "Тракт Хаб — Филан и Разлом",
        "name": "Дом Лапши и Бункер «Последние выжившие»",
        "desc": "Синяя постройка на утёсе с каменной лестницей и спрятанный глубоко под ней подземный бункер выживших (y=40..66) на дороге из Хаба. Режь ползунком Y!",
        "anchor": TRACT_ANCHOR,
        "box": (144, 176, 40, 94, -134, -80),
        "ground_y": 66,
        "strip_underground_terrain": True,
        "in_composite": None,
    },
    {
        "id": "tract_elorais_bunker",
        "group": "Тракт Хаб — Филан и Разлом",
        "name": "Бункер Элорайс на Имперском тракте",
        "desc": "Замаскированный под трактом подземный бункер из окисленной меди («БУНКЕР ЭЛОРАЙС / ПОСЛЕДНЯЯ ВЫЖИВШАЯ») между Хабом и заставой. Режь ползунком Y!",
        "anchor": TRACT_ANCHOR,
        "box": (276, 312, 58, 88, -214, -172),
        "ground_y": 72,
        "strip_underground_terrain": True,
        "in_composite": None,
    },

    # --- STANDALONE POIs (truly independent builds outside the cities) ---
    {
        "id": "poi_copper_factory",
        "group": "Отдельные локации (мир)",
        "name": "Завод изучения аметиста",
        "desc": "Разрушенный медный завод с трубами к северу от Филана, из центра которого вырвалась аметистовая сфера (упоминается в «Суд. Дело №1»). Отдельная крупная аномалия!",
        "anchor": (550, 65, -521),
        "box": (522, 578, 61, 108, -546, -496),
        "ground_y": 65,
        "strip_underground_terrain": False,
        "in_composite": None,
    },
    {
        "id": "poi_keri_house",
        "group": "Отдельные локации (мир)",
        "name": "Усадьба Кери (Арсения)",
        "desc": "Аккуратный деревянный дом с тёмной двускатной крышей на северо-востоке за Филаном (869, -603) — уединённое владение Арсения из ЧС Эспады.",
        "anchor": (863, 66, -601),
        "box": (850, 876, 63, 79, -616, -586),
        "ground_y": 66,
        "strip_underground_terrain": False,
        "in_composite": None,
    },
    {
        "id": "poi_forest_shrine",
        "group": "Отдельные локации (мир)",
        "name": "Горная лаборатория / домик в лесу",
        "desc": "Каменный домик с окислившейся медной крышей, книжными полками и следами аметиста на тропинке (1103, -545). Уже выглядит как готовая атмосферная малая руина.",
        "anchor": (1100, 104, -554),
        "box": (1084, 1116, 100, 127, -571, -537),
        "ground_y": 104,
        "strip_underground_terrain": False,
        "in_composite": None,
    },
    {
        "id": "poi_dark_cottage",
        "group": "Отдельные локации (мир)",
        "name": "Сланцевая усадьба и круглый алтарь",
        "desc": "Аккуратный дом с крутой крышей из тёмного сланца и круглой каменной площадкой рядом (5119, 4527). Очень чистая форма, легко вписать в любой лес.",
        "anchor": (5108, 67, 4527),
        "box": (5085, 5131, 64, 88, 4511, 4543),
        "ground_y": 67,
        "strip_underground_terrain": False,
        "in_composite": None,
    },
    {
        "id": "poi_radio_bunker",
        "group": "Отдельные локации (мир)",
        "name": "Воронка и подземная радиостанция",
        "desc": "Снаружи — лишь кратер от взрыва, а глубоко под ним (y=38..48) спрятан медный бункер с табличкой «Радио степени заражения» (85, -686). Режь ползунком Y!",
        "anchor": (85, 72, -686),
        "box": (68, 101, 35, 82, -703, -669),
        "ground_y": 72,
        "strip_underground_terrain": True,
        "in_composite": None,
    },
]


def strip_underground_rock(blocks: dict, surface_y: int) -> dict:
    """For subterranean structures (bunker / basement), drop natural stone/dirt/ore below surface_y
    so the rooms are cleanly visible from outside in 3D, keeping surface grass/building blocks intact."""
    out = {}
    for (x, y, z), st in blocks.items():
        bid = base_id(st)
        if y < surface_y - 2 and bid in NATURAL_TERRAIN and bid != "minecraft:water":
            continue
        out[(x, y, z)] = st
    return out


def strip_solid_copper_shell(blocks: dict) -> dict:
    """For subterranean Copper God temple carved inside solid waxed_copper_block mountain:
    drop buried waxed_copper_block unless adjacent (within 1 block) to air or a non-shell block."""
    SHELL = "minecraft:waxed_copper_block"
    out = {}
    for (x, y, z), st in blocks.items():
        if base_id(st) != SHELL:
            out[(x, y, z)] = st
            continue
        keep = False
        for dx, dy, dz in ((1,0,0),(-1,0,0),(0,1,0),(0,-1,0),(0,0,1),(0,0,-1)):
            nb = blocks.get((x + dx, y + dy, z + dz))
            if nb is None or base_id(nb) != SHELL:
                keep = True
                break
        if keep:
            out[(x, y, z)] = st
    return out


def strip_amethyst_roads(blocks: dict) -> dict:
    """Optionally clean stray amethyst blocks on Hub roads for cleaner baseline inspection."""
    out = {}
    for pos, st in blocks.items():
        bid = base_id(st)
        if "amethyst" in bid:
            out[pos] = "minecraft:cobblestone"
        else:
            out[pos] = st
    return out


# ---------------------------------------------------------------------------
# Export all books from scanned regions into books.md
# ---------------------------------------------------------------------------

def extract_text_component(raw) -> str:
    if raw is None:
        return ""
    if isinstance(raw, str):
        s = raw.strip()
        if not s:
            return ""
        if s.startswith("{") or s.startswith("[") or s.startswith('"'):
            try:
                return extract_text_component(json.loads(s))
            except Exception:
                return s
        return s
    if isinstance(raw, list):
        return "".join(extract_text_component(x) for x in raw)
    if isinstance(raw, dict):
        parts = []
        if "text" in raw:
            parts.append(str(raw["text"]))
        if "raw" in raw:
            parts.append(extract_text_component(raw["raw"]))
        if "extra" in raw:
            parts.append(extract_text_component(raw["extra"]))
        return "".join(parts)
    return str(raw)


def book_from_item(item: dict):
    if not isinstance(item, dict):
        return None
    iid = item.get("id", "")
    if iid not in ("minecraft:written_book", "minecraft:writable_book"):
        return None
    comps = item.get("components", {})
    if isinstance(comps, dict):
        wb = comps.get("minecraft:written_book_content")
        if isinstance(wb, dict):
            return {
                "title": extract_text_component(wb.get("title", "")).strip() or "(без названия)",
                "author": str(wb.get("author", "")).strip() or "(не подписана)",
                "pages": [extract_text_component(p) for p in wb.get("pages", [])],
            }
        wb2 = comps.get("minecraft:writable_book_content")
        if isinstance(wb2, dict):
            return {
                "title": "(книга с пером)",
                "author": "(не подписана)",
                "pages": [extract_text_component(p) for p in wb2.get("pages", [])],
            }
    return None


def export_books(world_dir: Path):
    # Scan regions -3..2 (-1536..1535) for block entities only (very fast!)
    skip_for_books = SKIP_BLOCK_KEYS | {"sections"}
    books = []
    for rx in range(-3, 3):
        for rz in range(-3, 3):
            p = world_dir / "region" / f"r.{rx}.{rz}.mca"
            if not p.exists():
                continue
            data = p.read_bytes()
            if len(data) < 8192:
                continue
            for idx in range(1024):
                entry = struct.unpack_from(">I", data, idx * 4)[0]
                if entry == 0:
                    continue
                off = (entry >> 8) * 4096
                if off == 0 or off + 5 > len(data):
                    continue
                ln = struct.unpack_from(">I", data, off)[0]
                comp = data[off + 4]
                raw = data[off + 5 : off + 4 + ln]
                try:
                    nbt_b = zlib.decompress(raw) if comp == 2 else gzip.decompress(raw) if comp == 1 else raw
                    ch = parse_nbt(nbt_b, skip_for_books)
                except Exception:
                    continue
                if not isinstance(ch, dict):
                    continue
                for be in (ch.get("block_entities", []) or []):
                    if not isinstance(be, dict):
                        continue
                    bx, by, bz = be.get("x", 0), be.get("y", 0), be.get("z", 0)
                    bid = be.get("id", "")
                    if bid == "minecraft:lectern":
                        b = book_from_item(be.get("Book"))
                        if b:
                            books.append((bx, by, bz, bid, b))
                    if isinstance(be.get("Items"), list):
                        for it in be["Items"]:
                            b = book_from_item(it)
                            if b:
                                books.append((bx, by, bz, bid, b))

    # Deduplicate by text content (prefer signed written_book over unsigned writable draft)
    dedup = {}
    for bx, by, bz, bid, b in books:
        full_txt = "\n".join(b["pages"]).strip()
        if not full_txt:
            continue
        key = full_txt
        if key not in dedup:
            dedup[key] = {"title": b["title"], "author": b["author"], "pages": b["pages"], "locs": []}
        elif dedup[key]["author"] == "(не подписана)" and b["author"] != "(не подписана)":
            dedup[key]["title"] = b["title"]
            dedup[key]["author"] = b["author"]
        dedup[key]["locs"].append((bx, by, bz, bid.replace("minecraft:", "")))

    # Classify
    canon_sanchar = []
    player_lore = []
    other_misc = []

    for item in dedup.values():
        t = item["title"].lower()
        a = item["author"].lower()
        txt = "\n".join(item["pages"]).lower()
        if a == "sanchar":
            canon_sanchar.append(item)
        elif any(w in txt for w in ("аметист", "импери", "разлом", "пояс койпера", "светокамень", "серебряного ордена")):
            player_lore.append(item)
        else:
            other_misc.append(item)

    def fmt_loc(locs):
        parts = []
        for x, y, z, src in locs[:3]:
            place = "Филан" if (460 <= x <= 630 and -450 <= z <= -320) else "Хаб/Центр" if (-40 <= x <= 360 and -400 <= z <= 170) else "мир"
            parts.append(f"`({x}, {y}, {z})` [{place}, {src}]")
        if len(locs) > 3:
            parts.append(f"и ещё {len(locs) - 3} копий")
        return ", ".join(parts)

    lines = [
        "# Книги из мира сервера (2-й сезон)",
        "",
        "Извлечено из чанков в пределах ±1536 блоков (дубликаты свёрнуты).",
        "",
        "- **Раздел 1** — книги с подписью `Sanchar` (канон / частичный канон).",
        "- **Раздел 2** — дневники и догадки игроков про Аметист, Империю и разломы (по лору — теории игроков, не официальный канон).",
        "- **Раздел 3** — прочие / шуточные книги для полноты архива.",
        "",
    ]

    def write_section(heading, items, collapse_long=False):
        lines.append(f"## {heading}")
        lines.append("")
        if not items:
            lines.append("_Пусто._\n")
            return
        for it in sorted(items, key=lambda x: (x["title"], x["author"])):
            lines.append(f"### «{it['title']}» — {it['author']}")
            lines.append(f"- **Где найдено:** {fmt_loc(it['locs'])}")
            lines.append(f"- **Страниц:** {len(it['pages'])}")
            lines.append("")
            non_empty = [p.strip() for p in it["pages"] if p.strip()]
            # Collapse spammy repeated pages (like 100 identical pages)
            if collapse_long and len(non_empty) > 5 and len(set(non_empty)) <= 2:
                lines.append(f"> _(Повторяющийся текст ×{len(non_empty)} стр.: «{non_empty[0][:120]}»)_")
                lines.append("")
                continue
            for idx, page in enumerate(it["pages"], 1):
                if not page.strip():
                    continue
                lines.append(f"**Стр. {idx}:**")
                for pl in page.splitlines():
                    lines.append(f"> {pl}")
                lines.append("")
            lines.append("---")
            lines.append("")

    write_section("1. Книги от Sanchar (канон / частичный канон)", canon_sanchar)
    write_section("2. Догадки и дневники игроков об Аметисте и мире", player_lore)
    write_section("3. Прочие и мемные книги", other_misc, collapse_long=True)

    out_md = HERE / "books.md"
    out_md.write_text("\n".join(lines), encoding="utf-8")
    print(f"Wrote {out_md} ({len(canon_sanchar)} Sanchar, {len(player_lore)} player lore, {len(other_misc)} misc)")


# ---------------------------------------------------------------------------
# Main extraction + composite pattern builder + viewer generator
# ---------------------------------------------------------------------------

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--world", type=Path, default=DEFAULT_WORLD)
    ap.add_argument("--skip-books", action="store_true")
    args = ap.parse_args()

    STRUCT_DIR.mkdir(parents=True, exist_ok=True)
    if not args.skip_books:
        export_books(args.world)

    wr = WorldReader(args.world)
    palette_map = {}
    palette_list = []

    catalogue_items = []
    extracted_raw = {}  # id -> (spec, world_blocks_dict)

    for spec in STRUCTURES:
        x0, x1, y0, y1, z0, z1 = spec["box"]
        raw = wr.extract_box(x0, x1, y0, y1, z0, z1)
        if spec["strip_underground_terrain"]:
            raw = strip_underground_rock(raw, spec["ground_y"])
        if spec.get("strip_solid_copper_shell"):
            raw = strip_solid_copper_shell(raw)
        if spec["group"] == "Центр (Хаб)" and not spec.get("keep_amethyst"):
            raw = strip_amethyst_roads(raw)
        if spec.get("strip_purple_markers"):
            raw = {p: st for p, st in raw.items() if "magenta" not in st and "purple" not in st and "amethyst" not in st}

        extracted_raw[spec["id"]] = (spec, raw)

        # Save raw structure JSON with full block states (relative to box min corner + ground_y)
        ax, ay, az = spec["anchor"]
        cx_mid = (x0 + x1) // 2
        cz_mid = (z0 + z1) // 2
        rel_dx = cx_mid - ax
        rel_dz = cz_mid - az

        # Compact structure file for future mod ruinifier / Blueprint loader
        state_pal = []
        state_idx = {}
        entries = []
        for (wx, wy, wz), st in sorted(raw.items()):
            si = state_idx.get(st)
            if si is None:
                si = len(state_pal)
                state_idx[st] = si
                state_pal.append(st)
            entries.append([wx - x0, wy - spec["ground_y"], wz - z0, si])

        struct_obj = {
            "id": spec["id"],
            "name": spec["name"],
            "group": spec["group"],
            "world_box": [x0, x1, y0, y1, z0, z1],
            "ground_y": spec["ground_y"],
            "anchor_world": [ax, ay, az],
            "offset_from_anchor": [x0 - ax, y0 - ay, z0 - az],
            "center_offset_from_anchor": [rel_dx, rel_dz],
            "size": [x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1],
            "palette": state_pal,
            "blocks": entries,
        }
        (STRUCT_DIR / f"{spec['id']}.json").write_text(
            json.dumps(struct_obj, ensure_ascii=False, separators=(",", ":")),
            encoding="utf-8",
        )

        # Build local-origin dict for 3D viewer
        local_blocks = {(wx - x0, wy - y0, wz - z0): st for (wx, wy, wz), st in raw.items()}
        b64_mesh, n_quads = build_mesh_payload(local_blocks, palette_map, palette_list)

        # Top building materials for UI info
        mat_cnt = Counter(
            base_id(st).replace("minecraft:", "")
            for st in raw.values()
            if block_kind(base_id(st)) != 1
        )
        top_mats = [f"{k} ({v})" for k, v in mat_cnt.most_common(6)]

        catalogue_items.append({
            "id": spec["id"],
            "group": spec["group"],
            "name": spec["name"],
            "desc": spec["desc"],
            "size": [x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1],
            "world_y_min": y0,
            "world_y_max": y1,
            "ground_y": spec["ground_y"],
            "world_center": [cx_mid, cz_mid],
            "offset": [rel_dx, rel_dz],
            "blocks": len(raw),
            "quads": n_quads,
            "materials": top_mats,
            "mesh": b64_mesh,
            "footprints": [],
        })
        print(f"Extracted {spec['id']:22s}: {x1-x0+1:3d}x{y1-y0+1:2d}x{z1-z0+1:3d} | {len(raw):6d} blocks | {n_quads:6d} quads | offset=({rel_dx:+4d}, {rel_dz:+4d})")

    # Build the 4 composite relative-pattern scenes (Filan, Hub, Elval, Espada)!
    composites = [
        (
            "composite_filan",
            "Композиции (паттерн сервера)",
            "Филан — комплексная схема",
            "Все выбранные постройки Филана на их реальных взаимных смещениях от якоря (яма + алтарь + вход в бункер).",
            "filan",
            FILAN_ANCHOR,
        ),
        (
            "composite_hub",
            "Композиции (паттерн сервера)",
            "Центр (Хаб) — комплексная схема",
            "Отобранные «обычные» постройки Центра (Церковь, форт, северные ворота с мостом и 4 домика) на их реальных взаимных позициях.",
            "hub",
            HUB_ANCHOR,
        ),
        (
            "composite_elval",
            "Композиции (паттерн сервера)",
            "Эльваль — комплексная схема",
            "Горный город Эльваль: все 8 ключевых построек (Великий зал, усадьба-архив с дневником Ордена, рынок, южные ворота с мостом и дома) на их реальных взаимных смещениях!",
            "elval",
            ELVAL_ANCHOR,
        ),
        (
            "composite_espada",
            "Композиции (паттерн сервера)",
            "Эспада — комплексная схема",
            "Город Эспада: все 6 ключевых построек (Готический особняк, северный фахверковый дом, каменная ротонда, белокаменный дом, набережные ворота и южная застава с круглой башней) на их реальных позициях!",
            "espada",
            ESPADA_ANCHOR,
        ),
        (
            "composite_copper_cult",
            "Композиции (паттерн сервера)",
            "Медная гора (Культ Бога Меди) — комплексная схема",
            "Весь комплекс Культа Бога Меди в искусственной Медной горе: Медная цитадель, подземный храм Бога Меди с детектором аметиста, база Ами на утёсе и северная терраса на реальных взаимных позициях!",
            "copper",
            COPPER_ANCHOR,
        ),
    ]

    comp_entries = []
    for cid, cgroup, cname, cdesc, ctag, anchor in composites:
        members = [extracted_raw[s["id"]] for s in STRUCTURES if s.get("in_composite") == ctag]
        merged = {}
        min_x = min_y = min_z = 10**9
        max_x = max_y = max_z = -10**9
        for spec, raw in members:
            for (wx, wy, wz), st in raw.items():
                merged[(wx, wy, wz)] = st
                if wx < min_x: min_x = wx
                if wy < min_y: min_y = wy
                if wz < min_z: min_z = wz
                if wx > max_x: max_x = wx
                if wy > max_y: max_y = wy
                if wz > max_z: max_z = wz

        local_blocks = {(wx - min_x, wy - min_y, wz - min_z): st for (wx, wy, wz), st in merged.items()}
        b64_mesh, n_quads = build_mesh_payload(local_blocks, palette_map, palette_list)

        # Save footprint boxes for overlay labels in the 3D scene!
        ax, ay, az = anchor
        footprints = []
        for spec, _ in members:
            x0, x1, y0, y1, z0, z1 = spec["box"]
            cx_m, cz_m = (x0 + x1) // 2, (z0 + z1) // 2
            footprints.append({
                "name": spec["name"],
                "box": [x0 - min_x, y0 - min_y, z0 - min_z, x1 - min_x + 1, y1 - min_y + 1, z1 - min_z + 1],
                "offset": [cx_m - ax, cz_m - az],
            })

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
            "blocks": len(merged),
            "quads": n_quads,
            "materials": [f"{f['name']} ({f['offset'][0]:+d}, {f['offset'][1]:+d})" for f in footprints],
            "mesh": b64_mesh,
            "footprints": footprints,
            "anchor_local": [ax - min_x, ay - min_y, az - min_z],
        })
        print(f"Composite {cid:20s}: {max_x-min_x+1:3d}x{max_y-min_y+1:2d}x{max_z-min_z+1:3d} | {len(merged):6d} blocks | {n_quads:6d} quads")

    # Put composites first in the viewer list!
    all_entries = comp_entries + catalogue_items
    payload = {"palette": palette_list, "items": all_entries}

    tpl = HERE / "viewer.html.in"
    if tpl.exists():
        html = tpl.read_text(encoding="utf-8").replace(
            "__DATA__", json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
        )
        out_html = HERE / "index.html"
        out_html.write_text(html, encoding="utf-8")
        print(f"Wrote {out_html} ({out_html.stat().st_size / 1024:.1f} KB, palette={len(palette_list)} colors)")
    else:
        print("viewer.html.in not found yet; skipping index.html generation")


if __name__ == "__main__":
    main()
