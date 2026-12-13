package com.amethystmod.client;

import com.amethystmod.entity.BeamEffectEntity;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BeaconBlockEntityRenderer;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/**
 * Draws {@link BeamEffectEntity}: glowing 3D beams and ring walls made of a bright core and a soft
 * outer glow, with light running along them. Their size is the size of their hitbox.
 */
public class BeamEffectRenderer extends EntityRenderer<BeamEffectEntity> {
	private static final Identifier TEXTURE = BeaconBlockEntityRenderer.BEAM_TEXTURE;
	private static final int CORE = 0xFFFFE0FF;
	private static final int GLOW = 0x88C060FF;
	private static final int AIM = 0xCCFF4FA8;
	/** Bright core and soft glow of each colour (amethyst, pure, frost, storm, fire, hot). */
	private static final int[][] PALETTE = {{CORE, GLOW}, {0xFFF4FFFF, 0x8890D8FF}, {0xFFE8FBFF, 0x8860C8FF},
			{0xFFFFFFE8, 0x99A8B8FF}, {0xFFFFE8B0, 0x99FF7A20}, {0xFFFFD0E8, 0x99FF3070}, {0xFFE0FFE0, 0x9930FF60}};

	// a unit sphere (longitude x latitude grid), worked out once instead of thousands of sin/cos a frame
	private static final int LON = 16;
	private static final int LAT = 10;
	private static final float[] SPHERE_X = new float[(LAT + 1) * (LON + 1)];
	private static final float[] SPHERE_Y = new float[(LAT + 1) * (LON + 1)];
	private static final float[] SPHERE_Z = new float[(LAT + 1) * (LON + 1)];
	/** cos/sin of the latitudes of the meridian lines (12 steps from pole to pole). */
	private static final float[] MERID_COS = new float[13];
	private static final float[] MERID_SIN = new float[13];
	/** Unit circle in 24 steps, for the parallel lines. */
	private static final float[] CIRCLE_COS = new float[25];
	private static final float[] CIRCLE_SIN = new float[25];

	static {
		for (int i = 0; i <= LAT; i++) {
			float lat = (float) Math.PI * (i / (float) LAT - 0.5f);
			for (int j = 0; j <= LON; j++) {
				float lon = (float) Math.PI * 2 * j / LON;
				int k = i * (LON + 1) + j;
				SPHERE_X[k] = MathHelper.cos(lat) * MathHelper.cos(lon);
				SPHERE_Y[k] = MathHelper.sin(lat);
				SPHERE_Z[k] = MathHelper.cos(lat) * MathHelper.sin(lon);
			}
		}
		for (int i = 0; i <= 12; i++) {
			float lat = (float) Math.PI * (i / 12.0f - 0.5f);
			MERID_COS[i] = MathHelper.cos(lat);
			MERID_SIN[i] = MathHelper.sin(lat);
		}
		for (int j = 0; j <= 24; j++) {
			float a = (float) Math.PI * 2 * j / 24;
			CIRCLE_COS[j] = MathHelper.cos(a);
			CIRCLE_SIN[j] = MathHelper.sin(a);
		}
	}

	public BeamEffectRenderer(EntityRendererFactory.Context ctx) {
		super(ctx);
	}

	/** Only drawn when some part of its shape is on screen (the shapes reach far beyond the tiny entity box). */
	@Override
	public boolean shouldRender(BeamEffectEntity entity, Frustum frustum, double x, double y, double z) {
		if (ShaderCompat.shadowPass() || !entity.shouldRender(x, y, z)) {
			return false;
		}
		if (entity.getMode() == BeamEffectEntity.SKY) {
			// it is all around the camera
			return true;
		}
		return frustum.isVisible(bounds(entity));
	}

	private static Box bounds(BeamEffectEntity entity) {
		Vec3d pos = entity.getPos();
		switch (entity.getMode()) {
			case BeamEffectEntity.AIM, BeamEffectEntity.FIRE, BeamEffectEntity.ARC, BeamEffectEntity.LINK -> {
				Vec3d end = pos.add(entity.direction().multiply(entity.getLength()));
				return new Box(pos, end).expand(Math.max(1.0, entity.getBeamWidth() * 3));
			}
			case BeamEffectEntity.SWEEP, BeamEffectEntity.SECTOR -> {
				double r = entity.getLength() + 1;
				return new Box(pos.x - r, pos.y - 1, pos.z - r, pos.x + r, pos.y + 2, pos.z + r);
			}
			case BeamEffectEntity.RING -> {
				double r = entity.ringRadius(1.0f) + 1;
				return new Box(pos.x - r, pos.y - 1, pos.z - r, pos.x + r, pos.y + entity.getBeamWidth() + 1, pos.z + r);
			}
			case BeamEffectEntity.MIRROR -> {
				double r = entity.getLength() + 12;
				return new Box(pos.x - r, pos.y - r, pos.z - r, pos.x + r, pos.y + r, pos.z + r);
			}
			case BeamEffectEntity.WHIRL, BeamEffectEntity.DOME, BeamEffectEntity.FLASH -> {
				double r = entity.getLength() * 1.2 + 1.5;
				return new Box(pos.x - r, pos.y - r, pos.z - r, pos.x + r, pos.y + r + 1, pos.z + r);
			}
			default -> {
				return entity.getBoundingBox().expand(2);
			}
		}
	}

	@Override
	public void render(BeamEffectEntity entity, float yaw, float tickDelta, MatrixStack matrices,
					   VertexConsumerProvider buffers, int light) {
		float time = entity.age + tickDelta;
		float scroll = -time * 0.12f;
		VertexConsumer solid = buffers.getBuffer(RenderLayer.getBeaconBeam(TEXTURE, false));
		VertexConsumer soft = buffers.getBuffer(RenderLayer.getBeaconBeam(TEXTURE, true));
		matrices.push();
		int[] colors = PALETTE[MathHelper.clamp(entity.getColor(), 0, PALETTE.length - 1)];
		Entity owner = entity.getOwnerId() >= 0 ? entity.getWorld().getEntityById(entity.getOwnerId()) : null;
		if (owner != null) {
			// stay glued to the owner: draw at its smoothed position, not ours
			matrices.translate(MathHelper.lerp(tickDelta, owner.prevX, owner.getX()) - MathHelper.lerp(tickDelta, entity.prevX, entity.getX()),
					MathHelper.lerp(tickDelta, owner.prevY, owner.getY()) - MathHelper.lerp(tickDelta, entity.prevY, entity.getY()),
					MathHelper.lerp(tickDelta, owner.prevZ, owner.getZ()) - MathHelper.lerp(tickDelta, entity.prevZ, entity.getZ()));
		}
		float appear = (entity.age + tickDelta) / 4.0f;
		float fade = entity.getLife() < 0 ? Math.min(1.0f, appear)
				: Math.min(1.0f, Math.min(appear, (entity.getLife() - entity.age - tickDelta) / 6.0f));
		fade = Math.max(0.0f, fade);
		switch (entity.getMode()) {
			case BeamEffectEntity.AIM, BeamEffectEntity.FIRE -> {
				float a = MathHelper.lerp(tickDelta, entity.prevAngle, entity.getAngle());
				float p = MathHelper.lerp(tickDelta, entity.prevPitch, entity.getBeamPitch());
				matrices.multiply(RotationAxis.POSITIVE_Y.rotation(-a));
				matrices.multiply(RotationAxis.POSITIVE_Z.rotation(p));
				float len = entity.getLength();
				float w = entity.getBeamWidth();
				MatrixStack.Entry e = matrices.peek();
				if (entity.getMode() == BeamEffectEntity.AIM) {
					// a thin, flickering sight line
					int alpha = 120 + (int) (100 * Math.abs(MathHelper.sin(time * 0.6f)));
					box(e, soft, 0, len, -w, w, -w, w, (AIM & 0x00FFFFFF) | (alpha << 24), scroll, len * 0.3f);
					box(e, soft, 0, len, -w * 3, w * 3, -w * 3, w * 3, 0x30FF60C0, scroll, len * 0.3f);
				} else {
					float pulse = 1.0f + 0.08f * MathHelper.sin(time * 1.5f);
					float core = w * 0.5f * pulse;
					box(e, solid, 0, len, -core, core, -core, core, CORE, scroll * 3, len * 0.25f);
					box(e, soft, 0, len, -w, w, -w, w, GLOW, scroll * 2, len * 0.25f);
					box(e, soft, 0, len, -w * 1.5f, w * 1.5f, -w * 1.5f, w * 1.5f, 0x40B050FF, scroll, len * 0.25f);
				}
			}
			case BeamEffectEntity.SWEEP -> {
				float a = entity.sweepAngle(tickDelta);
				matrices.multiply(RotationAxis.POSITIVE_Y.rotation(-a));
				float len = entity.getLength();
				float inner = entity.getInner();
				float w = entity.getBeamWidth();
				MatrixStack.Entry e = matrices.peek();
				if (entity.age + tickDelta < entity.getDelay()) {
					// before it starts turning: a faint line showing where it lies
					int alpha = 60 + (int) (60 * Math.abs(MathHelper.sin(time * 0.4f)));
					box(e, soft, inner, len, 0.02f, 0.12f, -w * 0.4f, w * 0.4f, (GLOW & 0x00FFFFFF) | (alpha << 24), scroll, len * 0.3f);
				} else {
					box(e, solid, inner, len, 0.05f, 0.7f, -w * 0.45f, w * 0.45f, CORE, scroll * 3, len * 0.25f);
					box(e, soft, inner, len, 0.02f, 0.9f, -w, w, GLOW, scroll * 2, len * 0.25f);
				}
			}
			case BeamEffectEntity.RING -> {
				if (entity.age + tickDelta >= entity.getDelay()) {
					float r = entity.ringRadius(tickDelta);
					float h = entity.getBeamWidth();
					// a burst (a client effect) fades as it spreads; a server wave stays solid until it ends
					float f = entity.isLocal() ? 1.0f - entity.progress(tickDelta) * entity.progress(tickDelta) : 1.0f;
					ring(matrices.peek(), solid, r, 0.02f, h * 0.8f, withAlpha(colors[0], f), scroll * 3);
					ring(matrices.peek(), soft, r + 0.25f, 0.0f, h, withAlpha(colors[1], f), scroll * 2);
					ring(matrices.peek(), soft, r - 0.25f, 0.0f, h, withAlpha(colors[1], f), scroll * 2);
				}
			}
			case BeamEffectEntity.WHIRL -> {
				// three crescent slashes circling at waist height, tilted a little each
				float r = entity.getLength();
				float turn = entity.getAngle() + entity.getSpeed() * time;
				matrices.translate(0, 1.0, 0);
				for (int k = 0; k < 3; k++) {
					matrices.push();
					matrices.multiply(RotationAxis.POSITIVE_Y.rotation(-(turn + k * (float) Math.PI * 2 / 3)));
					matrices.multiply(RotationAxis.POSITIVE_X.rotation((k - 1) * 0.18f));
					MatrixStack.Entry e = matrices.peek();
					crescent(e, soft, r * 1.08f, 110, r * 0.42f, 0.10f, withAlpha(colors[1], fade), scroll);
					crescent(e, solid, r, 95, r * 0.22f, 0.04f, withAlpha(colors[0], fade), scroll * 2);
					matrices.pop();
				}
				ring(matrices.peek(), soft, r * 1.02f, -0.03f, 0.03f, withAlpha(colors[1] & 0x44FFFFFF, fade), scroll);
			}
			case BeamEffectEntity.DOME -> {
				float r = entity.getLength();
				float pulse = 0.85f + 0.15f * MathHelper.sin(time * 0.12f);
				matrices.translate(0, 0.9, 0);
				sphere(matrices.peek(), soft, r, withAlpha(colors[1] & 0x30FFFFFF, fade * pulse), scroll * 0.3f);
				sphereLines(matrices.peek(), soft, r * 1.005f, time, withAlpha(colors[0] & 0x99FFFFFF, fade * pulse));
			}
			case BeamEffectEntity.ARC -> {
				matrices.multiply(RotationAxis.POSITIVE_Y.rotation(-entity.getAngle()));
				matrices.multiply(RotationAxis.POSITIVE_Z.rotation(entity.getBeamPitch()));
				float f = 1.0f - entity.progress(tickDelta);
				// the bolt jumps to a new shape every other tick
				long seed = (long) entity.getSpeed() * 7919L + (entity.age / 2) * 31L;
				bolt(matrices.peek(), solid, soft, entity.getLength(), seed, withAlpha(colors[0], f), withAlpha(colors[1], f), true);
			}
			case BeamEffectEntity.LINK -> {
				matrices.multiply(RotationAxis.POSITIVE_Y.rotation(-entity.getAngle()));
				matrices.multiply(RotationAxis.POSITIVE_Z.rotation(entity.getBeamPitch()));
				float len = entity.getLength();
				float w = entity.getBeamWidth() * (1.0f - 0.6f * entity.progress(tickDelta));
				float f = fade;
				MatrixStack.Entry e = matrices.peek();
				box(e, solid, 0, len, -w * 0.5f, w * 0.5f, -w * 0.5f, w * 0.5f, withAlpha(colors[0], f), scroll * 3, len * 0.25f);
				box(e, soft, 0, len, -w * 1.6f, w * 1.6f, -w * 1.6f, w * 1.6f, withAlpha(colors[1], f), scroll * 2, len * 0.25f);
			}
			case BeamEffectEntity.SKY -> ReflectionSky.render(matrices, buffers, solid, soft, entity, tickDelta);
			case BeamEffectEntity.MIRROR -> MirrorCrack.render(matrices.peek(), solid, soft, entity, tickDelta);
			case BeamEffectEntity.SECTOR -> sector(matrices.peek(), solid, soft, entity, tickDelta, time, colors, scroll);
			case BeamEffectEntity.FLASH -> {
				float p = entity.progress(tickDelta);
				float r = entity.getLength() * (0.25f + 0.75f * (1.0f - (1.0f - p) * (1.0f - p)));
				float f = 1.0f - p;
				sphere(matrices.peek(), soft, r, withAlpha(colors[1], f), scroll);
				sphere(matrices.peek(), soft, r * 0.55f, withAlpha(colors[0] & 0xAAFFFFFF, f * f), scroll * 2);
			}
			default -> {
			}
		}
		matrices.pop();
		super.render(entity, yaw, tickDelta, matrices, buffers, light);
	}

	private static int withAlpha(int color, float factor) {
		int a = Math.round(((color >>> 24) & 0xFF) * MathHelper.clamp(factor, 0, 1));
		return (a << 24) | (color & 0x00FFFFFF);
	}

	/**
	 * A crescent slash lying flat (in X-Z), bulging toward +X: an arc of {@code arcDeg} degrees at radius
	 * {@code r}, {@code width} wide in the middle and sharp at both ends, {@code thick} thick.
	 */
	public static void crescent(MatrixStack.Entry e, VertexConsumer c, float r, float arcDeg, float width, float thick,
								int color, float v0) {
		int n = 14;
		float half = (float) Math.toRadians(arcDeg) / 2;
		for (int i = 0; i < n; i++) {
			float a0 = -half + 2 * half * i / n;
			float a1 = -half + 2 * half * (i + 1) / n;
			float w0 = width * MathHelper.cos((float) Math.PI * (i / (float) n - 0.5f));
			float w1 = width * MathHelper.cos((float) Math.PI * ((i + 1) / (float) n - 0.5f));
			float ox0 = MathHelper.cos(a0) * r;
			float oz0 = MathHelper.sin(a0) * r;
			float ox1 = MathHelper.cos(a1) * r;
			float oz1 = MathHelper.sin(a1) * r;
			float ix0 = MathHelper.cos(a0) * (r - w0);
			float iz0 = MathHelper.sin(a0) * (r - w0);
			float ix1 = MathHelper.cos(a1) * (r - w1);
			float iz1 = MathHelper.sin(a1) * (r - w1);
			float v = v0 + i / (float) n;
			quad(e, c, ix0, thick, iz0, ox0, thick, oz0, ox1, thick, oz1, ix1, thick, iz1, color, v, v + 1.0f / n);
			quad(e, c, ix0, -thick, iz0, ox0, -thick, oz0, ox1, -thick, oz1, ix1, -thick, iz1, color, v, v + 1.0f / n);
			quad(e, c, ox0, -thick, oz0, ox1, -thick, oz1, ox1, thick, oz1, ox0, thick, oz0, color, v, v + 1.0f / n);
		}
	}

	/** A sphere of radius r, drawn from both sides (from the cached unit sphere). */
	private static void sphere(MatrixStack.Entry e, VertexConsumer c, float r, int color, float v0) {
		for (int i = 0; i < LAT; i++) {
			for (int j = 0; j < LON; j++) {
				int a = i * (LON + 1) + j;
				int b = a + 1;
				int cc = a + LON + 2;
				int d = a + LON + 1;
				quad(e, c, SPHERE_X[a] * r, SPHERE_Y[a] * r, SPHERE_Z[a] * r, SPHERE_X[b] * r, SPHERE_Y[b] * r, SPHERE_Z[b] * r,
						SPHERE_X[cc] * r, SPHERE_Y[cc] * r, SPHERE_Z[cc] * r, SPHERE_X[d] * r, SPHERE_Y[d] * r, SPHERE_Z[d] * r,
						color, v0, v0 + 0.3f);
			}
		}
	}

	/** Glowing meridians and parallels over a sphere, slowly turning. */
	private static void sphereLines(MatrixStack.Entry e, VertexConsumer c, float r, float time, int color) {
		float w = 0.035f;
		for (int j = 0; j < 6; j++) {
			float t = (float) Math.PI * j / 3 + time * 0.02f;
			float ca = MathHelper.cos(t - w);
			float sa = MathHelper.sin(t - w);
			float cb = MathHelper.cos(t + w);
			float sb = MathHelper.sin(t + w);
			for (int i = 0; i < 12; i++) {
				float r0 = r * MERID_COS[i];
				float r1 = r * MERID_COS[i + 1];
				float y0 = r * MERID_SIN[i];
				float y1 = r * MERID_SIN[i + 1];
				quad(e, c, r0 * ca, y0, r0 * sa, r0 * cb, y0, r0 * sb, r1 * cb, y1, r1 * sb, r1 * ca, y1, r1 * sa, color, 0, 1);
			}
		}
		for (float lat : PARALLELS) {
			float ra = r * MathHelper.cos(lat - w);
			float rb = r * MathHelper.cos(lat + w);
			float ya = r * MathHelper.sin(lat - w);
			float yb = r * MathHelper.sin(lat + w);
			for (int j = 0; j < 24; j++) {
				quad(e, c, ra * CIRCLE_COS[j], ya, ra * CIRCLE_SIN[j], ra * CIRCLE_COS[j + 1], ya, ra * CIRCLE_SIN[j + 1],
						rb * CIRCLE_COS[j + 1], yb, rb * CIRCLE_SIN[j + 1], rb * CIRCLE_COS[j], yb, rb * CIRCLE_SIN[j], color, 0, 1);
			}
		}
	}

	private static final float[] PARALLELS = {-0.5f, 0.0f, 0.5f};

	/**
	 * A slice of the floor: a see-through fill that breathes faster as the moment nears, bright edges along
	 * both sides and the rim, and light running outward. Hot sectors are where the blow lands.
	 */
	private static void sector(MatrixStack.Entry e, VertexConsumer solid, VertexConsumer soft, BeamEffectEntity entity, float tickDelta,
							   float time, int[] colors, float scroll) {
		float a0 = entity.getAngle();
		float width = entity.getSpeed();
		float inner = entity.getInner();
		float outer = entity.getLength();
		float p = entity.progress(tickDelta);
		float appear = MathHelper.clamp((entity.age + tickDelta) / 6.0f, 0, 1);
		float pulse = 0.65f + 0.35f * MathHelper.sin(time * (0.15f + p * 0.6f));
		float alpha = appear * pulse * (0.45f + 0.55f * p);
		int steps = Math.max(4, (int) (width * outer / 1.5f));
		// danger is filled strongly, so it stands out from the violet floor and from the green safe slices
		int fill = withAlpha(colors[1] & (entity.getColor() == BeamEffectEntity.HOT ? 0x99FFFFFF : 0x55FFFFFF), alpha);
		int edge = withAlpha(colors[0], appear * (0.6f + 0.4f * pulse));
		float y = 0.0f;
		for (int i = 0; i < steps; i++) {
			float t0 = a0 + width * i / steps;
			float t1 = a0 + width * (i + 1) / steps;
			float c0 = MathHelper.cos(t0);
			float s0 = MathHelper.sin(t0);
			float c1 = MathHelper.cos(t1);
			float s1 = MathHelper.sin(t1);
			// the fill, flat on the floor
			quad(e, soft, c0 * inner, y, s0 * inner, c0 * outer, y, s0 * outer, c1 * outer, y, s1 * outer, c1 * inner, y, s1 * inner,
					fill, scroll, scroll + 1.0f);
			// a low glowing wall along the rim
			quad(e, soft, c0 * outer, y, s0 * outer, c1 * outer, y, s1 * outer, c1 * outer, y + 0.45f, s1 * outer, c0 * outer, y + 0.45f,
					s0 * outer, withAlpha(colors[1], appear * pulse), scroll * 2, scroll * 2 + 0.5f);
		}
		// bright lines along both straight edges
		for (float a : new float[]{a0, a0 + width}) {
			float c = MathHelper.cos(a);
			float sn = MathHelper.sin(a);
			float px = -sn * 0.09f;
			float pz = c * 0.09f;
			quad(e, solid, c * inner - px, y + 0.02f, sn * inner - pz, c * outer - px, y + 0.02f, sn * outer - pz,
					c * outer + px, y + 0.02f, sn * outer + pz, c * inner + px, y + 0.02f, sn * inner + pz, edge, scroll * 3, scroll * 3 + 1.0f);
			quad(e, soft, c * inner, y, sn * inner, c * outer, y, sn * outer, c * outer, y + 0.6f, sn * outer, c * inner, y + 0.6f,
					sn * inner, withAlpha(colors[1], appear * pulse * 0.8f), scroll * 2, scroll * 2 + 1.0f);
		}
	}

	/**
	 * A jagged bolt along +X from 0 to {@code len}: a bright core and a soft glow over a zigzag, with a
	 * couple of short forks. The same seed gives the same shape.
	 */
	private static void bolt(MatrixStack.Entry e, VertexConsumer solid, VertexConsumer soft, float len, long seed, int core, int glow,
							 boolean forks) {
		java.util.Random random = new java.util.Random(seed);
		int n = Math.max(3, (int) (len * 1.6f));
		float jag = Math.min(0.6f, 0.12f + len * 0.04f);
		float py = 0;
		float pz = 0;
		float px = 0;
		for (int i = 1; i <= n; i++) {
			float x = len * i / n;
			float edge = i == n ? 0 : 1;
			float y = (random.nextFloat() - 0.5f) * 2 * jag * edge;
			float z = (random.nextFloat() - 0.5f) * 2 * jag * edge;
			segment(e, solid, px, py, pz, x, y, z, 0.035f, core);
			segment(e, soft, px, py, pz, x, y, z, 0.13f, glow);
			if (forks && i < n && random.nextFloat() < 0.18f) {
				float fx = x + 0.4f + random.nextFloat() * 0.6f;
				float fy = y + (random.nextFloat() - 0.5f) * 1.2f;
				float fz = z + (random.nextFloat() - 0.5f) * 1.2f;
				segment(e, solid, x, y, z, fx, fy, fz, 0.02f, core);
				segment(e, soft, x, y, z, fx, fy, fz, 0.08f, glow);
			}
			px = x;
			py = y;
			pz = z;
		}
	}

	/** A straight glowing segment between two points: two crossed ribbons, so it reads from any side. */
	static void segment(MatrixStack.Entry e, VertexConsumer c, float ax, float ay, float az, float bx, float by, float bz,
								float w, int color) {
		quad(e, c, ax, ay - w, az, bx, by - w, bz, bx, by + w, bz, ax, ay + w, az, color, 0, 1);
		quad(e, c, ax, ay, az - w, bx, by, bz - w, bx, by, bz + w, ax, ay, az + w, color, 0, 1);
	}

	/** A box along X, drawn from both sides. */
	static void box(MatrixStack.Entry e, VertexConsumer c, float x0, float x1, float y0, float y1,
							float z0, float z1, int color, float v0, float vLen) {
		float v1 = v0 + vLen;
		quad(e, c, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, color, v0, v1);
		quad(e, c, x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0, color, v0, v1);
		quad(e, c, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0, color, v0, v1);
		quad(e, c, x0, y1, z1, x1, y1, z1, x1, y0, z1, x0, y0, z1, color, v0, v1);
	}

	/** A circular wall of radius r from y0 to y1, drawn from both sides. */
	private static void ring(MatrixStack.Entry e, VertexConsumer c, float r, float y0, float y1, int color, float v0) {
		if (r <= 0.1f) {
			return;
		}
		int segments = Math.max(24, Math.min(48, (int) (r * 4)));
		for (int i = 0; i < segments; i++) {
			float a0 = (float) (Math.PI * 2 * i / segments);
			float a1 = (float) (Math.PI * 2 * (i + 1) / segments);
			float x0 = MathHelper.cos(a0) * r;
			float z0 = MathHelper.sin(a0) * r;
			float x1 = MathHelper.cos(a1) * r;
			float z1 = MathHelper.sin(a1) * r;
			quad(e, c, x0, y0, z0, x1, y0, z1, x1, y1, z1, x0, y1, z0, color, v0, v0 + 0.5f);
		}
	}

	static void quad(MatrixStack.Entry e, VertexConsumer c, float ax, float ay, float az, float bx, float by, float bz,
							 float cx, float cy, float cz, float dx, float dy, float dz, int color, float v0, float v1) {
		Matrix4f m = e.getPositionMatrix();
		// both windings, so the face shows from either side
		vertex(e, m, c, ax, ay, az, color, 0, v0);
		vertex(e, m, c, bx, by, bz, color, 0, v1);
		vertex(e, m, c, cx, cy, cz, color, 1, v1);
		vertex(e, m, c, dx, dy, dz, color, 1, v0);
		vertex(e, m, c, dx, dy, dz, color, 1, v0);
		vertex(e, m, c, cx, cy, cz, color, 1, v1);
		vertex(e, m, c, bx, by, bz, color, 0, v1);
		vertex(e, m, c, ax, ay, az, color, 0, v0);
	}

	private static void vertex(MatrixStack.Entry e, Matrix4f m, VertexConsumer c, float x, float y, float z, int color, float u, float v) {
		c.vertex(m, x, y, z).color(color).texture(u, v).overlay(OverlayTexture.DEFAULT_UV)
				.light(LightmapTextureManager.MAX_LIGHT_COORDINATE).normal(e, 0.0f, 1.0f, 0.0f);
	}

	@Override
	public Identifier getTexture(BeamEffectEntity entity) {
		return TEXTURE;
	}
}
