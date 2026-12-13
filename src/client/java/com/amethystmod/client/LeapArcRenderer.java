package com.amethystmod.client;

import com.amethystmod.item.GnomeAxeItem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.List;

/**
 * While the Axe of the Great Gnome is held to aim a leap, a glowing golden arc runs from the player to the
 * landing spot, in dashes that flow towards it, with a ring on the ground where they will land. Drawn for
 * the leaper alone, as geometry in the world (no particles).
 */
public final class LeapArcRenderer {
	private static final float WIDTH = 0.07f;
	private static final float R = 1.0f, G = 0.8f, B = 0.35f;

	private LeapArcRenderer() {
	}

	public static void register() {
		WorldRenderEvents.AFTER_TRANSLUCENT.register(LeapArcRenderer::render);
	}

	private static void render(WorldRenderContext context) {
		MinecraftClient client = MinecraftClient.getInstance();
		ClientPlayerEntity player = client.player;
		if (player == null || client.world == null || !player.isUsingItem()
				|| !(player.getActiveItem().getItem() instanceof GnomeAxeItem)
				|| player.getItemUseTime() < GnomeAxeItem.LEAP_HOLD) {
			return;
		}
		Vec3d to = GnomeAxeItem.landing(client.world, player);
		if (to == null) {
			return;
		}
		float tickDelta = context.tickCounter().getTickDelta(true);
		Vec3d from = player.getLerpedPos(tickDelta);
		List<Vec3d> path = GnomeAxeItem.path(from, to);
		Vec3d cam = context.camera().getPos();
		MatrixStack matrices = context.matrixStack() != null ? context.matrixStack() : new MatrixStack();
		VertexConsumerProvider.Immediate buffers = client.getBufferBuilders().getEntityVertexConsumers();
		VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
		matrices.push();
		matrices.translate(-cam.x, -cam.y, -cam.z);
		Matrix4f m = matrices.peek().getPositionMatrix();

		// the arc: one segment per tick of flight, every other one lit, the dashes flowing forward
		float time = (player.age + tickDelta) * 0.25f;
		Vec3d prev = from.add(0, 0.9, 0);
		for (int i = 0; i < path.size(); i++) {
			Vec3d next = path.get(i).add(0, i == path.size() - 1 ? 0.05 : 0.9 * (1.0 - (i + 1.0) / path.size()) + 0.05, 0);
			float phase = (float) ((i - time) % 2.0 + 2.0) % 2.0f;
			if (phase < 1.2f && i > 0) {
				float fade = Math.min(1.0f, i / 3.0f);
				ribbon(m, c, prev, next, cam, 0.85f * fade);
			}
			prev = next;
		}
		// the ring where they will land, slowly breathing
		float pulse = 0.85f + 0.15f * (float) Math.sin((player.age + tickDelta) * 0.3);
		ring(m, c, to.add(0, 0.04, 0), 0.9f * pulse, 0.08f, 0.9f);
		ring(m, c, to.add(0, 0.04, 0), 0.35f, 0.06f, 0.7f);
		matrices.pop();
		buffers.draw(RenderLayer.getLightning());
	}

	/** A flat band from a to b, turned to face the camera. */
	private static void ribbon(Matrix4f m, VertexConsumer c, Vec3d a, Vec3d b, Vec3d cam, float alpha) {
		Vec3d dir = b.subtract(a);
		Vec3d toCam = cam.subtract(a.add(b).multiply(0.5));
		Vec3d side = dir.crossProduct(toCam);
		if (side.lengthSquared() < 1e-8) {
			return;
		}
		side = side.normalize().multiply(WIDTH);
		quad(m, c, a.add(side), b.add(side), b.subtract(side), a.subtract(side), alpha);
	}

	/** A flat ring on the ground. */
	private static void ring(Matrix4f m, VertexConsumer c, Vec3d center, float radius, float width, float alpha) {
		int n = 28;
		for (int i = 0; i < n; i++) {
			double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
			Vec3d o0 = center.add(Math.cos(a0) * (radius + width), 0, Math.sin(a0) * (radius + width));
			Vec3d o1 = center.add(Math.cos(a1) * (radius + width), 0, Math.sin(a1) * (radius + width));
			Vec3d i0 = center.add(Math.cos(a0) * (radius - width), 0, Math.sin(a0) * (radius - width));
			Vec3d i1 = center.add(Math.cos(a1) * (radius - width), 0, Math.sin(a1) * (radius - width));
			quad(m, c, o0, o1, i1, i0, alpha);
		}
	}

	/** Both faces, so it shows from any side. */
	private static void quad(Matrix4f m, VertexConsumer c, Vec3d a, Vec3d b, Vec3d d, Vec3d e, float alpha) {
		vertex(m, c, a, alpha);
		vertex(m, c, b, alpha);
		vertex(m, c, d, alpha);
		vertex(m, c, e, alpha);
		vertex(m, c, e, alpha);
		vertex(m, c, d, alpha);
		vertex(m, c, b, alpha);
		vertex(m, c, a, alpha);
	}

	private static void vertex(Matrix4f m, VertexConsumer c, Vec3d p, float alpha) {
		c.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(R, G, B, alpha);
	}
}
