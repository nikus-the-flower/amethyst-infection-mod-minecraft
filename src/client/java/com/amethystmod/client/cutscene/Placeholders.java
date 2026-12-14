package com.amethystmod.client.cutscene;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import org.joml.Matrix4f;

/**
 * Stand-ins drawn until the real models and effects exist: labelled glowing shapes for the actors and simple
 * geometry for the events. They use exactly the interface the real ones will ({@link CutsceneActors},
 * {@link CutsceneEffects}); registering a real renderer or effect under the same name replaces them.
 */
final class Placeholders {
	private Placeholders() {
	}

	/** The marker for any role without a renderer: a glowing column with its name, variant and clip. */
	static final CutsceneActorRenderer MARKER = new CutsceneActorRenderer() {
		@Override
		public void render(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
			VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
			box(matrices.peek().getPositionMatrix(), c, -0.4f, 0, -0.4f, 0.4f, 2.0f, 0.4f, 0.8f, 0.8f, 0.8f, 0.35f);
			label(actor, matrices, buffers, 2.4f);
		}
	};

	static void register() {
		CutsceneActors.registerDefault("heart", null, new CutsceneActorRenderer() {
			@Override
			public void update(ActorFrame actor) {
				actor.point("core", 0, 6.5, 0);
			}

			@Override
			public void render(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
				Matrix4f m = matrices.peek().getPositionMatrix();
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				// a scream shakes it ever harder
				float pulse = 1.0f + 0.12f * MathHelper.sin(actor.localTime * (actor.clip.equals("scream") ? 1.6f : 0.4f)) * (0.3f + actor.progress);
				float s = 3.0f * pulse;
				box(m, c, -s, 6.5f - s, -s, s, 6.5f + s, s, 0.75f, 0.3f, 1.0f, 0.45f);
				label(actor, matrices, buffers, 11.0f);
			}
		});
		CutsceneActors.registerDefault("giant", "humanoid", new CutsceneActorRenderer() {
			@Override
			public void update(ActorFrame actor) {
				float rise = rise(actor);
				actor.point("core", 0, 55 * rise, 0);
				actor.point("hand_l", 22, 30 * rise, 14);
				actor.point("hand_r", -22, 30 * rise, 14);
			}

			@Override
			public void render(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
				Matrix4f m = matrices.peek().getPositionMatrix();
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				float y = -20 + 20 * rise(actor);
				box(m, c, -9, y, -5, 9, y + 70, 5, 0.6f, 0.25f, 0.9f, 0.35f);          // the body, rooted in the ground
				box(m, c, -5, y + 70, -4, 5, y + 80, 4, 0.9f, 0.85f, 1.0f, 0.45f);     // the cracked mask
				box(m, c, 9, y + 20, -3, 14, y + 66, 3, 0.55f, 0.2f, 0.85f, 0.35f);   // over-long arms
				box(m, c, -14, y + 20, -3, -9, y + 66, 3, 0.55f, 0.2f, 0.85f, 0.35f);
				ring(m, c, 0, y + 86, 0, 7, 0.8f, 1.0f, 0.9f, 1.0f, 0.6f);     // the broken crown
				label(actor, matrices, buffers, y + 92);
			}
		});
		CutsceneActors.registerDefault("giant", "leviathan", new CutsceneActorRenderer() {
			@Override
			public void update(ActorFrame actor) {
				actor.point("core", 0, 60 * rise(actor), 0);
			}

			@Override
			public void render(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
				Matrix4f m = matrices.peek().getPositionMatrix();
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				float rise = rise(actor);
				// a long segmented body curving up out of the ground
				for (int i = 0; i < 9; i++) {
					float k = i / 8.0f;
					float x = MathHelper.sin(k * 3.0f + actor.localTime * 0.03f) * 14;
					float y = -25 + k * 85 * rise;
					float z = -20 + k * 20;
					float r = 8 - k * 3;
					box(m, c, x - r, y - r, z - r, x + r, y + r, z + r, 0.45f, 0.2f, 0.8f, 0.3f);
				}
				// six plates opening around a hollow core
				float open = 6 + 6 * rise;
				for (int i = 0; i < 6; i++) {
					float a = (float) (i * Math.PI / 3 + actor.localTime * 0.01f);
					float px = MathHelper.cos(a) * open;
					float py = 60 * rise + MathHelper.sin(a) * open;
					box(m, c, px - 2, py - 2, -1, px + 2, py + 2, 1, 0.9f, 0.6f, 1.0f, 0.5f);
				}
				ring(m, c, 0, 60 * rise, 0, 4, 0.6f, 1.0f, 0.4f, 0.8f, 0.8f);
				label(actor, matrices, buffers, 60 * rise + 16);
			}
		});
		CutsceneActors.registerDefault("ricardo", null, new CutsceneActorRenderer() {
			@Override
			public void update(ActorFrame actor) {
				// the hand: held out to help up, raised to shield and cast
				double reach = switch (actor.clip) {
					case "offer_hand" -> 0.35 + 0.4 * actor.progress;
					case "lift" -> 0.75 - 0.3 * actor.progress;
					default -> 0.3;
				};
				double up = switch (actor.clip) {
					case "shield", "cast", "release" -> 1.75 + 0.1 * MathHelper.sin(actor.localTime * 0.3f);
					case "offer_hand" -> 1.25 - 0.35 * actor.progress;
					default -> 1.3;
				};
				actor.point("hand", 0.3, up, reach);
			}

			@Override
			public void render(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
				Matrix4f m = matrices.peek().getPositionMatrix();
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				box(m, c, -0.3f, 0, -0.2f, 0.3f, 1.85f, 0.2f, 1.0f, 0.85f, 0.4f, 0.4f);
				label(actor, matrices, buffers, 2.3f);
			}
		});
		CutsceneActors.registerDefault("player_hand", null, new CutsceneActorRenderer() {
			@Override
			public void render(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
			}

			@Override
			public void renderFirstPerson(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
				// the player's own arm reaching out of the bottom of the screen (later: with the player's skin)
				float reach = SceneDef.Ease.IN_OUT.apply(actor.progress);
				Matrix4f m = matrices.peek().getPositionMatrix();
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				float z = -0.5f - 0.5f * reach;
				float y = -0.75f + 0.45f * reach;
				box(m, c, 0.18f, y - 0.07f, z - 0.35f, 0.32f, y + 0.07f, z + 0.35f, 0.95f, 0.75f, 0.6f, 0.5f);
			}
		});

		CutsceneEffects.registerDefault("arena_crack", new CutsceneEffect() {
			@Override
			public void render(EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers) {
				Matrix4f m = matrices.peek().getPositionMatrix();
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				int count = (int) e.param("count", 9);
				float radius = e.param("radius", 30) * SceneDef.Ease.OUT.apply(e.progress);
				Random random = Random.create(e.id.hashCode());
				for (int i = 0; i < count; i++) {
					float a = (float) (i * Math.PI * 2 / count + random.nextFloat() * 0.5f);
					float x = 0, z = 0;
					int steps = 8;
					for (int k = 0; k < steps; k++) {
						float len = radius / steps;
						a += (random.nextFloat() - 0.5f) * 0.8f;
						float nx = x + MathHelper.cos(a) * len;
						float nz = z + MathHelper.sin(a) * len;
						flat(m, c, x, z, nx, nz, 0.05f, 0.25f * (1 - k / (float) steps) + 0.05f, 0.8f, 0.3f, 1.0f, 0.9f);
						x = nx;
						z = nz;
					}
				}
			}
		});
		CutsceneEffects.registerDefault("barrier", new CutsceneEffect() {
			@Override
			public void render(EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers) {
				Matrix4f m = matrices.peek().getPositionMatrix();
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				float radius = e.param("radius", 4) * Math.min(1, e.localTime / 6.0f);
				float crack = MathHelper.clamp((e.progress - e.param("crack_from", 0.6f)) / 0.4f, 0, 1);
				float pulse = 0.5f + 0.2f * MathHelper.sin(e.localTime * 0.8f);
				// a standing disc of rings facing local +Z, white-gold with teal
				for (int r = 0; r < 4; r++) {
					float rr = radius * (0.4f + r * 0.2f);
					standingRing(m, c, rr, 0.12f, 1.0f, r % 2 == 0 ? 0.9f : 0.6f, r % 2 == 0 ? 0.5f : 1.0f, pulse * (1 - crack * 0.5f));
				}
				// cracks spreading over it as it fails
				Random random = Random.create(7);
				for (int i = 0; i < (int) (crack * 12); i++) {
					float a = random.nextFloat() * MathHelper.TAU;
					float len = radius * (0.3f + random.nextFloat() * 0.7f);
					float x1 = MathHelper.cos(a) * len;
					float y1 = MathHelper.sin(a) * len;
					standingLine(m, c, 0, radius, x1, radius + y1, 0.06f, 1.0f, 1.0f, 1.0f, 0.9f);
				}
			}
		});
		CutsceneEffects.registerDefault("barrier_hit", new CutsceneEffect() {
			@Override
			public void start(EffectFrame e) {
				Vec3d p = e.pos;
				Random random = e.scene.world().random;
				for (int i = 0; i < 16; i++) {
					e.scene.world().addParticle(ParticleTypes.END_ROD, p.x, p.y, p.z, random.nextGaussian() * 0.25, random.nextGaussian() * 0.25,
							random.nextGaussian() * 0.25);
				}
				e.scene.world().playSound(p.x, p.y, p.z, SoundEvents.ITEM_SHIELD_BLOCK, SoundCategory.MASTER, 2.0f, 0.6f, false);
				e.scene.world().playSound(p.x, p.y, p.z, SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, SoundCategory.MASTER, 2.0f, 0.5f, false);
			}
		});
		CutsceneEffects.registerDefault("magic_circle", new CutsceneEffect() {
			@Override
			public void render(EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers) {
				float grow = Math.min(1, e.localTime / 10.0f);
				float radius = e.param("radius", 1.5f) * grow * (1 + e.param("burst", 0) * e.progress * e.progress);
				Matrix4f m = matrices.peek().getPositionMatrix();
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				int rings = (int) e.param("rings", 3);
				for (int i = 0; i < rings; i++) {
					float spin = e.localTime * (i % 2 == 0 ? 2.0f : -3.0f) * (1 + i * 0.3f);
					matrices.push();
					matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(spin));
					ring(matrices.peek().getPositionMatrix(), c, 0, 0.02f * i, 0, radius * (1 - i * 0.22f), 0.05f, 1.0f, 0.85f, 0.4f, 0.9f);
					matrices.pop();
				}
				ring(m, c, 0, 0, 0, radius * 0.15f, 0.03f, 0.4f, 1.0f, 0.9f, 1.0f);
			}
		});
		CutsceneEffects.registerDefault("rift_open", new CutsceneEffect() {
			@Override
			public void render(EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers) {
				float radius = e.param("radius", 3) * SceneDef.Ease.IN_OUT.apply(e.progress);
				Matrix4f m = matrices.peek().getPositionMatrix();
				// a dark hole with a burning violet rim
				VertexConsumer dark = buffers.getBuffer(RenderLayer.getDebugQuads());
				disc(m, dark, 0.03f, radius, 0.02f, 0.0f, 0.05f, 0.95f);
				VertexConsumer c = buffers.getBuffer(RenderLayer.getLightning());
				ring(m, c, 0, 0.05f, 0, radius, 0.15f, 0.7f, 0.2f, 1.0f, 1.0f);
			}
		});
		CutsceneEffects.registerDefault("flare", new CutsceneEffect() {
			@Override
			public void start(EffectFrame e) {
				Vec3d p = e.pos;
				Random random = e.scene.world().random;
				int n = (int) e.param("count", 24);
				for (int i = 0; i < n; i++) {
					e.scene.world().addParticle(ParticleTypes.FIREWORK, p.x, p.y, p.z, random.nextGaussian() * 0.3, random.nextGaussian() * 0.3,
							random.nextGaussian() * 0.3);
				}
			}
		});
	}

	/** The giant's climb out of the ground during "emerge", standing afterwards. */
	private static float rise(ActorFrame actor) {
		return actor.clip.equals("emerge") ? SceneDef.Ease.IN_OUT.apply(actor.progress) : 1.0f;
	}

	// ---- geometry ---------------------------------------------------------------------------------

	/** The role, variant and clip above the actor, turned to the camera. */
	private static void label(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, float height) {
		MinecraftClient client = MinecraftClient.getInstance();
		TextRenderer font = client.textRenderer;
		String text = actor.role + (actor.variant.isEmpty() ? "" : ":" + actor.variant) + (actor.clip.isEmpty() ? "" : " · " + actor.clip);
		matrices.push();
		matrices.translate(0, height, 0);
		matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(actor.yaw));
		matrices.multiply(client.gameRenderer.getCamera().getRotation());
		float s = 0.025f / actor.scale * Math.max(1, (float) actor.pos.distanceTo(actor.scene.cameraPos()) / 12.0f);
		matrices.scale(s, -s, s);
		font.draw(text, -font.getWidth(text) / 2.0f, 0, 0xFFFFFFFF, false, matrices.peek().getPositionMatrix(), buffers,
				TextRenderer.TextLayerType.SEE_THROUGH, 0x60000000, 0xF000F0);
		matrices.pop();
	}

	static void box(Matrix4f m, VertexConsumer c, float x0, float y0, float z0, float x1, float y1, float z1, float r, float g, float b,
					float a) {
		quad(m, c, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, r, g, b, a);
		quad(m, c, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
		quad(m, c, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
		quad(m, c, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0, r, g, b, a);
		quad(m, c, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, r, g, b, a);
		quad(m, c, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a);
	}

	/** A flat ring lying in the XZ plane at height y. */
	static void ring(Matrix4f m, VertexConsumer c, float cx, float y, float cz, float radius, float width, float r, float g, float b,
					 float a) {
		int n = 40;
		for (int i = 0; i < n; i++) {
			float a0 = MathHelper.TAU * i / n, a1 = MathHelper.TAU * (i + 1) / n;
			float c0 = MathHelper.cos(a0), s0 = MathHelper.sin(a0), c1 = MathHelper.cos(a1), s1 = MathHelper.sin(a1);
			quad(m, c, cx + c0 * (radius + width), y, cz + s0 * (radius + width), cx + c1 * (radius + width), y, cz + s1 * (radius + width),
					cx + c1 * (radius - width), y, cz + s1 * (radius - width), cx + c0 * (radius - width), y, cz + s0 * (radius - width), r, g, b, a);
		}
	}

	/** A ring standing upright in the XY plane, centred at height {@code radius}. */
	private static void standingRing(Matrix4f m, VertexConsumer c, float radius, float width, float r, float g, float b, float a) {
		int n = 40;
		float cy = radius;
		for (int i = 0; i < n; i++) {
			float a0 = MathHelper.TAU * i / n, a1 = MathHelper.TAU * (i + 1) / n;
			float c0 = MathHelper.cos(a0), s0 = MathHelper.sin(a0), c1 = MathHelper.cos(a1), s1 = MathHelper.sin(a1);
			quad(m, c, c0 * (radius + width), cy + s0 * (radius + width), 0, c1 * (radius + width), cy + s1 * (radius + width), 0,
					c1 * (radius - width), cy + s1 * (radius - width), 0, c0 * (radius - width), cy + s0 * (radius - width), 0, r, g, b, a);
		}
	}

	private static void standingLine(Matrix4f m, VertexConsumer c, float x0, float y0, float x1, float y1, float width, float r, float g,
									 float b, float a) {
		float dx = x1 - x0, dy = y1 - y0;
		float len = MathHelper.sqrt(dx * dx + dy * dy);
		if (len < 1e-4f) {
			return;
		}
		float nx = -dy / len * width, ny = dx / len * width;
		quad(m, c, x0 + nx, y0 + ny, 0.01f, x1 + nx, y1 + ny, 0.01f, x1 - nx, y1 - ny, 0.01f, x0 - nx, y0 - ny, 0.01f, r, g, b, a);
	}

	/** A band on the ground from (x0, z0) to (x1, z1). */
	private static void flat(Matrix4f m, VertexConsumer c, float x0, float z0, float x1, float z1, float y, float width, float r, float g,
							 float b, float a) {
		float dx = x1 - x0, dz = z1 - z0;
		float len = MathHelper.sqrt(dx * dx + dz * dz);
		if (len < 1e-4f) {
			return;
		}
		float nx = -dz / len * width, nz = dx / len * width;
		quad(m, c, x0 + nx, y, z0 + nz, x1 + nx, y, z1 + nz, x1 - nx, y, z1 - nz, x0 - nx, y, z0 - nz, r, g, b, a);
	}

	private static void disc(Matrix4f m, VertexConsumer c, float y, float radius, float r, float g, float b, float a) {
		int n = 32;
		for (int i = 0; i < n; i++) {
			float a0 = MathHelper.TAU * i / n, a1 = MathHelper.TAU * (i + 1) / n;
			quad(m, c, 0, y, 0, MathHelper.cos(a0) * radius, y, MathHelper.sin(a0) * radius, MathHelper.cos(a1) * radius, y,
					MathHelper.sin(a1) * radius, 0, y, 0, r, g, b, a);
		}
	}

	/** Both faces, so it shows from any side. */
	private static void quad(Matrix4f m, VertexConsumer c, float x0, float y0, float z0, float x1, float y1, float z1, float x2, float y2,
							 float z2, float x3, float y3, float z3, float r, float g, float b, float a) {
		c.vertex(m, x0, y0, z0).color(r, g, b, a);
		c.vertex(m, x1, y1, z1).color(r, g, b, a);
		c.vertex(m, x2, y2, z2).color(r, g, b, a);
		c.vertex(m, x3, y3, z3).color(r, g, b, a);
		c.vertex(m, x3, y3, z3).color(r, g, b, a);
		c.vertex(m, x2, y2, z2).color(r, g, b, a);
		c.vertex(m, x1, y1, z1).color(r, g, b, a);
		c.vertex(m, x0, y0, z0).color(r, g, b, a);
	}
}
