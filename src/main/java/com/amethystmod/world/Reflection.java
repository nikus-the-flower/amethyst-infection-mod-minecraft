package com.amethystmod.world;

import com.amethystmod.AmethystMod;
import com.amethystmod.ModNetworking;
import com.amethystmod.ModParticles;
import com.amethystmod.block.CrystalColor;
import com.amethystmod.block.ModBlocks;
import com.amethystmod.entity.AmethystMob;
import com.amethystmod.entity.AmitarielEntity;
import com.amethystmod.entity.ModEntities;
import com.amethystmod.item.Fx;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.AmethystClusterBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.TeleportTarget;
import net.minecraft.world.World;

import java.util.List;

/**
 * Amitariel's reflection: when his fight begins, his hall cracks and shatters like a mirror, and everyone in it
 * falls into its reflection. A pocket dimension (amethystmod:mirror) with one arena: the hall mirrored and
 * twice as wide, a crystal disc floating in the void. Over it hangs the hall upside down, drawn in light; around
 * it drift the broken pillars and shards of the hall.
 * <p>
 * Positions are mirrored on the way in (x flipped, spread out), so the party keeps its places. Whoever falls off
 * the disc is thrown back onto it. When he falls, the reflection shatters again and everyone (with his drops)
 * returns to the hall, where the rift opens. If everyone in it dies or leaves, he goes home and waits.
 * The arena's chunks stay loaded while a fight runs, so he never freezes there alone.
 */
public final class Reflection {
	public static final RegistryKey<World> WORLD = RegistryKey.of(RegistryKeys.WORLD, Identifier.of(AmethystMod.MOD_ID, "mirror"));
	/** Players stand at this height on the disc. */
	public static final int FLOOR = 100;
	public static final int RADIUS = 26;
	/** The hall hangs this far above, upside down. */
	private static final int CEILING = FLOOR + 46;
	/** Places in the hall are mirrored and spread out by this much. */
	private static final double SPREAD = 1.8;
	/** Below this height a falling player is thrown back onto the disc. */
	private static final int VOID = FLOOR - 22;
	/** The angles of the pillars of the hall (TowerDesign.PILLARS). */
	private static final int[] PILLARS = {-60, -20, 20, 60, 100, 140};
	/** Bumped when the arena changes: an older arena is built again. */
	private static final int VERSION = 1;

	/** The hall that shattered, for the way back. Not saved: after a restart the tower hall is used. */
	private static RegistryKey<World> originWorld;
	private static Vec3d origin;
	private static long collapseAt = -1;
	private static int stray;
	/** Players standing at the crack in the hall while he fights, and how long they have stood there. */
	private static final java.util.Map<java.util.UUID, Integer> waiting = new java.util.HashMap<>();
	/** How close to the crack a player must come to be drawn in, and how long it takes (ticks). */
	private static final double DRAW_RADIUS = 5.0;
	/** The least distance from him at which a player lands in the reflection. */
	private static final double ARRIVAL_MIN = 12.0;
	private static final int DRAW_TICKS = 60;

	private Reflection() {
	}

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Reflection::tick);
	}

	public static boolean isIn(World world) {
		return world.getRegistryKey() == WORLD;
	}

	public static ServerWorld world(MinecraftServer server) {
		return server.getWorld(WORLD);
	}

	public static Vec3d center() {
		return new Vec3d(0.5, FLOOR, 0.5);
	}

	/**
	 * The hall begins to crack: builds the arena if needed and keeps it loaded. Returns false when the
	 * dimension is missing (the fight then stays in the hall).
	 */
	public static boolean prepare(ServerWorld from, Vec3d at) {
		ServerWorld world = world(from.getServer());
		if (world == null) {
			return false;
		}
		originWorld = from.getRegistryKey();
		origin = at;
		collapseAt = -1;
		force(world, true);
		build(world);
		return true;
	}

	/** Everyone in the hall falls into the reflection. */
	public static void pull(ServerPlayerEntity player, boolean effect) {
		ServerWorld world = world(player.getServer());
		if (world == null || isIn(player.getWorld())) {
			return;
		}
		Vec3d rel = origin == null ? Vec3d.ZERO : player.getPos().subtract(origin);
		double x = -rel.x * SPREAD;
		double z = rel.z * SPREAD;
		double r = Math.sqrt(x * x + z * z);
		if (r < ARRIVAL_MIN) {
			// not on top of him: beyond the reach of his grace (he waits while everyone is 10+ blocks away)
			double a = r < 1 ? player.getRandom().nextDouble() * Math.PI * 2 : Math.atan2(z, x);
			x = Math.cos(a) * ARRIVAL_MIN;
			z = Math.sin(a) * ARRIVAL_MIN;
		} else if (r > RADIUS - 4) {
			x *= (RADIUS - 4) / r;
			z *= (RADIUS - 4) / r;
		}
		if (effect) {
			ServerPlayNetworking.send(player, new ModNetworking.MirrorShatter(8, 26));
		}
		// they come through the mirror standing on the disc
		player.teleport(world, x + 0.5, FLOOR, z + 0.5, -player.getYaw(), player.getPitch());
		player.sendMessage(Text.translatable("message.amethystmod.reflection.enter").formatted(Formatting.LIGHT_PURPLE, Formatting.ITALIC), true);
		world.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.HOSTILE, 2.0f, 0.5f);
	}

	/** He fell: in {@code delay} ticks (his drops are out by then) the reflection shatters and lets everyone go. */
	public static void collapse(MinecraftServer server, int delay) {
		collapseAt = server.getOverworld().getTime() + delay;
	}

	/** Where he lives: on the dais of the tower hall, or where the fight began. */
	public static TeleportTarget home(MinecraftServer server, float yaw) {
		ServerWorld overworld = server.getOverworld();
		TowerState tower = TowerState.get(overworld);
		if (tower.built) {
			TowerDesign design = new TowerDesign(tower.baseY);
			return new TeleportTarget(overworld, Vec3d.ofBottomCenter(design.riftPos()), Vec3d.ZERO, yaw, 0, TeleportTarget.NO_OP);
		}
		ServerWorld from = originWorld == null ? null : server.getWorld(originWorld);
		if (from != null && origin != null) {
			return new TeleportTarget(from, origin, Vec3d.ZERO, yaw, 0, TeleportTarget.NO_OP);
		}
		return new TeleportTarget(overworld, Vec3d.ofBottomCenter(overworld.getSpawnPos()), Vec3d.ZERO, yaw, 0, TeleportTarget.NO_OP);
	}

	/** Lets everyone go now: back to the hall, facing the dais. */
	public static void release(MinecraftServer server) {
		ServerWorld world = world(server);
		collapseAt = -1;
		if (world == null) {
			return;
		}
		ServerWorld overworld = server.getOverworld();
		ServerWorld back;
		Vec3d at;
		TowerState tower = TowerState.get(overworld);
		if (tower.built) {
			back = overworld;
			at = AmethystWorld.towerReturn(overworld);
		} else {
			back = originWorld == null ? null : server.getWorld(originWorld);
			at = origin;
			if (back == null || at == null) {
				back = overworld;
				at = AmethystWorld.towerReturn(overworld);
			}
		}
		int i = 0;
		for (ServerPlayerEntity player : List.copyOf(world.getPlayers())) {
			ServerPlayNetworking.send(player, new ModNetworking.MirrorShatter(1, 30));
			double dx = (i % 3 - 1) * 1.2;
			player.teleport(back, at.x + dx, at.y, at.z + (i / 3) * 0.8, 180.0f, 0.0f);
			back.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_GLASS_BREAK, SoundCategory.HOSTILE, 1.5f, 0.6f);
			i++;
		}
		// his spear and whatever else fell there come along; his servants stay behind
		Box arena = arena();
		for (Entity e : world.getEntitiesByClass(Entity.class, arena, e -> e instanceof ItemEntity || e instanceof ExperienceOrbEntity)) {
			e.teleportTo(new TeleportTarget(back, at.add(0, 0.5, -1.5), Vec3d.ZERO, 0, 0, TeleportTarget.NO_OP));
		}
		for (AmethystMob mob : world.getEntitiesByClass(AmethystMob.class, arena, e -> !(e instanceof AmitarielEntity))) {
			mob.discard();
		}
		force(world, false);
		origin = null;
		originWorld = null;
	}

	private static Box arena() {
		return new Box(-RADIUS - 40, 0, -RADIUS - 40, RADIUS + 40, 256, RADIUS + 40);
	}

	private static void tick(MinecraftServer server) {
		ServerWorld world = world(server);
		if (world == null) {
			return;
		}
		List<ServerPlayerEntity> inside = world.getPlayers();
		long now = server.getOverworld().getTime();
		if (collapseAt >= 0 && now >= collapseAt) {
			release(server);
			return;
		}
		if (collapseAt >= 0 && now == collapseAt - 24) {
			// the reflection has shattered: its light floods their view as it lets them go
			for (ServerPlayerEntity player : inside) {
				ServerPlayNetworking.send(player, new ModNetworking.MirrorShatter(20, 30));
			}
		}
		// the void throws whoever falls in back onto the disc
		for (ServerPlayerEntity player : inside) {
			if (player.getY() < VOID && player.isAlive() && !player.isSpectator()) {
				rescue(world, player);
			}
		}
		if (now % 10 != 0) {
			return;
		}
		boolean fight = !world.getEntitiesByType(ModEntities.AMITARIEL, arena(), Entity::isAlive).isEmpty();
		if (fight) {
			stray = 0;
			for (AmitarielEntity boss : world.getEntitiesByType(ModEntities.AMITARIEL, arena(), Entity::isAlive)) {
				if (boss.getY() < VOID) {
					boss.requestTeleport(0.5, FLOOR + 1, 0.5);
				}
			}
			// the crack in the hall stays open while he fights: whoever steps up to it (a latecomer, or one
			// who fell and woke in the hall) hears him, and a moment later falls through
			ServerWorld from = originWorld == null ? null : server.getWorld(originWorld);
			if (from != null && origin != null) {
				java.util.Set<java.util.UUID> near = new java.util.HashSet<>();
				for (ServerPlayerEntity player : List.copyOf(from.getPlayers())) {
					Vec3d d = player.getPos().subtract(origin);
					double r2 = d.x * d.x + d.z * d.z;
					boolean drawn = waiting.containsKey(player.getUuid());
					double reach = drawn ? DRAW_RADIUS + 3 : DRAW_RADIUS;
					if (r2 >= reach * reach || d.y <= -3 || d.y >= 16 || player.isSpectator()) {
						continue;
					}
					near.add(player.getUuid());
					int stood = waiting.merge(player.getUuid(), 10, Integer::sum);
					if (stood == 10) {
						player.sendMessage(net.minecraft.text.Text.empty()
								.append(Text.translatable("entity.amethystmod.amitariel.short").formatted(Formatting.LIGHT_PURPLE, Formatting.BOLD))
								.append(Text.literal(": ").formatted(Formatting.GRAY))
								.append(Text.translatable("message.amethystmod.amitariel.rewind").formatted(Formatting.LIGHT_PURPLE, Formatting.ITALIC)), false);
						from.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.HOSTILE, 1.5f, 0.6f);
					}
					Fx.particles(from, ModParticles.PRISM_FLARE, player.getPos().add(0, 1, 0), 4, 0.4, 0.05);
					if (stood >= DRAW_TICKS) {
						waiting.remove(player.getUuid());
						pull(player, true);
					}
				}
				waiting.keySet().retainAll(near);
				Fx.particles(from, ModParticles.PRISM_FLARE, origin.add(0, 0.2, 0), 6, 3.0, 0.02);
			}
		} else if (collapseAt < 0 && !inside.isEmpty()) {
			// someone came back into an empty reflection (a relog after the fight): send them home
			stray += 10;
			if (stray >= 60) {
				stray = 0;
				release(server);
			}
		} else {
			stray = 0;
		}
	}

	private static void rescue(ServerWorld world, ServerPlayerEntity player) {
		double a = Math.atan2(player.getZ(), player.getX());
		double r = RADIUS - 5;
		player.teleport(world, Math.cos(a) * r + 0.5, FLOOR + 3, Math.sin(a) * r + 0.5, player.getYaw(), player.getPitch());
		player.setVelocity(Vec3d.ZERO);
		player.velocityModified = true;
		player.fallDistance = 0;
		player.damage(world.getDamageSources().magic(), 4.0f);
		player.sendMessage(Text.translatable("message.amethystmod.reflection.rescue").formatted(Formatting.LIGHT_PURPLE), true);
		Fx.particles(world, ModParticles.PRISM_FLARE, player.getPos().add(0, 1, 0), 24, 0.5, 0.2);
		world.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_BREAK, SoundCategory.HOSTILE, 1.5f, 0.6f);
	}

	private static void force(ServerWorld world, boolean on) {
		for (int cx = -3; cx <= 2; cx++) {
			for (int cz = -3; cz <= 2; cz++) {
				world.setChunkForced(cx, cz, on);
			}
		}
	}

	// ---- the arena ---------------------------------------------------------------------------

	private static void build(ServerWorld world) {
		// a block at the bottom of the world says which version of the arena stands
		BlockPos marker = new BlockPos(VERSION, 1, 0);
		BlockState done = ModBlocks.AMETHYST_BRICKS.getDefaultState();
		if (world.getBlockState(marker).isOf(done.getBlock())) {
			return;
		}
		long started = System.currentTimeMillis();
		int count = 0;
		// the disc: the hall's floor, mirrored and twice as wide, over an island of rock tapering into the void
		for (int x = -RADIUS - 1; x <= RADIUS + 1; x++) {
			for (int z = -RADIUS - 1; z <= RADIUS + 1; z++) {
				double r = Math.sqrt(x * x + z * z);
				if (r > RADIUS + 0.5) {
					continue;
				}
				set(world, x, FLOOR - 1, z, floor(x, z, r));
				count++;
				int depth = (int) Math.round(14 * Math.pow(1 - r / (RADIUS + 0.5), 0.6) + (hash(x, 7, z) % 3) - 1);
				for (int d = 2; d <= depth + 1; d++) {
					set(world, x, FLOOR - d, z, hash(x, d, z) % 100 < 75 ? ModBlocks.CRYSTALLIZED_STONE.getDefaultState()
							: ModBlocks.AMETHYST_CRYSTAL_BLOCK.getDefaultState());
					count++;
				}
				if (r > 6 && hash(x, 3, z) % 100 < 7) {
					// crystals hanging under the island
					set(world, x, FLOOR - depth - 2, z, ModBlocks.crystal(CrystalColor.VIOLET, 2).getDefaultState()
							.with(AmethystClusterBlock.FACING, Direction.DOWN));
				}
				// the hall upside down overhead, drawn in light
				BlockState over = ceiling(x, z, r);
				if (over != null) {
					set(world, x, CEILING, z, over);
					count++;
				}
				if (r <= 6) {
					set(world, x, CEILING - 1, z, r >= 5 ? ModBlocks.BRILLIANT_AMETHYST.getDefaultState()
							: ModBlocks.AMETHYST_CRYSTAL_BLOCK.getDefaultState());
				}
				if (r <= 3) {
					set(world, x, CEILING - 2, z, ModBlocks.AMETHYST_CRYSTAL_BLOCK.getDefaultState());
				}
			}
		}
		// the six pillars of the hall: stubs hanging from the mirrored hall, broken giants far around the disc
		for (int k = 0; k < PILLARS.length; k++) {
			double a = Math.toRadians(180 - PILLARS[k]);
			count += pillar(world, Math.cos(a) * 19, Math.sin(a) * 19, CEILING - 12, CEILING - 1, 1.6, k);
			double far = 40 + k % 2 * 4;
			int gap = hash(k, 1, 9) % 8;
			count += pillar(world, Math.cos(a) * far, Math.sin(a) * far, FLOOR - 30, FLOOR + 2 + gap, 2.6, k);
			count += pillar(world, Math.cos(a) * far, Math.sin(a) * far, FLOOR + 6 + gap, FLOOR + 20 + gap, 2.6, k + 10);
			count += pillar(world, Math.cos(a) * far, Math.sin(a) * far, FLOOR + 25 + gap, CEILING + 6, 2.6, k + 20);
		}
		// shards of the shattered hall drifting in the void
		for (int i = 0; i < 30; i++) {
			double a = (hash(i, 2, 5) % 3600) / 10.0 * Math.PI / 180;
			double r = 34 + hash(i, 4, 1) % 46;
			int y = FLOOR - 28 + hash(i, 8, 3) % 76;
			double size = 1.0 + (hash(i, 6, 6) % 20) / 10.0;
			count += blob(world, Math.cos(a) * r, y, Math.sin(a) * r, size, i);
		}
		world.setBlockState(marker, done, Block.NOTIFY_LISTENERS);
		AmethystMod.LOGGER.info("Built Amitariel's reflection: {} blocks in {} ms", count, System.currentTimeMillis() - started);
	}

	private static BlockState floor(int x, int z, double r) {
		if (r < 1.5 || Math.abs(r - 12) < 0.5 || r > RADIUS - 0.7) {
			return ModBlocks.BRILLIANT_AMETHYST.getDefaultState();
		}
		double a = angle(x, z) % 45;
		if (r > 2 && (a < 2 || a > 43)) {
			return ModBlocks.CLEAR_AMETHYST.getDefaultState();
		}
		int h = hash(x, FLOOR, z) % 100;
		if (h < 58) {
			return ModBlocks.AMETHYST_BRICKS.getDefaultState();
		}
		if (h < 86) {
			return ModBlocks.CRYSTALLIZED_STONE.getDefaultState();
		}
		return ModBlocks.AMETHYST_CRYSTAL_BLOCK.getDefaultState();
	}

	/** The rings and rays of the hall's floor, hanging overhead as lines of light. */
	private static BlockState ceiling(int x, int z, double r) {
		if (r < 1.5 || Math.abs(r - 12) < 0.5 || Math.abs(r - (RADIUS - 0.5)) < 0.6) {
			return ModBlocks.BRILLIANT_AMETHYST.getDefaultState();
		}
		double a = angle(x, z) % 45;
		if (r > 2 && (a < 1.6 || a > 43.4)) {
			return ModBlocks.CLEAR_AMETHYST.getDefaultState();
		}
		return null;
	}

	private static int pillar(ServerWorld world, double cx, double cz, int y0, int y1, double width, int seed) {
		int count = 0;
		for (int y = y0; y <= y1; y++) {
			// jagged, broken ends
			double end = Math.min(y - y0, y1 - y);
			double w = width + (end <= 1 ? 0.7 : 0) - (end <= 0 ? (hash(seed, y, 3) % 10) / 8.0 : 0);
			for (int x = (int) Math.floor(cx - w - 1); x <= Math.ceil(cx + w + 1); x++) {
				for (int z = (int) Math.floor(cz - w - 1); z <= Math.ceil(cz + w + 1); z++) {
					double d2 = (x - cx) * (x - cx) + (z - cz) * (z - cz);
					if (d2 <= w * w) {
						set(world, x, y, z, d2 <= 0.6 ? ModBlocks.BRILLIANT_AMETHYST.getDefaultState()
								: ModBlocks.AMETHYST_CRYSTAL_BLOCK.getDefaultState());
						count++;
					}
				}
			}
		}
		return count;
	}

	private static int blob(ServerWorld world, double cx, int cy, double cz, double size, int seed) {
		int count = 0;
		int s = (int) Math.ceil(size);
		for (int x = -s; x <= s; x++) {
			for (int y = -s - 1; y <= s + 1; y++) {
				for (int z = -s; z <= s; z++) {
					// stretched up and down, like a crystal
					if (x * x + z * z + (y * y) * 0.45 <= size * size) {
						int h = hash(x + seed, y, z) % 100;
						set(world, (int) Math.round(cx) + x, cy + y, (int) Math.round(cz) + z, h < 12
								? ModBlocks.BRILLIANT_AMETHYST.getDefaultState() : h < 55 ? ModBlocks.AMETHYST_CRYSTAL_BLOCK.getDefaultState()
								: ModBlocks.CLEAR_AMETHYST.getDefaultState());
						count++;
					}
				}
			}
		}
		return count;
	}

	private static void set(ServerWorld world, int x, int y, int z, BlockState state) {
		world.setBlockState(new BlockPos(x, y, z), state, Block.NOTIFY_LISTENERS);
	}

	private static double angle(int x, int z) {
		double a = Math.toDegrees(Math.atan2(z, x));
		return a < 0 ? a + 360 : a;
	}

	private static int hash(int x, int y, int z) {
		int h = x * 73856093 ^ y * 19349663 ^ z * 83492791;
		h ^= h >>> 13;
		h *= 0x5bd1e995;
		h ^= h >>> 15;
		return h & 0x7fffffff;
	}
}
