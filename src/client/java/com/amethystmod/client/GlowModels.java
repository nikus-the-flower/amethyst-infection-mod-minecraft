package com.amethystmod.client;

import com.amethystmod.AmethystMod;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.model.TexturedModelData;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.resource.Resource;
import net.minecraft.util.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Glow layers built only from the faces that actually glow (see {@link GeoDef#toGlowModelData}), one per
 * model and glow texture. Built on first use from the loaded resources and dropped when they reload, so a
 * resource pack with other glow textures gets matching models.
 */
public final class GlowModels {
	/** A glow model and its parts in the order of {@link GeoDef#parts}. */
	public record Glow(ModelPart root, ModelPart[] parts) {
	}

	private static final Map<String, Glow> CACHE = new HashMap<>();

	private GlowModels() {
	}

	public static Glow get(GeoDef def, String texture) {
		return CACHE.computeIfAbsent(def.name + "|" + texture, key -> build(def, texture));
	}

	public static void clear() {
		CACHE.clear();
	}

	private static Glow build(GeoDef def, String texture) {
		Identifier id = Identifier.of(AmethystMod.MOD_ID, "textures/entity/" + texture + "_glow.png");
		TexturedModelData data = def.toModelData();
		Optional<Resource> resource = MinecraftClient.getInstance().getResourceManager().getResource(id);
		if (resource.isPresent()) {
			try (InputStream in = resource.get().getInputStream(); NativeImage image = NativeImage.read(in)) {
				data = def.toGlowModelData(image);
			} catch (IOException e) {
				AmethystMod.LOGGER.warn("Cannot read glow texture {}, drawing the whole model", id, e);
			}
		}
		ModelPart root = data.createModel();
		return new Glow(root, def.resolve(root));
	}

	/** Puts the glow model in the same pose as the animated model it lies on. */
	public static void copyPose(ModelPart fromRoot, ModelPart[] from, Glow to) {
		copyPose(fromRoot, from, to.root(), to.parts());
	}

	/** Puts a model built from the same definition (glow, shadow) in the pose of the animated one. */
	public static void copyPose(ModelPart fromRoot, ModelPart[] from, ModelPart toRoot, ModelPart[] to) {
		copy(fromRoot, toRoot);
		for (int i = 0; i < from.length; i++) {
			copy(from[i], to[i]);
		}
	}

	private static void copy(ModelPart from, ModelPart to) {
		to.copyTransform(from);
		to.xScale = from.xScale;
		to.yScale = from.yScale;
		to.zScale = from.zScale;
		to.visible = from.visible;
		to.hidden = from.hidden;
	}
}
