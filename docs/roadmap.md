# Roadmap

What has been decided and is still to be done. The story behind it is in
[lore.md](lore.md); the item list and the way through the mod are in
[progression.md](progression.md). Items marked **(proposal)** were suggested but not yet
confirmed.

## Goals

- **Difficulty:**
  - vanilla diamond gear: as hard as it gets, close to a no-hit run;
  - purified armour plus the mod's basic artifacts: medium, hard but beatable
    without many deaths (this is how a player normally reaches the tower:
    purifying is free once the altar works);
  - the strongest gear from creative: easy.
- **No enchanting, Nether or End** is assumed. Everything can be found and made
  in the overworld.
- **Length:** the whole mod in 2–3 hours on a first playthrough.
- **Beatable without purified apples.** The mod itself gives the player the
  food, artifacts and healing they need.
- **Scope:** everything up to the ending, when Ricardo sends the player back in
  time.
- Every new effect, model or server system is checked against
  [performance.md](performance.md).

## Order

0. **Done.** Commit the finished work; fix abilities that do not damage the
   Heart's nodes.
1. **Done.** Item rework (section 13).
2. **Done.** New models, then the creatures' new animations (section 14).
3. **Done.** Common systems
   (sections 1–6): purified apples, healing without apples, death in boss
   fights, Ametiriel weakening, building ban, reflection grace.
4. Ametiriel balance (section 7). Partly done: the changes after the first
   playtest are in; next a second playtest and the balance table's gaps.
5. Ruins and story: fixed places, the map and the scroll, Filan, the Centre and
   the palace with their loot, lore texts, the Amethyst Projection
   (sections 9, 10, 15). Partly done: the fixed places and the new buildings
   are in; the map, the scroll, the loot, the in-game texts, the lore and the
   Projection are left.
6. Infection rework (section 11, its own plan document first).
7. Cutscene system, then the Heart ending, the end screen and Heart balance
   (sections 8a, 8). Mostly done: the system, the intro, the ending and the
   end screen are in; Heart balance is left.
8. **Done.** Structure placement (section 16).
9. A full playthrough and polish.

## 1. Purified apples

- Remove the crafting recipe.
- Remove them from the tower loot (`tower_mid`, `tower_high`): purified
  amethyst is the antipode of amethyst, and nothing in the tower or the Amethyst
  world would keep it.
- Put a few in the overworld ruins.
- Ricardo sells them, expensive and limited:
  - a small stock before Ametiriel falls, a larger one after;
  - a lifetime limit per player.
- About 30 in a whole playthrough, the Heart included.
- No cooldown.
- **Done:** no recipe, none in the tower, a few in the ruins (`ruins`,
  `crater`, `castle`), Ricardo sells at most 8 per player before Ametiriel
  falls and 24 in all after (14 essence each).
- **Done:** Absorption lasts 10 seconds and another apple does not renew it
  while it lasts (eating apples back to back out-healed the boss).

## 2. Healing without apples

Done: the purified weapons heal 12% (first point) and purified bread is
cheap at Ricardo (third point). The Ward point was not taken.

- Purified weapons heal the wielder for about 10–15% of the damage they deal to
  Amethyst creatures.
- The Ward heals after a few seconds without taking damage.
- Purified bread as the everyday food.

## 3. Death in a boss fight

Applies to the Ametiriel fights (tower and reflection) and the Heart.

- The death is cancelled and the inventory is kept.
- Items **actually used** during the fight are given back. "Used" is counted by
  the `USED` statistic, not by what is missing, so items thrown away are not
  returned. Whitelist: food, potions, totems, ender pearls, arrows. Placed
  blocks are not returned.
- The player reappears at the arena entrance.
- When nobody is left in the fight, the boss resets. Arrows stuck in the player
  are removed.
- Not in hardcore.
- **Done** (`BossDeaths`). A totem of undying in hand still works as usual,
  and `/kill` and the void stay final. Who falls to Ametiriel wakes in his hall
  at the arrival point; the crack draws a player in only within 5 blocks and
  after 3 seconds, with a line from him ("time turns back"). Who falls to the
  Heart wakes outside the temple's south door.
- **Done** (2026-12-13): when the last fighter in the temple falls, the Heart
  starts over at once (full health, the shield crystals back), with a chat
  line. Before, it reset only after the arena stood empty for 10 seconds, so a
  player who came straight back found the same phase and health. See
  section 17 for the other choice.

## 4. Ametiriel weakening

- Each defeat of the whole party lowers his damage by 5%, at most 20%
  (after 4 defeats). Health is not lowered.
- The player sees it, e.g. a chat line or a note under the boss bar.
- Reset after a win.
- The fight report shows the current weakening.
- The Heart does not weaken.
- Lore: rewinding time drains him.
- Hooks onto the fight reset from section 3.
- **Done.** A defeat is a reset (nobody left for 10 seconds) after someone
  fell; fleeing without a fall does not count.

## 5. No building on arenas

- The reflection: always.
- The tower hall and the temple: only while the fight is on.
- Covers placing blocks, breaking arena blocks and buckets.
- Creative mode is exempt.
- **Done** (`ArenaRules`): near a boss with a fight on, within 64 blocks.

## 6. Reflection grace

- After arriving, Ametiriel stands in the centre for 5 seconds while the player
  is more than 10 blocks away. If the player comes closer, he starts at once.
- Check how far from him the player arrives.
- **Done.** Players now land at least 12 blocks from him (it was 9).

## 7. Ametiriel balance

Tune against the difficulty goals, using the self-test balance table and the
fight reports. Base numbers must keep diamond very hard even at the full 20%
weakening.

First playtest (2026-12-13, solo, attempt 1): won in 3:06 with full purified
armour (armour 22) and the crescent blade, purifier blade, amethyst sword,
prism scepter and crystal bow, no artifacts used. It felt easy. He dealt 64
in all (lowest health 5.9), and three purified bread were enough to heal it.
Most of his damage came from Lunge (18) and Blink (13); Pillars, Storm and
Shoot shards never hit. The crescent slash did 204 of the 470. After that the
prism scepter's beam was cut again, to 1.5 every 4 ticks, and Amitariel got
a 1.5 damage boost, a longer pause after the blink (18 ticks) and a narrower
lunge (1.4 blocks) with its aim fixed 8 ticks before the dash.

What the player said: raise his damage; after the blink there was no time to
react even when you knew he had teleported; the lunge's hitbox was so wide that
it could not be dodged on foot without a sword. All three are addressed above.

Notes for the next round:

- The playtest kit was above the normal one: full purified armour now comes
  only from the altar. Test again with diamond and with amethyst armour.
- The self-test balance table measures only melee, Lunge, Whirl and Pillars;
  Leap, Spears, Shoot shards, Storm and Blink always show 0 (the stand-ins do
  not get caught by them). Fix the table so every attack is measured.
- After the damage boost (table, one use, health lost): phase 2 melee 17.0 in
  diamond and 5.1 in purified armour; Lunge 8.6 in diamond; Pillars 8.3 in
  purified armour.
- Check that the new blink pause (0.9 s) and the lunge's aim lock (a ringing
  sound 0.4 s before the dash) feel fair, then tune the numbers.

## 8a. Cutscene system

Today `Cutscenes` turns the view by teleporting the player from the server
every tick: only 20 updates a second, delayed by the network, so the camera
jerks. Replace it with a camera driven by the client, with no new dependencies.

Built in steps, starting simple; each next step only if the previous one does
not look good enough:

1. **Basics:** a free camera computed every frame on the client from keyframes
   the server starts by id; smooth paths (Catmull-Rom), easing, field of view,
   letterbox bars, fades, subtitles, skipping, and a smooth return of control.
   The server only starts and ends a scene and keeps the players safe during it.
   Scenes are JSON files, positions relative to the boss or arena. A dev
   command saves the current view as a keyframe. Restore the camera on death,
   leaving, changing dimension or an interrupted scene.
2. **More staging:** camera roll, following a moving target, cuts between
   shots, sound and shake tied to events, a short version for repeat fights.
3. **Only if needed:** an in-game editor with a timeline, stand-in models for
   characters and debris, and post effects (depth of field, motion blur,
   bloom), tested with Iris shaders.

The first scene to rebuild is the Heart's 7-second intro, then the ending.

**Status:** steps 1 and 2 are built (`docs/cutscenes.md`): the client camera,
scene files, screen tracks, skipping (unanimous in a group), safe exits, the
actor and effect interface for the ending's models, and the developer commands.
The Heart's intro and phase-five ending run on it. Use `/cutscene demo` for a safe preview.
Not done: a short version for repeat fights, the editor, post effects.

## 8. Heart ending

A cutscene after phase 5, not a sixth phase:

1. The Heart turns into a giant monster, wrecks the arena and throws the player
   far away.
2. Ricardo appears, says he will hardly survive, and deflects its attacks.
3. By his own choice he sends the player into the past, to the first days of
   Amethyst seeping into the world.
4. The mod ends: to be continued.

The Heart is not killed and drops nothing (the Heart's core item is removed).

### After the cutscene

- A screen with two buttons: **Leave the game** (to the title screen) and
  **Stay in the world**. It is shown once and never again after rejoining.
- Staying, the world does not change, except:
  - Ricardo is gone;
  - Amethyst creatures vanish from the overworld, the tower included, and stop
    spawning there;
  - the Amethyst world stays as it is, with the arena left as the cutscene
    wrecked it.
- The Heart cannot be fought again, except from its spawn egg.

Also:

- Done for the cinematic ending. Older completed saves retain the rift home.
- Then Heart balance: a balance table and fight reports for the Heart.
- A damage-per-second table for the weapons.

## 9. Ruins and the way to them

**Status:** the fixed places and the new buildings are done. Each site has
its own coordinates (`WorldSites.Kind`: the house at -320 260, the Centre at
480 320, Filan at 520 -480, the palace at -580 -540) and moves at most 120
blocks to the flattest dry ground near them. The buildings are prepared
structures (`data/amethystmod/sites`, written by `tools/build_mod_sites.py`):
a new cottage as the house, the Centre with the Chaos Flask in its church,
Filan with the pit, Ricardo, the altar and the bunker holding the Shard of
Purity, and the palace with the crown. The relics moved on purpose (see
[progression.md](progression.md)). Left: the map, the scroll, each place's
loot, and the in-game texts that still describe the old ruins (the guide,
Ricardo's altar quest, the note), to be redone after the final playthroughs.

### Fixed places

- Replace the random placement of the starting house and the three ruins
  (`WorldSites.choose`, today a random angle and distance 250–1200 blocks from
  the tower) with **fixed coordinates**, the same in every world.
- Water, cliffs and slopes differ between seeds, so each site needs a
  foundation or levelled ground under it.
- Keep every site within about 1000 blocks of the tower, so that one map covers
  all of them.

### The map

The lectern in the starting house gets a **map item** instead of the coordinates
book:

- A real map item that can be held and looked at, with the area around the
  tower drawn on it.
- Marks for the tower and the three ruins (and the house).
- The player's own marker, as on a normal map.
- Right-click opens the map in a large window over the game (not the whole
  screen). Hovering over a mark there shows its name and coordinates.

### The book

- The book stays, but not as a vanilla written book: a lore item, such as a
  scroll, with its own texture.

### Each ruin

Rework the three ruins one at a time, with purified apples in their loot
(section 1). What each becomes (details in [progression.md](progression.md)):

- **The crater → ruins of Filan:** ruins on the surface, the ruined library,
  and a pit in front of the bunker entrance with Ricardo and the altar. The
  bunker below is reworked and holds nothing amethyst except purified things.
- **The square → ruins of the Centre,** improved. Amethyst and ordinary loot.
- **The castle → the Emperor's palace.**
- The starting house is replaced by a new cottage (done).

Loot follows the rule in [progression.md](progression.md#loot-rule) and is set
for each place as it is reworked.

## 10. Lore texts

Per [lore.md](lore.md):

- Rename Амитариэль / Amitariel to **Аметириэль / Ametiriel** in all texts
  (language files, guide, messages). The internal id `amitariel` stays, so
  existing worlds keep working.
- Rewrite the 10 placeholder pages (`lore.amethystmod.*`).
- Rewrite Ricardo's dialogue: Kelhun's student, centuries old.
- Put in Kelhun's last words and Elra's diary.
- Decide about "the Guardians" and the crater.
- **(proposal)** A purple sun in the Amethyst world's sky, from Kelhun's
  prophecy.
- **(proposal)** Redstone, the Emperor's blood, as part of the altar.

## 11. Infection rework

The cores were a placeholder. In the lore Amethyst spreads by itself. A plan
document comes first, as for the previous rework
([infection-rework-plan.md](infection-rework-plan.md)). The idea:

- Every point of the world has an **infection level** from seed noise, like a
  biome map. A block is infected where the level is above a **threshold**.
- **The world is already infected when created:** about a quarter to a third of
  the land, more far from spawn and around the tower. Chunks are generated
  infected, so it costs the server tick nothing and nothing visibly repaints.
- **It spreads in groups by itself:** the threshold slowly drops, so patches
  grow along the noise, put out tendrils, and new islands appear ahead of them.
- **Strength by level:** at the edge only soil, sand and trees; deeper, stone
  and crystal pikes; in the middle, the crystal wastes biome.
- **Cleansing** starts after Ametiriel falls (not after the Heart, which is not
  beaten) and is the same in reverse: the threshold rises. Purified armour
  still cleanses around the player.
- The starting house and the ruins stay clean; the tower is at the maximum.
- Cores become secondary (nests of creatures, places where it grows faster) or
  are removed.
- While playing, only loaded chunks near players are repainted, through the
  existing budgeted painter.

## 12. Old open items

- The infection painting stall at world creation (may go away with section 11).
- ~~Some abilities do not damage the Heart's nodes.~~ Fixed: area abilities
  count as weak-point hits when their reach covers one.
- Asset generators are out of sync with the committed resources: never run
  `tools/gen_all.py`. `tools/item3d.py` still builds models for the removed
  items (crystal hammer, flame and frost blades and staffs, storm blade, void
  edge); remove those calls, and build one model at a time until then. The
  removed items are also still in `gen_content.py`, `lang_uk.py`,
  `gen_textures.py`, `guide_text.py` and `gen_story.py`: running any of them
  brings back their files or language keys.
- `AMETHYST_MOD_OVERVIEW.md` describes 0.2.0 and needs rewriting for 1.0.0
  (with the in-game texts, after the final playthroughs).
- The self-test keeps its world in `run/selftest_world`; a finished Heart or
  Ametiriel there makes later runs fail, so move it aside before a run.
- The item table page made earlier (a claude.ai artifact) shows the items
  before the rework and needs updating.

## 13. Item rework

**Done.** Amethyst armour is made of a new amethyst ingot (eight crystal blocks
around a resonant shard); the crystal block takes nine essence.

Per [progression.md](progression.md):

- Remove 16 items (four elemental swords, the crystal hammer, two staffs, five
  artifacts, the flame and frost crystals, the portal core, the Heart's core)
  with everything that refers to them.
- Change sources: purified armour, the purifier blade and the purified spear
  only from the altar; no crafts for the prism scepter, blink ring, vampiric
  shard, crystal totem and purified apples; the Purity Amulet only from
  Ricardo; the Purity Aegis only crafted.
- Ricardo takes essence but sells nothing amethyst.
- Passive artifacts work only from the hotbar.
- Amethyst armour and tools: a more expensive craft.
- Lower the prism scepter's damage.
- A new model for the crystal bow.

## 14. New models

New models were made in `tools/concepts/` (see the README in each folder).
That folder is kept on the author's machine, not in git, except the sources
`tools/build_mod_sites.py` reads (`ruins/` v2 variants, the extractor, the
library original, `spawn_house/`):

- `ametiriel/crown/`: Ametiriel, both forms;
- `ametiriel/rift/`: the Amethyst Projection, both forms (section 15);
- `bestiary/models/`: the six creatures (stalker, weaver, shard walker,
  void lurker, geode colossus, celestial drifter).

They are already in the mod's geo format (`parts`, `cubes`, the same `anim`
types) with colour and glow textures, so replacing a model is mostly copying
its geo JSON and textures into `assets/amethystmod/`. Notes:

- The main bones keep their names, so the animations in code still drive
  them. The small crystal parts are named differently; check that nothing
  relies on their names.
- Ametiriel's new model has no orbiting shards (`orbit_*`). The animator
  skips them when they are missing.
- Cube counts stay close to today's (from 58 to 200 per model; the weaver,
  colossus and drifter get 5–25% more). Check against
  [performance.md](performance.md), with and without shaders.
- **Animations:**
  - Ametiriel's were not changed: the new model plays today's keyframes
    (`anim/amitariel.json`).
  - The six creatures got new animations (idle, move, attack and a special
    move each, see `bestiary/README.md`), and the Projection got five peaceful
    clips. They are computed by Python scripts (`bestiary/actions.py`,
    `ametiriel/motion.py`) and stored only in the GLB files; the game does not
    read either.
  - To use them, bake each clip into the keyframe JSON the mod already plays
    for Ametiriel and the Heart, and play it from the creature's state: idle,
    move (timed to its walking speed), attack, and the special move when its
    ability fires. This replaces the procedural animation the creatures use
    today (`GeoModel`).
  - **Done** for Ametiriel and the six creatures. The choreography is copied to
    `tools/mob_anims/actions.py`; `python tools/mob_anims/bake.py` writes
    `anim/mobs/<creature>.json` (one sample per tick), played by
    `MobAnimator`. The stalker's, weaver's and lurker's pounce now tells the
    model (`ANIM_LEAP`). The Projection's model and clips wait for section 15.
- The concept sheet spells the name "Аметариель"; the chosen name is
  Аметириэль.

## 15. The Amethyst Projection

A new character: a projection of Amethyst himself.

- It appears as the story moves on, for example when the player finds a relic
  or an artifact.
- It talks, trying to win the player over to Amethyst's side.
- The model is ready (section 14), with peaceful clips: floating, looking
  around, offering a gift, gestures while speaking, appearing and vanishing.
- The dialogue is to be written later.

## 16. Structure placement

Seen in the first playtest (2026-12-13):

- The tower stands on its base disc above a pit: the ground under it is dug
  out in dirt steps and the disc hangs over the hole.
- A house on a slope in a birch forest stands on bare stone pillars: the
  foundations (`SiteBuilder.foundations`, stone down to the ground under
  every column) look like stilts.

To do: place sites on flatter ground or level the ground under them (fill to
the floor, then blend the edges with the local soil), and make foundations
from the structure's own blocks, filled solid, not single pillars.

**Done:** sites pick the flattest dry ground near their fixed place (section
9); `SiteBuilder` levels the ground under each building, fills the
foundation solid with the structure's own foundation block and blends the
edges into the local soil. The tower's rock mound is filled solid and blends
into the ground by radius 38, with a clear way down from the south door.
Still to see in a real game on several seeds.

## 17. Heart fight fixes from playtesting

- **Done:** a fall of the whole party resets the fight (section 3).
- **Done:** spiral attacks are marked 0.8 s ahead (1 s for the big spiral; it
  was 0.3 and 0.45 s), and short-lived warning circles now fade in and out
  faster, so they reach full brightness. The old circles needed 6 ticks to
  appear and lived only 7, so they never lit up fully.
- **Open:** after a wipe, start over from the beginning (now) or from the
  phase reached with that phase's health refilled. The checkpoint is kinder in
  a long fight but lets the last phase be worn down attempt by attempt.
- Still to do with section 8: a balance table and fight reports for the Heart.

## 18. Ricardo's new weapons

**Done** (2026-12-13), details in [progression.md](progression.md#new-items-for-ricardo):
the Axe of the Great Gnome (96 essence) and the Sword of the Silver Order
(48 essence). Both are 3D models (`tools/item3d.py`), and their effects are
drawn shapes (rings, flashes, the leap's arc), not particles.

Follow-ups:

- Check in game that the leap lands at the end of the drawn arc. The self-test
  checks the maths; real player movement (keys held in the air) may drift.
- Check the arc (`LeapArcRenderer`, drawn after translucent geometry) with
  Iris shaders on.
- More items for the shop: further artifacts are still to be designed.

## 19. To check in game

Built and self-tested, but not yet seen in a real game:

- The new models of Ametiriel and the six creatures, and the creatures' baked
  animations (idle and move blending, attacks, special moves).
- The whole spared-death flow: waking at the entrance, used items given back
  (the self-test's fake player keeps no statistics, so the return could not be
  tested there), weakening after a party defeat, the crack line.
- The building ban on arenas and in the reflection.
- Ametiriel's new blink, lunge and damage.
- The Heart's reset after a wipe and the new spiral warnings.
- The gnome axe (sweep, aiming by look height, leap, landing) and the Silver
  Order sword (parry against Ametiriel's lunge and blink, arrows, skeletons).
- Purified weapon healing and the short apple Absorption.

## Open questions

- Which of the proposals in section 10 to keep (sections 1 and 2 are settled).
- The Heart's reset after a wipe: from the start or from the phase reached
  (section 17).
- The open points at the end of [progression.md](progression.md).
