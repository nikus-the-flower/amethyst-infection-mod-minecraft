package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.FinaleAtmosphere;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.render.BackgroundRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The ending's fog and clear colour follow its sky (see {@link FinaleAtmosphere}). */
@Mixin(BackgroundRenderer.class)
public abstract class CutsceneFogMixin {
	@Shadow
	private static float red;
	@Shadow
	private static float green;
	@Shadow
	private static float blue;

	@Inject(method = "render", at = @At("TAIL"))
	private static void amethystmod$finaleFog(Camera camera, float tickDelta, ClientWorld world, int viewDistance, float skyDarkness,
											  CallbackInfo ci) {
		if (!FinaleAtmosphere.active()) {
			return;
		}
		Vec3d c = FinaleAtmosphere.tint(new Vec3d(red, green, blue), 1.0);
		red = (float) c.x;
		green = (float) c.y;
		blue = (float) c.z;
		RenderSystem.clearColor(red, green, blue, 0.0f);
	}
}
