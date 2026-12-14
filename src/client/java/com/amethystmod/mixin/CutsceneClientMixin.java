package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.CutsceneInput;
import com.amethystmod.client.cutscene.CutscenePlayer;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No attacking, using, picking, hotbar or inventory during a cutscene: the game's key handling is replaced by
 * {@link CutsceneInput#swallowKeys}, which still opens chat. The pause menu and the F keys are handled elsewhere
 * by the game and keep working.
 */
@Mixin(MinecraftClient.class)
public abstract class CutsceneClientMixin {
	@Inject(method = "handleInputEvents", at = @At("HEAD"), cancellable = true)
	private void amethystmod$cutsceneKeys(CallbackInfo ci) {
		if (CutscenePlayer.locksInput()) {
			CutsceneInput.swallowKeys((MinecraftClient) (Object) this);
			ci.cancel();
		}
	}
}
