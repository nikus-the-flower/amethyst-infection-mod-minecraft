package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.CutscenePlayer;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No first-person hands or held items where a cutscene hides the hand. Cancelling {@code GameRenderer.renderHand}
 * is not enough: a shader pack (Iris) draws the hands through this method by itself.
 */
@Mixin(HeldItemRenderer.class)
public abstract class CutsceneHeldItemMixin {
	@Inject(method = "renderItem(FLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider$Immediate;Lnet/minecraft/client/network/ClientPlayerEntity;I)V",
			at = @At("HEAD"), cancellable = true)
	private void amethystmod$cutsceneNoHands(float tickDelta, MatrixStack matrices, VertexConsumerProvider.Immediate buffers,
											 ClientPlayerEntity player, int light, CallbackInfo ci) {
		if (CutscenePlayer.hideHand()) {
			ci.cancel();
		}
	}
}
