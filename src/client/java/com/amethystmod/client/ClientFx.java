package com.amethystmod.client;

import com.amethystmod.ModNetworking;
import com.amethystmod.ModParticles;
import com.amethystmod.VisualFx;
import com.amethystmod.entity.BeamEffectEntity;
import com.amethystmod.entity.CrystalEffectEntity;
import com.amethystmod.entity.ModEntities;
import com.amethystmod.world.AmethystWorld;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;

/**
 * Carries out the visual commands of {@link VisualFx}: builds particle patterns locally and adds the
 * 3D effects as client-only entities (they are drawn and culled like any entity, and end themselves).
 * Also the crystal rain of the Amethyst world and the camera shake.
 */
public final class ClientFx {
	/** Client-only entities count down from here, far from the ids the server hands out. */
	private static int nextId = -1_000_000;
	private static boolean crystalRain;
	private static float shakeStrength;
	private static int shakeTicks;
	private static int shakeTotal;

	private ClientFx() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.FxBatch.ID, (payload, context) -> {
			ClientWorld world = context.client().world;
			if (world != null) {
				for (ModNetworking.FxCmd cmd : payload.cmds()) {
					run(world, cmd);
				}
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(ModNetworking.CameraShake.ID, (payload, context) ->
				addShake(payload.strength(), payload.ticks()));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			crystalRain = false;
			shakeTicks = 0;
		});
		ClientTickEvents.END_WORLD_TICK.register(ClientFx::tick);
	}

	private static void tick(ClientWorld world) {
		if (shakeTicks > 0) {
			shakeTicks--;
		}
		if (crystalRain && world.getRegistryKey() == AmethystWorld.WORLD) {
			crystalRain(world);
		}
	}

	// ---- camera shake ---------------------------------------------------------------------------

	/**
	 * Starts (or strengthens) the shake: from the server's packets and from the shakes of a cutscene. There is one
	 * shake, applied once to the camera (CameraMixin), whatever starts it.
	 */
	public static void addShake(float strength, int ticks) {
		shakeStrength = Math.max(shakeTicks > 0 ? shakeStrength : 0, strength);
		shakeTicks = Math.max(shakeTicks, ticks);
		shakeTotal = Math.max(shakeTicks, 1);
	}

	public static void stopShake() {
		shakeTicks = 0;
	}

	/** Yaw and pitch to add to the camera this frame, or null when it is still. Smooth: sums of slow and fast waves. */
	public static float[] shake(float tickDelta) {
		if (shakeTicks <= 0) {
			return null;
		}
		float left = shakeTicks - tickDelta;
		float amount = shakeStrength * MathHelper.clamp(left / Math.min(8.0f, shakeTotal), 0, 1)
				* com.amethystmod.client.cutscene.CutsceneSettings.shakeScale();
		if (amount <= 0) {
			return null;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		float t = (client.world == null ? 0 : client.world.getTime()) + tickDelta;
		float yaw = MathHelper.sin(t * 2.1f) * 0.6f + MathHelper.sin(t * 5.3f + 1.7f) * 0.4f;
		float pitch = MathHelper.sin(t * 2.7f + 0.9f) * 0.6f + MathHelper.sin(t * 6.1f) * 0.4f;
		return new float[]{yaw * amount, pitch * amount * 0.8f};
	}

	// ---- crystal rain -----------------------------------------------------------------------------

	private static void crystalRain(ClientWorld world) {
		MinecraftClient client = MinecraftClient.getInstance();
		ClientPlayerEntity player = client.player;
		if (player == null || client.isPaused()) {
			return;
		}
		Random random = world.random;
		BlockPos.Mutable pos = new BlockPos.Mutable();
		for (int i = 0; i < 7; i++) {
			double x = player.getX() + (random.nextDouble() - 0.5) * 32;
			double z = player.getZ() + (random.nextDouble() - 0.5) * 32;
			double y = player.getY() + 6 + random.nextDouble() * 12;
			pos.set(x, y, z);
			// not under a roof: no rain inside the temple dome or a cave
			if (!world.isSkyVisible(pos)) {
				continue;
			}
			world.addParticle(ModParticles.CRYSTAL_RAIN, x, y, z, 0, 0, 0);
		}
		if (random.nextInt(120) == 0 && world.isSkyVisible(player.getBlockPos())) {
			world.playSound(player.getX(), player.getY(), player.getZ(), SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.WEATHER,
					0.6f, 0.6f + random.nextFloat() * 0.8f, false);
		}
	}

	// ---- commands ---------------------------------------------------------------------------------

	/** Adds a client-only entity (an effect) with an id far from the server's. */
	public static void add(ClientWorld world, Entity entity) {
		if (entity != null) {
			entity.setId(nextId--);
			if (nextId > -1000) {
				nextId = -1_000_000;
			}
			world.addEntity(entity);
		}
	}

	private static void run(ClientWorld world, ModNetworking.FxCmd cmd) {
		Vec3d pos = new Vec3d(cmd.x(), cmd.y(), cmd.z());
		Random random = world.random;
		switch (cmd.kind()) {
			case VisualFx.SPIKE -> add(world, CrystalEffectEntity.local(world, ModEntities.CRYSTAL_SPIKE, pos, random.nextFloat() * 360,
					cmd.arg(0), cmd.intArg(1)));
			case VisualFx.RUNE -> add(world, CrystalEffectEntity.local(world, ModEntities.RUNE_CIRCLE, pos.add(0, 0.05, 0),
					random.nextFloat() * 360, cmd.arg(0), cmd.intArg(1)));
			case VisualFx.FALLING -> add(world, CrystalEffectEntity.local(world, ModEntities.FALLING_CRYSTAL, pos, random.nextFloat() * 360,
					cmd.arg(0), cmd.intArg(1)));
			case VisualFx.BURST -> {
				BeamEffectEntity e = BeamEffectEntity.local(world, pos, BeamEffectEntity.RING, cmd.intArg(3));
				if (e != null) {
					e.setLength(cmd.arg(0));
					e.setSpeed(cmd.arg(1));
					e.setWidth(cmd.arg(2));
					e.setColor(cmd.intArg(4));
				}
				add(world, e);
			}
			case VisualFx.ARC, VisualFx.LINK -> {
				Vec3d to = new Vec3d(cmd.arg(0), cmd.arg(1), cmd.arg(2));
				boolean arc = cmd.kind() == VisualFx.ARC;
				BeamEffectEntity e = BeamEffectEntity.local(world, pos, arc ? BeamEffectEntity.ARC : BeamEffectEntity.LINK,
						cmd.intArg(arc ? 3 : 4));
				if (e != null) {
					Vec3d d = to.subtract(pos);
					e.aim(d);
					e.settle();
					e.setLength((float) d.length());
					e.setWidth(arc ? 0.06f : cmd.arg(3));
					e.setColor(cmd.intArg(arc ? 4 : 5));
					// a different bolt shape for every arc
					e.setSpeed(random.nextFloat() * 1000);
				}
				add(world, e);
			}
			case VisualFx.SECTOR -> {
				BeamEffectEntity e = BeamEffectEntity.local(world, pos.add(0, 0.06, 0), BeamEffectEntity.SECTOR, cmd.intArg(4));
				if (e != null) {
					e.setAngle(cmd.arg(0));
					e.setSpeed(cmd.arg(1));
					e.setPitch(cmd.arg(2));
					e.setLength(cmd.arg(3));
					e.setColor(cmd.intArg(5));
				}
				add(world, e);
			}
			case VisualFx.MIRROR -> {
				BeamEffectEntity e = BeamEffectEntity.local(world, pos, BeamEffectEntity.MIRROR, cmd.intArg(2));
				if (e != null) {
					e.setLength(cmd.arg(0));
					e.setDelay(cmd.intArg(1));
					e.setSpeed(cmd.arg(3));
				}
				add(world, e);
			}
			case VisualFx.FLASH -> {
				BeamEffectEntity e = BeamEffectEntity.local(world, pos, BeamEffectEntity.FLASH, cmd.intArg(1));
				if (e != null) {
					e.setLength(cmd.arg(0));
					e.setColor(cmd.intArg(2));
				}
				add(world, e);
			}
			case VisualFx.P_CONE -> cone(world, cmd, pos, random);
			case VisualFx.P_LINE -> line(world, cmd, pos, random);
			case VisualFx.P_RING -> ring(world, cmd, pos, random);
			case VisualFx.P_CONVERGE -> converge(world, cmd, pos, random);
			case VisualFx.P_DISC -> disc(world, cmd, pos, random);
			case VisualFx.P_PUFF -> puff(world, cmd, pos, random);
			case VisualFx.RAIN_STATE -> crystalRain = cmd.intArg(0) != 0;
			default -> {
			}
		}
	}

	private static void cone(ClientWorld world, ModNetworking.FxCmd cmd, Vec3d pos, Random random) {
		ParticleEffect p = cmd.particle();
		if (p == null) {
			return;
		}
		double dx = cmd.arg(0);
		double dy = cmd.arg(1);
		double dz = cmd.arg(2);
		int count = cmd.intArg(3);
		double spread = cmd.arg(4);
		double min = cmd.arg(5);
		double max = cmd.arg(6);
		for (int i = 0; i < count; i++) {
			double s = min + random.nextDouble() * (max - min);
			world.addParticle(p, pos.x, pos.y, pos.z,
					(dx + (random.nextDouble() - 0.5) * spread) * s,
					(dy + (random.nextDouble() - 0.5) * spread) * s,
					(dz + (random.nextDouble() - 0.5) * spread) * s);
		}
	}

	private static void line(ClientWorld world, ModNetworking.FxCmd cmd, Vec3d from, Random random) {
		ParticleEffect p = cmd.particle();
		if (p == null) {
			return;
		}
		Vec3d d = new Vec3d(cmd.arg(0), cmd.arg(1), cmd.arg(2)).subtract(from);
		double len = d.length();
		double spacing = Math.max(0.1, cmd.arg(3));
		int per = Math.max(1, cmd.intArg(4));
		double jitter = cmd.arg(5);
		double speed = cmd.arg(6);
		Vec3d step = len < 1e-4 ? Vec3d.ZERO : d.multiply(1.0 / len);
		for (double t = 0; t <= len; t += spacing) {
			for (int k = 0; k < per; k++) {
				world.addParticle(p,
						from.x + step.x * t + random.nextGaussian() * jitter,
						from.y + step.y * t + random.nextGaussian() * jitter,
						from.z + step.z * t + random.nextGaussian() * jitter,
						random.nextGaussian() * speed, random.nextGaussian() * speed, random.nextGaussian() * speed);
			}
		}
	}

	private static void ring(ClientWorld world, ModNetworking.FxCmd cmd, Vec3d c, Random random) {
		ParticleEffect p = cmd.particle();
		if (p == null) {
			return;
		}
		double r = cmd.arg(0);
		int count = cmd.intArg(1);
		double out = cmd.arg(2);
		double up = cmd.arg(3);
		for (int i = 0; i < count; i++) {
			double a = Math.PI * 2 * (i + random.nextDouble() * 0.5) / count;
			double cos = Math.cos(a);
			double sin = Math.sin(a);
			world.addParticle(p, c.x + cos * r, c.y, c.z + sin * r,
					cos * out * (0.8 + random.nextDouble() * 0.4), up * (0.5 + random.nextDouble()), sin * out * (0.8 + random.nextDouble() * 0.4));
		}
	}

	private static void converge(ClientWorld world, ModNetworking.FxCmd cmd, Vec3d c, Random random) {
		ParticleEffect p = cmd.particle();
		if (p == null) {
			return;
		}
		double r = cmd.arg(0);
		int count = cmd.intArg(1);
		double speed = cmd.arg(2);
		double squash = cmd.arg(3) <= 0 ? 1.0 : cmd.arg(3);
		for (int i = 0; i < count; i++) {
			Vec3d dir = new Vec3d(random.nextGaussian(), random.nextGaussian() * squash, random.nextGaussian());
			if (dir.lengthSquared() < 1e-4) {
				continue;
			}
			dir = dir.normalize();
			double dist = r * (0.6 + random.nextDouble() * 0.4);
			world.addParticle(p, c.x + dir.x * dist, c.y + dir.y * dist, c.z + dir.z * dist,
					-dir.x * speed, -dir.y * speed, -dir.z * speed);
		}
	}

	private static void puff(ClientWorld world, ModNetworking.FxCmd cmd, Vec3d c, Random random) {
		ParticleEffect p = cmd.particle();
		if (p == null) {
			return;
		}
		int count = cmd.intArg(0);
		double spread = cmd.arg(1);
		double speed = cmd.arg(2);
		for (int i = 0; i < count; i++) {
			world.addParticle(p, c.x + random.nextGaussian() * spread, c.y + random.nextGaussian() * spread, c.z + random.nextGaussian() * spread,
					random.nextGaussian() * speed, random.nextGaussian() * speed, random.nextGaussian() * speed);
		}
	}

	private static void disc(ClientWorld world, ModNetworking.FxCmd cmd, Vec3d c, Random random) {
		ParticleEffect p = cmd.particle();
		if (p == null) {
			return;
		}
		double inner = cmd.arg(0);
		double outer = cmd.arg(1);
		int count = cmd.intArg(2);
		double up = cmd.arg(3);
		double angle = cmd.arg(4);
		double width = cmd.arg(5) <= 0 ? Math.PI * 2 : cmd.arg(5);
		for (int i = 0; i < count; i++) {
			double a = angle + random.nextDouble() * width;
			double r = Math.sqrt(inner * inner + random.nextDouble() * (outer * outer - inner * inner));
			world.addParticle(p, c.x + Math.cos(a) * r, c.y, c.z + Math.sin(a) * r, 0, up * (0.5 + random.nextDouble()), 0);
		}
	}
}
