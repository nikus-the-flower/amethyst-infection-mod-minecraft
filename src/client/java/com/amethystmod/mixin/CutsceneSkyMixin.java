package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.FinaleAtmosphere;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The ending's sky and clouds, only on this client and only while it plays (the world's time is not touched). */
@Mixin(ClientWorld.class)
public abstract class CutsceneSkyMixin {
	@Inject(method = "getSkyColor", at = @At("RETURN"), cancellable = true)
	private void amethystmod$finaleSky(Vec3d cameraPos, float tickDelta, CallbackInfoReturnable<Vec3d> cir) {
		if (FinaleAtmosphere.active()) {
			cir.setReturnValue(FinaleAtmosphere.tint(cir.getReturnValue(), 1.0));
		}
	}

	@Inject(method = "getCloudsColor", at = @At("RETURN"), cancellable = true)
	private void amethystmod$finaleClouds(float tickDelta, CallbackInfoReturnable<Vec3d> cir) {
		if (FinaleAtmosphere.active()) {
			cir.setReturnValue(FinaleAtmosphere.tint(cir.getReturnValue(), 0.8));
		}
	}
}
