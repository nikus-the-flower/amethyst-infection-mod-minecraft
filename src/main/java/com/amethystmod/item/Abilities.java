package com.amethystmod.item;

import com.amethystmod.ModParticles;
import com.amethystmod.VisualFx;
import com.amethystmod.entity.BeamEffectEntity;
import com.amethystmod.ArtifactEvents;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Vector3f;

/** The right-click abilities of the artifacts. */
public class Abilities {
	private static final DustParticleEffect VIOLET = new DustParticleEffect(new Vector3f(0.7f, 0.35f, 1.0f), 1.3f);

	/** Amethyst Wings: limited-time creative-style flight. */
	public static boolean wings(ServerWorld world, ServerPlayerEntity player, ItemStack stack) {
		ArtifactEvents.startFlight(player, 20 * 25);
		player.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOW_FALLING, 20 * 35, 0));
		Fx.particles(world, ModParticles.CRYSTAL_SPARK, player.getPos().add(0, 1, 0), 40, 0.6, 0.15);
		Fx.sound(world, player, SoundEvents.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 1.4f);
		return true;
	}

	/** Blink Ring: teleport along the line of sight. */
	public static boolean blink(ServerWorld world, ServerPlayerEntity player, ItemStack stack) {
		Vec3d look = player.getRotationVec(1.0f);
		Vec3d from = player.getPos();
		// up to the first wall in the way: no passing through walls or into the floor
		double reach = Fx.clearReach(world, player, look, 14.0);
		if (reach < 1.0) {
			return false;
		}
		Vec3d offset = look.multiply(reach);
		Fx.particles(world, ParticleTypes.PORTAL, from.add(0, 1, 0), 40, 0.4, 0.5);
		player.requestTeleport(from.x + offset.x, from.y + offset.y, from.z + offset.z);
		player.fallDistance = 0;
		Fx.particles(world, ParticleTypes.REVERSE_PORTAL, player.getPos().add(0, 1, 0), 40, 0.4, 0.2);
		Fx.sound(world, player, SoundEvents.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.2f);
		return true;
	}

}
