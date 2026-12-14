package com.amethystmod.client.cutscene;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import org.joml.Matrix4f;

/** A shrinking view back through the rift, drawn over both camera shots. */
final class PortalPassage implements Chronomancy.Lines {
	private final Chronomancy score = new Chronomancy(this);
	private Matrix4f matrix;
	private VertexConsumer vertices;
	private double cx, cy, scale;

	void render(DrawContext context, int width, int height, double age) {
		if (age <= -30 || age >= 18) return;
		cx = width * .5;
		cy = height * .5;
		scale = height;
		matrix = context.getMatrices().peek().getPositionMatrix();
		vertices = context.getVertexConsumers().getBuffer(RenderLayer.getGui());
		try {
			double r = score.aperture(age);
			double alpha = score.ease((age + 30)/10) * (1 - score.ease(age/15));
			double outer = Math.hypot(cx, cy) / scale + 1;
			int edge = color(0x572c97, alpha);
			int dark = color(0x09051b, alpha);
			// Cover the entire viewport at the cut even when flashes are disabled.
			if (r > 0) band(r*.91, r, 0x00572c97, edge);
			band(r, r+.065, edge, dark);
			band(r+.065, outer, dark, dark);
			score.passage(age);
		} finally {
			matrix = null;
			vertices = null;
		}
		context.draw();
	}

	private int color(int rgb, double alpha) {
		return (int)Math.round(alpha * 255) << 24 | rgb;
	}

	private void band(double inner, double outer, int from, int to) {
		double x = 1, y = 0;
		for (int i=1; i<=112; i++) {
			double q = Math.PI*i/56, u = Math.cos(q), v = Math.sin(q);
			point(x*inner,y*inner,from);
			point(x*outer,y*outer,to);
			point(u*outer,v*outer,to);
			point(u*inner,v*inner,from);
			x = u;
			y = v;
		}
	}

	@Override
	public void line(double x,double y,double z,double u,double v,double w,double width,int rgb,double alpha) {
		double dx = u-x, dy = v-y, length = Math.hypot(dx,dy);
		if (length < 1e-8) return;
		double k = .5*Math.max(width,.78/scale)/length;
		int tint = color(rgb,alpha);
		point(x-dy*k,y+dx*k,tint);
		point(x+dy*k,y-dx*k,tint);
		point(u+dy*k,v-dx*k,tint);
		point(u-dy*k,v+dx*k,tint);
	}

	private void point(double x, double y, int tint) {
		vertices.vertex(matrix,(float)(cx+x*scale),(float)(cy-y*scale),0).color(tint);
	}
}
