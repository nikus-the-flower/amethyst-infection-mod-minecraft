package com.amethystmod.client.ending;

import com.amethystmod.client.ShaderCompat;
import com.amethystmod.client.cutscene.CutscenePlayer;
import com.amethystmod.client.cutscene.SceneView;
import com.amethystmod.cutscene.CutsceneDirector;
import com.amethystmod.ending.EndingPackets;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Pieces of the temple flying off as the ending breaks it: client-only, drawn as small spinning blocks that
 * fall, bounce once or twice and fade. At most {@value #MAX} at a time; all gone on leaving the world.
 */
final class EndingDebris {
	private static final int MAX = 240;
	private static final List<Piece> PIECES = new ArrayList<>();
	private static final Random RANDOM = Random.create();
	private static ClientWorld world;

	private static final class Piece {
		final BlockState state;
		double x, y, z, px, py, pz, vx, vy, vz;
		float angle, prevAngle, spin, scale;
		float ax, ay, az;
		int life;
		int bounces;

		Piece(BlockState state, double x, double y, double z) {
			this.state = state;
			this.x = px = x;
			this.y = py = y;
			this.z = pz = z;
		}
	}

	private EndingDebris() {
	}

	static void add(EndingPackets.Debris packet) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.world == null) {
			return;
		}
		// the ending's own scene draws the breaking temple (FinaleRuin): no second set of pieces over it
		SceneView scene = CutscenePlayer.current();
		if (scene != null && scene.scene().equals(CutsceneDirector.ENDING_DEMO)) {
			return;
		}
		if (world != client.world) {
			clear();
			world = client.world;
		}
		int n = Math.min(packet.positions().size(), packet.states().size());
		for (int i = 0; i < n; i++) {
			if (PIECES.size() >= MAX) {
				PIECES.remove(0);
			}
			BlockPos pos = BlockPos.fromLong(packet.positions().get(i));
			BlockState state = Block.getStateFromRawId(packet.states().get(i));
			Piece p = new Piece(state, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
			// thrown away from the arena's centre, a little up
			double out = Math.sqrt(p.x * p.x + p.z * p.z);
			double ox = out > 0.1 ? p.x / out : 0, oz = out > 0.1 ? p.z / out : 0;
			double speed = 0.08 + RANDOM.nextDouble() * 0.25;
			p.vx = ox * speed + (RANDOM.nextDouble() - 0.5) * 0.2;
			p.vz = oz * speed + (RANDOM.nextDouble() - 0.5) * 0.2;
			p.vy = 0.05 + RANDOM.nextDouble() * 0.3;
			p.spin = (RANDOM.nextFloat() - 0.5f) * 30;
			p.ax = RANDOM.nextFloat() - 0.5f;
			p.ay = RANDOM.nextFloat() - 0.5f;
			p.az = RANDOM.nextFloat() - 0.5f;
			p.scale = 0.35f + RANDOM.nextFloat() * 0.45f;
			p.life = 60 + RANDOM.nextInt(50);
			PIECES.add(p);
		}
	}

	static void tick(MinecraftClient client) {
		if (PIECES.isEmpty() || client.isPaused()) {
			return;
		}
		if (client.world == null || client.world != world) {
			clear();
			return;
		}
		BlockPos.Mutable at = new BlockPos.Mutable();
		for (Iterator<Piece> it = PIECES.iterator(); it.hasNext(); ) {
			Piece p = it.next();
			p.px = p.x;
			p.py = p.y;
			p.pz = p.z;
			p.prevAngle = p.angle;
			if (--p.life <= 0) {
				it.remove();
				continue;
			}
			p.vy -= 0.045;
			p.vx *= 0.985;
			p.vz *= 0.985;
			double ny = p.y + p.vy;
			at.set(p.x + p.vx, ny - p.scale * 0.5, p.z + p.vz);
			if (!world.getBlockState(at).getCollisionShape(world, at).isEmpty() && p.vy < 0) {
				// a bounce, then it lies there
				p.bounces++;
				p.vy = p.bounces > 2 ? 0 : -p.vy * 0.3;
				p.vx *= 0.5;
				p.vz *= 0.5;
				p.spin *= 0.4f;
				p.life = Math.min(p.life, 30);
			} else {
				p.y = ny;
			}
			p.x += p.vx;
			p.z += p.vz;
			p.angle += p.spin;
		}
	}

	static void render(WorldRenderContext context) {
		if (PIECES.isEmpty() || ShaderCompat.shadowPass()) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.world == null || client.world != world) {
			return;
		}
		float delta = context.tickCounter().getTickDelta(false);
		Vec3d cam = context.camera().getPos();
		MatrixStack matrices = context.matrixStack() != null ? context.matrixStack() : new MatrixStack();
		VertexConsumerProvider.Immediate buffers = client.getBufferBuilders().getEntityVertexConsumers();
		BlockPos.Mutable at = new BlockPos.Mutable();
		for (Piece p : PIECES) {
			double x = MathHelper.lerp(delta, p.px, p.x), y = MathHelper.lerp(delta, p.py, p.y), z = MathHelper.lerp(delta, p.pz, p.z);
			float fade = Math.min(1, p.life / 10.0f);
			float s = p.scale * fade;
			if (s < 0.02f) {
				continue;
			}
			matrices.push();
			matrices.translate(x - cam.x, y - cam.y, z - cam.z);
			matrices.multiply(RotationAxis.of(new org.joml.Vector3f(p.ax, p.ay, p.az).normalize()).rotationDegrees(MathHelper.lerp(delta, p.prevAngle, p.angle)));
			matrices.scale(s, s, s);
			matrices.translate(-0.5, -0.5, -0.5);
			int light = WorldRenderer.getLightmapCoordinates(world, at.set(x, y, z));
			client.getBlockRenderManager().renderBlockAsEntity(p.state, matrices, buffers, light, OverlayTexture.DEFAULT_UV);
			matrices.pop();
		}
		buffers.draw();
	}

	static void clear() {
		PIECES.clear();
		world = null;
	}
}
