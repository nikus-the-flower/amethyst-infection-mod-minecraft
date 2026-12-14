package com.amethystmod.mixin;

import com.amethystmod.client.ClientFx;
import com.amethystmod.client.cutscene.CameraRig;
import com.amethystmod.client.cutscene.CutscenePlayer;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The camera of a cutscene and the camera shake. Once a frame, before the camera is placed, the cutscene works
 * out its moment; after the game placed the camera at the player, a free cutscene camera moves it (the player
 * stays where they are), and then the shake (boss blows and the scene's own, one shake) is added exactly once.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
	@Shadow
	private boolean thirdPerson;

	@Shadow
	@Final
	private Quaternionf rotation;

	@Shadow
	protected abstract void setRotation(float yaw, float pitch);

	@Shadow
	protected abstract void setPos(Vec3d pos);

	@Shadow
	public abstract float getYaw();

	@Shadow
	public abstract float getPitch();

	@Inject(method = "update", at = @At("HEAD"))
	private void amethystmod$cutsceneFrame(BlockView area, Entity focusedEntity, boolean thirdPerson, boolean inverseView, float tickDelta,
										   CallbackInfo ci) {
		CutscenePlayer.frame(tickDelta);
	}

	@Inject(method = "update", at = @At("TAIL"))
	private void amethystmod$cutsceneAndShake(BlockView area, Entity focusedEntity, boolean thirdPerson, boolean inverseView, float tickDelta,
											  CallbackInfo ci) {
		CameraRig.Shot shot = CutscenePlayer.shot();
		float yaw = getYaw();
		float pitch = getPitch();
		if (shot != null) {
			setPos(shot.pos);
			yaw = shot.yaw;
			pitch = shot.pitch;
			// the player's own body shows in the shot unless the scene hides it (a first-person view from the ground)
			this.thirdPerson = CutscenePlayer.showBody();
		}
		float[] shake = ClientFx.shake(tickDelta);
		if (shake != null) {
			yaw += shake[0];
			pitch += shake[1];
		}
		if (shot != null || shake != null) {
			setRotation(yaw, pitch);
		}
		if (shot != null && shot.roll != 0) {
			// positive roll banks the camera to the right
			rotation.rotateZ((float) Math.toRadians(-shot.roll));
		}
	}
}
