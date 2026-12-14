package com.amethystmod.world;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.StairsBlock;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A structure drawn in local coordinates (y = 0 is the ground floor, built on the terrain at the site).
 * Stores block states (including explicit air for interiors/subterranean vaults), loot chests, markers
 * (guards, Ricardo, lectern note), and terrain blending instructions so {@link SiteBuilder} can smoothly
 * integrate each structure into any biome and slope without stilts or floating floors.
 */
public final class Blueprint {
	public enum BlendMode {
		/** Level the footprint to local median ground height and blend a gentle slope around it. */
		LEVEL,
		/** Excavate a sunken pit at the center and raise/blend a protective rim around it. */
		CRATER,
		/** Place blocks underground without altering the surface terrain. */
		SUBTERRANEAN
	}

	/** One structure piece placed at a fixed relative (dx, dz) offset from a site's anchor. */
	public record SitePiece(String id, int dx, int dz, Blueprint blueprint, boolean snapToTerrain) {
	}

	/** A chest at a local spot, filled from a loot table, with special items added. */
	public record Chest(BlockPos pos, Direction facing, String lootTable, List<String> extras) {
	}

	/** A named spot: "guard:<entity id>", "ricardo", "note", ... */
	public record Marker(BlockPos pos, String kind) {
	}

	public final Map<BlockPos, BlockState> blocks = new HashMap<>();
	public final List<Chest> chests = new ArrayList<>();
	public final List<Marker> markers = new ArrayList<>();
	public boolean foundations = true;
	public BlendMode blendMode = BlendMode.LEVEL;
	public BlockState foundationBlock = Blocks.STONE_BRICKS.getDefaultState();
	public int clearPad = 1;
	public final Random random;

	public Blueprint(long seed) {
		this.random = Random.create(seed);
	}

	public void set(int x, int y, int z, BlockState state) {
		blocks.put(new BlockPos(x, y, z), state);
	}

	public void set(int x, int y, int z, Block block) {
		set(x, y, z, block.getDefaultState());
	}

	public BlockState get(int x, int y, int z) {
		return blocks.get(new BlockPos(x, y, z));
	}

	public void fill(int x0, int y0, int z0, int x1, int y1, int z1, BlockState state) {
		for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) {
			for (int y = Math.min(y0, y1); y <= Math.max(y0, y1); y++) {
				for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++) {
					set(x, y, z, state);
				}
			}
		}
	}

	public void fill(int x0, int y0, int z0, int x1, int y1, int z1, Block block) {
		fill(x0, y0, z0, x1, y1, z1, block.getDefaultState());
	}

	public void clear(int x0, int y0, int z0, int x1, int y1, int z1) {
		fill(x0, y0, z0, x1, y1, z1, Blocks.AIR.getDefaultState());
	}

	public void remove(int x, int y, int z) {
		blocks.remove(new BlockPos(x, y, z));
	}

	public BlockState brick() {
		int r = random.nextInt(100);
		return r < 58 ? Blocks.STONE_BRICKS.getDefaultState()
				: r < 76 ? Blocks.MOSSY_STONE_BRICKS.getDefaultState()
				: r < 92 ? Blocks.CRACKED_STONE_BRICKS.getDefaultState()
				: Blocks.COBBLESTONE.getDefaultState();
	}

	public BlockState rubble() {
		int r = random.nextInt(100);
		return r < 45 ? Blocks.COBBLESTONE.getDefaultState()
				: r < 70 ? Blocks.MOSSY_COBBLESTONE.getDefaultState()
				: r < 85 ? Blocks.ANDESITE.getDefaultState()
				: Blocks.STONE.getDefaultState();
	}

	public static BlockState stairs(Block block, Direction facing, boolean upsideDown) {
		return block.getDefaultState().with(StairsBlock.FACING, facing)
				.with(StairsBlock.HALF, upsideDown ? BlockHalf.TOP : BlockHalf.BOTTOM);
	}

	public static BlockState slab(Block block, boolean top) {
		return block.getDefaultState().with(SlabBlock.TYPE, top ? SlabType.TOP : SlabType.BOTTOM);
	}

	public void chest(int x, int y, int z, Direction facing, String lootTable, String... extras) {
		chests.add(new Chest(new BlockPos(x, y, z), facing, lootTable, List.of(extras)));
		set(x, y, z, Blocks.CHEST.getDefaultState().with(net.minecraft.block.ChestBlock.FACING, facing));
	}

	public void marker(int x, int y, int z, String kind) {
		markers.add(new Marker(new BlockPos(x, y, z), kind));
	}

	/** Lowest and highest local coordinates used across all blocks (including air). */
	public int[] bounds() {
		return bounds(false);
	}

	/** Lowest and highest local coordinates; if {@code surfaceOnly}, inspects only non-air blocks with y >= -2. */
	public int[] bounds(boolean surfaceOnly) {
		int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		for (Map.Entry<BlockPos, BlockState> e : blocks.entrySet()) {
			BlockPos p = e.getKey();
			if (surfaceOnly && (e.getValue().isAir() || p.getY() < -2)) {
				continue;
			}
			b[0] = Math.min(b[0], p.getX());
			b[1] = Math.min(b[1], p.getY());
			b[2] = Math.min(b[2], p.getZ());
			b[3] = Math.max(b[3], p.getX());
			b[4] = Math.max(b[4], p.getY());
			b[5] = Math.max(b[5], p.getZ());
		}
		if (b[0] == Integer.MAX_VALUE) {
			return surfaceOnly ? bounds(false) : new int[]{0, 0, 0, 0, 0, 0};
		}
		return b;
	}
}
