# Cutscenes

How staged scenes work in Amethyst Infection, how to write one, and how to plug in
models and effects. The code is in `src/main/java/com/amethystmod/cutscene/` (server)
and `src/client/java/com/amethystmod/client/cutscene/` (client).

## How it works

The **server** owns a scene: it starts a session (`Cutscene`), decides how long it
lasts, keeps the watching players safe and still, runs the story marks, and ends
it once. It sends only "scene X starts at tick T, here are its points", a clock
sync twice a second, and the end. It never sends camera positions.

The **client** plays the scene from its file
`assets/<namespace>/cutscenes/<name>.json` (scene id `<namespace>:<name>`): every
frame it works out the camera, the actors, the effects and the screen, from its
own clock kept in step with the server's.

| Who | Does |
|---|---|
| Server (`Cutscene`, `CutsceneDirector`) | length, players, lock and safety, skip votes, story marks, end handler, `/cutscene` |
| Client (`CutscenePlayer`) | camera, FOV, roll, view (body/hand), HUD, sound and shake on time, actors, effects |
| Scene file | everything that is shown and heard; nothing that changes the world |

A scene file cannot run commands, change blocks or move the story on: only the
server's Java code can (marks and the end handler).

### During a scene

- The player is held where they stood (they may still fall), takes no damage
  (and so no knockback; `/kill` and the void still work), cannot attack, use,
  place or break anything. Their effects are left alone.
- Their client takes walking, looking, attacking, using, the hotbar and the
  inventory. The pause menu, chat, screenshots and F-keys still work.
- The physical player is never moved by the camera.

### Skipping

Hold **Enter** (the key is in Controls → Amethyst Infection) for one second.
Alone, the scene ends. In a group everyone watching must agree: the hint shows
"Skip: 1/3". A player who leaves is no longer counted. A skip leads to the same
end state as watching it through: the server runs the **essential** marks it
skipped (and drops the cosmetic ones), then the end handler with `SKIPPED`.

### Ending

One cleanup path for every case: the end, a skip, `/cutscene stop`, death,
leaving, changing dimension, respawning, the server stopping, a newer scene, a
required point disappearing, a broken scene file, or no word from the server for
4 seconds. Camera, FOV, HUD, hand and controls are never changed in the game's
settings, so they simply come back when the scene is gone; client-only effect
entities are removed.

| Outcome | When | Story |
|---|---|---|
| `FINISHED` | the clock reached the length | completed |
| `SKIPPED` | every watching player held skip | completed (essential marks run late) |
| `CANCELLED` | stopped, required point gone, server stopping | not completed |

The end handler runs exactly once per session, whatever the outcome. A scene runs
on even when nobody watches (everyone left), so a boss's story never waits for
an audience.

## Starting a scene (server)

```java
Cutscene scene = Cutscene.builder(Identifier.of("amethystmod", "heart_ending"), 2400)
        .world(world)
        .viewers(players)                                  // fake players and clients without the mod are skipped
        .follow("heart", heart, Vec3d.ZERO, 0.0f, false)    // follows the entity; freezes if it disappears
        .point("arena", arenaCentre, 0.0f)                 // fixed: the scene carries on around it
        .point("impact", crystalPos, 0.0f)
        .param("giant", "leviathan")                        // read by the client ($giant)
        .mark(240, (s, skipping) -> { /* cosmetic: dropped on skip */ })
        .essential(600, (s, skipping) -> { /* always: the arena falls */ })
        .onEnd((s, outcome) -> {
            if (outcome.completed()) { /* the end state, once */ }
        })
        .start();
```

- `follow(..., required = true)`: if the entity disappears the scene is cancelled.
- `setPoint(name, pos, yaw)` moves or adds a fixed point during the scene; the
  clients are told.
- `holdAt(player, pos)`: call it when a mark teleports a watching player, or the
  hold would pull them back.
- `CutsceneDirector.of(player)` / `locked(player)`: the scene a player watches.
- `Cutscenes.play(players, focus, ticks, title, subtitle)` still works for the
  short held scenes of the bosses: it starts the built-in scene
  `amethystmod:look_at`, whose client turns the player's own view smoothly toward
  the focus (no file, no free camera, not skippable).

The scene's length on the server is the truth. The file's `duration` should match
it; if it does not, the client logs a warning and plays only up to the server's end.

### Far shots

The camera can go anywhere, but the client only has what the server sent it:
terrain within the server's view distance around the **player** (default 10
chunks = 160 blocks; a typical client shows 8 to 12 chunks), and entities within
their tracking range around the player (64 to 80 blocks for most mobs). Keep the
camera and anything it must see within about 100 blocks of where the players stand.
Actors of a scene are not entities, so they show at any distance. The client logs
a warning once if the camera enters a chunk it has not loaded. There is no forced
chunk loading; place the arena, the crash crystal and the rift near the players.

## The scene file

Units: time in game ticks (20 a second; fractions allowed), positions in blocks,
angles in degrees. Every number must be finite, every time between 0 and
`duration`, every field known (a typo is an error), every point declared. An error
names the file and the field, e.g.
`amethystmod:cutscenes/ending_demo.json: camera[4].look_at: expected 3 numbers in [ ]`;
the scene then does not play: the client tells the server, which releases that
player, and prints the error in chat. F3+T reloads the files.

### Points and local coordinates

`anchors` lists the points the scene needs from the server (default `["arena"]`).
Known names: `arena`, `heart`, `impact`, `ricardo`, `rift` (the server may send
others). Two more are always there: `player_eye` (each watcher's own eyes) and
actor points like `ricardo.hand` (see actors).

A position is local to a point: `"anchor": "heart", "pos": [x, y, z]`. A point
has a turn (`yaw`, a Minecraft yaw). With yaw 0 the local axes are the world's
(+X east, +Y up, +Z south). With yaw θ the local vector turns around Y:

```
world.x = point.x + x·cos θ − z·sin θ
world.y = point.y + y
world.z = point.z + x·sin θ + z·cos θ
```

so local +Z is where a mob with that yaw would face (yaw 90: local +Z = west).
The same turn applies to `rot` yaws, actor yaws and event yaws. `player_eye`
turns with the player's yaw at the start of the scene.

### Top level

| Field | | |
|---|---|---|
| `duration` | required | length in ticks |
| `anchors` | `["arena"]` | points the server must send |
| `camera` | none | camera keys; without it the player's own view is kept |
| `view` | | when the player's body/hand show |
| `hud` | hidden all scene | ranges with the HUD hidden; `[]` keeps the HUD |
| `letterbox`, `fades`, `flashes`, `titles`, `subtitles` | | screen tracks |
| `sounds`, `shakes` | | one-shot cues |
| `actors`, `events` | | models and effects |
| `skip_hint` | true | show "Hold Enter to skip" |
| `comment` | | ignored |

### Camera

A list of keys in time order:

```json
{"t": 75, "anchor": "heart", "pos": [-12, 10, 15], "look_at": [0, 6.5, 0], "fov": 62, "ease": "in_out"}
```

| Field | | |
|---|---|---|
| `t` | required | tick |
| `anchor` | the previous key's, or the first declared point | the point `pos` is relative to |
| `pos` | required | camera position |
| `height` | 0 | added to `pos` y: a separate "eye height" to animate (lying → standing) |
| `look_at` / `rot` | one required | a point to look at, or `[yaw, pitch]` (pitch −90 up … 90 down; yaw relative to the point's turn) |
| `look_anchor` | `anchor` | the point `look_at` is relative to (e.g. `ricardo.hand`, `giant.core`) |
| `fov` | the last key's, else the player's | field of view |
| `roll` | 0 | tilt; positive banks the camera to the right |
| `curve` | `smooth` | the move **to the next key**: `smooth` (a curve through the keys, Catmull-Rom tangents in time so the speed does not jump at a key), `linear`, or `hold` (stay, then jump) |
| `ease` | `none` | the move to the next key: `in`, `out`, `in_out` (start/stop at rest) |
| `cut` | false | jump to this key at its `t`: the camera holds the previous key until then, and no curve smooths through it |
| `player` | false | this key is the player's own view (eyes, rotation, FOV): moving to it blends back to the player, and after it the camera is the player's again |

Before the first key the camera stands at it; after the last one it stays there
(or, if the last is a `player` key, the game has the camera again). When both
keys of a move use `look_at`, the camera aims at the moving look point from where
it really is; otherwise yaw and pitch are interpolated, the short way round (179°
to −179° turns 2°). Camera shake (the scene's and the bosses') is added once on
top.

**First person on the ground:** a key with `pos` at the point and a small
`height`, then a key with `height` 1.62 and `ease: in_out` to stand up. Hide the
body with a `view` range.

### View

```json
"view": [{"from": 201, "to": 500, "body": false, "hand": false}]
```

By default, while the camera is free the player's body is drawn (they are seen
in the shot) and the vanilla hand is hidden; with the player's own view both are
as usual. A range overrides either for its time.

### Screen tracks

| Track | Fields |
|---|---|
| `hud` | `from`, `to` |
| `letterbox` | `from`, `to`, `size` (share of the screen height per bar, 0.12), `in`, `out` (ticks) |
| `fades` | `from`, `to`, `color` (`"#RRGGBB"` or `"#AARRGGBB"`), `alpha` (0–1), `in`, `out` |
| `flashes` | `at`, `color`, `alpha`, `in` (1), `out` (12); scaled by the player's flash setting |
| `titles` | `from`, `to`, `title`, `subtitle` (translation keys), `in`, `out`, `color`, `subtitle_color`, `scale` (4) |
| `subtitles` | `from`, `to`, `speaker`, `text` (translation keys), `rate` (letters per tick), `style` (`plain`, `tremble`), `color`, `speaker_color`, `out` |

Draw order: bars, fades, titles, subtitles, flashes, skip hint (so a title can
show over a black fade). Text uses the game font (Cyrillic works), wraps to the
screen, and follows the GUI scale. A subtitle types itself out from `from`.

### Cues

```json
"sounds": [{"at": 120, "sound": "minecraft:entity.warden.roar", "volume": 6, "pitch": 0.5,
            "anchor": "heart", "offset": [0, 6.5, 0], "category": "hostile"}],
"shakes": [{"at": 120, "strength": 3.0, "ticks": 20}]
```

A sound without `anchor` plays everywhere at once. `category`: master, music,
record, weather, block, hostile, neutral, player, ambient, voice. Each cue fires
once when the clock passes it, even if that frame was skipped; but if the clock
jumped (joining late, a rewind, a long lag) and the moment is more than half a
second old, it is dropped, so a jump never plays a pile of old sounds.

### Actors

```json
{"actor": "giant", "variant": "$giant", "clip": "emerge", "anchor": "arena",
 "from": 110, "to": 260, "offset": [0, 0, 45], "yaw": 180, "scale": 1, "loop": false}
```

| Field | | |
|---|---|---|
| `actor` | required | the role: `heart`, `giant`, `ricardo`, `player_hand` (any name works) |
| `id` | the role | names the actor's points (`<id>.<point>`); tracks of one actor share it |
| `variant` | the session param named like the role | `apotheosis`, `humanoid`, `leviathan`; `"$name"` reads the session param `name` |
| `clip` | `""` | the clip, the part after the dot: `scream`, `emerge`, `charge`, `volley`, `approach`, `offer_hand`, `lift`, `shield`, `cast`, `release`, `reach` |
| `from`, `to` | required | when it is on screen |
| `anchor`, `offset`, `yaw`, `scale` | first point, 0, 0, 1 | where it stands |
| `loop` | false | the clip time wraps around |
| `keys` | | its own path: `[{"t": 0, "offset": [...], "yaw": 0}, ...]`, `t` from `from`, added to `offset`, eased in and out between keys |

One track per clip, back to back (`from` of the next = `to` of the last). Only a
track on screen names points, so the tracks of one actor can share point names.
The same scene plays both giant forms: the server sends `giant=leviathan` or
`giant=humanoid`.

### Events

```json
{"id": "magic_circle", "at": 380, "to": 470, "anchor": "ricardo.hand", "offset": [0, 0, 0],
 "yaw": 0, "params": {"radius": 1.4, "rings": 4}}
```

`to` absent: a one-shot event. `anchor` may be an actor's point, so the event
follows it as it moves. `params` is handed to the effect as is.

Stand-ins shipped (replaced by registering the same id): `arena_crack`
(`radius`, `count`), `barrier` (`radius`, `crack_from`), `barrier_hit`,
`magic_circle` (`radius`, `rings`, `burst`), `rift_open` (`radius`), `flare`
(`count`).

## Plugging in models and effects (client)

Register in the client initializer (`AmethystModClient`), nothing else to change:

```java
CutsceneActors.register("giant", "leviathan", new LeviathanActor());
CutsceneActors.register("ricardo", null, new RicardoActor());   // null: every variant
CutsceneEffects.register("magic_circle", new MagicCircleEffect());
```

A role without a renderer is drawn as a labelled marker; a registered one
replaces the stand-in.

### `CutsceneActorRenderer`

```java
public interface CutsceneActorRenderer {
    default void update(ActorFrame actor) {}                       // every frame, first: name points here
    void render(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light);
    default void renderFirstPerson(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {}
    default void end(SceneView scene) {}                           // the scene is over: drop what you kept
}
```

`ActorFrame`: `id`, `role`, `variant`, `clip`, `localTime` (ticks since `from`,
with the frame's fraction; wraps when looping), `progress` (0…1), `loop`, `pos`
(world), `yaw`, `scale`, `visible`, `scene` (`SceneView`), `toWorld(x, y, z)`,
`point(name, x, y, z)` (local), `pointWorld(name, pos)`.

- **World pass** (`render`): after the world's translucent layer. The player has
  already moved `matrices` by `actor.pos − cameraPos` — **the camera position is
  subtracted by the player, never by the renderer** — turned them by `−yaw`
  around Y (local +Z is where the actor faces) and scaled them by `scale`. Draw in
  the actor's local space, in blocks; the buffers are drawn after all actors.
  `light` is the packed light at the actor's feet.
- **First-person pass** (`renderFirstPerson`): over the world after the depth is
  cleared, like the vanilla hand. `matrices` are view space: camera at the origin,
  looking down −Z, +Y up. Use it for `player_hand` (the arm with the player's skin:
  `MinecraftClient.getInstance().player.getSkinTextures()`).
- **Points**: in `update`, `actor.point("hand", x, y, z)` names `ricardo.hand`
  for this frame; the camera (`look_anchor`), events and other actors can follow
  it.

Example, a model drawn through the mod's own geo loader:

```java
public final class RicardoActor implements CutsceneActorRenderer {
    @Override
    public void update(ActorFrame a) {
        a.point("hand", 0.35, 1.4, 0.45 + (a.clip.equals("offer_hand") ? 0.3 * a.progress : 0));
    }

    @Override
    public void render(ActorFrame a, MatrixStack m, VertexConsumerProvider buffers, int light) {
        // pose the model from a.clip and a.localTime, then draw it at the origin of m
    }
}
```

### `CutsceneEffect`

```java
public interface CutsceneEffect {
    default void start(EffectFrame event) {}                       // once, when the clock passes `at`
    default void render(EffectFrame event, MatrixStack matrices, VertexConsumerProvider buffers) {}
    default void end(SceneView scene) {}
}
```

`EffectFrame`: `id`, `at`, `to`, `localTime`, `progress`, `pos` (world, follows
its point), `yaw`, `params` (JSON), `scene`, `param(key, fallback)`,
`color(key, fallback)`, `spawn(entity)` (a client-only entity removed when the
scene ends). `render` runs every frame while `at ≤ time < to`, with `matrices` at
the event's point (camera already subtracted) turned by its yaw. Draw from
`localTime` alone, so the effect looks right after any jump in time. Effects are
pictures and sound only; follow the checklist in `docs/performance.md` (no
shadow-pass drawing, faces through `VertexConsumer`, no per-frame allocation in
hot loops).

### `SceneView`

`session()`, `scene()`, `time()`, `tickDelta()`, `cameraPos()`, `point(name)`,
`pointYaw(name)`, `toWorld(point, local)`, `param(key, fallback)`, `world()`;
`CutscenePlayer.current()` gives the running scene or null.

## Developer commands

Server (operators):

| Command | |
|---|---|
| `/cutscene play <scene> [players]` | a scene with a launcher: `amethystmod:heart_intro` (a preview at the nearest Heart: picture and sound only, the Heart does not change), `amethystmod:ending_demo` |
| `/cutscene demo [apotheosis\|humanoid\|leviathan]` | the whole ending in the real Temple of the Amethyst: you are taken to the platform, it plays, you come back; nothing in the world changes |
| `/cutscene preview <scene> <ticks> [players]` | any scene file, all of `arena heart impact ricardo rift` at your feet with your yaw |
| `/amethyst heart skip` | Amitariel counts as defeated (tower rift opens, a loaded Amitariel is removed); you are put in the temple's arena in front of the Heart. A temple whose Heart was killed outside the story gets a new one (unless the ending has happened) |
| `/amethyst heart kill` | the nearest Heart dies as by the last phase's lethal hit, so its death and the ending play (a plain `/kill` skips them). In the temple before the ending **this is the real ending: the world changes**; use a copy of the world |
| `/cutscene stop [all]` | cancel yours (or all) |
| `/cutscene pause`, `resume`, `seek <tick>` | developer scenes only (`play`, `demo`, `preview`) |
| `/cutscene list` | running scenes |

Client:

| Command | |
|---|---|
| `/cutscenekey [point]` | the current camera as a ready key relative to a point of the running (or last) scene, default `arena`; click to copy |
| `/cutscenekey at <x> <y> <z> [yaw]` | the same relative to a given position |
| `/amethystcutscene shake\|flash <0..1>` | how strong the shake and the flashes are (also scaled by the game's Distortion Effects and Hide Lightning Flashes) |

To frame a shot: start the scene once (so the client knows its points), fly to
the spot in spectator mode, `/cutscenekey heart`, paste the key, F3+T, run again.

## The two scenes

- `heart_intro` (140 ticks): the Heart's awakening. `HeartEntity.introTick`
  starts it with the points `heart` and `arena`; the server keeps the `AN_AWAKEN`
  pose, drops the ring of spikes at 120 (cosmetic) and, on `FINISHED` or `SKIPPED`,
  marks the intro done: the Heart's next tick lights the pylons, once. `CANCELLED`
  (the Heart unloaded, `/cutscene stop`) leaves the intro to play again.
- `ending_demo` (1540 ticks, 77 seconds) runs after the final hit on the
  temple Heart's last bar. `/cutscene demo` replays the same shots in the same
  temple without changing blocks, moving the player to the crystal for good or
  advancing the story.

### Rehearsing the ending

Run `/cutscene demo` or `/cutscene demo apotheosis`. The older
`humanoid` and `leviathan` arguments still exercise the marker renderers.

`EndingRehearsal` writes down where you stand (world, position, view; also in
the save, so a quit or a crash brings you back on the next join), takes you to
the impact site on the temple's platform, holds the temple's chunks loaded and
starts the scene 80 ticks later. You take no damage until you are back. The
scene's `ruin` param is `visual`: your client hides the arena's blocks itself
and puts every one back when the scene ends, however it ends. The final screen
opens as a preview; its buttons, a skip, `/cutscene stop`, a cancel, the
server stopping or three minutes on the screen bring you back.
`/cutscene play amethystmod:ending_demo` plays it where you stand instead
(a stand-in layout, no temple: nothing hides).
Pause with `/cutscene pause`, then use `/cutscene seek 184` for the crystal
impact or `/cutscene seek 580` for the collapse. Resume with `/cutscene resume`.

| Actor | Tracks (start ticks) | Attachment points |
| --- | --- | --- |
| heart | scream 0 | core |
| giant / apotheosis | emerge 260, charge 813, volley 889, final 1099 | eye, core, hand_l, hand_r |
| ricardo | approach 720, offer_hand 773, lift 816, shield 860, cast 1080, release 1291 | hand (right), hand_r, hand_l |

Use `/cutscene pause` and `/cutscene seek 1322` to check the release. Each track
maps normalized progress to a baked clip. Both actors also have a looping
`idle` clip for previews. The file names start with `scene_` so the merchant
and the actual Heart fight keep their own resources.

Rebuild after editing the poses with `python -B tools/concepts/finale/motion.py`.
This requires the existing static finale catalogue, Pillow, NumPy and SciPy.
The generator writes the three actor definitions, textures and local pose arrays
under assets/amethystmod, and the animated GLBs and offline viewer under
tools/concepts/finale/animated. Rebuild the mod to pick up changed poses.

### Ricardo's time spell

The ending is staged in the real world. Two points carry it: `stage`, the
impact site on the platform (local +Z towards the arena, yaw 158 at the
temple), and `arena`, the temple's centre with the same yaw. The Heart and the
giant stand at `arena`; the camera of the first shots, too; everything around
the platform (the crystal, Ricardo, the time spell, the tunnel) is laid out
from `stage`. Sky, ground, temple, crystal and island are the game's own
blocks; nothing stands in for them. See `docs/ending-world.md`.

| Piece | Class | What |
| --- | --- | --- |
| `hero` | `HeroActor`, `HeroPuppet` | the watching player with their own skin (wide or slim, second layer), armour, elytra and cape, empty hands, no name tag: the final blow, thrown through the breach into the crystal, lying, standing behind Ricardo, sinking into the rift. Names `hero.chest`, `hero.head`. A copy of the player that is never added to the world; the real player is untouched. |
| `player_hand` | `HeroArm` | the player's skinned right arm (and sleeve) reaching for `ricardo.hand`, 775–851 |
| `temple_ruin` | `FinaleRuin` | the temple breaking in time with `EndingRuin`: block groups of the three stages fly, tumble, land and shrink, with the blocks' own dust. In the story (`ruin` = `real`) the client takes a block away no later than the server breaks it; in a rehearsal (`visual`) only the client does, and puts it back. Seeking puts back or takes away to match. No entities, no drops. |
| `finale_set` | `FinaleSet` | the blow, the Heart's core rising into the giant, the wall splinters, the cracks over the arena floor, eleven tears in space fixed around the temple (not on the giant), the rite's sparks |
| (always) | `FinaleAtmosphere` | sky, clouds and fog sink into violet dark from 108 and flash with the big moments; client-only, ends with the scene |

While the ending plays the real players, the Heart, the temple's creatures and
loose drops near the scene are not drawn (`CutscenePlayer.hidesEntity`), the
first-person hand and held items are hidden (also when a shader pack draws
them), and the HUD and toasts wait. The camera rises out of any solid block
in its way (a player's building, a different seed) and settles back slowly.

| Ticks | Picture |
| --- | --- |
| 0–99 | Final hit, the Heart's last words and flash. |
| 100–183 | The wall breaks at tick 116 as the player flies towards the crystal. |
| 184–259 | Impact and a slow push towards the fallen player. |
| 260–719 | The torso grows around the Heart under the glass. The arms break through at 321 and 408. The dome starts opening around 540. The giant keeps growing and straightening. |
| 720–859 | Ricardo approaches from the side and helps the player up. |
| 860–1079 | The ward catches the sustained beam. Violet reflections scatter. |
| 1080–1319 | Ricardo casts the time spell. The rift opens. |
| 1320–1439 | The beams collide. The aperture follows the HTML player clock and closes just before the tunnel cut. |
| 1440–1539 | The tunnel takes over. |
| After playback | Motion continues behind the choice screen. |

`FinaleClock` maps film ticks back to the original effect and pose timelines.

`TimeRite` renders the segments emitted by `Chronomancy` in the client. The
calculation uses the current time, with no simulation history. To update the
offline viewer after editing the actor GLBs, scene or effect geometry, run
`python -B tools/concepts/finale/magic.py`. The generator converts the marked
scalar math subset in Chronomancy.java to JavaScript. Keep the executable
section free of Java-only types, object allocations and integral division.

Open `tools/concepts/finale/magic/index.html` without a server. It plays the full
77-second rehearsal at 1× and keeps the tunnel moving under the choice screen.
The browser uses preview-score.json and the timing in directors-cut.js. Minecraft stages the action in the actual temple. Sound is synthesized and the WebGL renderer
has its own glow pass.
Use Minecraft to verify final lighting, sound and camera framing.

