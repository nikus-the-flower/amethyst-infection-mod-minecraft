package com.amethystmod.world;

import com.amethystmod.AmethystMod;
import com.amethystmod.block.ModBlocks;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.Heightmap;
import net.minecraft.world.TeleportTarget;
import net.minecraft.world.World;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/** The world of the Amethyst: where portals lead and where you land. */
public final class AmethystWorld {
	public static final RegistryKey<World> WORLD = RegistryKey.of(RegistryKeys.WORLD, Identifier.of(AmethystMod.MOD_ID, "amethyst"));
	/** Travellers land this far (in blocks) from the temple at 0,0. */
	private static final int ARRIVAL_MIN = 150;
	private static final int ARRIVAL_MAX = 500;
	/** Landing spots kept generated while a rift is open. */
	private static final int SPOTS = 4;
	private static final ChunkTicketType<ChunkPos> ARRIVAL_TICKET = ChunkTicketType.create("amethystmod_arrival",
			Comparator.comparingLong(ChunkPos::toLong), 20 * 30);
	private static final List<ChunkPos> spots = new ArrayList<>();
	private static WeakReference<ServerWorld> spotsWorld = new WeakReference<>(null);
	private static int spotsRefreshed;

	private AmethystWorld() {
	}

	public static TeleportTarget portalTarget(ServerWorld from, Entity entity) {
		MinecraftServer server = from.getServer();
		TeleportTarget.PostDimensionTransition after = TeleportTarget.SEND_TRAVEL_THROUGH_PORTAL_PACKET.then(TeleportTarget.ADD_PORTAL_CHUNK_TICKET);
		if (from.getRegistryKey() == WORLD) {
			ServerWorld overworld = server.getOverworld();
			return new TeleportTarget(overworld, towerReturn(overworld), Vec3d.ZERO, 180.0f, 0.0f, after);
		}
		ServerWorld target = server.getWorld(WORLD);
		if (target == null) {
			return null;
		}
		Vec3d arrival = findArrival(target, entity.getRandom());
		return new TeleportTarget(target, arrival, Vec3d.ZERO, entity.getYaw(), 0.0f, after.then(e -> {
			if (e instanceof ServerPlayerEntity player) {
				player.sendMessage(Text.translatable("message.amethystmod.world.arrival").formatted(Formatting.LIGHT_PURPLE), false);
				target.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.AMBIENT, 2.0f, 0.5f);
			}
		}));
	}

	/** In Amitariel's hall, facing the rift, or the world spawn if the tower is missing. */
	public static Vec3d towerReturn(ServerWorld overworld) {
		TowerState state = TowerState.get(overworld);
		if (state.built) {
			TowerDesign design = new TowerDesign(state.baseY);
			return Vec3d.ofBottomCenter(design.arrivalPos());
		}
		BlockPos spawn = overworld.getSpawnPos();
		return Vec3d.ofBottomCenter(overworld.getTopPosition(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, spawn));
	}

	/**
	 * Called by an open rift every tick: keeps a few landing spots in the Amethyst world loaded, so the server
	 * generates their terrain in the background and stepping through does not wait for it (that wait froze the
	 * game for seconds). Cheap: it only refreshes the chunk tickets every 10 seconds; they lapse 30 seconds
	 * after the last rift closes.
	 */
	public static void prepareArrivals(MinecraftServer server, Random random) {
		ServerWorld target = server.getWorld(WORLD);
		if (target == null) {
			return;
		}
		if (spotsWorld.get() != target) {
			spotsWorld = new WeakReference<>(target);
			spots.clear();
		}
		boolean added = false;
		while (spots.size() < SPOTS) {
			double a = random.nextDouble() * Math.PI * 2;
			double r = ARRIVAL_MIN + random.nextDouble() * (ARRIVAL_MAX - ARRIVAL_MIN);
			spots.add(new ChunkPos(BlockPos.ofFloored(Math.cos(a) * r, 0, Math.sin(a) * r)));
			added = true;
		}
		int now = server.getTicks();
		if (added || now - spotsRefreshed >= 200 || now < spotsRefreshed) {
			spotsRefreshed = now;
			for (ChunkPos spot : spots) {
				// radius 1: the spot's chunk becomes fully generated, its neighbours too
				target.getChunkManager().addTicket(ARRIVAL_TICKET, spot, 1, spot);
			}
		}
	}

	/** A safe spot on solid ground somewhere in the ring around the temple. */
	public static Vec3d findArrival(ServerWorld world, Random random) {
		if (spotsWorld.get() == world) {
			// prepared spots first, only those already generated: checking them waits for nothing
			for (Iterator<ChunkPos> it = spots.iterator(); it.hasNext(); ) {
				ChunkPos spot = it.next();
				if (world.getChunkManager().getWorldChunk(spot.x, spot.z) == null) {
					continue;
				}
				it.remove(); // used up either way; the rift prepares a new one
				Vec3d landing = landing(world, spot.getCenterX(), spot.getCenterZ());
				if (landing != null) {
					return landing;
				}
			}
		}
		int x = 0;
		int z = 0;
		for (int attempt = 0; attempt < 24; attempt++) {
			double a = random.nextDouble() * Math.PI * 2;
			double r = ARRIVAL_MIN + random.nextDouble() * (ARRIVAL_MAX - ARRIVAL_MIN);
			x = (int) Math.round(Math.cos(a) * r);
			z = (int) Math.round(Math.sin(a) * r);
			world.getChunk(x >> 4, z >> 4);
			Vec3d landing = landing(world, x, z);
			if (landing != null) {
				return landing;
			}
		}
		// nothing suitable: make a small landing platform in the air
		int y = 100;
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				world.setBlockState(new BlockPos(x + dx, y - 1, z + dz), ModBlocks.AMETHYST_BRICKS.getDefaultState(), Block.NOTIFY_LISTENERS);
				for (int h = 0; h < 3; h++) {
					world.setBlockState(new BlockPos(x + dx, y + h, z + dz), Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS);
				}
			}
		}
		return new Vec3d(x + 0.5, y, z + 0.5);
	}

	/** Where to stand at this column: on solid dry ground with room above, or null. The chunk must be loaded. */
	private static Vec3d landing(ServerWorld world, int x, int z) {
		int y = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, x, z);
		if (y <= world.getBottomY() + 4 || y >= world.getTopY() - 4) {
			return null;
		}
		BlockPos ground = new BlockPos(x, y - 1, z);
		BlockState below = world.getBlockState(ground);
		if (below.isSolidBlock(world, ground) && below.getFluidState().isEmpty()
				&& world.getBlockState(ground.up()).isAir() && world.getBlockState(ground.up(2)).isAir()) {
			return new Vec3d(x + 0.5, y, z + 0.5);
		}
		return null;
	}
}
