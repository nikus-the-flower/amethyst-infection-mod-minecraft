package com.amethystmod.entity;

import com.amethystmod.VisualFx;
import com.amethystmod.block.CrystalColor;
import com.amethystmod.block.ModBlocks;
import com.amethystmod.item.Fx;
import net.minecraft.entity.LivingEntity;
import net.minecraft.particle.BlockStateParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;

import java.util.List;
import java.util.function.Predicate;

/** Shared visuals and area attacks of the bosses. */
public class BossFx {
	/** Everything an amethyst creature may hurt: players and non-amethyst living things. */
	public static Predicate<LivingEntity> foesOf(LivingEntity source) {
		return e -> e != source && e.isAlive() && !e.isSpectator() && !(e instanceof CrystalKin);
	}

	/**
	 * Living players (not spectators) within {@code range}; during the self-test this also returns the
	 * test dummies, so boss code paths can be exercised on a server with nobody online.
	 */
	public static List<net.minecraft.server.network.ServerPlayerEntity> playersNear(ServerWorld world, Vec3d center, double range) {
		List<net.minecraft.server.network.ServerPlayerEntity> list = new java.util.ArrayList<>(world.getPlayers(
				p -> p.isAlive() && !p.isSpectator() && p.squaredDistanceTo(center) <= range * range));
		for (net.minecraft.server.network.ServerPlayerEntity dummy : com.amethystmod.SelfTest.DUMMIES) {
			if (dummy.getWorld() == world && dummy.squaredDistanceTo(center) <= range * range) {
				list.add(dummy);
			}
		}
		return list;
	}

	/** A rune circle on the floor that warns of an attack about to land there (drawn by the client). */
	public static void marker(ServerWorld world, Vec3d pos, double radius, int ticks) {
		VisualFx.rune(world, pos, (float) radius, ticks);
	}

	/** A crystal growing out of the floor for a moment (drawn by the client). */
	public static void spike(ServerWorld world, Vec3d pos, float size, int ticks) {
		VisualFx.spike(world, pos, size, ticks);
	}

	public static void spikeRing(ServerWorld world, Vec3d center, double radius, int count, float size) {
		for (int i = 0; i < count; i++) {
			double a = Math.PI * 2 * i / count + world.random.nextDouble() * 0.5;
			double r = radius * (0.6 + world.random.nextDouble() * 0.4);
			spike(world, center.add(Math.cos(a) * r, 0, Math.sin(a) * r), size * (0.7f + world.random.nextFloat() * 0.6f), 20 + world.random.nextInt(10));
		}
	}

	/** Crystal spikes burst out of the ground and throw everything in the circle into the air. */
	/**
	 * A crystal bursts out of the floor and hurts everyone within {@code radius}. Only big eruptions throw
	 * their victims up (a knock-up is the price of a big, slow, well announced attack); small ones only hurt.
	 */
	public static void erupt(ServerWorld world, LivingEntity source, Vec3d center, double radius, float damage) {
		erupt(world, source, center, radius, damage, true, radius >= 4.0 ? 0.95 : 0.0);
	}

	public static void erupt(ServerWorld world, LivingEntity source, Vec3d center, double radius, float damage, boolean infect, double up) {
		BlockStateParticleEffect shard = new BlockStateParticleEffect(ParticleTypes.BLOCK,
				ModBlocks.crystal(CrystalColor.VIOLET, 2).getDefaultState());
		// a big crystal bursts out where the circle was, with a few smaller ones around it
		spike(world, center, (float) Math.max(1.0, radius * 0.55), 26);
		spikeRing(world, center, radius * 0.7, (int) Math.min(6, 2 + radius), (float) Math.max(0.6, radius * 0.25));
		world.spawnParticles(shard, center.x, center.y + 0.3, center.z, 14, radius * 0.4, 0.3, radius * 0.4, 0.3);
		VisualFx.burst(world, center.add(0, 0.1, 0), (float) radius * 0.3f, 0.35f + (float) radius * 0.04f, 0.5f, 10, BeamEffectEntity.AMETHYST);
		world.playSound(null, center.x, center.y, center.z, SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, source.getSoundCategory(), 2.0f, 0.6f);
		world.playSound(null, center.x, center.y, center.z, SoundEvents.ENTITY_GENERIC_EXPLODE.value(), source.getSoundCategory(), 0.7f, 1.4f);
		for (LivingEntity e : Fx.around(world, center, radius, foesOf(source))) {
			e.damage(world.getDamageSources().indirectMagic(source, source), damage);
			if (up > 0) {
				Fx.push(e, new Vec3d(0, up, 0));
			}
			if (infect) {
				AmethystMob.infect(e, 160);
			}
		}
	}
}
