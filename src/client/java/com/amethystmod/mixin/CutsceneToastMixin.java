package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.CutscenePlayer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.toast.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Toasts (advancements, recipes, tutorial hints) wait while a cutscene hides the HUD: they are drawn outside it. */
@Mixin(ToastManager.class)
public abstract class CutsceneToastMixin {
	@Inject(method = "draw", at = @At("HEAD"), cancellable = true)
	private void amethystmod$cutsceneNoToasts(DrawContext context, CallbackInfo ci) {
		if (CutscenePlayer.hidesHud()) {
			ci.cancel();
		}
	}
}
