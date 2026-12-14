package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.CutsceneHud;
import com.amethystmod.client.cutscene.CutscenePlayer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While a cutscene hides the HUD only its own screen tracks are drawn; otherwise they go over the HUD. */
@Mixin(InGameHud.class)
public abstract class CutsceneHudMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void amethystmod$cutsceneHudHidden(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
		if (CutscenePlayer.hidesHud()) {
			CutsceneHud.render(context);
			ci.cancel();
		}
	}

	@Inject(method = "render", at = @At("TAIL"))
	private void amethystmod$cutsceneHud(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
		CutsceneHud.render(context);
	}
}
