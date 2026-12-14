package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.HeroPuppet;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The ending's copy of the player takes the scene's pose after the game's own angles; skin layers follow. */
@Mixin(PlayerEntityModel.class)
public abstract class CutscenePuppetModelMixin {
	@Inject(method = "setAngles(Lnet/minecraft/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
	private void amethystmod$puppetPose(LivingEntity entity, float limbAngle, float limbDistance, float age, float headYaw,
										float headPitch, CallbackInfo ci) {
		if (entity instanceof HeroPuppet puppet) {
			PlayerEntityModel<?> m = (PlayerEntityModel<?>) (Object) this;
			puppet.apply(m.head, m.hat, m.body, m.rightArm, m.leftArm, m.rightLeg, m.leftLeg);
			m.leftSleeve.copyTransform(m.leftArm);
			m.rightSleeve.copyTransform(m.rightArm);
			m.leftPants.copyTransform(m.leftLeg);
			m.rightPants.copyTransform(m.rightLeg);
			m.jacket.copyTransform(m.body);
		}
	}
}
