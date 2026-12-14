# Changelog

Newest version first.

## 1.0.0 (unreleased)

> **Servers and players must update together:** the network protocol changed (cutscenes and the ending), so 0.2.0 and 1.0.0 can't connect to each other. Worlds from 0.2.0 load, but lose the removed items (see Items). Their story sites keep the places they had: ruins already built stay as they were, and ruins not built yet go up as the new buildings in their old place.

### Story sites
- The starting house and the three ruins are new, built from prepared structures:
  - a new cottage as the starting house, with its four beds and the note on the lectern;
  - **the ruins of the Centre** (were the plaza ruins): a ruined square and seven buildings around it; the Chaos Flask lies in the church;
  - **the ruins of Filan** (were the sunken ruins): the pit with Ricardo and the altar in front of a three-floor bunker that holds the Shard of Purity, and six ruins on the surface around it, the library with its archive among them; nothing amethyst is built into them;
  - **the Emperor's palace** (was the castle): a ruined deepslate palace with orange glass; the Emperor's Crown lies behind the throne.
- In a new world the four places stand in the same spots every time, within about 800 blocks of the tower: the house to the south-west, the Centre to the south-east, Filan to the north-east, the palace to the north-west. Each moves at most 120 blocks to find flat, dry ground, and every building sits on the ground under it. Ruins are built when a player comes within 260 blocks (was 200).
- The tower no longer stands on a disc over a dug-out pit: its rock mound is filled solid and blends into the ground around it, and the way from its south door down to the ground is clear.

### Cutscenes

- Staged the ending in the real temple with a crystal plain, a 96-block impact site, separate arm breaches, a gradual dome collapse and a longer rise. The tunnel starts at 72 seconds.
- The ending now plays in the real world: the real Temple of the Amethyst, its island, sky and story crystal, instead of a set above the clouds. You see yourself in it with your own skin, armour, elytra and cape; the blast throws you through the breaking wall into the crystal, the temple comes apart block by block in time with the real destruction, the giant rises over the ruins, and Ricardo takes your own hand. The sky sinks into violet dark and flashes with the big moments, on your client only.
- `/cutscene demo` takes you to the temple's platform, plays the whole ending there and brings you back where you were (also after a quit or a crash). Nothing in the world changes: your client hides the temple's blocks during the scene and puts them back. You cannot be hurt while it plays.
- Two operator shortcuts for testing the ending: `/amethyst heart skip` (Amitariel counts as defeated, you are taken in front of the Heart) and `/amethyst heart kill` (the Heart dies as by the last phase's final hit, so the ending plays; `/kill` skips it).
- During the ending no hands, held items, hotbar, boss bars or toasts show, the real players and the Heart are not drawn (their actors stand in for them), and the camera never goes through a wall.
- Added Ricardo and the Eye of Amethyst to the 77-second rehearsal. Run `/cutscene demo` to see a shield-wide beam, violet reflections, world-space fractures and a first-person fall, seven seals in several planes, the clash and the fall through the closing portal into the time tunnel. The tunnel keeps moving under the choice screen. The rehearsal leaves story progress unchanged.
- Integrated the temple landing site, reversible arena break stages, debris, world aftermath and individual end screen. The landing site also generates at existing temples. The fifth phase now triggers the full finale, including the Heart strike, flight into the crystal, arena collapse and first-person rescue. The choice screen replaces the return rift in newly completed worlds. See `docs/ending-world.md` before using the world-changing developer test.
- A new cutscene system: the camera of a scene is computed by your own client every frame (smooth paths, cuts, field of view, roll, first-person shots), so it no longer jerks. Scenes are files (`assets/amethystmod/cutscenes/*.json`, see `docs/cutscenes.md`) with cinema bars, fades, flashes, titles, subtitles typed out letter by letter, sound and shake on time, and room for models and effects.
- Hold Enter to skip a scene; in a group everyone watching must agree, and the hint shows how many did. The key is in Controls.
- While a scene plays you are safe and held in place, and your controls are taken (the menu and chat still work). Your status effects are no longer replaced by Resistance during a scene.
- `/amethystcutscene shake|flash <0..1>` turns down the camera shake and the flashes; the game's Distortion Effects and Hide Lightning Flashes options count too.
- The Heart's awakening is the first scene on the new system: a wide shot of the temple, a slow push in to the core, the roar. Skipping it starts the fight at once.
- The short held moments of the bosses (Amitariel's scenes, the Heart's phase changes and fall) now turn your view smoothly on your own client instead of by teleports from the server.

### Items
- Sixteen items are gone: the Flame Brand, Frost Edge, Storm Blade and Void Edge, the crystal hammer, the flame and frost staffs, the Aegis Heart, Thunder Shard, Gravity Orb, Stasis Crystal and Berserker Core, the flame and frost crystals, the portal core and the heart core. Their recipes, loot entries and pages in the guide went with them.
- Jaybee Talis's hammer is now called Raskat. Ricardo sells it for 64 essence; it can no longer be crafted.
- Purified armour, the Purifier's Blade and the purified spear come only from the woken altar, for free: no recipe, no loot. Purified amethyst too comes only from the altar once it works; before that, look for it in the ruins.
- Amethyst armour is made of a new material, the amethyst ingot: eight amethyst crystal blocks around a resonant shard. A helmet or boots take one ingot, a chestplate or leggings two, the rest is essence. The crystal block now takes nine essence (was four), and the amethyst tools are made of crystal blocks instead of essence.
- No more recipes for the prism scepter, the blink ring, the vampiric shard, the crystal totem, the purified apple or the amethyst wings. The scepter's beam does a quarter of its old damage (1.5 every 4 ticks, 22 a use).
- The Purity Amulet is only Ricardo's gift: it no longer turns up in tower chests. Tower chests no longer hold purified armour, the Purifier's Blade, purified apples or the hammer either.
- Ricardo takes essence but never sells anything of the amethyst: he no longer buys gold or diamonds for essence and no longer sells crystal arrows, the blink ring, the gravity orb or the stasis crystal. He now sells the vampiric shard (40 essence) and Raskat (64). A Ricardo from an older world forgets his old offers and makes the new ones.
- Artifacts that work on their own (the Purity Amulet, the Purity Aegis, the vampiric shard, the crystal totem, the blink ring's speed) work only from the hotbar or the off hand, not from anywhere in the inventory.
- The crystal bow has a new look: all crystal, no wood.

- New: the Axe of the Great Gnome, Kelhun's axe. It hits like netherite with extra knockback and cuts wood fast. Tap right-click to sweep all around; hold it to aim a leap straight ahead, the farther the higher you look (3 to 16 blocks), shown by a glowing golden arc and a ring where you will land, and release to leap there: the landing hurts and throws back the enemies within 4 blocks, and the leap costs no fall damage. Sneak to strip logs. Ricardo sells it for 96 essence and tells you whose it was. Both new weapons are 3D models, and their effects are drawn shapes (rings, flashes, the arc), not particles.
- New: the Sword of the Silver Order. Right-click opens a half-second parry: a melee blow or a projectile from in front does no harm and throws the attacker back (bosses stand their ground); spells, explosions and blows from behind go through. Ricardo sells it for 48 essence.

### Boss fights
- Falling in a boss fight no longer ends your run (except in hardcore). The killing blow is cancelled: you wake at the arena's entrance with full health, keep everything you carry, and get back what you used up in the fight: food, potions, totems, ender pearls, and an arrow for each shot. A totem of undying in your hand still saves you as usual. The fight report counts the fall.
- Who falls to Amitariel wakes in his hall. The crack in the hall now draws you into his reflection only when you step close to it (5 blocks) and stand there for 3 seconds; he speaks first. Who falls to the Heart wakes outside the temple's south door.
- Each time the whole party falls to Amitariel and he resets, turning time back costs him: his damage drops by 5%, down to 20% after four defeats. The boss bar and the fight report show it.
- After the fall into the reflection Amitariel waits 5 seconds in the centre before he attacks, unless someone comes within 10 blocks. You now land at least 12 blocks from him.
- No building in the reflection, and none near a boss while its fight is on (the hall, the temple): no placing or breaking blocks, no buckets. Creative mode is exempt.
- Purified apples: Ricardo sells each player at most 8 before Amitariel falls and 24 in all after. A few can be found in the ruins. Their Absorption lasts 10 seconds (was 2 minutes), and another apple does not renew it while it lasts, so eating apples back to back no longer out-heals a boss.
- Healing without apples: the Purifier's Blade and the purified spear give you back 12% of the damage they deal to creatures of the Amethyst as health. Purified bread is the everyday food: Ricardo sells three for 3 essence (was two for 6).
- Ricardo rebuilds his goods each time you trade, so one from an older version sells today's goods at today's prices.

- Amitariel hits harder: everything he deals is multiplied by 1.5 (his weakening still takes its 5% steps off that). After his blink the blow comes 0.9 seconds later (was 0.5), so you can turn and step out of reach once you hear the crack. His lunge reaches 1.4 blocks around him (was 2.4), and he fixes his aim 0.4 seconds before the dash with a ringing sound, so a step to the side takes you off his line on foot.

- The Amethyst Heart starts over when the whole party falls: it heals and goes back to its shield crystals, as when everyone leaves (a fall used to leave its phase and health as they were if you came back quickly).
- The Heart's spirals are marked 0.8 seconds before the crystals burst (1 second for the big spiral; was 0.3 and 0.45), and short-lived warning circles now light up fully instead of flickering at half brightness.

### Creatures
- New models for Amitariel's two forms and for the stalker, weaver, shard walker, lurker, geode colossus and drifter.
- The six creatures play baked animation clips instead of the old procedural swing: idle and movement blended by speed (the move clip follows their steps), a melee blow when they strike, and their ability: the stalker's and the lurker's leap, the weaver's lunge, the walker's fan of shards, the colossus's slam, the drifter's volley. The weaver rears up while it hunts you standing still, and the drifter banks into its turns.

### Fight log
- Every boss fight now writes a report to `amethystmod/fights/<date>_<boss>.txt` (and to the log): for each attack, how often it was aimed at you, hit, missed and was blocked, with the damage before and after armour and the biggest single hit; your swings and blows that landed, the damage you dealt with each weapon, healing, your lowest health, deaths and what killed you, items used, your gear, and the boss's phases over time. It ends when the boss dies, vanishes or resets, or everyone dies or leaves; each attempt gets its own report. Blight damage is listed apart, and the killing blow is counted.

### Balance
- Bosses no longer call ordinary creatures into their fights: Amitariel no longer summons weavers and a walker, and the Heart no longer summons stalkers, a colossus, lurkers and walkers. The Heart keeps its own crystal sentinels.
- Only big, slow, well-announced attacks throw you into the air (Amitariel's leap, the Heart's eruption, phase transition and its big crystals). Quick and repeated blows (the whirl, the dash, the spears, the pillars, small crystals, spirals) push you aside but keep you on the ground.
- Amitariel's transformation no longer blights you or throws you high: you landed after the cutscene's protection ended and took fall damage.
- Amitariel's blink: he appears behind you with a crystal crack and strikes half a second later, and only if you are still within reach. The blow used to land on the same tick he appeared.
- The Heart's sector attack: the warning lasts 3.5 seconds instead of 2.2, the danger slices glow strong red and the safe ones green, so they are easy to tell apart.
- Ordinary armour now stops half of its usual share of the amethyst's armour-piercing spells (Amitariel's leap, pillars, spears, shards and storm, the Heart's attacks). Before, only Protection enchantments worked against them, so diamond armour without Protection was no better than none.
- Purified armour against the amethyst: 8% per piece and 40% for the full set (was 15% per piece and 80%), the Purity Amulet 15% on top (was 25%), at most 49%. It now works against everything the amethyst's creatures cast or throw: before it only counted against an empty list of creatures, so it did nothing.

### Fixes
- The Heart now drops its experience: its long death scene outlasted the game's memory of who struck it.
- The Purifier's Blade's bonus against the amethyst was swallowed by the target's hurt immunity right after the sword's own blow. It now lands in full, credited to the wielder (Looting and kill credit work).
- The Purifier's flash and the hammer Raskat are credited to the player.
- Raskat no longer hurts other players.
- The Blink Ring stops at the first wall in the way instead of passing through it.
- Area abilities (Raskat, the spears, the amethyst blade, crystal arrows and others) now count as weak-point hits on the Heart when their reach covers a weak point, and the nodes at its roots are its weak points in its first phase. Area abilities only look for living targets, so they found the body but never the nodes, and did a fraction of their damage.
- Crystal arrows' shards hit amethyst creatures too.
- The amethyst shield strikes back only at blows it really stopped, at most twice a second.
- Ward (purified set) heals once a second, as intended; it fired twice a second.
- Purification (Ward, Purifier's flash) no longer breaks the tower, the temple or the reflection.
- The tower's fourth floor chest uses the best loot table; no chest used it before.
- Spears, hammers and the crescent blade take Sharpness, Smite, Fire Aspect, Looting, Unbreaking and Mending, and spears and hammers can be enchanted at the table.

### Amitariel
- New models for both phases: the apostle in phase 1 and his true form in phase 2 (wings, halo, armoured legs he never stands on, ending in crystal points, with long panels trailing behind, a two-bladed glaive) instead of a red recolor. Neither has the white sparkle pixels of the other crystal mobs.
- Keyframed animations: a heavy, grounded "warrior" style in phase 1 and a floating "divine" style in phase 2, with anticipation, hit-stop, recovery, a swinging cape, hair and skirt, and shards circling him. Each blow lands on the tick the server deals it.
- His reflection: when the fight begins he raises his spear and space itself cracks around the hall like a dome of glass: cracks of light run out along the floor and climb over your head. His blow shatters it; the shards rain down into the hall, light pours in through the holes, and everyone in it falls into its reflection, with no loading screen in between (the light holds until the other side is ready, and the mirror bursts around you there), a crystal disc twice as wide floating in the void, with the hall hanging upside down overhead. Whoever falls off is thrown back. When he dies the reflection cracks and shatters in the same way, and everyone returns to the hall with his drops; if everyone in it dies or leaves, he goes home, whole again, and fights at once when you come back. With a shader pack, the reflection counts as an ordinary world, so the pack keeps the programs it already has: the crossing takes about a second instead of compiling the End's shaders (10+ seconds the first time), and his beams look as they do in the hall. Its sky is his own: where the moon would hang, low in the east, floats a huge cracked mirror showing the hall upside down, circled by two slow rings of shards, under a starry sky with violet nebulae and small shards drifting upward. The sky is a solid painted dome, so it looks the same with any shader pack or none: no clouds, no overworld sky, no moon.
- Fixed: he no longer gets stuck on the dais or on a single block (he steps up a full block, and the dash and the whirl hop over one).
- Fixed: his death scene no longer gets cut by attacks: nothing he starts while dying can replace the kneeling pose.

### Diagnostics
- When the server falls behind, the log now says why (`[stall]` lines): where the server thread is stuck, at 0.5 s and at 2 s into a long tick or a long gap between ticks (when it runs players' packets or other mods' tasks), how long the stall lasted and how much of it went to garbage collection pauses; such pauses over 200 ms are logged with their cause. It costs nothing while the server keeps up.
- If another thread (usually another mod) asks for a chunk the server must load or generate, the `[stall]` report also shows that thread's stack, so the culprit is named.
- Fixed: stepping through the rift into the Amethyst world no longer freezes the game for seconds. The server used to generate the landing terrain on the spot (up to 24 chunks in one tick); now an open rift keeps a few landing spots generated in the background.
- The self-test measures a balance table (`selftest/balance.txt`): damage of each of Amitariel's attacks, in both phases, on stand-ins in no armour, diamond, diamond with Protection IV, netherite with Protection IV, amethyst and purified armour.
- Fixed: with Distant Horizons installed, the game froze for 1–2 seconds every minute or so, in fights too (mobs froze, then hits landed all at once). When DH generated a village with a cat for its far terrain, the vanilla cat asked the server whether it stood in a witch hut, and the server had to generate that chunk on the spot. That check is now skipped off the server thread; DH's far terrain only needs the blocks.

### Amethyst Heart
- New model: a living crystal heart with two chambers, an aortic arch and clawed roots, without white sparkle pixels. The armour plates, weak points, rings and runes stay where they were, so the fight plays the same.
- Keyframed "ritual" animation: one heavy, slow heartbeat, armour plates that open like an iris, and rings and runes that move into a formation for each attack (they drop to the floor for the eruption, lie flat for the shockwaves, stand upright before the death beam). The glow pulses with the beat.
- The rings of shards and the runes stay closer to the body (about a quarter less wide), and their formations only nudge them. The shockwave is redone: the rings wind in tight and spin up while it charges, and each wave slams the Heart down and knocks them out and tips them like a struck gyroscope.
- Fixed: the shard rings no longer jump when an attack starts or ends, the pentagon and eruption no longer jerk, and the Heart now rises from a slump when it awakens instead of sinking.

## 0.2.0 — Polished Geode

This update is all about making boss fights smooth. The Amethyst Heart fight now runs several times faster, with or without shaders, and the server works far less. Summoning circles and crystals got a cleaner new look, and a handful of fight bugs found in playtesting are fixed.

> **Servers and players must update together:** the network protocol changed, so 0.1.0 and 0.2.0 can't connect to each other. Existing worlds are compatible.

### Highlights
- **~15 → 100+ FPS with shaders** and **~45 → ~280 FPS without** in the Heart's final phase (32 chunks, measured).
- **Server tick in the Heart fight cut from ~27 ms to ~7 ms.**
- **New summoning circles and crystals**: clearer, prettier and readable on any floor.

*Measured on a laptop with an i7-14650HX and RTX 4070 Laptop, with Sodium, Iris and about a dozen other mods. Your numbers will differ, but the gain should be similar.*

### Performance
- Full Iris/shader support: the shadow pass uses a simplified Heart model and skips glows, beams, runes and small effects.
- Boss and mob models draw far fewer faces: hidden and fully dark glow faces are no longer rendered.
- Infection spread averages 4–7 ms per tick.

### Boss fights
- Boss bars appear only near the fight (within ~50 blocks) and only once the opening scene starts.
- Heart stage hints no longer run off the screen: the stage name shows as the title, and the hint appears above the hotbar and in chat.
- Amitariel's boss bar shows just his name.

### Visuals
- Summoning circles: a rotating rune ring with a geode pattern inside (no more star), visible even on light blocks.
- Summoned amethyst crystals are faceted, wear the vanilla amethyst texture, and are 1.5× bigger to match their circle and hitbox.
- Fixed flickering on the rift that opens after a boss dies.
- Glowing motes softly fade out near the camera.

### Minor
- Visual effects are computed on the client instead of being streamed from the server, cutting network traffic.
- Removed the Heart's floor tendrils, hidden under the arena anyway.

---

## 0.1.0

First release.
