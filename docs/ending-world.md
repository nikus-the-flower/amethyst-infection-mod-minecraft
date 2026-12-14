# The ending's world side

What the Heart's ending does to the world, and how the scene that stages it
plugs in. Code: `src/main/java/com/amethystmod/ending/` (server) and
`src/client/java/com/amethystmod/client/ending/` (the final screen, debris).
The scene system itself is described in `docs/cutscenes.md`.

The lethal hit of phase five calls `HeartEntity.startFinale`. Only the
temple's own Heart can commit the ending. A summoned Heart before story
completion plays the pictures without the world operations. After story
completion summoned Hearts use their short death sequence.
Use `/cutscene demo` to see the full finale safely.

## The place

All in the Amethyst world, temple coordinates = world coordinates (the temple
stands at 0, 0; its floor's top block layer is y 100, players stand at y 101).

| Point | Position | |
|---|---|---|
| `arena` | 0.5 101 0.5 | centre of the arena, on the floor |
| `giant_base` | 0.5 101 0.5 | the giant's feet: the centre of the ruins |
| `impact` | 36.5 101 89.5 | the player's feet on the platform, by the crystal |
| `rift` | 36.5 101 89.5 | the rift's centre, under the player's feet |

All four carry the yaw **158.0**: from the platform towards the arena. With it,
local +Z points from `impact` to the arena (so the arena is at
`impact`-local (0, 0, 96)), local +X to the left of someone facing the arena.

- **The platform:** outside the temple wall, south-east (azimuth 68° from +X
  towards +Z), 96.0 blocks from the centre, a disc of radius 6.5 at floor
  level (top block layer y 100) on a rock cone, joined to the temple's island
  by a spur 5 blocks wide, with clear room 24 blocks high over it and over a
  13-block corridor towards the island (the Amethyst world's hills can stand
  there). Built once the temple stands (new worlds), or once on the next start
  (worlds whose temple already stands). It replaces only air, plants, liquids
  and the Amethyst world's own ground (its stone, sand, grass and infected
  blocks, crystals and crystal veins), never a block holding a block entity
  and never the temple's island: anything players built stays.
- **The crystal:** three amethyst spikes on the platform's far side, the big
  one 15 blocks long and leaning outwards, its top at y 112: seen from the
  south path to the temple well before the fight. The player at `impact`
  stands 4.4 blocks from its foot with the crystal behind them.
- **Crystal plain** extends from the island edge to radius 114, then blends
  into the original terrain by radius 138. Seeded crystals leave the flight
  corridor open. Loaded chunks are processed once. Chunks with at least 200
  inhabited ticks are skipped, so older worlds may retain uneven terrain.
  The v2 site replaces the old spikes only if they still match the original.
- **Camera** looks back across 96 blocks. Use a client and server view
  distance of at least 10–12 chunks for wide shots. Server tickets keep the
  arena active but cannot extend the client's view distance.
- **Player spots:** 16 spots on the platform, 1.6 to 2 blocks apart, `impact`
  first; each is used only if its floor is solid and there are two blocks of
  room (with more than 16 players, spots are shared).

Elsewhere (`prepare` with an arena that is not the temple's: an egg Heart,
another world) the layout is a stand-in: `impact` = `rift` 96 blocks behind
the arena along the given yaw, nothing is built and nothing breaks.

## The contract

```java
public final class EndingWorld {
    public record Layout(Vec3d arena, Vec3d impact, Vec3d rift, Vec3d giant, float yaw, boolean temple) {
        public List<Vec3d> spots(ServerWorld world, int count);
    }
    public static Layout prepare(ServerWorld world, Vec3d arena, float yaw);
    public static void configure(Cutscene.Builder builder, Layout layout);   // arena, impact, rift, giant_base
    public static void breakStage(Cutscene scene, int stage, boolean skipping); // 1, 2, 3
    public static void moveToImpact(Cutscene scene);
    public static void finish(Cutscene scene);    // FINISHED, SKIPPED
    public static void cancel(Cutscene scene);    // CANCELLED
    public static boolean storyDone(MinecraftServer server);
    public static boolean overworldCleared();
    public static Layout templeLayout();          // the numbers, without touching the world
}
```

The signatures are as asked. `Layout` adds `temple()` (real site or stand-in)
and `spots()`. Server thread only.

### Order of calls

1. `HeartEntity` prepares the layout and starts `ending_demo` for the party.
   The boss stays alive at one health and cannot attack or take damage.
2. `EndingWorld.stageFinale` configures the points (plus the scene's
   `stage` at the impact site and the params `giant` and `ruin` = `real`),
   records participants at tick 0 and schedules essential world operations.
   The breach starts at tick 116 (`BREACH_TICK`), players land at 184
   (`LAND_TICK`), the floor breaks at 535 (`FLOOR_TICK`; the scene's cracks run
   over it from 526) and the columns and dome fall at 613 (`FALL_TICK`).
   Skipping still applies all essential operations. The client takes each
   block away a moment before (never after) the server breaks it and throws it
   as debris (`FinaleRuin`); the server's own debris packets are ignored while
   the scene plays.
3. On completion or skip, `finish` records the ending and offers the choices.
   The Heart is discarded without normal loot. The choice returns players
   home. Only pre-cinematic saves retain the old return rift.
4. Cancellation calls `cancel` to restore the arena and releases the boss.

The development command `/endingtest world scene` also uses this staging.
It changes the world. The regular `/cutscene demo` never calls these operations:
it plays `EndingWorld.stageRehearsal` (the same points, `ruin` = `visual`) in
the real temple through `EndingRehearsal` and brings the player back (see
`docs/cutscenes.md`). A summoned Heart's rehearsal uses `EndingWorld.standIn`
around itself (`ruin` = `none`).

### What each call does

- **`breakStage(scene, stage, skipping)`** queues the stage; the arena breaks
  a few block layers a tick from the top down (stage 1: about 7 ticks,
  stage 3: about 25), with debris for the players within 200 blocks. With
  `skipping`: 12 layers a tick and no debris. A stage already done or queued
  is not queued again; a stage run twice breaks nothing the second time
  (it takes only blocks still exactly as the temple built them). Stand-in
  layouts: nothing.
- **`moveToImpact(scene)`** teleports each viewer to a spot of their own on
  the platform (dismounted, no speed, fall distance 0) and tells the scene to
  hold them there (`holdAt`). The scene already blocks all damage to its
  viewers; it holds them only against being pushed up or sideways, so a
  player is never stuck in the air.
- **`finish(scene)`**, once a world (a second call only logs): finishes every
  stage not yet done (fast), sets the ending done, marks the Heart defeated
  (`StoryState.markHeartDefeated`: the infection stops and slowly fades from
  the overworld, as after a won fight), clears the overworld (below) and
  opens the final screen for every participant. Participants: everyone who
  watched when any of the calls above ran (kept by the session's id,
  because the scene forgets its viewers before its end handler), plus the
  viewers left; if neither, every player within 160 blocks of the arena.
- **`cancel(scene)`** (and not after a finish): nothing counts, the queued
  breaking is dropped and the arena is put back, stage by stage, bottom up:
  every block of the broken zones that is air gets the temple's block again.
  What players placed stays as it is. The platform and the crystal stay.

### Saved with the world

`data/amethystmod_ending.dat` in the overworld: site version, done and when,
a scene in progress, stages done, the work queue and how far its first job
has come, participants, screens still to show.

- **Restart during the wreck after a finish:** the queue carries on from its
  layer.
- **Crash during the scene** (the server stopped before the end handler ran):
  on the next start the ending counts as cancelled and the arena is put back.
- **After the ending:** nothing is ever rebuilt or restored: the temple is
  not rebuilt (it is built once), the Heart is not spawned again (the temple
  spawns it only while the Heart is not defeated). A Heart from a spawn egg
  can still be fought; `storyDone()` tells the staging side not to play the
  story ending again.

## The wreck

The wreck stages 1 to 3 are steps of the ending scene, after the Heart's
fifth phase; nothing breaks during the fight itself.


Only blocks of the arena built by the mod (`TempleDesign.stateAt`), still as
built, without a block entity. No drops, no neighbour or shape updates (no
cascades, no item showers), no blocks placed by the wreck.

| Wreck stage | What | Blocks (fresh temple) |
|---|---|---|
| 1, breach | A roughly six-block hole around the flight path, centred nine blocks above the floor | 70 |
| 2, floor | four jagged trenches from 6 to 29.6 blocks out, 1 to 6 deep; never the centre (r ≤ 5.5), the paths south door → centre and breach → centre (5 wide), the pylon pedestals or the columns' feet | 1,201 |
| 3, fall | The dome, spire and upper masonry fall. The remaining wall and column bases are 2–4 blocks high | 21,174 |

Counts from the test run on a fresh temple (22,445 in all); a temple players
changed loses fewer.

The south door, the platform, the spur, the centre where the Heart stood and the walk
between them stay passable.

**Debris** is client-side only: small spinning copies of the broken blocks,
thrown out from the arena's centre, falling, bouncing twice and fading
within 3 to 5 seconds; at most 240 at a time, gone on leaving the world. A
dedicated server never loads that code.

## The overworld after the ending

- Ricardo, and the stalkers, weavers, walkers, lurkers, colossi and drifters,
  leave the overworld: the ones loaded at once, the rest as soon as their
  chunk loads (the tower's included), and they never spawn there again (one
  line in `ModEntities.canSpawnOnInfection`; any that turn up anyway, from a
  spawn egg too, go the next tick).
- Everything else stays: villagers, pets, other mods' creatures, the bosses
  (their spawn eggs still work), infection cores (they fade on their own once
  the Heart is defeated).
- The infection stops and fades as after a won Heart fight (see `finish`
  above). The Amethyst world keeps its creatures and the wrecked arena.

## The final screen

Over the looping tunnel (when `finish` runs): "Amethyst", "The end of part one",
"To be continued…" fade in over black, then two buttons. Each player chooses
for themselves:

- **Leave the game**: back to the title screen (in single player the world is
  saved and closed; on a dedicated server only that player leaves).
- **Stay in the world**: the screen closes and the player plays on.

Either way the player is first put at their bed (or anchor) in the overworld,
or at the world spawn, safe from falling, so they also come back there next
time. The screen cannot be closed with Esc, does not pause the game, and the
player cannot be hurt while it is open. A participant who was away (or who
quit before choosing) sees it when they join; once they have chosen, never
again. Players who did not take part never see it. Languages: en, ru, uk.

## Developer commands

`/endingtest` (operators), changes nothing in the world:

| | |
|---|---|
| `points` | the layout, distances, angles and the recommended FOV; for 10 s draws the giant's height (violet), `impact` and the player spots (gold) and the breach's edges (white) for you |
| `tp` | puts you at `impact` looking at the arena (pitch −29) |
| `screen` | the final screen as a preview: its buttons change nothing |
| `debris [1\|2\|3]` | the debris of a stage, on your client only (the blocks stay) |
| `status` | the saved state |

With `-Damethystmod.endingtest=manual` (any value) on the server's command
line, `/endingtest world` also exists. **It changes the world for good: use a
throwaway copy.** `site` (build the platform again, over natural ground only), `stage <1-3>
[skip]`, `restore` (put the arena back; not after the ending), `scene` (the
whole ending with the `ending_demo` scene for everyone within 128 blocks of
the arena, then the final screen), `screen` (show the real screen to you
again).

`-Damethystmod.endingtest=run1`, then `run2`, then `run3` on one fresh world
runs the automatic test (`EndingSelfTest`) and writes
`run/endingtest/report-runN.txt`:

```powershell
$env:JAVA_TOOL_OPTIONS = "-Djdk.net.unixdomain.tmpdir=$env:USERPROFILE\.gradle\uds -Damethystmod.endingtest=run1"; .\gradlew.bat runServer
```

(set `level-name` in `run/server.properties` to a throwaway world first).

## Changes outside the new packages

- `AmethystMod.onInitialize`: `com.amethystmod.ending.EndingWorld.register();`
- `AmethystModClient.onInitializeClient`: `com.amethystmod.client.ending.EndingClient.register();`
- `ModEntities.canSpawnOnInfection`: no natural spawns in the overworld once
  `EndingWorld.overworldCleared()`.
- `lang/en_us.json`, `ru_ru.json`, `uk_ua.json`: `ending.amethystmod.title`,
  `part`, `continued`, `leave`, `stay`, `demo`, `demo_choice`.
