package com.amethystmod.client;

import com.amethystmod.entity.AmitarielEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.model.EntityModelLayer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;

/** Amitariel in his two forms: the apostle in phase 1, his true form in phase 2 (separate models). */
public class AmitarielRenderer extends EntityRenderer<AmitarielEntity> {
	private final GeoRenderer<AmitarielEntity> apostle;
	private final GeoRenderer<AmitarielEntity> trueForm;

	public AmitarielRenderer(EntityRendererFactory.Context ctx, GeoDef first, EntityModelLayer firstLayer,
							 GeoDef second, EntityModelLayer secondLayer) {
		super(ctx);
		this.apostle = new GeoRenderer<>(ctx, first, firstLayer, e -> "amitariel", 0.7f, 1.0f);
		this.trueForm = new GeoRenderer<>(ctx, second, secondLayer, e -> "amitariel_p2", 0.7f, 1.0f);
		this.shadowRadius = 0.7f;
	}

	private GeoRenderer<AmitarielEntity> form(AmitarielEntity entity) {
		return entity.getPhase() == 2 ? trueForm : apostle;
	}

	@Override
	public void render(AmitarielEntity entity, float yaw, float tickDelta, MatrixStack matrices,
					   VertexConsumerProvider vertexConsumers, int light) {
		form(entity).render(entity, yaw, tickDelta, matrices, vertexConsumers, light);
	}

	@Override
	public Identifier getTexture(AmitarielEntity entity) {
		return form(entity).getTexture(entity);
	}
}
