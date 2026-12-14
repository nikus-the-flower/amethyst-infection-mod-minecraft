package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.CutscenePlayer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Mouse;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * No looking around during a cutscene: the mouse movement is used up and dropped.
 *
 * <p>{@code @WrapOperation}, not {@code @Redirect}: built against Mixin 0.17.4, a {@code @Redirect} stores its
 * {@code at} as an array, and MixinExtras 0.5.4 (in the player's Fabric Loader 0.19.3) crashes the game at start
 * reading it. A wrap also lets other mods (camera mods) wrap the same call.
 */
@Mixin(Mouse.class)
public abstract class CutsceneMouseMixin {
	@WrapOperation(method = "updateMouse", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/network/ClientPlayerEntity;changeLookDirection(DD)V"))
	private void amethystmod$cutsceneLook(ClientPlayerEntity player, double dx, double dy, Operation<Void> original) {
		if (!CutscenePlayer.locksInput()) {
			original.call(player, dx, dy);
		}
	}
}
