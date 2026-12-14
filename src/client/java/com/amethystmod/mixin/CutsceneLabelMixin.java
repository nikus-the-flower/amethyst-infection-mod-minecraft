package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.HeroPuppet;
import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The ending's copy of the player carries no name tag (players' tags ignore {@code shouldRenderName}). */
@Mixin(LivingEntityRenderer.class)
public abstract class CutsceneLabelMixin {
	@Inject(method = "hasLabel(Lnet/minecraft/entity/LivingEntity;)Z", at = @At("HEAD"), cancellable = true)
	private void amethystmod$noPuppetLabel(LivingEntity entity, CallbackInfoReturnable<Boolean> cir) {
		if (entity instanceof HeroPuppet) {
			cir.setReturnValue(false);
		}
	}
}
