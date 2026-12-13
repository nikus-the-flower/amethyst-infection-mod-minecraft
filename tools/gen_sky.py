"""Sky of Amitariel's reflection: an equirectangular starfield with violet nebulae.

Writes textures/environment/reflection_sky.png (2048x1024, with "blur" in its .mcmeta), drawn on the inside
of the dome ReflectionSky puts around the camera. x is the azimuth (0..360 degrees), y the elevation from
+90 (top row) to -90 (bottom row). Noise is sampled on the sphere itself, so there is no seam and no stretching
at the poles.

    python tools/gen_sky.py
"""
import json
import os

import numpy as np
from PIL import Image

W, H = 2048, 1024
OUT = os.path.join(os.path.dirname(__file__), '..', 'src', 'main', 'resources', 'assets', 'amethystmod', 'textures',
                   'environment')
rng = np.random.default_rng(0xA317)


def directions():
    az = (np.arange(W) + 0.5) / W * 2 * np.pi
    el = np.pi / 2 - (np.arange(H) + 0.5) / H * np.pi
    az, el = np.meshgrid(az, el)
    return np.stack([np.cos(el) * np.cos(az), np.sin(el), np.cos(el) * np.sin(az)], -1), el


def value_noise(p, freq, seed):
    """Smooth 3D value noise at points p (..., 3)."""
    lattice = np.random.default_rng(seed).random((64, 64, 64))
    q = p * freq + 32.0
    i = np.floor(q).astype(int)
    f = q - i
    f = f * f * (3 - 2 * f)
    total = 0.0
    for dx in (0, 1):
        for dy in (0, 1):
            for dz in (0, 1):
                w = (f[..., 0] if dx else 1 - f[..., 0]) * (f[..., 1] if dy else 1 - f[..., 1]) * (f[..., 2] if dz else 1 - f[..., 2])
                total = total + w * lattice[(i[..., 0] + dx) % 64, (i[..., 1] + dy) % 64, (i[..., 2] + dz) % 64]
    return total


def fbm(p, seed, octaves=5, base=2.0):
    total = np.zeros(p.shape[:-1])
    amp, norm = 1.0, 0.0
    for o in range(octaves):
        total += amp * value_noise(p, base * 2 ** o, seed + o)
        norm += amp
        amp *= 0.5
    return total / norm


def main():
    d, el = directions()
    # the dark sky: near black overhead, dusky violet at the horizon, dark below
    h = np.sqrt(np.clip(np.abs(el) / 1.2, 0, 1))[..., None]
    top = np.where(el[..., None] >= 0, np.array([7, 4, 15]), np.array([11, 7, 22]))
    horizon = np.array([34, 19, 58])
    img = horizon * (1 - h) + top * h

    # nebulae: cloudy bands along a few great circles, mostly in the upper sky
    warp = np.stack([fbm(d, 11, 3), fbm(d, 23, 3), fbm(d, 37, 3)], -1) - 0.5
    dw = d + warp * 0.5
    bands = [((0.3, 0.8, 0.5), 0.22, (122, 60, 192), 1.0),
             ((-0.6, 0.5, 0.6), 0.16, (176, 74, 160), 0.8),
             ((0.8, 0.3, -0.5), 0.13, (74, 80, 200), 0.7),
             ((-0.2, 0.9, -0.4), 0.10, (140, 90, 224), 0.6)]
    above = np.clip((el + 0.15) / 0.35, 0, 1)
    for k, (axis, width, colour, strength) in enumerate(bands):
        a = np.array(axis) / np.linalg.norm(axis)
        band = np.exp(-(dw @ a) ** 2 / (2 * width ** 2))
        cloud = np.clip((fbm(d * 1.3, 100 + k * 7) - 0.38) * 2.6, 0, 1) ** 1.6
        mask = band * cloud * above * strength
        img = img + mask[..., None] * np.array(colour) * 0.55
        # bright knots inside the brightest clouds
        img = img + (np.clip(mask - 0.55, 0, 1) * 1.4)[..., None] * np.array([230, 200, 255]) * 0.5
    # a faint dust over everything
    img = img + (np.clip(fbm(d * 3, 300, 4) - 0.55, 0, 1) * 30)[..., None] * np.array([0.8, 0.6, 1.0])

    # stars: small soft dots, wider toward the poles so they look round on the dome
    n = 3200
    sd = rng.normal(size=(n, 3))
    sd /= np.linalg.norm(sd, axis=1, keepdims=True)
    s_el = np.arcsin(sd[:, 1])
    s_az = np.arctan2(sd[:, 2], sd[:, 0]) % (2 * np.pi)
    sx = s_az / (2 * np.pi) * W
    sy = (np.pi / 2 - s_el) / np.pi * H
    mag = rng.random(n) ** 4
    tints = np.array([[255, 255, 255], [220, 205, 255], [200, 215, 255], [255, 225, 240]])
    for i in range(n):
        if s_el[i] < -0.3 and rng.random() < 0.6:
            continue
        r = 0.7 + mag[i] * 2.2
        stretch = 1 / max(0.15, np.cos(s_el[i]))
        x0, y0 = int(sx[i]), int(sy[i])
        rx, ry = int(np.ceil(r * stretch * 3)), int(np.ceil(r * 3))
        for y in range(max(0, y0 - ry), min(H, y0 + ry + 1)):
            for x in range(x0 - rx, x0 + rx + 1):
                dx = (x + 0.5 - sx[i]) / stretch
                dy = y + 0.5 - sy[i]
                g = np.exp(-(dx * dx + dy * dy) / (2 * (r * 0.55) ** 2))
                # the brightest get a small cross glint
                if mag[i] > 0.6:
                    g += 0.35 * np.exp(-abs(dy) / 0.6 - abs(dx) / (r * 2.5)) + 0.35 * np.exp(-abs(dx) / 0.6 - abs(dy) / (r * 2.5))
                b = (0.35 + 0.65 * mag[i]) * g
                if b > 0.004:
                    img[y, x % W] += tints[i % 4] * b
    img = np.clip(img, 0, 255).astype(np.uint8)
    os.makedirs(OUT, exist_ok=True)
    Image.fromarray(img, 'RGB').save(os.path.join(OUT, 'reflection_sky.png'), optimize=True)
    with open(os.path.join(OUT, 'reflection_sky.png.mcmeta'), 'w', newline='\n') as f:
        json.dump({'texture': {'blur': True}}, f)
        f.write('\n')
    print('wrote reflection_sky.png')


if __name__ == '__main__':
    main()
