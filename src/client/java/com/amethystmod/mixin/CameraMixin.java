package com.amethystmod.mixin;

import com.amethystmod.client.ClientFx;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Camera shake for heavy blows: only the view trembles, every frame and smoothly, while the player's
 * real aim stays where it was (the server only sends how strong and how long).
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
	@Shadow
	protected abstract void setRotation(float yaw, float pitch);

	@Shadow
	public abstract float getYaw();

	@Shadow
	public abstract float getPitch();

	@Inject(method = "update", at = @At("TAIL"))
	private void amethystmod$shake(BlockView area, Entity focusedEntity, boolean thirdPerson, boolean inverseView, float tickDelta,
								   CallbackInfo ci) {
		float[] shake = ClientFx.shake(tickDelta);
		if (shake != null) {
			setRotation(getYaw() + shake[0], getPitch() + shake[1]);
		}
	}
}
