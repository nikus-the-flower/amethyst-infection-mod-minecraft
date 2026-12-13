package com.amethystmod.servermixin;

import com.amethystmod.FightLog;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Counts the player's swings during a boss fight, so the fight log can tell the blows that missed. */
@Mixin(ServerPlayNetworkHandler.class)
public abstract class HandSwingMixin {
	@Shadow
	public ServerPlayerEntity player;

	@Inject(method = "onHandSwing", at = @At("TAIL"))
	private void amethystmod$countSwing(HandSwingC2SPacket packet, CallbackInfo ci) {
		FightLog.swing(player);
	}
}
