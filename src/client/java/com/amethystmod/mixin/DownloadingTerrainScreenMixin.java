package com.amethystmod.mixin;

import com.amethystmod.client.ShatterOverlay;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.DownloadingTerrainScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Passing through Amitariel's mirror shows no loading screen: the light of the breaking mirror stays on
 * screen instead while the other world loads. Any other trip between worlds is left as it is.
 */
@Mixin(DownloadingTerrainScreen.class)
public abstract class DownloadingTerrainScreenMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void amethystmod$mirrorLight(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		if (ShatterOverlay.masking()) {
			ShatterOverlay.drawMask(context);
			ci.cancel();
		}
	}

	@Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
	private void amethystmod$noBackground(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		if (ShatterOverlay.masking()) {
			ci.cancel();
		}
	}
}
