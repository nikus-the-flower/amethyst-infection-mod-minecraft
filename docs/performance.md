# Mod performance: what we know and how to check new work

Collected after the optimization pass (December 2026): code analysis, spark profiles, write-ups from
several AI models and a check of their conclusions. New features are checked against the
**checklist (section 4)** instead of being optimized from scratch.

---

## 1. Measured results

The worst case in the whole mod is **the Heart's 5th phase** (CATACLYSM, DOUBLE_SPIRAL, RAIN_GROW,
LASER_STORM, up to ~150 runes and spikes at once). Test machine: i7-14650HX, RTX 4070 Laptop,
Sodium + Iris and about a dozen other mods (14 jars in the profile; spark reports "96 mods" because
it counts every bundled module, Fabric API's included).

| Mode (32 chunks, 5th phase) | Before | After | Note |
|---|---|---|---|
| With shaders | 15 FPS (p99.5 = 13), GPU 74% | **107 FPS** (p50 106, p99.5 52), GPU **100%** | now bound by the GPU and the shader pack |
| Without shaders | 46 FPS (p99.5 = 20) | **287 FPS** (p50 295, p99.5 202) | the mod is ≈ 5% of a frame |
| Integrated server | 27 ms/tick | 7.5 ms/tick | out of the 50 allowed |
| `[Iris] Shadow info: E:` | 44 entities in shadows | 4 | |

Shares in the spark profile (Render thread, 32 chunks), as broken down by another model:

| Component | Shaders: before → after | No shaders: before → after |
|---|---|---|
| Iris shadow pass (`ShadowRenderer.renderShadows`) | 29.6% → 18.1% | — |
| `ModelPart.Cuboid.renderCuboid` | 23.3% → 8.3% | ~1% → ~1% |
| `BufferBuilder.fillExtendedData` (Iris) | 11.8% → 4.2% | — |
| Model glow layer (`GeoRenderer.Glow`) | 8.3% → 2.9% | 1.2% → 1.7% |
| Spikes and runes (`CrystalEffectRenderer`) | 6.3% → 1.5% | 2.1% → 0.65% |
| The whole mod, base model layer included | ~26% → ~12% | ~7% → ~5.5% |

Percentages are shares of a frame. When the frame gets shorter, the shares of everything else grow
on their own, so compare them with care.

---

## 2. Where the time really goes (key facts)

1. **With shaders, every model face is expensive.** Without shaders Sodium draws `ModelPart` on a
   fast path. With Iris every face of every cube goes through vanilla `renderCuboid`, then
   `iris$beforeNext`, `fillExtendedData` and `computeFaceNormal`: CPU work per face. **Only one
   thing helps: fewer faces and fewer repeated passes.** Batching draws does not reduce the per-face
   work: Iris already collects everything in `FullyBufferedMultiBufferSource`.
2. **Iris draws entities a second time, into the shadow map.** Everything the mod draws ends up there
   unless explicitly excluded. Light (glows, runes, beams, flashes) must not cast shadows.
3. **The glow layer is a second draw of the whole model.** While it was drawn in full, it cost almost
   as much as the model itself.
4. **Particles are cheap.** On the CPU the whole `ParticleManager` takes 1.4–2% (together with every
   other mod's particles). Cutting particle counts for FPS is not needed. The only problem is large
   translucent particles right in front of the camera: they block the view and load the GPU.
5. **Without shaders the mod barely matters.** The main load is render distance (Sodium
   `setupTerrain` up to 15–27% at 32 chunks), Distant Horizons (3–4%) and waiting for VSync or the
   FPS cap.
6. **Network traffic and the server.** Every particle of a pattern (ring, cone, line) used to go out
   as its own packet, and combat effects were server entities. That is what made 27 ms per tick.

---

## 3. What was done (the architecture to stick to)

### Network and server
- **`VisualFx`** (main) is the only way to show a visual effect from the server. All commands of a
  tick are collected and go out as one `FxBatch` packet to each player within 128 blocks
  (FakePlayers are skipped).
  - Shapes: `spike`, `rune`, `falling`, `burst`, `arc`, `sector`, `link`, `flash`.
  - Particle patterns: `cone`, `line`, `ring`, `converge`, `disc`, `puff`.
  - `sendTo` sends state to one player (for example, the crystal rain).
- **`ClientFx`** (client) receives the packet and builds the effects on the client. Shapes become
  local entities (negative ids, the `local` flag), patterns become particles through `addParticle`.
  Those particles respect the "Particles" setting and the 32-block cutoff.
- **Ambient particles are computed by the client:** boss, pylon and core auras, shard and arrow
  trails, the altar ritual, the crystal rain (open sky only). This is an overridden `tick()` with a
  `world.isClient` check.
- **Camera shake** is the `CameraShake` packet plus `CameraMixin` (a smooth sine), not a server-side
  teleport.
- **The mob animation timer** (`AmethystMob`) stores the end time (`ACTION_END`, by
  `world.getTime()`). It syncs once per pose, not every tick.
- **Small server optimizations:**
  - a per-tick cache of the Heart's foes (`arenaFoes`);
  - `ModBlocks.isCrystal` through a Set;
  - spawn checks do the cheap tests first, entity searches last;
  - static maps are cleared on DISCONNECT and SERVER_STOPPED.
- **The fight log (`FightLog`)** costs nothing outside boss fights: its hooks (damage, death, swings,
  healing, attacks) return at once while no fight is open, and a fight is polled once a second for
  phases and range. Counters are plain fields; the report is written only when the fight ends.

### Client rendering
- **`ShaderCompat.shadowPass()`** tells whether the Iris shadow map is being drawn right now (through
  reflection, no hard dependency on Iris).
  - **Not drawn** in shadows: the glow of every model, runes, falling crystals, spikes with
    `size < 1.4`, beams and sectors (`BeamEffectRenderer`), rifts, the pylon beam, slashes, phantom
    spears, the glow of shards and armour.
  - **Still drawn** in shadows: boss and mob bodies, large spikes.
- **`GeoDef`** builds models without wasted faces:
  - **inner faces**: faces covered by another cube *of the same model part*. Parts move during
    animation, so only cubes within one part are compared. This removes 6–12% of faces;
  - **the glow layer** (`toGlowModelData`, `GlowModels`) keeps only faces that have at least one
    non-transparent pixel in `*_glow.png`. Together with inner faces this removes 22–36% of the
    geometry of the two layers;
  - the pose is copied from the main model (`GlowModels.copyPose`); the cache is cleared on resource
    reload.
- **A simplified shadow model** (`GeoDef.toShadowModelData`, the `SHADOWLESS` rule). The Heart has
  one (about 150 cubes instead of 354), and so do both of Amitariel's forms (114 and 200 cubes; the
  orbiting shards, the spear ribbon and the halo cast no shadow).
  - Removed: runes, shard rings, glowing nodes, cubes thinner than 1.5 px.
  - Body segments of the same height are merged into one block.
  - The set of parts is the same, so the pose matches the main model. In shadows the model is drawn
    with the `entitySolid` layer, so transparent pixels make no holes.
  - The Heart's floor tendrils were removed from the model entirely in 0.2.0 (hidden under the arena).
- **Amitariel's reflection** (`world/Reflection.java`) is built once, the first time a fight starts (about
  25 000 blocks, a one-off pause hidden in the hall cracking). While a fight runs there, its 36 chunks are
  force-loaded (empty void, so cheap) and released when the fight ends.
  Iris rebuilds its pipeline on every change of world, using the programs the pack has for that kind of
  world. The reflection's dimension type uses the overworld's effects, so it gets the overworld's programs
  (already compiled): about a second. With the End's effects it was 10+ seconds the first time.
  Its sky (`client/ReflectionSky.java`) is one client-only effect on the camera: an opaque dome (2 304 quads,
  both windings, one 2048×1024 texture from `tools/gen_sky.py`) plus about 500 quads of mirror and shards, only
  there, never in the shadow pass. The dome hides a shader pack's own sky and moon, and is cut flat under y 176 so
  clouds (Complementary's sit at y 192) stay behind it; without a pack
  `ReflectionSkyMixin` skips the vanilla sky and clouds there.
- **The mirror cracking** (`client/MirrorCrack.java`, a client-only `BeamEffectEntity`) builds its pattern once
  per effect (about 400 crack pieces and 200 shards) and draws it as plain quads: about 4 000 at the peak,
  for under three seconds, only when someone enters or leaves the reflection.
- **`CrystalEffectRenderer`** draws effects as faces straight through `VertexConsumer`, without cube
  models.
  - **Crystal:** a six-sided prism with a point and two small four-sided ones: 28 body faces and 12
    glow faces instead of ~123. The body wears the vanilla `amethyst_block` texture and is drawn 1.5×
    bigger than its `size` (`CRYSTAL_SCALE`).
  - **Rune:** 3 planes instead of 234 faces: a fill of the zone (translucent colour, visible on light
    floors) and two rings of additive light turning in opposite directions.
- **`MoteFactory`** handles the mod's particles (CRYSTAL_SPARK, WARD_MOTE, BLIGHT_SPORE,
  PRISM_FLARE). It is a copy of the end rod particle that fades and shrinks closer than 2.5 blocks to
  the camera and vanishes closer than 0.6. The status effect swirl (velocity 1,1,1) becomes a gentle
  upward drift.
- **Frustum culling** (`shouldRender` with `frustum.isVisible(box)`) for beams, rifts, effects and
  pylons. The box is sized to the effect's real extent, not to the tiny entity.
- **No allocations every frame:**
  - `Identifier` and `RenderLayer` caches in `GeoRenderer` and `ArmorExtras`;
  - precomputed tables for the sphere and the rift shape;
  - a part cache in `GeoModel` (`all`, `ordered`, `MOVES`);
  - a cache of the altar pedestals.

---

## 4. Checklist for a new feature

**Visual effect**
- [ ] The effect is started from the server through `VisualFx` (one command in the shared packet),
  not through `spawnParticles` in a loop and not through a server entity.
- [ ] A particle pattern (ring, cone, line) is sent as one command, and the client builds it.
- [ ] Ambient particles are computed by the client (`tick()` with an `isClient` check); the server
  does not send them.
- [ ] Light casts no shadow: the renderer has `if (ShaderCompat.shadowPass()) return;` (or
  `shouldRender` returns false).
- [ ] Frustum culling: the box in `shouldRender` matches the effect's real size.
- [ ] If dozens of these effects can be on screen at once, they are drawn as faces through
  `VertexConsumer` (a plane, a prism), not as a cube model. Guideline: up to ~30 faces per effect.
- [ ] Layers of one effect never share a plane: offset them in depth (the rift flickered from this).
- [ ] Large particles near the player go through `MoteFactory` (fade near the camera) or have the
  same mechanism of their own.

**New mob or boss model**
- [ ] The model is loaded through `GeoDef` / `GeoRenderer`, so it gets inner-face culling and the
  lighter glow layer automatically.
- [ ] Only the intended places glow in `*_glow.png`: transparent faces stay out of the glow layer.
- [ ] If the model is over ~150 cubes or has many small glowing details, add a rule to
  `GeoDef.SHADOWLESS` (simplified shadow model).
- [ ] No string concatenation or `new` in the hot path of `setAngles`. Parts are looked up ahead of
  time; for example, Move is read from the static `MOVES`, not through `values()`.
- [ ] No geometry that is never seen (buried under the floor, inside walls).

**Server logic**
- [ ] No radius entity search every tick for every object: the result is cached per tick (like
  `arenaFoes`).
- [ ] Cheap checks (block, random) first, expensive ones (entity search) last.
- [ ] Static `Map`/`Set` holding players are cleared on `DISCONNECT` and `SERVER_STOPPED`.
- [ ] Nothing is sent every tick if the state did not change. Sync the end time, not a counter.

**Resources**
- [ ] New textures and models come from a generator in `tools/`, not by hand: `gen_textures.py`
  wipes the whole `textures/` folder on every run (see section 7).

---

## 5. Checked and rejected (don't spend time on these again)

| Idea | Verdict |
|---|---|
| Cut particle counts (biomes, rain, attacks) | Particles cost 1.4–2% of CPU; almost no gain. Keep the looks. |
| EntityCulling "eats 6.3 ms per frame" | No: its pass is asynchronous, ~0.06% on the main thread. |
| 3D item models in the hotbar are expensive | No: item geometry is ~0.8%, the rest is the standard GUI. |
| Cull whole cubes from the glow layer | Almost useless (−4…−10%): nearly every cube has a bit of glow. Cull faces instead. |
| Automatically drop small cubes for the shadow | Risky: the Heart's body is built from small segments, holes would appear. Done as a per-model rule (merge segments, list of shadowless parts). |
| Draw effects in `WorldRenderEvents.AFTER_ENTITIES` | Risky with Iris: it may apply the wrong shader program. Effects stay entities for now. |
| Stage 3: an effect manager instead of a hundred client entities | Postponed: effects now cost ~1.5% of a frame and the GPU is already at 100%. More risk than benefit. Come back only if the profile shows `CrystalEffectRenderer` above 3–4% again. |
| Speed up the reflection in `ShaderCompat` | 0.1%, not worth it. |
| The Temple's clear dome (`CLEAR_AMETHYST`, ~8400 blocks) | Not confirmed by the profile: spark does not see fragment shaders. Inner faces of `TransparentBlock` are already hidden. Check only when GPU-bound (test with a temporarily opaque dome). |
| Write infection straight into `WorldChunk` | Not done: risk of breaking lighting and chunk sync. `InfectionManager` already has time budgets. |

---

## 6. Ideas for the future (if needed)

- **Distance-based detail for effects**: draw a simplified crystal beyond 24–48 blocks. Only after
  measuring.
- **The rift (`RiftRenderer`)**: ~1000 vertices. Dropping the duplicated back faces and going from 18
  to 12 segments would roughly halve it. About 0.5–0.7% in the profile, medium priority.
- **Simplified shadow models for other large mobs**, if any appear.
- **Chunk loading when the Temple and Tower are built** (`TempleBuilder` 36 chunks, `TowerBuilder`
  64 chunks synchronously at start). Could be spread over ticks if players complain about a freeze
  on first entering the world.
- **Frequent `GlowModels.get` calls in hot spots** (string concatenation and a HashMap lookup): keep
  the result in a renderer field if many glowing effects appear.

---

## 7. Project pitfalls

- **Generated resources.** Many textures, models, dimension and biome data are produced by
  `python tools/gen_all.py`, and `gen_textures.py` does an `rmtree` of the whole `textures/` folder
  on every run. Effect textures come from `tools/gen_effects.py`, which runs after `gen_textures`.
  Run `python tools/check_assets.py` after generating. If resources go missing from git or disk, the
  jar builds without textures and the Amethyst world cannot be entered.
  - Running `gen_all.py` in place once failed halfway (at `item3d.py`) and left resources
    half-rewritten; `git checkout HEAD -- src/main/resources` restored them. To change a single mob,
    run `python mobs.py <name>` from `tools/` instead (`mobs.py heart` also writes the phase
    variants).
- **Gradle in this environment** failed with `Unable to establish loopback connection`. Setting
  `JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:\Users\<user>\.gradle\uds` (a short path) helps.
- **Client entities:** the world increments `age` before calling `tick()`. Never do `age++` by hand.
- **Cube face mapping (`ModelPart.Cuboid`, checked with javap):**
  - DOWN = min Y, UP = max Y, WEST = min X, EAST = max X, NORTH = min Z, SOUTH = max Z;
  - UV for u, v and sizes w, h, d: DOWN `(u+d, v)–(u+d+w, v+d)`, UP `(u+d+w, v)–(u+d+2w, v+d)`,
    WEST `(u, v+d)–(u+d, v+d+h)`, NORTH `(u+d, v+d)–(u+d+w, v+d+h)`,
    EAST `(u+d+w, v+d)–(u+2d+w, v+d+h)`, SOUTH `(u+2d+w, v+d)–(u+2d+2w, v+d+h)`.
- **Glow textures** are drawn with the `eyes` layer (additive): black adds nothing. Additive light is
  almost invisible on a light floor, so danger zones need a translucent fill
  (`entityTranslucentEmissive`).
- **Self-test bots are FakePlayers**; skip them when sending packets. They are never hurt
  (`isInvulnerableTo` is always true) and are not in the world, so entity searches never find them:
  measure damage on real mobs (the balance table's armoured husk stand-ins, `SelfTest.STAND_INS`),
  and use `BossMob.areaTargets` for attacks on everyone in the fight.
- **Extra damage in `postHit`** (sword passives) lands while the target is still immune from the
  sword's own blow and is swallowed. Reset `timeUntilRegen` first, and pass the attacker so kill
  credit and Looting work.

---

## 8. How to measure

1. **Where:** the Temple, the Heart fight, **5th phase** (the worst case).
2. **Settings for comparison:** uncapped FPS, **VSync off**, the same render distance. Otherwise the
   profile shows waiting for the cap (`glfwWaitEventsTimeout`) or for the swap (`glfwSwapBuffers`)
   instead of the real load.
3. **Profile:** `/sparkc profiler start --timeout 120`, then the link. Compare the shares of:
   - the Iris shadow pass (`ShadowRenderer.renderShadows`);
   - face drawing (`ModelPart.Cuboid.renderCuboid`, `fillExtendedData`);
   - `com.amethystmod` classes;
   - the base model layer (`SinglePartEntityModel.render`).
4. **F3:** FPS and p50/p98/p99.5, `GPU:` %, `E:` (entities in frame), `[Iris] Shadow info: E:`,
   server tick time.
   - If the GPU is at ~100%, the limit is the graphics card: shadow distance in the shader pack, the
     pack itself, render distance.
   - If the GPU is low and FPS is below the monitor's refresh rate, the limit is the CPU: look at the
     profile.
5. **Server stalls** (mobs freeze, hits land seconds late, "Can't keep up" in the log): look for
   `[stall]` lines in `logs/latest.log`. `StallWatch` writes the server thread's stack at 0.5 s and 2 s
   into a long tick or a long gap between ticks (players' packets and other mods' tasks run there; the
   mod's own frames are marked `>>`), then the stall's length and its share of GC pauses, and every GC
   pause over 200 ms with its cause. A stall that is mostly GC stops the client too. If the server
   thread sits in `ServerChunkManager` running a task from another thread, it is loading a chunk that
   thread asked for; the report then adds that thread's stack.
   - Never load or generate chunks in the server tick on demand (a teleport target, a search): keep
     them ready with a chunk ticket ahead of time and read them with `getWorldChunk`, which does not
     wait. The rift's landing spots work this way (`AmethystWorld.prepareArrivals`).
   - Other mods' generator threads can hit the same trap in vanilla code: Distant Horizons placing a
     village made each cat look up the witch hut in the real world (1–2 s each).
     `servermixin/CatEntityMixin` skips that lookup off the server thread.
6. **Change one thing at a time.** Otherwise the contributions can't be told apart (as happened with
   "stage 1 + 16 chunks").

**Recommendations for players:**
- without Distant Horizons, 12–16 chunks; with it, a normal distance of 8–12;
- with shaders, a shadow distance of 8–12 chunks.

On weak graphics cards, 60 FPS with shaders is limited by the shader pack, not by the mod.
