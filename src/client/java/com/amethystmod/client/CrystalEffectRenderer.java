package com.amethystmod.client;

import com.amethystmod.AmethystMod;
import com.amethystmod.entity.CrystalEffectEntity;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * Draws the 3D effects of the bosses: a faceted crystal that bursts out of the floor, holds and sinks
 * back (or falls from the sky, point first), or a rune circle spinning on the floor while an attack is
 * coming.
 *
 * <p>Built straight from a few faces instead of a cube model: a crystal is a six-sided shaft with a
 * pointed tip and two smaller crystals at its foot (28 faces, the glow only on the main one), a rune is
 * a disc of colour marking the zone under two flat rings of light turning against each other (3 faces). With a shader pack every face costs a lot of
 * work on the CPU, and a boss attack puts a hundred of these on the floor at once.
 */
public class CrystalEffectRenderer extends EntityRenderer<CrystalEffectEntity> {
	/** The body wears the vanilla amethyst block (and so follows resource packs), like the crystals in the world. */
	private static final Identifier BODY = Identifier.ofVanilla("textures/block/amethyst_block.png");
	private static final Identifier BODY_GLOW = Identifier.of(AmethystMod.MOD_ID, "textures/effect/crystal_glow.png");
	private static final Identifier RUNE = Identifier.of(AmethystMod.MOD_ID, "textures/effect/rune.png");
	private static final Identifier RUNE_FILL = Identifier.of(AmethystMod.MOD_ID, "textures/effect/rune_fill.png");
	private static final RenderLayer BODY_LAYER = RenderLayer.getEntityCutoutNoCull(BODY);
	private static final RenderLayer GLOW_LAYER = RenderLayer.getEyes(BODY_GLOW);
	private static final RenderLayer RUNE_LAYER = RenderLayer.getEyes(RUNE);
	private static final RenderLayer FILL_LAYER = RenderLayer.getEntityTranslucentEmissive(RUNE_FILL);
	/** Spikes smaller than this cast no shadow in a shader pack's shadow map (too small to matter there). */
	private static final float SHADOW_SIZE = 1.4f;
	/**
	 * Crystals are drawn this much larger than their size: at 1 they looked smaller than the rune circle
	 * before them and the area they hit. Only the drawing grows, the faces stay as many.
	 */
	private static final float CRYSTAL_SCALE = 1.5f;
	/** The texture's tip rows end here (v): above is the tip, below the shaft. */
	private static final float TIP_V = 0.25f;

	private final boolean rune;
	private final boolean falling;

	public CrystalEffectRenderer(EntityRendererFactory.Context ctx, boolean rune, boolean falling) {
		super(ctx);
		this.rune = rune;
		this.falling = falling;
	}

	/** The tiny entity box is far smaller than a big rune circle or a falling crystal high above it. */
	@Override
	public boolean shouldRender(CrystalEffectEntity entity, Frustum frustum, double x, double y, double z) {
		if (!entity.shouldRender(x, y, z)) {
			return false;
		}
		// rune circles of light, the crystals of the hail and small spikes cast no shadow (in a shader pack)
		if ((rune || falling || entity.getSize() < SHADOW_SIZE) && ShaderCompat.shadowPass()) {
			return false;
		}
		double r = entity.getSize() * (rune ? 1.6 : 1.6 * CRYSTAL_SCALE) + 0.5;
		return frustum.isVisible(entity.getBoundingBox().expand(r, falling ? 17 : r * 2, r));
	}

	@Override
	public void render(CrystalEffectEntity entity, float yaw, float tickDelta, MatrixStack matrices,
					   VertexConsumerProvider vertexConsumers, int light) {
		float t = entity.age + tickDelta;
		float life = entity.getLife();
		float size = rune ? entity.getSize() : entity.getSize() * CRYSTAL_SCALE;
		boolean shadow = ShaderCompat.shadowPass();
		matrices.push();
		if (rune) {
			renderRune(entity, t, life, size, matrices, vertexConsumers);
		} else {
			float scale;
			if (falling) {
				// drops from high above, point first, speeding up, then sticks in the floor and sinks
				float fall = MathHelper.clamp(t / CrystalEffectEntity.FALL_TICKS, 0, 1);
				float sink = MathHelper.clamp((life - t) / 8.0f, 0, 1);
				scale = size;
				matrices.translate(0, 16.0f * (1.0f - fall * fall) + (sink - 1.0f) * 2.0f * size + 1.2f * size, 0);
				matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(entity.getYaw() + t * (fall < 1 ? 12.0f : 0.0f)));
				matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(180.0f));
			} else {
				float grow = MathHelper.clamp(t / 3.5f, 0, 1);
				float sink = MathHelper.clamp((life - t) / 8.0f, 0, 1);
				scale = size * (0.25f + 0.75f * grow * grow);
				matrices.translate(0, (sink - 1.0f) * 2.2f * size, 0);
				matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(entity.getYaw()));
			}
			matrices.scale(scale, scale, scale);
			renderCrystal(matrices, vertexConsumers, light, shadow);
		}
		matrices.pop();
		super.render(entity, yaw, tickDelta, matrices, vertexConsumers, light);
	}

	// ---- rune circle ---------------------------------------------------------------------------

	private static void renderRune(CrystalEffectEntity entity, float t, float life, float size, MatrixStack matrices,
								   VertexConsumerProvider buffers) {
		// short-lived marks appear and fade faster, so they still reach full brightness
		float appear = MathHelper.clamp(t / Math.min(6.0f, life * 0.3f), 0, 1);
		float fade = MathHelper.clamp((life - t) / Math.min(4.0f, life * 0.15f), 0, 1);
		float radius = size * (0.6f + 0.4f * appear) * (0.8f + 0.2f * fade);
		// brighter as the strike comes, with a quick pulse
		float progress = MathHelper.clamp(t / life, 0, 1);
		float bright = appear * fade * (0.8f + 0.2f * progress) * (0.88f + 0.12f * MathHelper.sin(t * 0.9f));
		// the marked zone: a disc of colour, blended, so it reads on light floors where added light is lost
		matrices.push();
		matrices.translate(0, 0.02, 0);
		disc(matrices.peek(), buffers.getBuffer(FILL_LAYER), radius, appear * fade * (0.75f + 0.25f * progress));
		matrices.pop();
		VertexConsumer c = buffers.getBuffer(RUNE_LAYER);
		// the outer ring of runes turns one way, the star inside the other
		matrices.push();
		matrices.translate(0, 0.03, 0);
		matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(entity.getYaw() + t * 2.5f));
		flat(matrices.peek(), c, radius, 0.0f, 0.5f, bright);
		matrices.pop();
		matrices.push();
		matrices.translate(0, 0.05, 0);
		matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-entity.getYaw() - t * 4.0f));
		flat(matrices.peek(), c, radius * 0.62f, 0.5f, 1.0f, bright);
		matrices.pop();
	}

	/** A flat square on the floor, facing up, with the texture's columns u0..u1. */
	private static void flat(MatrixStack.Entry e, VertexConsumer c, float r, float u0, float u1, float bright) {
		int color = gray(bright);
		vertex(e, c, -r, 0, r, u0, 1, color, FULL, 0, 1, 0);
		vertex(e, c, r, 0, r, u1, 1, color, FULL, 0, 1, 0);
		vertex(e, c, r, 0, -r, u1, 0, color, FULL, 0, 1, 0);
		vertex(e, c, -r, 0, -r, u0, 0, color, FULL, 0, 1, 0);
	}

	/** The fill disc: the whole texture, white light, its alpha scaled by {@code alpha}. */
	private static void disc(MatrixStack.Entry e, VertexConsumer c, float r, float alpha) {
		int color = MathHelper.clamp((int) (alpha * 255.0f), 0, 255) << 24 | 0xFFFFFF;
		vertex(e, c, -r, 0, r, 0, 1, color, FULL, 0, 1, 0);
		vertex(e, c, r, 0, r, 1, 1, color, FULL, 0, 1, 0);
		vertex(e, c, r, 0, -r, 1, 0, color, FULL, 0, 1, 0);
		vertex(e, c, -r, 0, -r, 0, 0, color, FULL, 0, 1, 0);
	}

	// ---- faceted crystal -----------------------------------------------------------------------

	private static final int FULL = LightmapTextureManager.MAX_LIGHT_COORDINATE;

	private static void renderCrystal(MatrixStack matrices, VertexConsumerProvider buffers, int light, boolean shadow) {
		VertexConsumer body = buffers.getBuffer(BODY_LAYER);
		// the main crystal: six sides, sunk a little into the floor, a long point on top
		MatrixStack.Entry e = matrices.peek();
		prism(e, body, 6, 0.2f, -0.15f, 0.95f, 1.56f, 0.0f, light, 0xFFFFFFFF, true);
		// two smaller crystals leaning out of its foot
		for (int i = 0; i < 2; i++) {
			matrices.push();
			float side = i == 0 ? 1.0f : -1.0f;
			matrices.translate(0.2f * side, 0, 0.07f * side);
			matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(i * 150.0f + 20.0f));
			matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-28.0f - i * 6.0f));
			prism(matrices.peek(), body, 4, 0.1f, -0.1f, i == 0 ? 0.45f : 0.36f, i == 0 ? 0.72f : 0.58f, 0.785f, light, 0xFFFFFFFF, true);
			matrices.pop();
		}
		if (!shadow) {
			// light: the edges, the vein and the point of the main crystal (no shadow in a shader pack)
			prism(e, buffers.getBuffer(GLOW_LAYER), 6, 0.2f, -0.15f, 0.95f, 1.56f, 0.0f, FULL, 0xFFFFFFFF, false);
		}
	}

	/**
	 * A crystal standing on y = 0: {@code sides} flat faces of radius {@code r} from {@code bottom} to
	 * {@code top}, then a point up to {@code apex}. A glow face shows the whole width of its texture (its
	 * edges glow); a body face a narrow strip of the amethyst block, a different one on each face, so the
	 * block's pixels keep about their size instead of being squeezed onto a thin face.
	 */
	private static void prism(MatrixStack.Entry e, VertexConsumer c, int sides, float r, float bottom, float top, float apex,
							  float turn, int light, int color, boolean strip) {
		float step = MathHelper.TAU / sides;
		for (int i = 0; i < sides; i++) {
			float a0 = turn + i * step;
			float a1 = a0 + step;
			float x0 = MathHelper.cos(a0) * r;
			float z0 = MathHelper.sin(a0) * r;
			float x1 = MathHelper.cos(a1) * r;
			float z1 = MathHelper.sin(a1) * r;
			float u0 = strip ? (i % 3) * 0.3f : 0.0f;
			float u1 = strip ? u0 + 0.4f : 1.0f;
			float um = (u0 + u1) * 0.5f;
			// the side
			quad(e, c, x0, bottom, z0, u0, 1, x1, bottom, z1, u1, 1, x1, top, z1, u1, TIP_V, x0, top, z0, u0, TIP_V, light, color);
			// its part of the point (a triangle: the last corner twice)
			quad(e, c, x0, top, z0, u0, TIP_V, x1, top, z1, u1, TIP_V, 0, apex, 0, um, 0, 0, apex, 0, um, 0, light, color);
		}
	}

	/** One face; the corners are put in the order that faces outward (away from the crystal's axis). */
	private static void quad(MatrixStack.Entry e, VertexConsumer c,
							 float x0, float y0, float z0, float u0, float v0,
							 float x1, float y1, float z1, float u1, float v1,
							 float x2, float y2, float z2, float u2, float v2,
							 float x3, float y3, float z3, float u3, float v3,
							 int light, int color) {
		// normal of the corners as given
		float ax = x1 - x0, ay = y1 - y0, az = z1 - z0;
		float bx = x2 - x0, by = y2 - y0, bz = z2 - z0;
		float nx = ay * bz - az * by;
		float ny = az * bx - ax * bz;
		float nz = ax * by - ay * bx;
		// outward: away from the axis (x = z = 0)
		float ox = (x0 + x1 + x2) / 3.0f;
		float oz = (z0 + z1 + z2) / 3.0f;
		boolean flip = nx * ox + nz * oz < 0;
		float len = MathHelper.sqrt(nx * nx + ny * ny + nz * nz);
		if (len < 1.0e-6f) {
			return;
		}
		nx /= len;
		ny /= len;
		nz /= len;
		if (flip) {
			nx = -nx;
			ny = -ny;
			nz = -nz;
			vertex(e, c, x3, y3, z3, u3, v3, color, light, nx, ny, nz);
			vertex(e, c, x2, y2, z2, u2, v2, color, light, nx, ny, nz);
			vertex(e, c, x1, y1, z1, u1, v1, color, light, nx, ny, nz);
			vertex(e, c, x0, y0, z0, u0, v0, color, light, nx, ny, nz);
		} else {
			vertex(e, c, x0, y0, z0, u0, v0, color, light, nx, ny, nz);
			vertex(e, c, x1, y1, z1, u1, v1, color, light, nx, ny, nz);
			vertex(e, c, x2, y2, z2, u2, v2, color, light, nx, ny, nz);
			vertex(e, c, x3, y3, z3, u3, v3, color, light, nx, ny, nz);
		}
	}

	private static void vertex(MatrixStack.Entry e, VertexConsumer c, float x, float y, float z, float u, float v,
							   int color, int light, float nx, float ny, float nz) {
		c.vertex(e, x, y, z).color(color).texture(u, v).overlay(OverlayTexture.DEFAULT_UV).light(light).normal(e, nx, ny, nz);
	}

	/** An opaque gray of the given brightness (drawn additively: it scales the light). */
	private static int gray(float bright) {
		int v = MathHelper.clamp((int) (bright * 255.0f), 0, 255);
		return 0xFF000000 | v << 16 | v << 8 | v;
	}

	@Override
	public Identifier getTexture(CrystalEffectEntity entity) {
		return rune ? RUNE : BODY;
	}
}
