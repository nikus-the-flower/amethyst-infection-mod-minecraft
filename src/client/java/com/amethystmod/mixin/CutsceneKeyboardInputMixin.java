package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.CutscenePlayer;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No walking, jumping or sneaking during a cutscene. */
@Mixin(KeyboardInput.class)
public abstract class CutsceneKeyboardInputMixin extends Input {
	@Inject(method = "tick", at = @At("TAIL"))
	private void amethystmod$cutsceneStill(boolean slowDown, float slowDownFactor, CallbackInfo ci) {
		if (CutscenePlayer.locksInput()) {
			movementForward = 0;
			movementSideways = 0;
			pressingForward = false;
			pressingBack = false;
			pressingLeft = false;
			pressingRight = false;
			jumping = false;
			sneaking = false;
		}
	}
}
