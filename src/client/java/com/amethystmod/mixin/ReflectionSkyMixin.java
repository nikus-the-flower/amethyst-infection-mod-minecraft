package com.amethystmod.mixin;

import com.amethystmod.client.ShaderCompat;
import com.amethystmod.world.Reflection;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.WorldRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The sky of Amitariel's reflection. Its dimension uses the overworld's effects, so a shader pack treats it
 * like the overworld and keeps the programs it already has (any other kind of world makes Iris compile a
 * second set, which takes many seconds the first time). The sky itself is
 * {@link com.amethystmod.client.ReflectionSky}'s painted dome, so the vanilla sky and clouds are skipped
 * there.
 */
@Mixin(WorldRenderer.class)
public abstract class ReflectionSkyMixin {
	private static boolean amethystmod$inReflection() {
		MinecraftClient client = MinecraftClient.getInstance();
		return client.world != null && client.world.getRegistryKey() == Reflection.WORLD;
	}

	@Inject(method = "renderSky", at = @At("HEAD"), cancellable = true)
	private void amethystmod$reflectionSky(Matrix4f matrix, Matrix4f projection, float tickDelta, Camera camera, boolean thickFog,
										   Runnable fogCallback, CallbackInfo ci) {
		if (!amethystmod$inReflection() || ShaderCompat.packInUse()) {
			return;
		}
		fogCallback.run();
		ci.cancel();
	}

	@Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
	private void amethystmod$noClouds(CallbackInfo ci) {
		if (amethystmod$inReflection()) {
			ci.cancel();
		}
	}
}
