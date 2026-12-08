package com.amethystmod.client;

import net.minecraft.client.particle.AnimatedParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleFactory;
import net.minecraft.client.particle.SpriteProvider;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.particle.SimpleParticleType;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * The glowing motes of the mod (sparks, ward motes, spores, flares): they behave like end-rod particles,
 * but fade out and shrink right in front of the camera, where a mote would cover half the screen.
 *
 * <p>A status effect swirl asks for a particle with the speed (1, 1, 1), meant for the colour of the
 * vanilla swirl; for a mote that would shoot it away, so it drifts gently upward instead.
 */
public class MoteFactory implements ParticleFactory<SimpleParticleType> {
	private final SpriteProvider sprites;

	public MoteFactory(SpriteProvider sprites) {
		this.sprites = sprites;
	}

	@Override
	public Particle createParticle(SimpleParticleType type, ClientWorld world, double x, double y, double z,
								   double vx, double vy, double vz) {
		if (vx == 1.0 && vy == 1.0 && vz == 1.0) {
			vx = (world.random.nextDouble() - 0.5) * 0.02;
			vy = 0.01 + world.random.nextDouble() * 0.02;
			vz = (world.random.nextDouble() - 0.5) * 0.02;
		}
		return new Mote(world, x, y, z, vx, vy, vz, sprites);
	}

	/** An end-rod particle (same speed, life, colour shift and sprites) that fades near the camera. */
	static class Mote extends AnimatedParticle {
		/** Fully shown from this far from the camera, ... */
		private static final double FAR = 2.5;
		/** ... gone at this distance. */
		private static final double NEAR = 0.6;

		private float near = 1.0f;

		Mote(ClientWorld world, double x, double y, double z, double vx, double vy, double vz, SpriteProvider sprites) {
			super(world, x, y, z, sprites, 0.0125f);
			this.velocityX = vx;
			this.velocityY = vy;
			this.velocityZ = vz;
			this.scale *= 0.75f;
			this.maxAge = 60 + this.random.nextInt(12);
			this.setTargetColor(0xF2DEC9);
			this.setSpriteForAge(sprites);
		}

		@Override
		public void move(double dx, double dy, double dz) {
			setBoundingBox(getBoundingBox().offset(dx, dy, dz));
			repositionFromBoundingBox();
		}

		@Override
		public void buildGeometry(VertexConsumer vertexConsumer, Camera camera, float tickDelta) {
			Vec3d eye = camera.getPos();
			double dx = MathHelper.lerp(tickDelta, prevPosX, x) - eye.x;
			double dy = MathHelper.lerp(tickDelta, prevPosY, y) - eye.y;
			double dz = MathHelper.lerp(tickDelta, prevPosZ, z) - eye.z;
			double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (d >= FAR) {
				near = 1.0f;
				super.buildGeometry(vertexConsumer, camera, tickDelta);
				return;
			}
			float f = (float) MathHelper.clamp((d - NEAR) / (FAR - NEAR), 0.0, 1.0);
			f = f * f * (3.0f - 2.0f * f);
			if (f <= 0.01f) {
				return;
			}
			near = 0.4f + 0.6f * f;
			float alpha = this.alpha;
			this.alpha = alpha * f;
			super.buildGeometry(vertexConsumer, camera, tickDelta);
			this.alpha = alpha;
			near = 1.0f;
		}

		@Override
		public float getSize(float tickDelta) {
			return super.getSize(tickDelta) * near;
		}
	}
}
