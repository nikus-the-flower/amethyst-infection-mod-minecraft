package com.amethystmod.world;

import com.amethystmod.AmethystMod;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;

/**
 * Loads gzipped JSON site blueprints bundled in {@code /data/amethystmod/sites/<id>.json.gz}.
 * Supports full vanilla and mod BlockStates with properties (stairs, slabs, fences, walls, doors,
 * lanterns, altar, pedestals, etc.).
 */
public final class SiteLoader {
	private SiteLoader() {
	}

	public static Blueprint load(String resourceId, long seed) {
		Blueprint bp = new Blueprint(seed);
		String path = "/data/" + AmethystMod.MOD_ID + "/sites/" + resourceId + ".json.gz";
		try (InputStream raw = SiteLoader.class.getResourceAsStream(path)) {
			if (raw == null) {
				AmethystMod.LOGGER.error("Missing site blueprint resource: {}", path);
				return bp;
			}
			try (GZIPInputStream gz = new GZIPInputStream(raw);
				 InputStreamReader reader = new InputStreamReader(gz, StandardCharsets.UTF_8)) {
				JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();

				String blend = root.has("blend") ? root.get("blend").getAsString() : "level";
				bp.blendMode = switch (blend) {
					case "crater" -> Blueprint.BlendMode.CRATER;
					case "subterranean" -> Blueprint.BlendMode.SUBTERRANEAN;
					default -> Blueprint.BlendMode.LEVEL;
				};
				if (root.has("foundation")) {
					bp.foundationBlock = parseState(root.get("foundation").getAsString());
				}
				if (root.has("clear_pad")) {
					bp.clearPad = root.get("clear_pad").getAsInt();
				}

				JsonArray palArr = root.getAsJsonArray("palette");
				BlockState[] palette = new BlockState[palArr.size()];
				for (int i = 0; i < palArr.size(); i++) {
					palette[i] = parseState(palArr.get(i).getAsString());
				}

				JsonArray blocksArr = root.getAsJsonArray("blocks");
				for (JsonElement el : blocksArr) {
					JsonArray e = el.getAsJsonArray();
					int x = e.get(0).getAsInt();
					int y = e.get(1).getAsInt();
					int z = e.get(2).getAsInt();
					int si = e.get(3).getAsInt();
					if (si >= 0 && si < palette.length) {
						bp.set(x, y, z, palette[si]);
					}
				}

				if (root.has("chests")) {
					for (JsonElement el : root.getAsJsonArray("chests")) {
						JsonObject c = el.getAsJsonObject();
						JsonArray p = c.getAsJsonArray("pos");
						Direction facing = parseDirection(c.has("facing") ? c.get("facing").getAsString() : "south");
						String loot = c.get("loot").getAsString();
						List<String> extras = new ArrayList<>();
						if (c.has("extras")) {
							for (JsonElement ex : c.getAsJsonArray("extras")) {
								extras.add(ex.getAsString());
							}
						}
						bp.chests.add(new Blueprint.Chest(
								new BlockPos(p.get(0).getAsInt(), p.get(1).getAsInt(), p.get(2).getAsInt()),
								facing, loot, List.copyOf(extras)));
					}
				}

				if (root.has("markers")) {
					for (JsonElement el : root.getAsJsonArray("markers")) {
						JsonObject m = el.getAsJsonObject();
						JsonArray p = m.getAsJsonArray("pos");
						bp.markers.add(new Blueprint.Marker(
								new BlockPos(p.get(0).getAsInt(), p.get(1).getAsInt(), p.get(2).getAsInt()),
								m.get("kind").getAsString()));
					}
				}
			}
		} catch (Exception e) {
			AmethystMod.LOGGER.error("Failed to load site blueprint {}", path, e);
		}
		return bp;
	}

	public static BlockState parseState(String spec) {
		if (spec == null || spec.isEmpty()) {
			return Blocks.AIR.getDefaultState();
		}
		String blockPart = spec;
		String propsPart = null;
		int br = spec.indexOf('[');
		if (br >= 0) {
			blockPart = spec.substring(0, br);
			int end = spec.lastIndexOf(']');
			propsPart = end > br ? spec.substring(br + 1, end) : spec.substring(br + 1);
		}
		Identifier id = Identifier.tryParse(blockPart);
		if (id == null || !Registries.BLOCK.containsId(id)) {
			AmethystMod.LOGGER.warn("Unknown block id in site blueprint: {}", blockPart);
			return Blocks.AIR.getDefaultState();
		}
		Block block = Registries.BLOCK.get(id);
		BlockState state = block.getDefaultState();
		if (propsPart != null && !propsPart.isEmpty()) {
			StateManager<Block, BlockState> sm = block.getStateManager();
			for (String pair : propsPart.split(",")) {
				int eq = pair.indexOf('=');
				if (eq <= 0) {
					continue;
				}
				String key = pair.substring(0, eq).trim();
				String val = pair.substring(eq + 1).trim();
				Property<?> prop = sm.getProperty(key);
				if (prop != null) {
					state = applyProperty(state, prop, val);
				}
			}
		}
		return state;
	}

	private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> prop, String val) {
		Optional<T> parsed = prop.parse(val);
		return parsed.isPresent() ? state.with(prop, parsed.get()) : state;
	}

	private static Direction parseDirection(String s) {
		return switch (s) {
			case "north" -> Direction.NORTH;
			case "east" -> Direction.EAST;
			case "west" -> Direction.WEST;
			default -> Direction.SOUTH;
		};
	}
}
