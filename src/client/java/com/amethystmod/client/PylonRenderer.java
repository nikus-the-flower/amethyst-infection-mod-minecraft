package com.amethystmod.client;

import com.amethystmod.entity.HeartCrystalEntity;
import com.amethystmod.entity.HeartEntity;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BeaconBlockEntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.model.EntityModelLayer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;

/**
 * A pylon of the Heart, with the beam of energy it pours into the Heart while it shields it: a thin
 * bright thread in a soft violet glow, light running toward the Heart, pulsing with its beat.
 */
public class PylonRenderer extends GeoRenderer<HeartCrystalEntity> {
	private static final float TOP = 2.4f;

	public PylonRenderer(EntityRendererFactory.Context ctx, GeoDef def, EntityModelLayer layer) {
		super(ctx, def, layer, e -> "heart_pylon", 1.0f, 1.0f);
	}

	private static HeartEntity heart(HeartCrystalEntity pylon) {
		int id = pylon.getLink();
		if (id < 0) {
			return null;
		}
		Entity e = pylon.getWorld().getEntityById(id);
		return e instanceof HeartEntity heart && heart.isAlive() && heart.getStage() == 0 ? heart : null;
	}

	@Override
	public boolean shouldRender(HeartCrystalEntity pylon, Frustum frustum, double x, double y, double z) {
		if (super.shouldRender(pylon, frustum, x, y, z)) {
			return true;
		}
		if (ShaderCompat.shadowPass()) {
			return false;
		}
		HeartEntity heart = heart(pylon);
		return heart != null && frustum.isVisible(new Box(pylon.getPos().add(0, TOP, 0), heart.getPos().add(0, 6.5, 0)).expand(1.0));
	}

	@Override
	public void render(HeartCrystalEntity pylon, float yaw, float tickDelta, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
		super.render(pylon, yaw, tickDelta, matrices, buffers, light);
		HeartEntity heart = heart(pylon);
		if (heart == null || ShaderCompat.shadowPass()) {
			return;
		}
		Vec3d from = new Vec3d(0, TOP, 0);
		Vec3d core = heart.getLerpedPos(tickDelta).add(0, 6.5, 0).subtract(pylon.getLerpedPos(tickDelta));
		Vec3d d = core.subtract(from);
		float len = (float) d.length();
		if (len < 0.5f) {
			return;
		}
		float time = pylon.age + tickDelta;
		float beat = 0.8f + 0.2f * MathHelper.sin(time * 0.16f);
		// appears smoothly when the pylon wakes
		float appear = MathHelper.clamp(time / 20.0f, 0, 1);
		VertexConsumer solid = buffers.getBuffer(RenderLayer.getBeaconBeam(BeaconBlockEntityRenderer.BEAM_TEXTURE, false));
		VertexConsumer soft = buffers.getBuffer(RenderLayer.getBeaconBeam(BeaconBlockEntityRenderer.BEAM_TEXTURE, true));
		matrices.push();
		matrices.translate(from.x, from.y, from.z);
		matrices.multiply(RotationAxis.POSITIVE_Y.rotation((float) -Math.atan2(d.z, d.x)));
		matrices.multiply(RotationAxis.POSITIVE_Z.rotation((float) Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
		MatrixStack.Entry e = matrices.peek();
		float w = 0.06f * beat * appear;
		float scroll = -time * 0.09f;
		BeamEffectRenderer.box(e, solid, 0, len, -w, w, -w, w, alpha(0xFFFFE0FF, appear), scroll * 3, len * 0.2f);
		BeamEffectRenderer.box(e, soft, 0, len, -w * 3, w * 3, -w * 3, w * 3, alpha(0x88C060FF, appear * beat), scroll * 2, len * 0.2f);
		BeamEffectRenderer.box(e, soft, 0, len, -w * 6, w * 6, -w * 6, w * 6, alpha(0x30B050FF, appear), scroll, len * 0.2f);
		matrices.pop();
	}

	private static int alpha(int color, float factor) {
		int a = Math.round(((color >>> 24) & 0xFF) * MathHelper.clamp(factor, 0, 1));
		return (a << 24) | (color & 0x00FFFFFF);
	}
}
