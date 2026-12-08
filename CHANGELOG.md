# Changelog

Newest version first.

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
