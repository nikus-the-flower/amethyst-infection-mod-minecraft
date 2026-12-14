package com.amethystmod.client.cutscene;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.util.SkinTextures;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerModelPart;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The player's own right arm, with their skin and sleeve, reaching out from the bottom right of a first-person
 * shot to take Ricardo's hand ({@code ricardo.hand}) and following it while he pulls them up. The game's own
 * first-person hand and held items stay hidden; this arm is drawn in the world (so it meets Ricardo's hand in
 * depth), placed from the camera every frame.
 *
 * <p>Role {@code player_hand}, any clip; the reach is timed from the scene clock: out from 238, holding from 257,
 * let go from 270 to 282.
 */
final class HeroArm implements CutsceneActorRenderer {
	private static final float ARM_LENGTH = 12 / 16.0f;
	private PlayerEntityModel<?> wide;
	private PlayerEntityModel<?> slim;

	private static double smooth(double t) {
		t = MathHelper.clamp(t, 0, 1);
		return t * t * (3 - 2 * t);
	}

	private PlayerEntityModel<?> model(boolean thin) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (thin) {
			if (slim == null) {
				slim = new PlayerEntityModel<>(client.getEntityModelLoader().getModelPart(EntityModelLayers.PLAYER_SLIM), true);
			}
			return slim;
		}
		if (wide == null) {
			wide = new PlayerEntityModel<>(client.getEntityModelLoader().getModelPart(EntityModelLayers.PLAYER), false);
		}
		return wide;
	}

	@Override
	public void render(ActorFrame a, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
		MinecraftClient client = MinecraftClient.getInstance();
		ClientPlayerEntity player = client.player;
		if (player == null || client.world == null) {
			return;
		}
		double t = FinaleClock.score(a.scene.time());
		double f = smooth((t - 238) / 19) * (1 - smooth((t - 270) / 12));
		double shown = smooth((t - 236) / 6) * (1 - smooth((t - 280) / 4));
		if (shown < 0.01) {
			return;
		}
		Camera camera = client.gameRenderer.getCamera();
		Vec3d eye = camera.getPos();
		Quaternionf view = new Quaternionf(camera.getRotation());
		// at rest the hand sits low on the right of the view; it travels to Ricardo's hand and stays on it
		Vec3d rest = eye.add(new Vec3d(new Vector3f(0.27f, -0.22f, -0.73f).rotate(view)));
		Vec3d shoulder = eye.add(new Vec3d(new Vector3f(0.39f, -0.58f, -0.09f).rotate(view)));
		Vec3d target = a.scene.point("ricardo.hand");
		Vec3d hand = target == null ? rest : rest.lerp(target, f);
		// slide in from below the frame instead of popping up
		hand = hand.add(new Vec3d(new Vector3f(0, -0.5f, 0).rotate(view)).multiply(1 - shown));
		Vec3d along = hand.subtract(shoulder);
		if (along.lengthSquared() < 1e-6) {
			return;
		}
		Vec3d dir = along.normalize();
		// ModelPart already converts pixels to blocks. Keep the wrist at the contact point.
		double length = Math.clamp(along.length(), ARM_LENGTH, 1.25);
		Vec3d top = hand.subtract(dir.multiply(length));
		// the back of the hand turned to the camera's right
		Vec3d right = new Vec3d(new Vector3f(1, 0, 0).rotate(view));
		Vec3d side = right.subtract(dir.multiply(right.dotProduct(dir)));
		if (side.lengthSquared() < 1e-6) {
			side = new Vec3d(new Vector3f(0, 0, 1).rotate(view));
		}
		side = side.normalize();
		Vec3d depth = side.crossProduct(dir);

		SkinTextures skin = player.getSkinTextures();
		PlayerEntityModel<?> model = model(skin.model() == SkinTextures.Model.SLIM);
		ModelPart arm = model.rightArm;
		ModelPart sleeve = model.rightSleeve;
		matrices.push();
		// from the actor's frame back to world axes around the camera (the scene's frame is the stage's)
		matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(a.yaw));
		matrices.translate(top.x - a.pos.x, top.y - a.pos.y, top.z - a.pos.z);
		Matrix3f basis = new Matrix3f(
				(float) side.x, (float) side.y, (float) side.z,
				(float) dir.x, (float) dir.y, (float) dir.z,
				(float) depth.x, (float) depth.y, (float) depth.z);
		matrices.multiply(new Quaternionf().setFromNormalized(basis));
		matrices.scale(1.05f, (float)(length / ARM_LENGTH), 1.05f);
		// the arm's cube runs from y -2 (shoulder) to 10 (hand) around its pivot; centre it on the axis
		matrices.translate((thin(skin) ? 0.5f : 1.0f) / 16f, 2f / 16f, 0.0f);
		arm.resetTransform();
		sleeve.resetTransform();
		arm.setPivot(0, 0, 0);
		sleeve.setPivot(0, 0, 0);
		arm.pitch = arm.yaw = arm.roll = 0;
		sleeve.pitch = sleeve.yaw = sleeve.roll = 0;
		int lit = Math.max(light, WorldRenderer.getLightmapCoordinates(client.world, BlockPos.ofFloored(eye)));
		arm.render(matrices, buffers.getBuffer(RenderLayer.getEntitySolid(skin.texture())), lit, OverlayTexture.DEFAULT_UV);
		if (player.isPartVisible(PlayerModelPart.RIGHT_SLEEVE)) {
			sleeve.render(matrices, buffers.getBuffer(RenderLayer.getEntityTranslucent(skin.texture())), lit, OverlayTexture.DEFAULT_UV);
		}
		matrices.pop();
	}

	private static boolean thin(SkinTextures skin) {
		return skin.model() == SkinTextures.Model.SLIM;
	}

	@Override
	public void end(SceneView scene) {
		// the models are kept: they hold no world state
	}
}
