package com.amethystmod.client.cutscene;

import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/**
 * Turns the camera keys of a scene into one camera for one moment. Positions, look targets, field of view, roll
 * and yaw/pitch are each interpolated between keys: a smooth curve through the keys (Catmull-Rom tangents in
 * time, so the speed does not jump at a key), a straight line, or a hold; a cut key is jumped to without any
 * smoothing through it. Yaw is unwrapped key by key, so 179 to -179 turns 2 degrees, not 358.
 */
public final class CameraRig {
	/** The camera of one frame. {@code free} false: the player's own view (the scene does not move the camera). */
	public static final class Shot {
		public boolean free;
		public Vec3d pos = Vec3d.ZERO;
		public float yaw;
		public float pitch;
		public float roll;
		/** Degrees, or NaN for the player's own field of view. */
		public float fov = Float.NaN;
	}

	/** World positions of the scene's points. */
	interface Points {
		Vec3d toWorld(String point, Vec3d local);

		float yaw(String point);
	}

	private static final int CHANNELS = 10;
	private static final int PX = 0, PY = 1, PZ = 2, TX = 3, TY = 4, TZ = 5, YAW = 6, PITCH = 7, FOV = 8, ROLL = 9;

	private double[][] values = new double[0][CHANNELS];

	/**
	 * @param eye        the player's eyes this frame, for player keys
	 * @param vanillaFov the player's own field of view (used where a key gives none)
	 */
	void evaluate(List<SceneDef.CamKey> keys, float t, Points points, Vec3d eye, float eyeYaw, float eyePitch, float vanillaFov,
				  Shot out) {
		int n = keys.size();
		if (n == 0) {
			out.free = false;
			return;
		}
		if (values.length < n) {
			values = new double[n][CHANNELS];
		}
		// every key in world terms for this frame (points may move)
		double lastFov = vanillaFov;
		for (int i = 0; i < n; i++) {
			SceneDef.CamKey k = keys.get(i);
			double[] v = values[i];
			if (k.player()) {
				set(v, PX, eye);
				set(v, TX, eye);
				v[YAW] = eyeYaw;
				v[PITCH] = eyePitch;
				v[FOV] = vanillaFov;
				v[ROLL] = 0;
				lastFov = vanillaFov;
			} else {
				Vec3d pos = points.toWorld(k.anchor(), k.pos()).add(0, k.height(), 0);
				set(v, PX, pos);
				if (k.look()) {
					Vec3d target = points.toWorld(k.lookAnchor(), k.lookAt());
					set(v, TX, target);
					v[YAW] = yawTo(pos, target);
					v[PITCH] = pitchTo(pos, target);
				} else {
					set(v, TX, pos);
					v[YAW] = points.yaw(k.anchor()) + k.yaw();
					v[PITCH] = k.pitch();
				}
				if (k.fov() != null) {
					lastFov = k.fov();
				}
				v[FOV] = lastFov;
				v[ROLL] = k.roll();
			}
			if (i > 0) {
				v[YAW] = values[i - 1][YAW] + MathHelper.wrapDegrees(v[YAW] - values[i - 1][YAW]);
			}
		}

		SceneDef.CamKey first = keys.get(0);
		SceneDef.CamKey last = keys.get(n - 1);
		if (t <= first.t() || n == 1) {
			at(keys, 0, out);
			return;
		}
		if (t >= last.t()) {
			at(keys, n - 1, out);
			return;
		}
		int i = 0;
		while (i < n - 2 && keys.get(i + 1).t() <= t) {
			i++;
		}
		SceneDef.CamKey a = keys.get(i);
		SceneDef.CamKey b = keys.get(i + 1);
		float dt = b.t() - a.t();
		if (b.cut() || a.curve() == SceneDef.Curve.HOLD || dt <= 0) {
			at(keys, dt <= 0 ? i + 1 : i, out);
			return;
		}
		if (a.player() && b.player()) {
			out.free = false;
			return;
		}
		float u = a.ease().apply(MathHelper.clamp((t - a.t()) / dt, 0, 1));
		boolean smooth = a.curve() == SceneDef.Curve.SMOOTH;
		int prev = i - 1 >= 0 && !a.cut() && keys.get(i - 1).curve() != SceneDef.Curve.HOLD && a.t() > keys.get(i - 1).t() ? i - 1 : -1;
		int next = i + 2 < n && !keys.get(i + 2).cut() && b.curve() != SceneDef.Curve.HOLD && keys.get(i + 2).t() > b.t() ? i + 2 : -1;

		double x = channel(keys, PX, i, prev, next, u, smooth);
		double y = channel(keys, PY, i, prev, next, u, smooth);
		double z = channel(keys, PZ, i, prev, next, u, smooth);
		out.free = true;
		out.pos = new Vec3d(x, y, z);
		boolean lookA = a.look() || a.player();
		boolean lookB = b.look() || b.player();
		if (a.look() && b.look()) {
			// both keys look at something: follow the moving look point, aimed from where the camera really is
			Vec3d target = new Vec3d(channel(keys, TX, i, prev, next, u, smooth), channel(keys, TY, i, prev, next, u, smooth),
					channel(keys, TZ, i, prev, next, u, smooth));
			out.yaw = (float) yawTo(out.pos, target);
			out.pitch = (float) pitchTo(out.pos, target);
		} else {
			out.yaw = (float) channel(keys, YAW, i, prev, next, u, smooth && !(lookA ^ lookB));
			out.pitch = (float) channel(keys, PITCH, i, prev, next, u, smooth && !(lookA ^ lookB));
		}
		out.fov = (float) channel(keys, FOV, i, prev, next, u, smooth);
		out.roll = (float) channel(keys, ROLL, i, prev, next, u, smooth);
	}

	/** The camera exactly at key {@code i}. */
	private void at(List<SceneDef.CamKey> keys, int i, Shot out) {
		SceneDef.CamKey k = keys.get(i);
		if (k.player()) {
			out.free = false;
			return;
		}
		double[] v = values[i];
		out.free = true;
		out.pos = new Vec3d(v[PX], v[PY], v[PZ]);
		out.yaw = (float) v[YAW];
		out.pitch = (float) v[PITCH];
		out.fov = (float) v[FOV];
		out.roll = (float) v[ROLL];
	}

	/**
	 * One channel between keys i and i+1 at {@code u}: a straight line, or a Hermite curve whose tangents are the
	 * Catmull-Rom ones scaled by time, so that uneven key spacing keeps an even speed.
	 */
	private double channel(List<SceneDef.CamKey> keys, int c, int i, int prev, int next, float u, boolean smooth) {
		double p0 = values[i][c];
		double p1 = values[i + 1][c];
		if (!smooth) {
			return p0 + (p1 - p0) * u;
		}
		double t0 = keys.get(i).t();
		double t1 = keys.get(i + 1).t();
		double dt = t1 - t0;
		double m0 = prev >= 0 ? (p1 - values[prev][c]) * dt / (t1 - keys.get(prev).t()) : p1 - p0;
		double m1 = next >= 0 ? (values[next][c] - p0) * dt / (keys.get(next).t() - t0) : p1 - p0;
		double u2 = u * u;
		double u3 = u2 * u;
		return (2 * u3 - 3 * u2 + 1) * p0 + (u3 - 2 * u2 + u) * m0 + (-2 * u3 + 3 * u2) * p1 + (u3 - u2) * m1;
	}

	private static void set(double[] v, int at, Vec3d p) {
		v[at] = p.x;
		v[at + 1] = p.y;
		v[at + 2] = p.z;
	}

	static double yawTo(Vec3d from, Vec3d to) {
		double dx = to.x - from.x;
		double dz = to.z - from.z;
		if (dx * dx + dz * dz < 1e-10) {
			return 0;
		}
		return Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
	}

	static double pitchTo(Vec3d from, Vec3d to) {
		double dx = to.x - from.x;
		double dy = to.y - from.y;
		double dz = to.z - from.z;
		return -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
	}
}
