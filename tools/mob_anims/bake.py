"""Bakes the creatures' animation clips into the files the game plays.

The clips are defined in actions.py (the bestiary choreography, Minecraft joint space). Each clip is
sampled at 20 samples a second, one per game tick; the model interpolates between them. A part's
channels are pitch, yaw, roll (radians, added to its rest rotation) and x, y, z (pixels, added to
its pivot). Only channels that move are written.

Run from the repository root:  python tools/mob_anims/bake.py
"""
import json
import pathlib
import sys

import numpy as np

sys.path.insert(0, str(pathlib.Path(__file__).parent))
from actions import CLIPS, pose  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parents[2]
RES = ROOT / "src/main/resources/assets/amethystmod"
MOBS = ["amethyst_stalker", "crystal_weaver", "shard_walker", "void_lurker", "geode_colossus", "celestial_drifter"]
RATE = 20


def bake(k, name):
    parts = {p["name"] for p in json.loads((RES / "geo" / (name + ".json")).read_text(encoding="utf-8"))["parts"]}
    clips = {}
    for action, _title, duration in CLIPS[k]:
        ticks = round(duration * RATE)
        t = np.arange(ticks) / ticks
        q = pose(k, action, t, False)
        tracks = {}
        for part, values in sorted(q.items()):
            if part not in parts:
                continue
            channels = {}
            for ch in range(6):
                v = values[:, ch]
                if np.abs(v).max() > 1e-4:
                    channels[str(ch)] = [round(float(x), 4) for x in v]
            if channels:
                tracks[part] = channels
        clips[action] = {"ticks": ticks, "tracks": tracks}
    out = RES / "anim" / "mobs" / (name + ".json")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps({"clips": clips}, separators=(",", ":")) + "\n", encoding="utf-8")
    missing = sorted({p for _a, _t, _d in CLIPS[k] for p in pose(k, _a, np.zeros(1), False)} - parts)
    print(f"{name}: {out.stat().st_size // 1024} KB, clips {list(clips)}, parts not in the model {missing}")


for k, name in enumerate(MOBS):
    bake(k, name)
