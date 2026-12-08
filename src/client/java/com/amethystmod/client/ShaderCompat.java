package com.amethystmod.client;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Method;

/**
 * Shader packs (Iris) draw every entity a second time into the shadow map. Effects made of light
 * (beams, rings, flashes, rifts) should not cast shadows, and skipping them there saves a whole extra
 * draw of every translucent effect. Iris is optional, so it is reached through reflection.
 */
public final class ShaderCompat {
	private static final Object API;
	private static final Method SHADOW_PASS;

	static {
		Object api = null;
		Method method = null;
		if (FabricLoader.getInstance().isModLoaded("iris")) {
			try {
				Class<?> cls = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
				api = cls.getMethod("getInstance").invoke(null);
				method = cls.getMethod("isRenderingShadowPass");
			} catch (ReflectiveOperationException | LinkageError e) {
				api = null;
				method = null;
			}
		}
		API = api;
		SHADOW_PASS = method;
	}

	private ShaderCompat() {
	}

	/** True while a shader pack draws its shadow map. */
	public static boolean shadowPass() {
		if (SHADOW_PASS == null) {
			return false;
		}
		try {
			return (Boolean) SHADOW_PASS.invoke(API);
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}
}
