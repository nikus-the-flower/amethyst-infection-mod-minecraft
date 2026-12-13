package com.amethystmod;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Purely visual effects, drawn by the client. The server only says what to draw and where: every
 * command of a tick goes to each nearby player in a single small packet ({@link ModNetworking.FxBatch}),
 * and the client builds the particles itself (so they follow the player's particle setting) or shows
 * a 3D effect that only exists on the client (no server entity, nothing to track or tick).
 *
 * <p>Use this instead of {@code ServerWorld.spawnParticles} for patterns (rings, cones, lines, ...):
 * a vanilla particle packet can carry only one direction, so a pattern used to cost a packet per particle.
 */
public final class VisualFx {
	// ---- 3D shapes (client-only entities) ----
	/** A crystal spike bursting out of the floor. args: size, life. */
	public static final int SPIKE = 1;
	/** A glowing rune circle on the floor. args: radius, life. */
	public static final int RUNE = 2;
	/** A crystal falling from the sky, landing {@code CrystalEffectEntity.FALL_TICKS} later. args: size, life. */
	public static final int FALLING = 3;
	/** A fast glowing ring wave. args: start radius, speed, height, life, colour. */
	public static final int BURST = 4;
	/** A jagged bolt of lightning between two points. args: to x, y, z, life, colour. */
	public static final int ARC = 5;
	/** A glowing slice of the floor. args: start angle, angular width, inner radius, outer radius, life, colour. */
	public static final int SECTOR = 6;
	/** A short-lived straight beam of light between two points. args: to x, y, z, width, life, colour. */
	public static final int LINK = 7;
	/** A bright flash: a sphere of light that swells and fades. args: radius, life, colour. */
	public static final int FLASH = 8;
	/** Space cracks like a sphere of glass and shatters. args: radius, crack ticks, life, seed. */
	public static final int MIRROR = 9;

	// ---- particle patterns (built by the client) ----
	/** Particles shot in a cone. args: dir x, y, z, count, spread, min speed, max speed. */
	public static final int P_CONE = 20;
	/** Particles along a line. args: to x, y, z, spacing, per point, jitter, speed. */
	public static final int P_LINE = 21;
	/** Particles on a flat ring flying outward. args: radius, count, outward speed, up speed. */
	public static final int P_RING = 22;
	/** Particles flying in from all around to a point. args: radius, count, speed, vertical squash. */
	public static final int P_CONVERGE = 23;
	/** Particles scattered over a flat disc. args: inner radius, outer radius, count, up speed, start angle, angular width. */
	public static final int P_DISC = 24;
	/** A plain puff, like a vanilla particle packet, but sharing the tick's packet. args: count, spread, speed. */
	public static final int P_PUFF = 25;

	// ---- state ----
	/** Crystal rain in the Amethyst world on (1) or off (0). Sent to one player directly. */
	public static final int RAIN_STATE = 40;

	/** Players further than this from an effect do not get it. */
	private static final double RANGE = 128.0;

	private static final Map<ServerWorld, List<ModNetworking.FxCmd>> QUEUE = new HashMap<>();

	private VisualFx() {
	}

	public static void register() {
		ServerTickEvents.END_WORLD_TICK.register(VisualFx::flush);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> QUEUE.clear());
	}

	private static void add(ServerWorld world, int kind, Vec3d pos, ParticleEffect particle, float... args) {
		QUEUE.computeIfAbsent(world, w -> new ArrayList<>()).add(new ModNetworking.FxCmd(kind, pos.x, pos.y, pos.z, args, particle));
	}

	private static void flush(ServerWorld world) {
		List<ModNetworking.FxCmd> cmds = QUEUE.remove(world);
		if (cmds == null || cmds.isEmpty()) {
			return;
		}
		for (ServerPlayerEntity player : world.getPlayers()) {
			if (player instanceof FakePlayer || !ServerPlayNetworking.canSend(player, ModNetworking.FxBatch.ID)) {
				continue;
			}
			List<ModNetworking.FxCmd> near = null;
			for (ModNetworking.FxCmd cmd : cmds) {
				if (player.squaredDistanceTo(cmd.x(), cmd.y(), cmd.z()) <= RANGE * RANGE) {
					if (near == null) {
						near = new ArrayList<>(cmds.size());
					}
					near.add(cmd);
				}
			}
			if (near != null) {
				ServerPlayNetworking.send(player, new ModNetworking.FxBatch(near));
			}
		}
	}

	/** Sends one command to one player right away (state that is not tied to a place). */
	public static void sendTo(ServerPlayerEntity player, int kind, float... args) {
		if (!(player instanceof FakePlayer) && ServerPlayNetworking.canSend(player, ModNetworking.FxBatch.ID)) {
			ServerPlayNetworking.send(player, new ModNetworking.FxBatch(List.of(
					new ModNetworking.FxCmd(kind, player.getX(), player.getY(), player.getZ(), args, null))));
		}
	}

	// ---- shapes ------------------------------------------------------------------------------

	public static void spike(ServerWorld world, Vec3d pos, float size, int life) {
		add(world, SPIKE, pos, null, size, life);
	}

	public static void rune(ServerWorld world, Vec3d pos, float radius, int life) {
		add(world, RUNE, pos, null, radius, life);
	}

	public static void falling(ServerWorld world, Vec3d pos, float size, int life) {
		add(world, FALLING, pos, null, size, life);
	}

	/** A ring wave of light (see {@code BeamEffectEntity.AMETHYST / PURE / FROST / STORM / FLAME / HOT} for colours). */
	public static void burst(ServerWorld world, Vec3d center, float start, float speed, float height, int life, int color) {
		add(world, BURST, center, null, start, speed, height, life, color);
	}

	/** A crackling bolt between two points. */
	public static void arc(ServerWorld world, Vec3d from, Vec3d to, int life, int color) {
		add(world, ARC, from, null, (float) to.x, (float) to.y, (float) to.z, life, color);
	}

	/** A slice of the floor around {@code center}, from {@code angle} turning {@code width} radians. */
	public static void sector(ServerWorld world, Vec3d center, double angle, double width, float inner, float outer, int life, int color) {
		add(world, SECTOR, center, null, (float) angle, (float) width, inner, outer, life, color);
	}

	/** A straight beam between two points that fades after {@code life} ticks. */
	public static void link(ServerWorld world, Vec3d from, Vec3d to, float width, int life, int color) {
		add(world, LINK, from, null, (float) to.x, (float) to.y, (float) to.z, width, life, color);
	}

	public static void flash(ServerWorld world, Vec3d center, float radius, int life, int color) {
		add(world, FLASH, center, null, radius, life, color);
	}

	/**
	 * Space around {@code center} cracks like a sphere of glass of {@code radius}: the cracks run up from the
	 * floor for {@code crack} ticks (0: it shatters at once), then it breaks into shards. {@code seed} picks the
	 * pattern, so every player sees the same cracks.
	 */
	public static void mirror(ServerWorld world, Vec3d center, float radius, int crack, int seed) {
		// the last shards break off ~16 ticks after it shatters and tumble for 45
		add(world, MIRROR, center, null, radius, crack, crack + 64, seed);
	}

	// ---- particle patterns ---------------------------------------------------------------------

	/** {@code count} particles shot from {@code pos} along {@code dir}, spread by {@code spread} (as in an offset of the direction). */
	public static void cone(ServerWorld world, ParticleEffect particle, Vec3d pos, Vec3d dir, int count, double spread,
							double minSpeed, double maxSpeed) {
		add(world, P_CONE, pos, particle, (float) dir.x, (float) dir.y, (float) dir.z, count, (float) spread, (float) minSpeed, (float) maxSpeed);
	}

	/** Particles every {@code spacing} blocks from {@code from} to {@code to}. */
	public static void line(ServerWorld world, ParticleEffect particle, Vec3d from, Vec3d to, double spacing, int perPoint,
							double jitter, double speed) {
		add(world, P_LINE, from, particle, (float) to.x, (float) to.y, (float) to.z, (float) spacing, perPoint, (float) jitter, (float) speed);
	}

	/** A flat ring of {@code count} particles flying outward. */
	public static void ring(ServerWorld world, ParticleEffect particle, Vec3d center, double radius, int count, double outSpeed, double upSpeed) {
		add(world, P_RING, center, particle, (float) radius, count, (float) outSpeed, (float) upSpeed);
	}

	/** {@code count} particles flying in toward {@code center} from {@code radius} blocks around. */
	public static void converge(ServerWorld world, ParticleEffect particle, Vec3d center, double radius, int count, double speed, double squash) {
		add(world, P_CONVERGE, center, particle, (float) radius, count, (float) speed, (float) squash);
	}

	/** A puff of {@code count} particles around {@code pos}: for loops that would otherwise send a packet each. */
	public static void puff(ServerWorld world, ParticleEffect particle, Vec3d pos, int count, double spread, double speed) {
		add(world, P_PUFF, pos, particle, count, (float) spread, (float) speed);
	}

	/** Particles over a disc (or a slice of one) on the floor. */
	public static void disc(ServerWorld world, ParticleEffect particle, Vec3d center, double inner, double outer, int count, double up,
							double angle, double width) {
		add(world, P_DISC, center, particle, (float) inner, (float) outer, count, (float) up, (float) angle, (float) width);
	}
}
