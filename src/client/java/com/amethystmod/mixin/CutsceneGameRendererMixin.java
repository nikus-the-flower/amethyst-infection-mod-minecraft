package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.CutscenePlayer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A cutscene's field of view, its first-person pass, no hand and no block outline where the scene says so. */
@Mixin(GameRenderer.class)
public abstract class CutsceneGameRendererMixin {
	@Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
	private void amethystmod$cutsceneFov(Camera camera, float tickDelta, boolean changingFov, CallbackInfoReturnable<Double> cir) {
		if (changingFov) {
			double fov = CutscenePlayer.fov(cir.getReturnValueD());
			if (fov != cir.getReturnValueD()) {
				cir.setReturnValue(fov);
			}
		}
	}

	@Inject(method = "renderHand", at = @At("HEAD"), cancellable = true)
	private void amethystmod$cutsceneHand(Camera camera, float tickDelta, Matrix4f matrix, CallbackInfo ci) {
		if (CutscenePlayer.locksInput()) {
			CutscenePlayer.renderFirstPerson();
			if (CutscenePlayer.hideHand()) {
				ci.cancel();
			}
		}
	}

	@Inject(method = "shouldRenderBlockOutline", at = @At("HEAD"), cancellable = true)
	private void amethystmod$cutsceneOutline(CallbackInfoReturnable<Boolean> cir) {
		if (CutscenePlayer.shot() != null) {
			cir.setReturnValue(false);
		}
	}
}
