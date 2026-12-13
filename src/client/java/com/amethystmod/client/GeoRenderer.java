package com.amethystmod.client;

import com.amethystmod.AmethystMod;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.MobEntityRenderer;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.model.EntityModelLayer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/** Renders a {@link GeoModel} with its colour texture plus a full-bright glow layer. */
public class GeoRenderer<T extends MobEntity> extends MobEntityRenderer<T, GeoModel<T>> {
	private final java.util.function.Function<T, String> textureName;
	private final float scale;

	public GeoRenderer(EntityRendererFactory.Context ctx, GeoDef def, EntityModelLayer layer,
					   java.util.function.Function<T, String> textureName, float shadow, float scale) {
		super(ctx, new GeoModel<>(ctx.getPart(layer), def), shadow);
		this.textureName = textureName;
		this.scale = scale;
		addFeature(new Glow<>(this, def, textureName));
	}

	/** Texture ids and glow layers by texture name, made once instead of every frame. */
	private static final java.util.Map<String, Identifier> TEXTURES = new java.util.HashMap<>();
	private static final java.util.Map<String, RenderLayer> GLOWS = new java.util.HashMap<>();

	static Identifier texture(String name) {
		return TEXTURES.computeIfAbsent(name, n -> Identifier.of(AmethystMod.MOD_ID, "textures/entity/" + n + ".png"));
	}

	static RenderLayer glow(String name) {
		return GLOWS.computeIfAbsent(name, n -> RenderLayer.getEyes(Identifier.of(AmethystMod.MOD_ID, "textures/entity/" + n + "_glow.png")));
	}

	/**
	 * The coarse shadow model's merged blocks stretch over other parts of the texture, which may be clear:
	 * drawn solid in the shadow map, so the clear pixels make no holes in the shadow.
	 */
	@Override
	protected RenderLayer getRenderLayer(T entity, boolean showBody, boolean translucent, boolean showOutline) {
		if (showBody && !translucent && !showOutline && getModel().hasShadowModel() && ShaderCompat.shadowPass()) {
			return RenderLayer.getEntitySolid(getTexture(entity));
		}
		return super.getRenderLayer(entity, showBody, translucent, showOutline);
	}

	@Override
	public Identifier getTexture(T entity) {
		return texture(textureName.apply(entity));
	}

	@Override
	protected void scale(T entity, MatrixStack matrices, float amount) {
		matrices.scale(scale, scale, scale);
	}

	@Override
	protected float getLyingAngle(T entity) {
		return 0.0f;
	}

	private static class Glow<T extends MobEntity> extends FeatureRenderer<T, GeoModel<T>> {
		private final java.util.function.Function<T, String> textureName;
		private final GeoDef def;

		Glow(FeatureRendererContext<T, GeoModel<T>> context, GeoDef def, java.util.function.Function<T, String> textureName) {
			super(context);
			this.def = def;
			this.textureName = textureName;
		}

		@Override
		public void render(MatrixStack matrices, VertexConsumerProvider vertexConsumers, int light, T entity,
						   float limbAngle, float limbDistance, float tickDelta, float animationProgress,
						   float headYaw, float headPitch) {
			// light does not cast shadows: the glow is left out of a shader pack's shadow map
			if (ShaderCompat.shadowPass()) {
				return;
			}
			String name = textureName.apply(entity);
			GlowModels.Glow glow = GlowModels.get(def, name);
			GeoModel<T> model = getContextModel();
			GlowModels.copyPose(model.getPart(), model.ordered(), glow);
			int level = Math.round(MathHelper.clamp(model.glow(), 0, 1) * 255);
			int color = 0xFF000000 | level << 16 | level << 8 | level;
			glow.root().render(matrices, vertexConsumers.getBuffer(glow(name)), 0xF000F0, OverlayTexture.DEFAULT_UV, color);
		}
	}
}
