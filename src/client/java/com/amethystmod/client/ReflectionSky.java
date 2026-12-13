package com.amethystmod.client;

import com.amethystmod.AmethystMod;
import com.amethystmod.entity.BeamEffectEntity;
import com.amethystmod.world.Reflection;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The sky of Amitariel's reflection. Where the moon hangs (low in the east: the dimension's fixed time puts it
 * there) a huge cracked mirror floats in its place, faintly showing the hall turned upside down. Two rings of
 * shards turn slowly around it, thin violet nebulae stretch across the sky, and small shards drift upward.
 * <p>
 * All of it is drawn as geometry in the world by a client-only {@link BeamEffectEntity#SKY} that stays on the
 * camera. Behind it all is an opaque dome painted with stars and nebulae ({@code tools/gen_sky.py}). Being
 * solid and glowing, the dome hides whatever sky, clouds and moon a shader pack would paint, so the sky looks
 * the same with any pack or none. It sits a little inside the fog, scaled so it always looks the same size,
 * and never casts shadows (it is skipped in the shadow pass), so the moon still lights the arena.
 */
public final class ReflectionSky {
	/** Sizes below are for a sky 100 blocks away; everything scales with the real distance. */
	private static final float MIRROR = 17;
	private static final int EDGE = 16;
	private static final int DRIFTERS = 40;

	private static final int CRACK = 0xFFFFF4EE;
	private static final int CRACK_GLOW = 0x70C070FF;
	private static final int RIM = 0xFFFFE8FF;
	private static final int RIM_GLOW = 0x66B070FF;
	private static final int HALL = 0x60C8A8FF;
	private static final int SHARD = 0x90C8A0FF;
	private static final Identifier DOME = Identifier.of(AmethystMod.MOD_ID, "textures/environment/reflection_sky.png");
	private static final RenderLayer DOME_LAYER = RenderLayer.getBeaconBeam(DOME, false);
	private static final int DOME_LAT = 24;
	private static final int DOME_LON = 48;
	/**
	 * The dome is flattened under this height and over {@link #DOME_FLOOR}: shader packs draw their clouds
	 * (Complementary's at y 192 ± 4) and fog wherever nothing nearer stands in front, so the dome has to stay
	 * below the clouds and close enough to the camera.
	 */
	private static final float DOME_CEILING = 176;
	private static final float DOME_FLOOR = 40;
	/** This frame's dome: radius, and how far it reaches up and down from the camera. */
	private static float reach;
	private static float above;
	private static float below;

	/** The mirror's broken outline (unit radius). */
	private static final float[][] OUTLINE = new float[EDGE][];
	/** Cracks on the mirror: x1, y1, x2, y2 (unit radius). */
	private static final List<float[]> CRACKS = new ArrayList<>();
	/** Lines of the hall seen in it, upside down: x1, y1, x2, y2. */
	private static final float[][] HALL_LINES;
	private static final float[][] DRIFT = new float[DRIFTERS][];

	private static BeamEffectEntity sky;

	static {
		Random random = new Random(0x5EF1EC7L);
		for (int i = 0; i < EDGE; i++) {
			float a = (float) (Math.PI * 2 * i / EDGE) + (random.nextFloat() - 0.5f) * 0.12f;
			float r = 0.9f + random.nextFloat() * 0.14f;
			OUTLINE[i] = new float[]{MathHelper.cos(a) * r, MathHelper.sin(a) * r};
		}
		// cracks from where it was struck, joined by rings
		float ix = 0.2f;
		float iy = -0.24f;
		int rays = 10;
		float[][][] knots = new float[rays][2][];
		for (int k = 0; k < rays; k++) {
			float a = (float) (Math.PI * 2 * k / rays) + (random.nextFloat() - 0.5f) * 0.45f;
			float x = ix;
			float y = iy;
			for (int s = 0; s < 9; s++) {
				a += (random.nextFloat() - 0.5f) * 0.5f;
				float len = 0.08f + random.nextFloat() * 0.07f;
				float nx = x + MathHelper.cos(a) * len;
				float ny = y + MathHelper.sin(a) * len;
				if (nx * nx + ny * ny > 0.86f * 0.86f) {
					break;
				}
				CRACKS.add(new float[]{x, y, nx, ny});
				if (s == 1 || s == 3) {
					knots[k][s == 1 ? 0 : 1] = new float[]{nx, ny};
				}
				if (s > 0 && random.nextFloat() < 0.3f) {
					float b = a + (random.nextBoolean() ? 0.8f : -0.8f);
					float bx = nx;
					float by = ny;
					for (int q = 0; q < 2; q++) {
						b += (random.nextFloat() - 0.5f) * 0.5f;
						float cx = bx + MathHelper.cos(b) * 0.06f;
						float cy = by + MathHelper.sin(b) * 0.06f;
						if (cx * cx + cy * cy > 0.86f * 0.86f) {
							break;
						}
						CRACKS.add(new float[]{bx, by, cx, cy});
						bx = cx;
						by = cy;
					}
				}
				x = nx;
				y = ny;
			}
		}
		for (int ring = 0; ring < 2; ring++) {
			for (int k = 0; k < rays; k++) {
				float[] a = knots[k][ring];
				float[] b = knots[(k + 1) % rays][ring];
				if (a != null && b != null && random.nextFloat() < 0.8f) {
					CRACKS.add(new float[]{a[0], a[1], b[0], b[1]});
				}
			}
		}
		// the hall, upside down: its floor along the top, the dais hanging from it, pillars and his spear
		List<float[]> hall = new ArrayList<>();
		hall.add(new float[]{-0.62f, 0.38f, 0.62f, 0.38f});
		for (float x : new float[]{-0.5f, -0.32f, -0.15f, 0.15f, 0.32f, 0.5f}) {
			float drop = 0.62f - Math.abs(x) * 0.5f;
			hall.add(new float[]{x, 0.38f, x, 0.38f - drop});
		}
		hall.add(new float[]{-0.18f, 0.38f, -0.12f, 0.28f});
		hall.add(new float[]{0.18f, 0.38f, 0.12f, 0.28f});
		hall.add(new float[]{-0.12f, 0.28f, 0.12f, 0.28f});
		hall.add(new float[]{0.0f, 0.28f, 0.0f, -0.1f});
		hall.add(new float[]{0.0f, -0.1f, -0.03f, -0.04f});
		hall.add(new float[]{0.0f, -0.1f, 0.03f, -0.04f});
		HALL_LINES = hall.toArray(new float[0][]);
		for (int i = 0; i < DRIFTERS; i++) {
			DRIFT[i] = new float[]{random.nextFloat() * 6.283f, random.nextFloat(), 0.4f + random.nextFloat() * 0.6f,
					random.nextFloat() * 6.283f, random.nextFloat() * 6.283f};
		}
	}

	private ReflectionSky() {
	}

	public static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(ReflectionSky::tick);
	}

	/** Keeps one sky on the camera while in the reflection. */
	private static void tick(MinecraftClient client) {
		ClientWorld world = client.world;
		if (world == null || client.player == null || world.getRegistryKey() != Reflection.WORLD) {
			sky = null;
			return;
		}
		if (sky == null || sky.isRemoved() || sky.getWorld() != world) {
			sky = BeamEffectEntity.local(world, client.player.getPos(), BeamEffectEntity.SKY, BeamEffectEntity.FOREVER);
			ClientFx.add(world, sky);
		}
		if (sky != null) {
			sky.setPosition(client.player.getPos());
		}
	}

	// ---- in the world (any renderer) -------------------------------------------------------------

	static void render(MatrixStack matrices, VertexConsumerProvider buffers, VertexConsumer solid, VertexConsumer soft,
					   BeamEffectEntity entity, float tickDelta) {
		MinecraftClient client = MinecraftClient.getInstance();
		ClientWorld world = client.world;
		if (world == null) {
			return;
		}
		// centred on the camera, whatever the entity's own smoothing
		Vec3d cam = client.gameRenderer.getCamera().getPos();
		matrices.push();
		matrices.translate(cam.x - MathHelper.lerp(tickDelta, entity.prevX, entity.getX()),
				cam.y - MathHelper.lerp(tickDelta, entity.prevY, entity.getY()),
				cam.z - MathHelper.lerp(tickDelta, entity.prevZ, entity.getZ()));
		MatrixStack.Entry e = matrices.peek();
		float view = client.gameRenderer.getViewDistance();
		reach = MathHelper.clamp(view * 0.72f, 70, 110);
		above = Math.max(24, DOME_CEILING - (float) cam.y);
		below = Math.max(24, (float) cam.y - DOME_FLOOR);
		float time = world.getTime() + tickDelta;

		// the moon's direction, as the sky is turned
		float angle = world.getSkyAngle(tickDelta) * (float) Math.PI * 2;
		Vector3f m = new Vector3f(MathHelper.sin(angle), -MathHelper.cos(angle), 0).normalize();
		Vector3f r = new Vector3f(0, 1, 0).cross(m);
		if (r.lengthSquared() < 1.0e-4f) {
			r.set(0, 0, 1);
		}
		r.normalize();
		Vector3f u = new Vector3f(m).cross(r).normalize();
		// the mirror and its rings well in front of the dome, wherever it is flattened; k keeps their size on screen
		float tilt = (float) Math.asin(MathHelper.clamp(m.y, -1, 1));
		float d = 0.7f * Math.min(reach(MathHelper.sin(tilt + 0.45f)), reach(MathHelper.sin(tilt - 0.45f)));
		float k = d / 80;
		Basis mirror = new Basis(new Vector3f(m).mul(d), r, u, m, k);

		dome(e, buffers.getBuffer(DOME_LAYER), time);
		halo(e, soft, mirror);
		mirrorFace(e, solid, soft, mirror, time);
		shardRing(e, soft, mirror, MIRROR * 1.4f, 24, 0.62f, 0.45f, time * 0.0025f, 11);
		shardRing(e, soft, mirror, MIRROR * 1.8f, 18, 0.85f, -0.6f, -time * 0.0018f, 29);
		drifters(e, soft, reach * 0.01f, time);
		matrices.pop();
	}

	/** A frame on the sky: centre, right, up and the way away from the camera; sizes times k. */
	private record Basis(Vector3f c, Vector3f r, Vector3f u, Vector3f n, float k) {
		Vector3f at(float x, float y, float z) {
			return new Vector3f(c).add(new Vector3f(r).mul(x * k)).add(new Vector3f(u).mul(y * k)).add(new Vector3f(n).mul(z * k));
		}
	}

	/** The painted sky all around, turning very slowly: x of the texture is the azimuth, y the elevation. */
	private static void dome(MatrixStack.Entry e, VertexConsumer c, float time) {
		float spin = time * 0.00004f;
		for (int i = 0; i < DOME_LAT; i++) {
			float e0 = (float) Math.PI * (0.5f - i / (float) DOME_LAT);
			float e1 = (float) Math.PI * (0.5f - (i + 1) / (float) DOME_LAT);
			float v0 = i / (float) DOME_LAT;
			float v1 = (i + 1) / (float) DOME_LAT;
			for (int j = 0; j < DOME_LON; j++) {
				float a0 = (float) Math.PI * 2 * j / DOME_LON + spin;
				float a1 = (float) Math.PI * 2 * (j + 1) / DOME_LON + spin;
				float u0 = j / (float) DOME_LON;
				float u1 = (j + 1) / (float) DOME_LON;
				Matrix4f m = e.getPositionMatrix();
				// both windings: the layer culls back faces
				Vector3f p00 = dir(a0, e0);
				Vector3f p10 = dir(a1, e0);
				Vector3f p11 = dir(a1, e1);
				Vector3f p01 = dir(a0, e1);
				vertex(e, m, c, p00, 0xFFFFFFFF, u0, v0);
				vertex(e, m, c, p01, 0xFFFFFFFF, u0, v1);
				vertex(e, m, c, p11, 0xFFFFFFFF, u1, v1);
				vertex(e, m, c, p10, 0xFFFFFFFF, u1, v0);
				vertex(e, m, c, p00, 0xFFFFFFFF, u0, v0);
				vertex(e, m, c, p10, 0xFFFFFFFF, u1, v0);
				vertex(e, m, c, p11, 0xFFFFFFFF, u1, v1);
				vertex(e, m, c, p01, 0xFFFFFFFF, u0, v1);
			}
		}
	}

	/** A point on the dome. */
	private static Vector3f dir(float azimuth, float elevation) {
		float sin = MathHelper.sin(elevation);
		float d = reach(sin);
		float c = MathHelper.cos(elevation) * d;
		return new Vector3f(MathHelper.cos(azimuth) * c, sin * d, MathHelper.sin(azimuth) * c);
	}

	/** How far the dome is in a direction of this elevation (its sine): a sphere cut flat at top and bottom. */
	private static float reach(float sin) {
		if (sin > 1.0e-3f) {
			return Math.min(reach, above / sin);
		}
		if (sin < -1.0e-3f) {
			return Math.min(reach, below / -sin);
		}
		return reach;
	}

	private static void mirrorFace(MatrixStack.Entry e, VertexConsumer solid, VertexConsumer c, Basis b, float time) {
		Vector3f centre = b.at(0, 0, 0.6f);
		// the dark glass (solid, so nothing behind shows through), a little lighter in the middle
		for (int i = 0; i < EDGE; i++) {
			float[] p = OUTLINE[i];
			float[] q = OUTLINE[(i + 1) % EDGE];
			tri(e, solid, centre, b.at(p[0] * MIRROR, p[1] * MIRROR, 0.6f), b.at(q[0] * MIRROR, q[1] * MIRROR, 0.6f),
					0xFF241438, 0xFF0C0718, 0xFF0C0718);
		}
		float pulse = 0.8f + 0.2f * MathHelper.sin(time * 0.03f);
		// the hall in it, faint
		for (float[] l : HALL_LINES) {
			line(e, c, b.at(l[0] * MIRROR, l[1] * MIRROR, 0.4f), b.at(l[2] * MIRROR, l[3] * MIRROR, 0.4f), 0.12f * b.k(),
					alpha(HALL, 0.7f * pulse));
			line(e, c, b.at(l[0] * MIRROR, l[1] * MIRROR, 0.45f), b.at(l[2] * MIRROR, l[3] * MIRROR, 0.45f), 0.5f * b.k(),
					alpha(HALL, 0.18f * pulse));
		}
		// light through the piece that fell out where it was struck
		tri(e, c, b.at(0.2f * MIRROR, -0.24f * MIRROR, 0.3f), b.at(0.31f * MIRROR, -0.2f * MIRROR, 0.3f),
				b.at(0.24f * MIRROR, -0.36f * MIRROR, 0.3f), 0xE0FFF4FF, 0xC0E0C0FF, 0xC0E0C0FF);
		// the cracks, flickering
		float flicker = 0.75f + 0.25f * MathHelper.sin(time * 0.11f) * MathHelper.sin(time * 0.037f);
		for (float[] s : CRACKS) {
			Vector3f a = b.at(s[0] * MIRROR, s[1] * MIRROR, -0.1f);
			Vector3f z = b.at(s[2] * MIRROR, s[3] * MIRROR, -0.1f);
			line(e, c, a, z, 0.1f * b.k(), alpha(CRACK, flicker));
			line(e, c, a, z, 0.45f * b.k(), alpha(CRACK_GLOW, flicker));
		}
		// the bright broken rim
		for (int i = 0; i < EDGE; i++) {
			float[] p = OUTLINE[i];
			float[] q = OUTLINE[(i + 1) % EDGE];
			Vector3f a = b.at(p[0] * MIRROR, p[1] * MIRROR, -0.15f);
			Vector3f z = b.at(q[0] * MIRROR, q[1] * MIRROR, -0.15f);
			line(e, c, a, z, 0.16f * b.k(), RIM);
			line(e, c, a, z, 0.9f * b.k(), RIM_GLOW);
		}
	}

	/** A soft glow around the mirror, fading out. */
	private static void halo(MatrixStack.Entry e, VertexConsumer c, Basis b) {
		int n = 32;
		for (int i = 0; i < n; i++) {
			float a0 = (float) (Math.PI * 2 * i / n);
			float a1 = (float) (Math.PI * 2 * (i + 1) / n);
			float r0 = MIRROR * 0.95f;
			float r1 = MIRROR * 2.6f;
			quad(e, c, b.at(MathHelper.cos(a0) * r0, MathHelper.sin(a0) * r0, 1.5f), b.at(MathHelper.cos(a1) * r0, MathHelper.sin(a1) * r0, 1.5f),
					b.at(MathHelper.cos(a1) * r1, MathHelper.sin(a1) * r1, 1.5f), b.at(MathHelper.cos(a0) * r1, MathHelper.sin(a0) * r1, 1.5f),
					0x509058E0, 0x509058E0, 0x009058E0, 0x009058E0, 0, 1);
		}
	}

	/**
	 * A ring of tumbling shards around the mirror, tilted back by {@code tilt} and turned by {@code roll}, so
	 * it shows as a slanted ellipse; the near half passes in front of the mirror.
	 */
	private static void shardRing(MatrixStack.Entry e, VertexConsumer c, Basis b, float radius, int count, float tilt, float roll,
								  float turn, long seed) {
		Random random = new Random(seed);
		float ct = MathHelper.cos(tilt);
		float st = MathHelper.sin(tilt);
		float cr = MathHelper.cos(roll);
		float sr0 = MathHelper.sin(roll);
		for (int i = 0; i < count; i++) {
			float a = (float) (Math.PI * 2 * i / count) + turn + (random.nextFloat() - 0.5f) * 0.2f;
			float rr = radius * (0.93f + random.nextFloat() * 0.14f);
			float fx = MathHelper.cos(a) * rr;
			float fy = MathHelper.sin(a) * rr * ct;
			float x = fx * cr - fy * sr0;
			float y = fx * sr0 + fy * cr;
			// squashed in depth, so the far half stays in front of the dome
			float z = -MathHelper.sin(a) * rr * st * 0.5f;
			float size = 0.9f + random.nextFloat() * 1.1f;
			float spin = random.nextFloat() * 6.28f + turn * (3 + random.nextFloat() * 4);
			Vector3f[] p = new Vector3f[3];
			for (int v = 0; v < 3; v++) {
				float sa = spin + v * 2.1f + random.nextFloat() * 0.5f;
				float sr = size * (v == 0 ? 1.5f : 0.8f);
				p[v] = b.at(x + MathHelper.cos(sa) * sr, y + MathHelper.sin(sa) * sr, z + MathHelper.sin(sa * 1.7f) * sr * 0.5f);
			}
			tri(e, c, p[0], p[1], p[2], SHARD, SHARD, SHARD);
			for (int v = 0; v < 3; v++) {
				line(e, c, p[v], p[(v + 1) % 3], 0.07f * b.k(), 0xEEFFF4FF);
			}
		}
	}

	/** Small shards drifting up the sky and fading at both ends of their climb. */
	private static void drifters(MatrixStack.Entry e, VertexConsumer c, float k, float time) {
		for (float[] s : DRIFT) {
			float climb = (s[1] + time * 0.00012f * (0.6f + s[2])) % 1.0f;
			float elevation = -0.15f + climb * 1.45f;
			float fade = MathHelper.sin(climb * (float) Math.PI);
			float twinkle = 0.55f + 0.45f * MathHelper.sin(time * 0.05f + s[3]);
			Vector3f dir = new Vector3f(MathHelper.cos(s[0]) * MathHelper.cos(elevation), MathHelper.sin(elevation),
					MathHelper.sin(s[0]) * MathHelper.cos(elevation));
			Vector3f right = new Vector3f(0, 1, 0).cross(dir);
			if (right.lengthSquared() < 1.0e-4f) {
				continue;
			}
			right.normalize();
			Vector3f up = new Vector3f(dir).cross(right).normalize();
			float size = s[2] * k * 0.9f;
			float spin = s[4] + time * 0.01f;
			float d = reach(dir.y) * 0.85f;
			size *= d / (reach * 0.85f);
			Vector3f centre = new Vector3f(dir).mul(d);
			Vector3f a = new Vector3f(centre).add(new Vector3f(right).mul(MathHelper.cos(spin) * size)).add(new Vector3f(up).mul(MathHelper.sin(spin) * size * 1.6f));
			Vector3f b = new Vector3f(centre).add(new Vector3f(right).mul(-MathHelper.sin(spin) * size * 0.6f)).add(new Vector3f(up).mul(MathHelper.cos(spin) * size * 0.6f));
			Vector3f z = new Vector3f(centre).mul(2).sub(a);
			Vector3f w = new Vector3f(centre).mul(2).sub(b);
			int color = alpha(0xDDE8D0FF, fade * twinkle);
			quad(e, c, a, b, z, w, color, color, color, color, 0, 1);
		}
	}

	// ---- drawing helpers (per-vertex colours, both windings, full bright) ---------------------------

	private static int alpha(int color, float factor) {
		int a = Math.round(((color >>> 24) & 0xFF) * MathHelper.clamp(factor, 0, 1));
		return (a << 24) | (color & 0x00FFFFFF);
	}

	/** A straight glowing line from a to b: two crossed ribbons. */
	private static void line(MatrixStack.Entry e, VertexConsumer c, Vector3f a, Vector3f b, float w, int color) {
		Vector3f along = new Vector3f(b).sub(a);
		Vector3f s1 = new Vector3f(along).cross(a).normalize().mul(w);
		Vector3f s2 = new Vector3f(along).cross(s1).normalize().mul(w);
		quad(e, c, new Vector3f(a).sub(s1), new Vector3f(b).sub(s1), new Vector3f(b).add(s1), new Vector3f(a).add(s1),
				color, color, color, color, 0, 1);
		quad(e, c, new Vector3f(a).sub(s2), new Vector3f(b).sub(s2), new Vector3f(b).add(s2), new Vector3f(a).add(s2),
				color, color, color, color, 0, 1);
	}

	private static void tri(MatrixStack.Entry e, VertexConsumer c, Vector3f a, Vector3f b, Vector3f z, int ca, int cb, int cz) {
		quad(e, c, a, b, z, z, ca, cb, cz, cz, 0, 1);
	}

	private static void quad(MatrixStack.Entry e, VertexConsumer c, Vector3f a, Vector3f b, Vector3f z, Vector3f w,
							 int ca, int cb, int cz, int cw, float v0, float v1) {
		Matrix4f m = e.getPositionMatrix();
		vertex(e, m, c, a, ca, 0, v0);
		vertex(e, m, c, b, cb, 0, v1);
		vertex(e, m, c, z, cz, 1, v1);
		vertex(e, m, c, w, cw, 1, v0);
		vertex(e, m, c, w, cw, 1, v0);
		vertex(e, m, c, z, cz, 1, v1);
		vertex(e, m, c, b, cb, 0, v1);
		vertex(e, m, c, a, ca, 0, v0);
	}

	private static void vertex(MatrixStack.Entry e, Matrix4f m, VertexConsumer c, Vector3f p, int color, float u, float v) {
		c.vertex(m, p.x, p.y, p.z).color(color).texture(u, v).overlay(OverlayTexture.DEFAULT_UV)
				.light(LightmapTextureManager.MAX_LIGHT_COORDINATE).normal(e, 0.0f, 1.0f, 0.0f);
	}
}
