package com.amethystmod.ending;

import com.amethystmod.AmethystMod;
import com.amethystmod.world.AmethystWorld;
import com.amethystmod.world.TempleDesign;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * How the ending wrecks the arena of the Temple of the Amethyst, in three fixed stages, and the work queue
 * that does it a few block layers per tick (saved with the world, so a restart carries on where it was).
 *
 * <ul>
 * <li>Stage 1: a small ragged hole centred on the player's path through the wall.</li>
 * <li>Stage 2, the split floor: four jagged trenches from 6 to 29.6 blocks out, 1 to 6 blocks deep; never
 * the centre (r &le; 5.5), the path from the south door to the centre, the path from the breach to the
 * centre, the pylon pedestals or the columns' feet.</li>
 * <li>Stage 3: the complete dome and its spire fall. Only 2–4 layers of masonry remain.</li>
 * </ul>
 *
 * <p>A block goes only if it is still exactly the temple's own block there ({@link TempleDesign#stateAt}) and
 * holds no block entity: whatever a player built, placed or changed stays. Blocks go without drops, without
 * neighbour updates and without shape updates (no cascades, no item showers). Restoring (a cancelled ending)
 * puts back the temple's block only where there is air.
 */
public final class EndingRuin {
	public static final int STAGES = 3;
	private static final int FLAGS = Block.NOTIFY_LISTENERS | Block.FORCE_STATE | Block.SKIP_DROPS;
	/** Block layers broken a tick, top down (the client times the falling pieces with it). */
	public static final int LAYERS_PER_TICK = 3;
	private static final int LAYERS_PER_TICK_FAST = 12;
	private static final int CHUNK_MIN = -3;
	private static final int CHUNK_MAX = 2;
	private static final double[] CRACKS = {150, 222, 290, 352};
	private static final int DEBRIS_PER_PACKET = 40;
	private static final int DEBRIS_EVERY = 3;

	/** Keeps the temple's chunks loaded while there is work; it runs out on its own 3 s after the last refresh (never saved). */
	private static final ChunkTicketType<ChunkPos> TICKET = ChunkTicketType.create("amethystmod_ending", Comparator.comparingLong(ChunkPos::toLong), 60);

	/** Fast mode (a skipped scene): more layers a tick, no debris. Not saved: after a restart the work goes on at the normal pace. */
	private static boolean fast;
	private static int held;
	private static final List<Long> debrisPos = new ArrayList<>();
	private static final List<Integer> debrisState = new ArrayList<>();
	private static int debrisTimer;
	/** Blocks changed by each finished job since the server started: [stage][0 = broken, 1 = restored] (for the tests). */
	static final int[][] COUNTS = new int[STAGES + 1][2];
	private static int running;

	private EndingRuin() {
	}

	// ---- the zones ----------------------------------------------------------------------------------------

	private static double azimuth(int dx, int dz) {
		return (Math.toDegrees(Math.atan2(dz, dx)) + 360) % 360;
	}

	private static double off(double a, double b) {
		return Math.abs(MathHelper.wrapDegrees(a - b));
	}

	/** Lowest and highest block layer a stage can touch. */
	public static int minY(int stage) {
		return stage == 2 ? TempleDesign.FLOOR_Y - 6 : TempleDesign.FLOOR_Y + 1;
	}

	public static int maxY(int stage) {
		return switch (stage) {
			case 1 -> TempleDesign.FLOOR_Y + TempleDesign.WALL_HEIGHT;
			case 2 -> TempleDesign.FLOOR_Y;
			default -> TempleDesign.topY();
		};
	}

	/** Whether the stage takes the temple's block at (dx, y, dz) (temple coordinates = world x, y, z). */
	public static boolean inZone(int stage, int dx, int y, int dz) {
		int ry = y - TempleDesign.FLOOR_Y;
		double r = Math.sqrt(dx * dx + dz * dz);
		if (r > 34) {
			return false;
		}
		boolean wall = r > TempleDesign.ARENA_RADIUS + 0.5 && r <= 33.5 && ry >= 1 && ry <= TempleDesign.WALL_HEIGHT;
		boolean dome = ry > TempleDesign.WALL_HEIGHT;
		switch (stage) {
			case 1 -> {
				if (!wall) return false;
				// The body crosses at local x=.4, y=9 above the floor.
				double lateral = MathHelper.wrapDegrees(azimuth(dx, dz) - EndingSite.AZIMUTH);
				double across = Math.toRadians(lateral) * r - .4;
				double height = ry - 9.5;
				return across * across + height * height <= 8 + EndingSite.hash(dx, ry, dz) % 4;
			}
			case 2 -> {
				return ry <= 0 && ry >= -6 && floorCrack(dx, ry, dz, r);
			}
			case 3 -> {
				if (dome) return true;
				if (ry < 1 || r < 23 || inZone(1, dx, y, dz)) return false;
				return ry > 2 + EndingSite.hash(dx, 33, dz) % 3;
			}
			default -> {
				return false;
			}
		}
	}

	private static boolean floorCrack(int dx, int ry, int dz, double r) {
		if (r < 6 || r > TempleDesign.ARENA_RADIUS - 0.4) {
			return false;
		}
		// the paths: south door to the centre, breach to the centre
		if (dz > 0 && Math.abs(dx) <= 3) {
			return false;
		}
		double a0 = Math.toRadians(EndingSite.AZIMUTH);
		double along = dx * Math.cos(a0) + dz * Math.sin(a0);
		if (along > 0 && Math.abs(dx * Math.sin(a0) - dz * Math.cos(a0)) <= 3) {
			return false;
		}
		for (double a : TempleDesign.pylonAngles()) {
			double cx = Math.cos(a) * TempleDesign.PYLON_RADIUS, cz = Math.sin(a) * TempleDesign.PYLON_RADIUS;
			if ((dx - cx) * (dx - cx) + (dz - cz) * (dz - cz) <= 9) {
				return false;
			}
		}
		for (int k = 0; k < 10; k++) {
			double a = Math.toRadians(36 * k);
			double cx = Math.cos(a) * 26, cz = Math.sin(a) * 26;
			if ((dx - cx) * (dx - cx) + (dz - cz) * (dz - cz) <= 5) {
				return false;
			}
		}
		double az = azimuth(dx, dz);
		for (int k = 0; k < CRACKS.length; k++) {
			double line = CRACKS[k] + 10 * Math.sin(r * 0.31 + k * 1.7) + 4 * Math.sin(r * 0.83 + k);
			double dist = r * Math.toRadians(off(az, line));
			double width = 0.9 + 1.4 * (r / TempleDesign.ARENA_RADIUS) + 0.4 * (EndingSite.hash(dx, 21, dz) % 3);
			if (dist < width) {
				int depth = 1 + (int) (4.5 * (1 - dist / width)) + EndingSite.hash(dx, 22, dz) % 2;
				return -ry < depth;
			}
		}
		return false;
	}

	// ---- the queue ----------------------------------------------------------------------------------------

	/** Queues breaking a stage (unless done or queued already). */
	static void queueBreak(MinecraftServer server, int stage, boolean skipping) {
		EndingState state = EndingState.get(server);
		state.queue.remove(Integer.valueOf(-stage));
		if (!state.applied(stage) && !state.queue.contains(stage)) {
			state.queue.add(stage);
		}
		fast |= skipping;
		state.markDirty();
	}

	/** Queues putting the temple back for every stage broken or being broken; drops the breaking still queued. */
	static void queueRestore(MinecraftServer server) {
		EndingState state = EndingState.get(server);
		List<Integer> undo = new ArrayList<>();
		for (int stage = STAGES; stage >= 1; stage--) {
			if (state.applied(stage) || (!state.queue.isEmpty() && state.queue.get(0) == stage)) {
				undo.add(-stage);
			}
		}
		state.queue.clear();
		state.queue.addAll(undo);
		state.cursorY = Integer.MIN_VALUE;
		state.markDirty();
	}

	public static boolean busy(MinecraftServer server) {
		return !EndingState.get(server).queue.isEmpty();
	}

	static void tick(MinecraftServer server) {
		if (!server.isRunning()) {
			// stopping: no more chunk work (the queue is saved and goes on at the next start)
			return;
		}
		EndingState state = EndingState.get(server);
		ServerWorld world = server.getWorld(AmethystWorld.WORLD);
		if (state.queue.isEmpty() || world == null) {
			fast = false;
			held = 0;
			return;
		}
		if (held-- <= 0) {
			hold(world);
			held = 20;
		}
		if (!loaded(world)) {
			return;
		}
		int job = state.queue.get(0);
		int stage = Math.abs(job);
		boolean restore = job < 0;
		if (state.cursorY == Integer.MIN_VALUE) {
			state.cursorY = restore ? minY(stage) : maxY(stage);
			running = 0;
		}
		int layers = restore ? LAYERS_PER_TICK * 2 : fast ? LAYERS_PER_TICK_FAST : LAYERS_PER_TICK;
		BlockPos.Mutable pos = new BlockPos.Mutable();
		for (int n = 0; n < layers && (restore ? state.cursorY <= maxY(stage) : state.cursorY >= minY(stage)); n++) {
			int y = state.cursorY;
			for (int dx = -34; dx <= 34; dx++) {
				for (int dz = -34; dz <= 34; dz++) {
					if (!inZone(stage, dx, y, dz)) {
						continue;
					}
					BlockState design = TempleDesign.stateAt(dx, y, dz);
					if (design == null || design.isAir()) {
						continue;
					}
					BlockState now = world.getBlockState(pos.set(dx, y, dz));
					if (restore) {
						if (now.isAir()) {
							world.setBlockState(pos, design, FLAGS);
							running++;
						}
					} else if (now.equals(design) && world.getBlockEntity(pos) == null) {
						world.setBlockState(pos, Blocks.AIR.getDefaultState(), FLAGS);
						running++;
						if (!fast && (running % 7 == 0) && debrisPos.size() < DEBRIS_PER_PACKET) {
							debrisPos.add(pos.asLong());
							debrisState.add(Block.getRawIdFromState(design));
						}
					}
				}
			}
			state.cursorY += restore ? 1 : -1;
		}
		if (++debrisTimer >= DEBRIS_EVERY) {
			debrisTimer = 0;
			flushDebris(world);
		}
		if (restore ? state.cursorY > maxY(stage) : state.cursorY < minY(stage)) {
			state.queue.remove(0);
			state.cursorY = Integer.MIN_VALUE;
			if (restore) {
				state.stagesApplied &= ~(1 << stage);
			} else {
				state.stagesApplied |= 1 << stage;
			}
			COUNTS[stage][restore ? 1 : 0] = running;
			AmethystMod.LOGGER.info("Ending: arena stage {} {} ({} blocks)", stage, restore ? "restored" : "broken", running);
			flushDebris(world);
		}
		state.markDirty();
	}

	private static void flushDebris(ServerWorld world) {
		if (debrisPos.isEmpty()) {
			return;
		}
		EndingPackets.Debris packet = new EndingPackets.Debris(new ArrayList<>(debrisPos), new ArrayList<>(debrisState));
		debrisPos.clear();
		debrisState.clear();
		sendNear(world, packet);
	}

	static void sendNear(ServerWorld world, EndingPackets.Debris packet) {
		for (ServerPlayerEntity player : world.getPlayers()) {
			if (player.squaredDistanceTo(EndingSite.ARENA) < 200 * 200 && ServerPlayNetworking.canSend(player, EndingPackets.Debris.ID)) {
				ServerPlayNetworking.send(player, packet);
			}
		}
	}

	private static void hold(ServerWorld world) {
		for (int cx = CHUNK_MIN; cx <= CHUNK_MAX; cx++) {
			for (int cz = CHUNK_MIN; cz <= CHUNK_MAX; cz++) {
				ChunkPos pos = new ChunkPos(cx, cz);
				world.getChunkManager().addTicket(TICKET, pos, 1, pos);
			}
		}
	}

	/** Whether all the temple's chunks are loaded (the work never loads a chunk itself). */
	private static boolean loaded(ServerWorld world) {
		for (int cx = CHUNK_MIN; cx <= CHUNK_MAX; cx++) {
			for (int cz = CHUNK_MIN; cz <= CHUNK_MAX; cz++) {
				if (!world.getChunkManager().isChunkLoaded(cx, cz)) {
					return false;
				}
			}
		}
		return true;
	}

	static void reset() {
		fast = false;
		held = 0;
		debrisPos.clear();
		debrisState.clear();
		debrisTimer = 0;
		running = 0;
	}

	/** Sample blocks of a stage for the developer's debris preview (nothing changes in the world). */
	static EndingPackets.Debris preview(int stage, int count) {
		List<Long> pos = new ArrayList<>();
		List<Integer> states = new ArrayList<>();
		int seen = 0;
		for (int y = maxY(stage); y >= minY(stage) && pos.size() < count; y--) {
			for (int dx = -34; dx <= 34 && pos.size() < count; dx++) {
				for (int dz = -34; dz <= 34 && pos.size() < count; dz++) {
					if (inZone(stage, dx, y, dz)) {
						BlockState design = TempleDesign.stateAt(dx, y, dz);
						if (design != null && !design.isAir() && seen++ % 9 == 0) {
							pos.add(BlockPos.asLong(dx, y, dz));
							states.add(Block.getRawIdFromState(design));
						}
					}
				}
			}
		}
		return new EndingPackets.Debris(pos, states);
	}
}
