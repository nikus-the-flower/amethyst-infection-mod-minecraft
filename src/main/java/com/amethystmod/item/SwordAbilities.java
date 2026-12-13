package com.amethystmod.item;

import com.amethystmod.InfectionSpread;
import com.amethystmod.ModParticles;
import com.amethystmod.VisualFx;
import com.amethystmod.entity.BeamEffectEntity;
import com.amethystmod.effect.ModEffects;
import com.amethystmod.entity.CrystalKin;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/** On-hit effects and right-click abilities of the relic swords. */
public class SwordAbilities {
	private static net.minecraft.entity.damage.DamageSource by(ServerWorld world, LivingEntity attacker) {
		return attacker instanceof PlayerEntity p ? world.getDamageSources().playerAttack(p) : world.getDamageSources().mobAttack(attacker);
	}

	// ---- Flame Brand ---------------------------------------------------------------

	// ---- Frost Edge ----------------------------------------------------------------

	// ---- Storm Blade ---------------------------------------------------------------

	// ---- Void Edge -----------------------------------------------------------------

	// ---- Purifier's Blade ----------------------------------------------------------

	/** Extra damage of each Purifier's Blade blow against creatures of the amethyst. */
	private static final float PURIFIER_BONUS = 5.0f;

	public static void purifierHit(ServerWorld world, ItemStack stack, LivingEntity target, LivingEntity attacker) {
		if (target instanceof CrystalKin) {
			// the sword's own blow just landed: reset the immunity so the bonus counts in full (it used to vanish)
			target.timeUntilRegen = 0;
			Fx.hurtNoKnockback(target, world.getDamageSources().indirectMagic(attacker, attacker), PURIFIER_BONUS);
			Fx.particles(world, ModParticles.WARD_MOTE, target.getPos().add(0, target.getHeight() / 2, 0), 20, 0.5, 0.08);
		}
		attacker.removeStatusEffect(ModEffects.BLIGHT);
	}

	/** A cleansing flash that burns the infection from the ground and scorches the creatures of the amethyst. */
	public static boolean purgingFlash(ServerWorld world, ServerPlayerEntity player, ItemStack stack) {
		Vec3d center = player.getPos();
		InfectionSpread.purgeAround(world, player.getBlockPos(), 7, player.getRandom(), 90);
		for (LivingEntity e : Fx.around(world, center, 8, t -> t != player && t instanceof CrystalKin && t.isAlive())) {
			e.damage(world.getDamageSources().indirectMagic(player, player), 18.0f);
			Vec3d away = e.getPos().subtract(center).multiply(1, 0, 1).normalize().multiply(1.1);
			Fx.push(e, away.add(0, 0.4, 0));
		}
		player.removeStatusEffect(ModEffects.BLIGHT);
		player.heal(4.0f);
		// a cleansing wave of white light over the ground it purges, and a flash where you stand
		VisualFx.burst(world, center.add(0, 0.1, 0), 0.5f, 0.65f, 1.0f, 12, BeamEffectEntity.PURE);
		VisualFx.flash(world, center.add(0, 1, 0), 2.5f, 8, BeamEffectEntity.PURE);
		Fx.particles(world, ModParticles.WARD_MOTE, center.add(0, 0.5, 0), 25, 3.5, 0.05);
		Fx.sound(world, player, SoundEvents.BLOCK_BEACON_ACTIVATE, 1.5f, 1.6f);
		Fx.sound(world, player, SoundEvents.ENTITY_PLAYER_LEVELUP, 1.0f, 1.3f);
		return true;
	}
}
