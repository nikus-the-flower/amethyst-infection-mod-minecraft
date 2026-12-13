package com.amethystmod.client;

import com.amethystmod.entity.BeamEffectEntity;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;

/**
 * Space cracking like a dome of glass ({@link BeamEffectEntity#MIRROR}). The dome stands on the floor
 * around the effect's position. Cracks of light run out from the middle along the floor and climb the
 * dome, joined by rings like a struck pane, while the glass slowly shows. When it shatters, the dome
 * breaks into shards from the floor up. They tumble outward and fall, and each leaves a hole of white
 * light where it was: the light of the other side, pouring in.
 * <p>
 * The pattern comes from the effect's seed, so every player sees the same cracks. It is built in a unit
 * dome once per effect and scaled to the radius when drawn. A dome that cracked first caves in: its shards rain
 * down into the room in front of the light. One that breaks at once (arriving on the other side) bursts outward.
 */
final class MirrorCrack {
	/** How high the dome's centre is above the floor, in radii. */
	private static final float LIFT = 0.3f;
	/** Where the dome meets the floor (elevation from its centre). */
	private static final float PHI0 = (float) Math.asin(-LIFT);
	private static final float TOP = (float) Math.PI / 2;
	/** Radius of the ring where the dome meets the floor. */
	private static final float FLOOR_R = MathHelper.cos(PHI0);
	private static final int CRACKS = 13;
	private static final int BANDS = 6;
	private static final int LON = 18;
	private static final float GRAVITY = 0.03f;

	private static final int CORE = 0xFFFFF4FF;
	private static final int GLOW = 0x99C070FF;
	private static final int GLASS = 0x44D8B0FF;
	private static final int SHEEN = 0xFFB080FF;
	private static final int LIGHT = 0xFFFFF0FF;

	/** One straight piece of a crack (unit dome), born between t0 and t1 (0..1 of the crack time). */
	private record Seg(float ax, float ay, float az, float bx, float by, float bz, float t0, float t1, float width) {
	}

	/**
	 * A triangle of the dome: corners around its centroid (unit dome), the outward direction (unit) and
	 * speed it flies at, a spin, and when it breaks off.
	 */
	private record Shard(float cx, float cy, float cz, float[] corners, float nx, float ny, float nz, float speed, float lift,
						 float kx, float ky, float kz, float spin, float delay) {
	}

	private record Pattern(List<Seg> cracks, List<Shard> shards) {
	}

	/** A point of a crack while it is being built: where it is and how far along the crack it is. */
	private record Knot(float[] p, float d) {
	}

	private static final Map<BeamEffectEntity, Pattern> PATTERNS = new WeakHashMap<>();

	private MirrorCrack() {
	}

	static void render(MatrixStack.Entry e, VertexConsumer solid, VertexConsumer soft, BeamEffectEntity entity, float tickDelta) {
		Pattern pattern = PATTERNS.computeIfAbsent(entity, k -> build(Float.floatToIntBits(k.getSpeed())));
		float r = entity.getLength();
		int delay = entity.getDelay();
		float t = entity.age + tickDelta;
		// ticks since it shattered
		float s = t - delay;
		float p = delay > 0 ? MathHelper.clamp(t / delay, 0, 1) : 1;
		// the cracks start slowly and race at the end
		float reach = (float) Math.pow(p, 1.4);
		float flicker = 0.8f + 0.2f * MathHelper.sin(t * 1.7f);

		float crackFade = s < 0 ? 1 : 1 - MathHelper.clamp(s / 6, 0, 1);
		if (delay > 0 && crackFade > 0) {
			for (Seg seg : pattern.cracks()) {
				if (seg.t0() >= reach) {
					continue;
				}
				// the newest piece of each crack is still growing
				float part = MathHelper.clamp((reach - seg.t0()) / Math.max(0.001f, seg.t1() - seg.t0()), 0, 1);
				float bx = seg.ax() + (seg.bx() - seg.ax()) * part;
				float by = seg.ay() + (seg.by() - seg.ay()) * part;
				float bz = seg.az() + (seg.bz() - seg.az()) * part;
				float w = seg.width() * (0.6f + 0.4f * p) * crackFade;
				BeamEffectRenderer.segment(e, solid, seg.ax() * r, seg.ay() * r, seg.az() * r, bx * r, by * r, bz * r, w, CORE);
				BeamEffectRenderer.segment(e, soft, seg.ax() * r, seg.ay() * r, seg.az() * r, bx * r, by * r, bz * r, w * 3.5f,
						alpha(GLOW, flicker * crackFade));
			}
		}

		// the glass shows as it strains
		float sheen = delay > 0 ? 0.16f * p * p * flicker : 0;
		// the light behind it: full while the world swaps, then gone
		float holes = delay > 0 ? 1 - MathHelper.clamp((s - 50) / 12, 0, 1) : 0.35f * (1 - MathHelper.clamp((s - 4) / 10, 0, 1));
		// the dome at rest first (glass still whole, or holes of light where it broke), the shards over it
		for (Shard shard : pattern.shards()) {
			float u = s - shard.delay();
			float[] c = shard.corners();
			float cx = shard.cx() * r;
			float cy = shard.cy() * r;
			float cz = shard.cz() * r;
			int color;
			if (u < 0) {
				color = alpha(SHEEN, sheen);
			} else {
				color = alpha(LIGHT, 0.95f * MathHelper.clamp(u / 10, 0, 1) * holes);
			}
			if ((color >>> 24) > 2) {
				tri(e, soft, cx + c[0] * r, cy + c[1] * r, cz + c[2] * r, cx + c[3] * r, cy + c[4] * r, cz + c[5] * r,
						cx + c[6] * r, cy + c[7] * r, cz + c[8] * r, color);
			}
		}
		// caving in after cracking; bursting out when it breaks at once
		float way = delay > 0 ? -0.45f : 1.0f;
		float[] q = new float[9];
		for (Shard shard : pattern.shards()) {
			float u = s - shard.delay();
			float f = 1 - MathHelper.clamp(u / 45, 0, 1);
			if (u < 0 || f <= 0.01f) {
				continue;
			}
			float[] c = shard.corners();
			float speed = shard.speed() * way;
			float ox = shard.cx() * r + shard.nx() * speed * u;
			float oy = shard.cy() * r + (shard.ny() * speed + shard.lift() * (delay > 0 ? 0.2f : 1)) * u - 0.5f * GRAVITY * u * u;
			float oz = shard.cz() * r + shard.nz() * speed * u;
			float angle = shard.spin() * u;
			float cos = MathHelper.cos(angle);
			float sin = MathHelper.sin(angle);
			for (int i = 0; i < 3; i++) {
				rotate(c[i * 3] * r, c[i * 3 + 1] * r, c[i * 3 + 2] * r, shard.kx(), shard.ky(), shard.kz(), cos, sin, q, i * 3);
				q[i * 3] += ox;
				q[i * 3 + 1] += oy;
				q[i * 3 + 2] += oz;
			}
			tri(e, soft, q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7], q[8], alpha(GLASS, f));
			for (int i = 0; i < 3; i++) {
				int a = i * 3;
				int b = (i + 1) % 3 * 3;
				BeamEffectRenderer.segment(e, soft, q[a], q[a + 1], q[a + 2], q[b], q[b + 1], q[b + 2], 0.03f, alpha(CORE, f));
				BeamEffectRenderer.segment(e, soft, q[a], q[a + 1], q[a + 2], q[b], q[b + 1], q[b + 2], 0.09f, alpha(GLOW, f));
			}
		}
	}

	private static void tri(MatrixStack.Entry e, VertexConsumer c, float ax, float ay, float az, float bx, float by, float bz,
							float cx, float cy, float cz, int color) {
		BeamEffectRenderer.quad(e, c, ax, ay, az, bx, by, bz, cx, cy, cz, cx, cy, cz, color, 0, 1);
	}

	/** Turns (x, y, z) about the unit axis k (Rodrigues) and writes it to out[at..at+2]. */
	private static void rotate(float x, float y, float z, float kx, float ky, float kz, float cos, float sin, float[] out, int at) {
		float dot = kx * x + ky * y + kz * z;
		out[at] = x * cos + (ky * z - kz * y) * sin + kx * dot * (1 - cos);
		out[at + 1] = y * cos + (kz * x - kx * z) * sin + ky * dot * (1 - cos);
		out[at + 2] = z * cos + (kx * y - ky * x) * sin + kz * dot * (1 - cos);
	}

	private static int alpha(int color, float factor) {
		int a = Math.round(((color >>> 24) & 0xFF) * MathHelper.clamp(factor, 0, 1));
		return (a << 24) | (color & 0x00FFFFFF);
	}

	// ---- the pattern ---------------------------------------------------------------------------------

	private static float[] floor(float r, float theta) {
		return new float[]{r * MathHelper.cos(theta), 0.004f, r * MathHelper.sin(theta)};
	}

	private static float[] dome(float theta, float phi) {
		float c = MathHelper.cos(phi);
		return new float[]{c * MathHelper.cos(theta), LIFT + MathHelper.sin(phi), c * MathHelper.sin(theta)};
	}

	private static float dist(float[] a, float[] b) {
		float dx = a[0] - b[0];
		float dy = a[1] - b[1];
		float dz = a[2] - b[2];
		return MathHelper.sqrt(dx * dx + dy * dy + dz * dz);
	}

	/** A crack piece from a to b; its birth times are raw distances here, made 0..1 at the end. */
	private static Knot link(List<Seg> out, Knot a, float[] b, float width) {
		float d = a.d() + dist(a.p(), b);
		out.add(new Seg(a.p()[0], a.p()[1], a.p()[2], b[0], b[1], b[2], a.d(), d, width));
		return new Knot(b, d);
	}

	private static Pattern build(long seed) {
		Random random = new Random(seed * 0x9E3779B97F4A7C15L);
		List<Seg> raw = new ArrayList<>();
		Knot[][] rings = new Knot[4][CRACKS];
		float[] thetas = new float[CRACKS];
		for (int k = 0; k < CRACKS; k++) {
			float theta = (float) (k * Math.PI * 2 / CRACKS + (random.nextFloat() - 0.5f) * 0.35f);
			Knot at = new Knot(floor(0.03f, theta), 0);
			// along the floor to the foot of the dome
			for (int s = 1; s <= 5; s++) {
				theta += (random.nextFloat() - 0.5f) * 0.14f;
				float rr = FLOOR_R * s / 5;
				at = link(raw, at, floor(rr, theta), 0.05f);
				if (s == 2 || s == 4) {
					rings[s == 2 ? 0 : 1][k] = at;
				}
				if (s >= 2 && s < 5 && random.nextFloat() < 0.35f) {
					floorBranch(raw, random, at, rr, theta);
				}
			}
			thetas[k] = theta;
			// and up the dome, some of them over the top
			float phi = PHI0;
			float top = Math.min(TOP - 0.05f, 0.7f + random.nextFloat() * 0.85f);
			int steps = 9;
			for (int s = 1; s <= steps; s++) {
				phi += (top - PHI0) / steps;
				theta += (random.nextFloat() - 0.5f) * 0.2f / Math.max(0.3f, MathHelper.cos(phi));
				at = link(raw, at, dome(theta, phi), 0.05f);
				if (s == 2 || s == 5) {
					rings[s == 2 ? 2 : 3][k] = at;
				}
				if (s >= 2 && s < steps && random.nextFloat() < 0.3f) {
					domeBranch(raw, random, at, theta, phi);
				}
			}
		}
		// rings between neighbouring cracks, like a struck pane
		for (int ring = 0; ring < 4; ring++) {
			boolean onFloor = ring < 2;
			for (int k = 0; k < CRACKS; k++) {
				Knot a = rings[ring][k];
				Knot b = rings[ring][(k + 1) % CRACKS];
				if (a == null || b == null || random.nextFloat() > (onFloor ? 0.8f : 0.65f)) {
					continue;
				}
				float[] mid = {(a.p()[0] + b.p()[0]) / 2 + (random.nextFloat() - 0.5f) * 0.06f,
						(a.p()[1] + b.p()[1]) / 2, (a.p()[2] + b.p()[2]) / 2 + (random.nextFloat() - 0.5f) * 0.06f};
				if (onFloor) {
					mid[1] = 0.004f;
				} else {
					// back onto the dome
					float dy = mid[1] - LIFT;
					float len = MathHelper.sqrt(mid[0] * mid[0] + dy * dy + mid[2] * mid[2]);
					mid = new float[]{mid[0] / len, LIFT + dy / len, mid[2] / len};
				}
				Knot from = new Knot(a.p(), Math.max(a.d(), b.d()) + 0.05f);
				Knot m = link(raw, from, mid, 0.03f);
				link(raw, m, b.p(), 0.03f);
			}
		}
		float max = 0.001f;
		for (Seg seg : raw) {
			max = Math.max(max, seg.t1());
		}
		List<Seg> cracks = new ArrayList<>(raw.size());
		for (Seg seg : raw) {
			cracks.add(new Seg(seg.ax(), seg.ay(), seg.az(), seg.bx(), seg.by(), seg.bz(), seg.t0() / max, seg.t1() / max, seg.width()));
		}
		return new Pattern(cracks, shards(random));
	}

	private static void floorBranch(List<Seg> out, Random random, Knot at, float r, float theta) {
		float side = random.nextBoolean() ? 1 : -1;
		for (int s = 0; s < 2 + random.nextInt(2); s++) {
			r = Math.min(FLOOR_R, r + 0.07f + random.nextFloat() * 0.07f);
			theta += side * (0.1f + random.nextFloat() * 0.1f);
			at = link(out, at, floor(r, theta), 0.035f);
		}
	}

	private static void domeBranch(List<Seg> out, Random random, Knot at, float theta, float phi) {
		float side = random.nextBoolean() ? 1 : -1;
		for (int s = 0; s < 3 + random.nextInt(2); s++) {
			phi = Math.min(TOP - 0.05f, phi + 0.05f + random.nextFloat() * 0.06f);
			theta += side * (0.1f + random.nextFloat() * 0.1f) / Math.max(0.3f, MathHelper.cos(phi));
			at = link(out, at, dome(theta, phi), 0.035f);
		}
	}

	/** The dome cut into triangles over a jittered grid, the lowest band breaking off first. */
	private static List<Shard> shards(Random random) {
		float dPhi = (TOP - PHI0) / BANDS;
		float dTheta = (float) Math.PI * 2 / LON;
		float[][][] grid = new float[BANDS + 1][LON][];
		for (int i = 0; i <= BANDS; i++) {
			for (int j = 0; j < LON; j++) {
				float phi = PHI0 + i * dPhi;
				float theta = j * dTheta;
				if (i > 0 && i < BANDS) {
					phi += (random.nextFloat() - 0.5f) * 0.6f * dPhi;
					theta += (random.nextFloat() - 0.5f) * 0.7f * dTheta;
				}
				grid[i][j] = dome(theta, i == BANDS ? TOP : phi);
			}
		}
		List<Shard> shards = new ArrayList<>(BANDS * LON * 2);
		for (int i = 0; i < BANDS; i++) {
			for (int j = 0; j < LON; j++) {
				int n = (j + 1) % LON;
				float[] a = grid[i][j];
				float[] b = grid[i][n];
				float[] c = grid[i + 1][j];
				float[] d = grid[i + 1][n];
				if (i == BANDS - 1) {
					shards.add(shard(random, a, b, c, i));
				} else if (random.nextBoolean()) {
					shards.add(shard(random, a, b, d, i));
					shards.add(shard(random, a, d, c, i));
				} else {
					shards.add(shard(random, a, b, c, i));
					shards.add(shard(random, b, d, c, i));
				}
			}
		}
		return shards;
	}

	private static Shard shard(Random random, float[] a, float[] b, float[] c, int band) {
		float cx = (a[0] + b[0] + c[0]) / 3;
		float cy = (a[1] + b[1] + c[1]) / 3;
		float cz = (a[2] + b[2] + c[2]) / 3;
		float[] corners = {a[0] - cx, a[1] - cy, a[2] - cz, b[0] - cx, b[1] - cy, b[2] - cz, c[0] - cx, c[1] - cy, c[2] - cz};
		// outward from the dome's centre, a little up
		float ny = cy - LIFT;
		float len = Math.max(0.001f, MathHelper.sqrt(cx * cx + ny * ny + cz * cz));
		float speed = 0.12f + random.nextFloat() * 0.22f;
		float kx = random.nextFloat() - 0.5f;
		float ky = random.nextFloat() - 0.5f;
		float kz = random.nextFloat() - 0.5f;
		float k = Math.max(0.001f, MathHelper.sqrt(kx * kx + ky * ky + kz * kz));
		return new Shard(cx, cy, cz, corners, cx / len, ny / len, cz / len, speed, 0.06f + random.nextFloat() * 0.1f,
				kx / k, ky / k, kz / k, (random.nextFloat() - 0.5f) * 0.5f, band * 2.5f + random.nextFloat() * 3.0f);
	}
}
