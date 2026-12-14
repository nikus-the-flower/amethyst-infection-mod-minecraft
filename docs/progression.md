# Progression and items

Which items the mod keeps, where each one comes from, and the way the player
goes through the mod. The work itself is tracked in [roadmap.md](roadmap.md);
the story in [lore.md](lore.md). Parts marked **Done** are built; the rest is
still a plan.

## The places

**Done:** the four places are built as below (the house, Filan, the Centre and
the palace from prepared structures, at fixed places; see roadmap section 9).

| Place | Before | Now |
|---|---|---|
| The house | Starting house, the spawn | A new cottage, the spawn. |
| Filan | The crater (sunken ruins, Ricardo, the altar) | Ruins of Filan: ruins on the surface, the ruined library, and a pit in front of the bunker entrance where Ricardo and the altar stand. The bunker below holds the Shard of Purity. |
| The Centre | The ruins square | Ruins of the Centre: a ruined square and seven buildings; the Chaos Flask lies in the church. |
| The Emperor's palace | The castle | The Emperor's palace, with the crown behind the throne. |
| The Amethyst tower | The tower | The end of the game: Ametiriel, then the Heart. The player comes here fully prepared. |

The loot of each place is still to be set (after the final playthroughs).

### Loot rule

- Everything **amethyst** (gear, artifacts, materials) comes only from crafting,
  the tower, the Amethyst world, or the ruins of the Centre.
- **Ricardo and the bunker** have nothing amethyst except purified things.
- Purified things do not count as amethyst.

## The way through the mod

1. **The house.** The player starts with vanilla things.
2. **Filan.** Ricardo and his shop, the altar, the Shard of Purity in the
   bunker, purified amethyst in the ruins.
3. **The Centre.** Amethyst armour (also craftable), wings, the shield, the
   Chaos Flask.
4. **The Emperor's palace.** The Crown of the Emperor.
5. **The altar.** With the three relics on its pedestals the altar works. It
   turns amethyst armour and the amethyst sword into purified ones, free of
   charge. Ricardo gives the Purity Amulet.
6. **The tower.** Ametiriel, fought in purified armour. He drops his spear,
   one per fight; the altar turns it into the purified spear.
7. **The Heart** and the ending.

Going to the Centre for amethyst armour, or to the tower and back, is a
choice, not a requirement: amethyst armour can also be crafted.

### Difficulty at Ametiriel

- Purified armour: the intended level.
- Amethyst armour: harder.
- Diamond or netherite: very hard.

## The altar

It works as it does today:

- the three relics (crown, flask, shard) stand on the pedestals around the
  altar and are not used up;
- while all three stand there, an item laid on the altar is purified;
- what it purifies: essence into purified amethyst, amethyst armour pieces into
  purified pieces, the amethyst sword into the purifier blade, Ametiriel's spear
  into the purified spear.

Purified amethyst can therefore be made only once the altar works; before that
it is found in the ruins.

## Essence

- Ricardo takes essence as payment but never sells it.
- His shop has nothing amethyst. Today (essence): cereal with milk 8, country
  potatoes 5, three purified bread 3, a purified apple 14 (limited, see roadmap
  section 1), the compendium 2, his journal 20, the vampiric shard 40, Raskat
  64, the Sword of the Silver Order 48, the Axe of the Great Gnome 96 (64 + 32).
  More items are still to be designed.
- Essence also goes into amethyst crafting.

## Artifacts

- **Passive** artifacts (they give a power on their own) work only from the
  hotbar.
- **Active** artifacts (used with a click) work as today.

## Items that stay

| Item | Where it comes from |
|---|---|
| Amethyst armour (4 pieces) | Craft (more expensive than today) and loot |
| Amethyst tools (4) | Craft (more expensive than today) and loot |
| Purified armour (4 pieces) | Only the altar. No craft, no loot |
| Amethyst sword | Craft and loot |
| Crescent blade | As today |
| Talis hammer → **Raskat** (Раскат) | Renamed, so it is not taken for Mjölnir; check the model too. Charge and lightning slam as today. Bought from Ricardo; no longer amethyst, so the craft from brilliant amethyst goes |
| Purifier blade | Only the altar. No craft, no loot. Heals 12% of the damage it deals to Amethyst creatures |
| Ametiriel's spear | Ametiriel, one per fight |
| Purified spear | Only the altar, from Ametiriel's spear. No craft. Heals 12% like the blade |
| Amethyst shield | Craft, or loot in the Centre or the tower |
| Crystal bow | New model. Craft and loot |
| Crystal arrows | Craft and loot. No longer sold by Ricardo |
| Prism scepter | No craft; loot. A quarter of the old damage (1.5 every 4 ticks), cut twice |
| Purity Amulet | Only Ricardo's gift. Removed from the tower loot |
| Purity Aegis | Only craft |
| Blink ring | Only loot, the tower included. No craft, not sold |
| Vampiric shard | As today, without the craft. Not amethyst, so Ricardo keeps selling it |
| Crystal totem | Only loot |
| Amethyst wings | Not armour but an artifact. Only loot, in the Centre or the tower |
| Purified apple | Bought from Ricardo or found. No craft. Absorption lasts 10 s and is not renewed while it lasts |
| Purified bread | The everyday food: Ricardo sells three for 3 essence |
| Axe of the Great Gnome | Bought from Ricardo (new, see below) |
| Sword of the Silver Order | Bought from Ricardo (new, see below) |
| Cereal with milk, country potatoes | As today |
| Essence | Loot and drops; Ricardo takes it, never sells it |
| Purified amethyst | The altar, or found in the ruins before that |
| Resonant shard, crystal geode | As today |
| The three relics | As today; needed for the altar |
| Compendium, Ricardo's journal, lore pages | As today |

## Items to remove

- Swords: flame brand, frost edge, storm blade, void edge.
- Hammers: crystal hammer.
- Staffs: flame staff, frost staff.
- Artifacts: aegis heart, thunder shard, gravity orb, stasis crystal,
  berserker core.
- Materials: flame crystal, frost crystal.
- Other: portal core, the Heart's core (the Heart is not killed and drops
  nothing).

Removing them also means cleaning up their recipes, loot entries, Ricardo
trades, models and textures, language keys, compendium pages, the self-test
balance table, advancements, and any mob ability that reuses their effects.
Worlds from 0.2.0 simply lose these items.

## New items for Ricardo

Done (2026-12-13): both are in the game, as 3D models, their effects drawn
shapes rather than particles. As built:

- **Axe:** damage 11 with extra knockback, gnome steel (fast on wood, 6000
  uses). A tap of right-click sweeps around the player (1 s cooldown). Holding
  it aims a leap straight ahead, the farther the higher the player looks (3
  blocks at 30 degrees down or lower, 16 at 45 degrees up or higher), onto the
  ground nearest their height; a glowing golden arc and a ring show it to the
  leaper. The landing deals up to 12 within 4 blocks and throws enemies back
  (not bosses); no fall damage; 5 s cooldown. Sneak to strip logs.
- **Sword:** damage 8.5. Right-click opens a half-second parry: a melee blow
  or a projectile from in front does nothing and throws the attacker back (not
  bosses); spells, explosions and blows from behind go through. Cooldown 1.5 s
  after a caught blow, 1 s after a miss. No shield pose: with it the game
  would block everything, spells included, for free.

The plan as first written:

Not amethyst, so they fit Ricardo's shop.

- **Axe of the Great Gnome** (Топор великого гнома): Kelhun's axe, from the
  server, where it was a plugin item (Sharpness VI, Knockback IV, Efficiency X,
  practically unbreakable). Rebuilt as a real mod item:
  - tap right-click: a sweep around the player;
  - hold right-click: a parabola shows where the player will land; release to
    leap there; the landing damages and throws back the enemies around;
  - bosses are not thrown back; no fall damage from the leap;
  - Ricardo sells it, expensive, and tells the player it was the axe of his
    teacher and good friend, and that the player needs it more now.
- **Sword of the Silver Order** (меч Серебряного ордена, see
  [lore.md](lore.md#the-silver-order)): right-click opens a short parry
  window.
  - A parried hit does no damage and throws the attacker back (bosses are not
    thrown).
  - Melee hits and projectiles can be parried.
  - A cooldown after a successful parry; whether a missed parry also costs
    something is open.
- More artifacts to be designed.

## Amethyst armour craft

**Done** in a simpler form: an amethyst ingot (eight crystal blocks around a
resonant shard; a crystal block is nine essence) and essence. Helmet and
boots take one ingot, chestplate and leggings two; tools take crystal blocks.
The plan as first written:

The world will start a quarter or more infected, so essence will be plentiful
and the craft should cost much more than today:

1. Compressed essence: 9 essence.
2. Amethyst material: a resonant shard in the centre, 8 compressed essence
   around it.
3. The armour is crafted from the material.

How many pieces of material each armour piece takes is still open.

## Still open

- More artifacts for Ricardo's shop.
- The shield: keep or remove. The parry sword and the shield both use
  right-click, so they cannot be used together.
- Loot of each place, set when it is reworked.
