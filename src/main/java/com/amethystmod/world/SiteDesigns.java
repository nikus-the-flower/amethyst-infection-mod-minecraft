package com.amethystmod.world;

import java.util.List;

/**
 * Defines the four story locations as single structures or multi-building complexes:
 * <ul>
 *   <li>{@code HOUSE}: the redesigned Upgraded Cottage (spawn point, 4 beds, lectern note).</li>
 *   <li>{@code RUINS}: ruins of the Centre (Hub) — 7 authentic Season 2 buildings on exact relative offsets
 *       around a central ruined plaza (holds the Chaos Flask).</li>
 *   <li>{@code CRATER}: ruins of Filan — the pit with Ricardo and the Purification Altar, the reworked
 *       3-floor Prismarine Bunker (holds the Shard of Purity), and 6 authentic Season 2 surface ruins
 *       (including the Library and its intact tuff archive basement).</li>
 *   <li>{@code CASTLE}: the Emperor's Palace — a grand ruined imperial palace in stone, weathered copper
 *       and orange stained glass (holds the Crown of the Emperor).</li>
 * </ul>
 */
public final class SiteDesigns {
	/** Depth of the Filan pit floor below anchor origin Y; the Purification Altar sits at origin.y - CRATER_DEPTH + 1. */
	public static final int CRATER_DEPTH = 10;

	private SiteDesigns() {
	}

	/** Upgraded Cottage spawn house. */
	public static List<Blueprint.SitePiece> housePieces(long seed) {
		return List.of(
				new Blueprint.SitePiece("house", 0, 0, SiteLoader.load("house", seed), true)
		);
	}

	/**
	 * Ruins of the Centre (Hub): central ruined plaza + 7 authentic Season 2 buildings placed on their
	 * real server relative offsets, each individually adapted to local terrain height.
	 */
	public static List<Blueprint.SitePiece> centrePieces(long seed) {
		return List.of(
				new Blueprint.SitePiece("hub_plaza", 0, 0, SiteLoader.load("hub_plaza", seed), true),
				new Blueprint.SitePiece("hub_church", -46, -21, SiteLoader.load("hub_church", seed + 1), true),
				new Blueprint.SitePiece("hub_coast_fort", -22, -23, SiteLoader.load("hub_coast_fort", seed + 2), true),
				new Blueprint.SitePiece("hub_north_gate", 19, -26, SiteLoader.load("hub_north_gate", seed + 3), true),
				new Blueprint.SitePiece("hub_house_west", -36, 10, SiteLoader.load("hub_house_west", seed + 4), true),
				new Blueprint.SitePiece("hub_hotel", -7, 33, SiteLoader.load("hub_hotel", seed + 5), true),
				new Blueprint.SitePiece("hub_gazebo", 33, 39, SiteLoader.load("hub_gazebo", seed + 6), true),
				new Blueprint.SitePiece("hub_beach_house", 43, 16, SiteLoader.load("hub_beach_house", seed + 7), true)
		);
	}

	/**
	 * Ruins of Filan: pit + Ricardo + Purification Altar + 3-floor Prismarine Bunker at anchor (0, 0),
	 * surrounded by 6 authentic Season 2 Filan ruins on their relative pattern offsets, each blended
	 * cleanly into local terrain. Strictly zero amethyst anywhere in Filan or its bunker.
	 */
	public static List<Blueprint.SitePiece> filanPieces(long seed) {
		return List.of(
				new Blueprint.SitePiece("filan_pit_bunker", 0, 0, SiteLoader.load("filan_pit_bunker", seed), true),
				new Blueprint.SitePiece("filan_library", -57, -20, SiteLoader.load("filan_library", seed + 1), true),
				new Blueprint.SitePiece("filan_dark_hall", -29, -9, SiteLoader.load("filan_dark_hall", seed + 2), true),
				new Blueprint.SitePiece("filan_dragon_lair", -29, 20, SiteLoader.load("filan_dragon_lair", seed + 3), true),
				new Blueprint.SitePiece("filan_embassy", 23, -46, SiteLoader.load("filan_embassy", seed + 4), true),
				new Blueprint.SitePiece("filan_south_gate", -52, 38, SiteLoader.load("filan_south_gate", seed + 5), true),
				new Blueprint.SitePiece("filan_outer_wall", -2, 36, SiteLoader.load("filan_outer_wall", seed + 6), true)
		);
	}

	/** The Emperor's Palace ruins (Imperial stone, weathered copper domes, orange stained glass, redstone axis). */
	public static List<Blueprint.SitePiece> palacePieces(long seed) {
		return List.of(
				new Blueprint.SitePiece("emperor_palace", 0, 0, SiteLoader.load("emperor_palace", seed), true)
		);
	}
}
