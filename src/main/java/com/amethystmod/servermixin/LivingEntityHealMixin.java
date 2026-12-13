package com.amethystmod.servermixin;

import com.amethystmod.FightLog;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the fight log how much a player in a boss fight was healed (food, potions, regeneration, artifacts). */
@Mixin(LivingEntity.class)
public abstract class LivingEntityHealMixin {
	@Inject(method = "heal", at = @At("HEAD"))
	private void amethystmod$countHealing(float amount, CallbackInfo ci) {
		FightLog.healed((LivingEntity) (Object) this, amount);
	}
}
