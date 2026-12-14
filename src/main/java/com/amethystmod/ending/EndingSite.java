package com.amethystmod.ending;

import com.amethystmod.AmethystMod;
import com.amethystmod.block.ModBlocks;
import com.amethystmod.world.TempleDesign;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.ChunkStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the ending happens, by the Temple of the Amethyst: the landing platform outside the temple wall,
 * south-east of the arena, with the big story crystal, and the fixed points of the scene. Everything is a
 * pure function of position (like {@link TempleDesign}), so the same world always gives the same places.
 *
 * <p>Temple coordinates: block (0, 0) is the arena's centre, the floor's top is y {@value TempleDesign#FLOOR_Y} + 1
 * (players stand at y 101). The platform's centre block is ({@value #SITE_X}, {@value #SITE_Z}), 96 blocks from
 * the centre, at azimuth 68° from +X towards +Z (yaw 158: looking from the platform at the arena).
 */
public final class EndingSite {
	/** Raise when the site changes: worlds with an older site get the new parts (into air only). */
	public static final int VERSION = 2;
	public static final int SITE_X = 36;
	public static final int SITE_Z = 89;
	/** The platform's top block layer (same as the arena floor): feet stand one higher. */
	public static final int TOP_Y = TempleDesign.FLOOR_Y;
	public static final double PLATFORM_RADIUS = 6.5;
	/** Height of the giant the platform is laid out for, in blocks from the arena floor. */
	public static final double GIANT_HEIGHT = 90;

	/** Centre of the arena on the floor (feet level). */
	public static final Vec3d ARENA = new Vec3d(0.5, TempleDesign.FLOOR_Y + 1, 0.5);
	/** The player's feet on the platform, by the crystal. */
	public static final Vec3d IMPACT = new Vec3d(SITE_X + 0.5, TOP_Y + 1, SITE_Z + 0.5);
	/** Yaw from the platform towards the arena (local +Z of the scene points). */
	public static final float YAW = MathHelper.wrapDegrees((float) Math.toDegrees(Math.atan2(ARENA.z - IMPACT.z, ARENA.x - IMPACT.x)) - 90.0f);
	/** Azimuth of the platform seen from the arena centre, degrees from +X towards +Z (as in TempleDesign). */
	public static final double AZIMUTH = Math.toDegrees(Math.atan2(SITE_Z, SITE_X));

	/** Where the players stand on the platform, local to IMPACT (z towards the arena, x to the left of someone facing it); the first is IMPACT. */
	private static final double[][] SPOTS = {
			{0, 0}, {-1.7, 0.8}, {1.7, 0.8}, {0, 1.9}, {-1.7, -1.0}, {-3.4, 0.2}, {3.4, 1.4}, {-3.3, 1.9},
			{1.7, 2.8}, {-1.7, 2.8}, {0, 3.8}, {-4.4, -1.2}, {3.2, 3.4}, {-3.2, 3.6}, {0, -1.6}, {-2.6, -2.6}
	};

	private static final double COS = Math.cos(Math.toRadians(YAW));
	private static final double SIN = Math.sin(Math.toRadians(YAW));

	private EndingSite() {
	}

	/** Scene-local (z towards the arena, x to its left, y up) around IMPACT, to world. */
	public static Vec3d local(double x, double y, double z) {
		return new Vec3d(IMPACT.x + x * COS - z * SIN, IMPACT.y + y, IMPACT.z + x * SIN + z * COS);
	}

	/** World block centre to scene-local x and z around IMPACT. */
	static double localX(int bx, int bz) {
		double dx = bx + 0.5 - IMPACT.x;
		double dz = bz + 0.5 - IMPACT.z;
		return dx * COS + dz * SIN;
	}

	static double localZ(int bx, int bz) {
		double dx = bx + 0.5 - IMPACT.x;
		double dz = bz + 0.5 - IMPACT.z;
		return -dx * SIN + dz * COS;
	}

	static int hash(int x, int y, int z) {
		int h = x * 73856093 ^ y * 19349663 ^ z * 83492791;
		h ^= h >>> 13;
		h *= 0x5bd1e995;
		h ^= h >>> 15;
		return h & 0x7fffffff;
	}

	// ---- the design ---------------------------------------------------------------------------------------

	/** One spike of the story crystal: base (scene-local), direction, length, base radius. */
	private record Spike(double x, double z, double dx, double dy, double dz, double length, double radius) {
		Spike {
			double n = Math.sqrt(dx * dx + dy * dy + dz * dz);
			dx /= n;
			dy /= n;
			dz /= n;
		}
	}

	private static final Spike[] CRYSTAL = {
			new Spike(3.0, -3.2, 0.18, 1, -0.28, 15, 1.9),
			new Spike(1.5, -4.7, -0.35, 1, -0.2, 8, 1.15),
			new Spike(4.6, -1.7, 0.45, 1, 0.1, 6, 0.9),
	};

	/** The site's block at a world position, or null where the site has nothing. */
	public static BlockState stateAt(int bx, int y, int bz) {
		double lx = localX(bx, bz);
		double lz = localZ(bx, bz);
		if (Math.abs(lx) > 9 || lz < -9 || lz > 11) {
			return null;
		}
		int ry = y - TOP_Y;
		if (ry >= 0) {
			BlockState crystal = crystal(lx, ry, lz);
			if (crystal != null) {
				return crystal;
			}
		}
		double rl = Math.sqrt(lx * lx + lz * lz);
		boolean disc = rl <= PLATFORM_RADIUS;
		boolean spur = lz >= 2 && lz <= 10.5 && Math.abs(lx) <= 2.5;
		if (!disc && !spur) {
			return null;
		}
		if (ry > 0) {
			return null;
		}
		double depth = disc ? 2 + (PLATFORM_RADIUS - rl) * 1.6 : 2 + (2.5 - Math.abs(lx)) * 1.2;
		depth += hash(bx, 5, bz) % 3;
		if (-ry > depth) {
			return null;
		}
		if (ry == 0) {
			if (disc && rl > PLATFORM_RADIUS - 0.75) {
				return ModBlocks.AMETHYST_CRYSTAL_BLOCK.getDefaultState();
			}
			return hash(bx, 1, bz) % 5 == 0 ? ModBlocks.CRYSTALLIZED_STONE.getDefaultState() : ModBlocks.AMETHYST_BRICKS.getDefaultState();
		}
		if (ry >= -2) {
			return ModBlocks.AMETHYST_BRICKS.getDefaultState();
		}
		int h = hash(bx, y, bz) % 100;
		if (h < 5) {
			return ModBlocks.BRILLIANT_AMETHYST.getDefaultState();
		}
		return h < 55 ? ModBlocks.INFECTED_STONE.getDefaultState() : ModBlocks.CRYSTALLIZED_STONE.getDefaultState();
	}

	private static BlockState crystal(double lx, int ry, double lz) {
		double py = ry + 0.5;
		for (Spike s : CRYSTAL) {
			// distance from the spike's axis, and how far up it this block is
			double vx = lx - s.x, vy = py, vz = lz - s.z;
			double t = vx * s.dx + vy * s.dy + vz * s.dz;
			if (t < -0.5 || t > s.length) {
				continue;
			}
			double ax = vx - t * s.dx, ay = vy - t * s.dy, az = vz - t * s.dz;
			double d = Math.sqrt(ax * ax + ay * ay + az * az);
			double f = Math.max(0, t) / s.length;
			double radius = s.radius * (1.0 - f) + 0.3;
			if (d <= radius) {
				if (f > 0.82) {
					return ModBlocks.BRILLIANT_AMETHYST.getDefaultState();
				}
				return d > radius - 0.9 ? ModBlocks.CLEAR_AMETHYST.getDefaultState() : ModBlocks.AMETHYST_CRYSTAL_BLOCK.getDefaultState();
			}
		}
		return null;
	}

	// ---- building -----------------------------------------------------------------------------------------

	/**
	 * Room kept clear over the platform and between it and the temple's island (24 blocks up), so the
	 * players can stand there and see the arena whatever the ground did there.
	 */
	public static boolean clearsAt(int bx, int y, int bz) {
		int ry = y - TOP_Y;
		if (ry < 1 || ry > 24) {
			return false;
		}
		double lx = localX(bx, bz);
		double lz = localZ(bx, bz);
		boolean disc = lx * lx + lz * lz <= PLATFORM_RADIUS * PLATFORM_RADIUS;
		boolean corridor = Math.abs(lx) <= PLATFORM_RADIUS && lz >= 0 && lz <= 12;
		return (disc || corridor) && crystal(lx, ry, lz) == null;
	}

	/**
	 * Whether the site may replace this block: air, plants, liquids and the Amethyst world's own ground
	 * (its stone, sand, grass and infected blocks, crystals and crystal veins), never anything holding
	 * a block entity. Whatever else is there (players' building) stays.
	 */
	static boolean natural(ServerWorld world, BlockPos pos, BlockState state) {
		if (state.isAir()) {
			return true;
		}
		if (world.getBlockEntity(pos) != null) {
			return false;
		}
		Block b = state.getBlock();
		return state.isReplaceable() || !state.getFluidState().isEmpty()
				|| b instanceof com.amethystmod.block.InfectedBlock || b instanceof com.amethystmod.block.InfectedLogBlock
				|| b instanceof com.amethystmod.block.GrowingCrystalBlock
				|| b == ModBlocks.CLEAR_AMETHYST || b == ModBlocks.AMETHYST_CRYSTAL_BLOCK || b == ModBlocks.BRILLIANT_AMETHYST
				|| state.isIn(net.minecraft.registry.tag.BlockTags.BASE_STONE_OVERWORLD) || state.isIn(net.minecraft.registry.tag.BlockTags.DIRT)
				|| state.isIn(net.minecraft.registry.tag.BlockTags.SAND) || state.isOf(net.minecraft.block.Blocks.GRAVEL);
	}

	/**
	 * Builds the site: the platform and the crystal, and the clear room above them, over air and the world's
	 * natural ground only, never inside the temple's own island. Returns the blocks changed.
	 */
	static int build(ServerWorld world) {
		int placed = 0;
		BlockPos.Mutable pos = new BlockPos.Mutable();
		int minX = SITE_X - 14, maxX = SITE_X + 14, minZ = SITE_Z - 14, maxZ = SITE_Z + 14;
		for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
			for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
				world.getChunk(cx, cz, ChunkStatus.FULL, true);
			}
		}
		for (int y = TOP_Y - 18; y <= TOP_Y + 24; y++) {
			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					BlockState state = stateAt(x, y, z);
					if (state == null && clearsAt(x, y, z)) {
						state = net.minecraft.block.Blocks.AIR.getDefaultState();
					}
					if (state == null || TempleDesign.stateAt(x, y, z) != null) {
						continue;
					}
					BlockState now = world.getBlockState(pos.set(x, y, z));
					if (!now.equals(state) && natural(world, pos, now)) {
						world.setBlockState(pos, state, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
						placed++;
					}
				}
			}
		}
		AmethystMod.LOGGER.info("Ending site by the temple: {} blocks changed around {} {} {}", placed, SITE_X, TOP_Y, SITE_Z);
		return placed;
	}

	/** Whether the platform's floor stands under IMPACT (the site is in the world). */
	public static boolean present(ServerWorld world) {
		BlockPos under = BlockPos.ofFloored(IMPACT).down();
		return world.isChunkLoaded(under) && !world.getBlockState(under).isAir();
	}

	/** Retire only an intact, matching v1 crystal. Leave altered clusters and their plinth alone. */
	static void retireOldSpikes(ServerWorld world) {
		List<BlockPos> old = new ArrayList<>();
		float yaw = MathHelper.wrapDegrees((float)Math.toDegrees(Math.atan2(-52,-21))-90f);
		double c = Math.cos(Math.toRadians(yaw)), s = Math.sin(Math.toRadians(yaw));
		for (int x=-10;x<=10;x++) for (int z=-10;z<=10;z++) for (int y=1;y<=16;y++) {
			BlockState expected = crystal(x*c+z*s,y,-x*s+z*c);
			if (expected == null) continue;
			BlockPos pos = new BlockPos(21+x,TOP_Y+y,52+z);
			if (!world.getBlockState(pos).equals(expected) || world.getBlockEntity(pos)!=null) return;
			old.add(pos);
		}
		for (BlockPos pos: old)
			world.setBlockState(pos,net.minecraft.block.Blocks.AIR.getDefaultState(),Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
	}

	// ---- where players stand ------------------------------------------------------------------------------

	/** Free spots for {@code count} players on the platform: solid floor, two blocks of room; IMPACT first. */
	public static List<Vec3d> spots(ServerWorld world, int count) {
		List<Vec3d> free = new ArrayList<>();
		for (double[] s : SPOTS) {
			Vec3d p = local(s[0], 0, s[1]);
			if (standable(world, p)) {
				free.add(p);
			}
		}
		if (free.isEmpty()) {
			free.add(IMPACT);
		}
		List<Vec3d> out = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			out.add(free.get(i % free.size()));
		}
		return out;
	}

	static boolean standable(ServerWorld world, Vec3d feet) {
		BlockPos pos = BlockPos.ofFloored(feet);
		return world.getBlockState(pos.down()).isSolidBlock(world, pos.down())
				&& world.getBlockState(pos).getCollisionShape(world, pos).isEmpty()
				&& world.getBlockState(pos.up()).getCollisionShape(world, pos.up()).isEmpty();
	}

	/** All the spot positions, whatever stands there (for the developer view). */
	public static List<Vec3d> allSpots() {
		List<Vec3d> out = new ArrayList<>();
		for (double[] s : SPOTS) {
			out.add(local(s[0], 0, s[1]));
		}
		return out;
	}
}
