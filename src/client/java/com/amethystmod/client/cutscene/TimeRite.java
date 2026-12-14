package com.amethystmod.client.cutscene;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/** Camera-facing ribbons in the rotating basis of the impact site. */
final class TimeRite implements CutsceneEffect, Chronomancy.Lines {
	private final Chronomancy score = new Chronomancy(this);
	private VertexConsumer vertices;
	private Matrix4f matrix;
	private Vec3d camera;
	private double cos, sin;

	private Vec3d local(EffectFrame e, Vec3d pos) {
		Vec3d v = pos.subtract(e.pos);
		return new Vec3d(cos*v.x + sin*v.z, v.y, cos*v.z - sin*v.x);
	}

	private Vec3d anchor(EffectFrame e, String name, Vec3d fallback) {
		Vec3d v = e.scene.point(name);
		return v == null ? fallback : local(e, v);
	}

	@Override
	public void render(EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers) {
		renderSet(e,matrices,buffers,null);
	}

	void renderSet(EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers, FinaleSet set) {
		double rite = FinaleClock.score(e.scene.time()) - 290;
		double angle = Math.toRadians(e.yaw);
		cos = Math.cos(angle);
		sin = Math.sin(angle);
		camera = local(e, MinecraftClient.getInstance().gameRenderer.getCamera().getPos());
		matrix = matrices.peek().getPositionMatrix();
		if (e.id.equals("time_tunnel")) {
			// Cover the sky, including at the widest camera FOV and roll.
			VertexConsumer back = buffers.getBuffer(RenderLayer.getDebugQuads());
			for (int s : new int[]{1, -1}) {
				back.vertex(matrix,-310*s,-310,55).color(5,3,16,255);
				back.vertex(matrix,310*s,-310,55).color(5,3,16,255);
				back.vertex(matrix,310*s,310,55).color(5,3,16,255);
				back.vertex(matrix,-310*s,310,55).color(5,3,16,255);
			}
		} else if (set == null && rite > 183) {
			double f = Math.min(1, (rite - 183) / 56);
			double r = .58 * f * f * (3 - 2*f);
			VertexConsumer back = buffers.getBuffer(RenderLayer.getDebugQuads());
			for (int i=0; i<48; i++) {
				double a = i * Math.PI / 24, b = (i+1) * Math.PI / 24;
				back.vertex(matrix,0,.03f,0).color(3,2,15,255);
				back.vertex(matrix,(float)(r*Math.cos(b)),.03f,(float)(r*Math.sin(b))).color(28,11,69,255);
				back.vertex(matrix,(float)(r*Math.cos(a)),.03f,(float)(r*Math.sin(a))).color(28,11,69,255);
				back.vertex(matrix,0,.03f,0).color(3,2,15,255);
			}
		}
		vertices = buffers.getBuffer(RenderLayer.getLightning());
		try {
			if (set != null) {
				set.particles(score,e.localTime,CutsceneSettings.flashScale());
			} else if (e.id.equals("time_tunnel")) {
				score.tunnel(e.localTime);
			} else {
				Vec3d eye = anchor(e, "giant.eye", new Vec3d(-4, 58, 68));
				Vec3d hand = anchor(e, "ricardo.hand", new Vec3d(-.9, 3.9, 1));
				score.draw(rite, CutsceneSettings.flashScale(), eye.x, eye.y, eye.z, hand.x, hand.y, hand.z);
			}
		} finally {
			vertices = null;
			matrix = null;
		}
	}

	@Override
	public void line(double x, double y, double z, double u, double v, double w, double width, int rgb, double alpha) {
		double ax=u-x, ay=v-y, az=w-z, bx=camera.x-x, by=camera.y-y, bz=camera.z-z;
		double nx=ay*bz-az*by, ny=az*bx-ax*bz, nz=ax*by-ay*bx;
		double len=Math.sqrt(nx*nx+ny*ny+nz*nz);
		if (len < 1e-8) return;
		double s=width*.5/len;
		if (alpha>.4 && width>.008) {
			ribbon(x,y,z,u,v,w,nx*s*3,ny*s*3,nz*s*3,rgb,(float)(alpha*.14));
		}
		ribbon(x,y,z,u,v,w,nx*s,ny*s,nz*s,rgb,(float)alpha);
	}

	private void ribbon(double x,double y,double z,double u,double v,double w,double a,double b,double c,int rgb,float opacity) {
		float r=(rgb>>16 & 255)/255f, g=(rgb>>8 & 255)/255f, blue=(rgb & 255)/255f;
		for (int sign=-1; sign<=1; sign+=2) {
			float dx=(float)a*sign, dy=(float)b*sign, dz=(float)c*sign;
			vertices.vertex(matrix,(float)x+dx,(float)y+dy,(float)z+dz).color(r,g,blue,opacity);
			vertices.vertex(matrix,(float)u+dx,(float)v+dy,(float)w+dz).color(r,g,blue,opacity);
			vertices.vertex(matrix,(float)u-dx,(float)v-dy,(float)w-dz).color(r,g,blue,opacity);
			vertices.vertex(matrix,(float)x-dx,(float)y-dy,(float)z-dz).color(r,g,blue,opacity);
		}
	}
}
