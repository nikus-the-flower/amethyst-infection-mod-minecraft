package com.amethystmod.mixin;

import com.amethystmod.client.cutscene.CutscenePlayer;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderDispatcher;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The ending stands its actors in for the real players and the Heart: the real ones are not drawn while it plays
 * (their bodies, shadows and held items alike). Nothing about the entities changes, only this frame's drawing.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class CutsceneEntityMixin {
	@Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
	private <E extends Entity> void amethystmod$cutsceneHidden(E entity, Frustum frustum, double x, double y, double z,
															   CallbackInfoReturnable<Boolean> cir) {
		if (CutscenePlayer.hidesEntity(entity)) {
			cir.setReturnValue(false);
		}
	}
}
