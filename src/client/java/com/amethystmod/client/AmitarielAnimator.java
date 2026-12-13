package com.amethystmod.client;

import com.amethystmod.entity.AmethystMob;
import com.amethystmod.entity.AmitarielEntity;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.model.ModelPart;
import net.minecraft.util.math.MathHelper;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

/**
 * Amitariel's keyframe animation (anim family "amitariel"): the "warrior" style in phase 1 and the "divine"
 * style in his true form. A port of the preview page tools/concepts/amitariel/app.js: the key tables come
 * from assets/amethystmod/anim/amitariel.json (written by export_anim.js), the idle, walk, root motion, extra
 * twirls and the secondary motion (cape, hair, skirt, robe, wings, ribbon, orbit, halo) are ported here.
 * <p>
 * The server says which move started and when ({@link AmethystMob#getActionStart()}); each move is mapped to
 * a clip so the blow in the clip lands on the tick the server releases the move. A clip plays its recovery
 * after the server's move is over. Nothing is allocated per frame.
 */
final class AmitarielAnimator {
	// pose channels: [pitch, yaw, roll, x, y, z] each (offsets in pixels, y + = down)
	private static final String[] CHANNELS = {"torso", "chest", "head", "arm_l", "arm_l_low", "arm_r", "arm_r_low",
			"leg_l", "leg_l_low", "leg_r", "leg_r_low", "sp", "spear", "wing_l", "wing_l_2", "wing_r", "wing_r_2",
			"cape", "cape_2", "cape_3", "hair", "hair_2", "skirt_f", "skirt_b", "skirt_l", "skirt_r",
			"robe", "robe_2", "robe_3", "tassel", "halo"};
	private static final int TORSO = 0, CHEST = 1, HEAD = 2, ARM_L = 3, ARM_L_LOW = 4, ARM_R = 5, ARM_R_LOW = 6,
			LEG_L = 7, LEG_L_LOW = 8, LEG_R = 9, LEG_R_LOW = 10, SP = 11, SPEAR = 12, WING_L = 13, WING_L_2 = 14,
			WING_R = 15, WING_R_2 = 16, CAPE = 17, CAPE_2 = 18, CAPE_3 = 19, HAIR = 20, HAIR_2 = 21, SKIRT_F = 22,
			SKIRT_B = 23, SKIRT_L = 24, SKIRT_R = 25, ROBE = 26, ROBE_2 = 27, ROBE_3 = 28, TASSEL = 29, HALO = 30;
	private static final int N = CHANNELS.length;
	private static final int SIZE = N * 6;

	private static final String[] CLIP_NAMES = {"melee", "thrust", "slam", "spin", "cast", "spread", "phase", "death"};
	private static final int MELEE = 0, THRUST = 1, SLAM = 2, SPIN = 3, CAST = 4, SPREAD = 5, PHASE = 6, DEATH = 7;

	private static final String[] EASES = {"io", "in", "out", "snap", "back", "lin"};
	private static final int IO = 0, IN = 1, OUT = 2, SNAP = 3, BACK = 4, LIN = 5;

	private static final float TAU = (float) (Math.PI * 2);
	/** Ticks over which the pose of an interrupted clip fades out. */
	private static final float FADE = 5.0f;
	/** The whirl lasts this long on the server (AmitarielEntity.Whirl: 48 or 64 ticks by phase). */
	private static final float SPIN_TICKS_1 = 48, SPIN_TICKS_2 = 64;
	/** Ticks of the leap in the air (AmitarielEntity.LEAP_TICKS). */
	private static final float LEAP_TICKS = 22;

	private record Clip(float dur, boolean hold, float ev, float[] times, int[] eases, float[][] poses) {
	}

	/** [0] warrior, [1] divine; loaded on first use. */
	private static Clip[][] styles;

	/** Where an entity's clip stands; kept on the entity ({@link AmitarielEntity#clientAnim}). */
	static final class State {
		int clip = -1;
		/** World time (with the partial tick) the clip time counts from. */
		double start;
		/** Clip time at {@link #start}. */
		float base;
		/** Clip ticks per real tick. */
		float rate = 1;
		/** When over 0: the first {@code windup} real ticks bring the clip to time {@code event}. */
		float windup;
		float event;
		/** While the server sustains the move (whirl, leap in the air) the clip waits at this time. */
		float cap = Float.NaN;
		int sustain = -1;
		/** The server moves him (the leap): the clip's own jump is left out. */
		boolean physical;
		/** His true form (phase 2): the divine style. */
		boolean divine;
		int seenAnim = -1;
		long seenStart = Long.MIN_VALUE;
		long swingAt = Long.MIN_VALUE;
		/** The pose of an interrupted clip, fading out. */
		final float[] fade = new float[SIZE];
		float fadeY;
		double fadeStart = -1.0e9;
	}

	private final ModelPart[] parts = new ModelPart[N];
	private final ModelPart handR;
	private final ModelPart orbit;
	private final ModelPart[] shards;
	// work buffers (rendering is single-threaded)
	private final float[] pose = new float[SIZE];
	private final float[] p1 = new float[SIZE];
	private final float[] p2 = new float[SIZE];
	private final float[] p4 = new float[SIZE];
	private final float[] p6 = new float[SIZE];
	/** The walk weight of the last {@link #primary} call. */
	private float walked;

	AmitarielAnimator(Map<String, ModelPart> byName) {
		for (int i = 0; i < N; i++) {
			parts[i] = byName.get(CHANNELS[i]);
		}
		handR = byName.get("hand_r");
		orbit = byName.get("orbit");
		int n = 0;
		while (byName.containsKey("orbit_" + n)) {
			n++;
		}
		shards = new ModelPart[n];
		for (int i = 0; i < n; i++) {
			shards[i] = byName.get("orbit_" + i);
		}
	}

	void apply(AmitarielEntity e, float limbAngle, float limbDistance, float age, float lookYaw, float lookPitch) {
		if (!(e.clientAnim instanceof State)) {
			e.clientAnim = new State();
		}
		State s = (State) e.clientAnim;
		boolean divine = e.getPhase() == 2;
		s.divine = divine;
		Clip[] set = clips()[divine ? 1 : 0];
		float tickDelta = age - e.age;
		double now = e.getWorld().getTime() + tickDelta;
		sync(e, s, set, divine, now);
		if (s.clip >= 0 && !set[s.clip].hold() && clipTime(s, now) > set[s.clip].dur() + 8) {
			s.clip = -1;
		}

		float walk = MathHelper.clamp(limbDistance * 1.4f, 0, 1);
		float[] P = pose;
		float y = primary(set, divine, s, age, now, walk, limbAngle, P);
		float move = walked * (divine ? 1.6f : 1.0f);
		float y1 = primary(set, divine, s, age - 1, now - 1, walk, limbAngle, p1);
		primary(set, divine, s, age - 2, now - 2, walk, limbAngle, p2);
		float y4 = primary(set, divine, s, age - 4, now - 4, walk, limbAngle, p4);
		primary(set, divine, s, age - 6, now - 6, walk, limbAngle, p6);
		float rise = (float) (e.getY() - e.prevY) * 16.0f;
		secondary(P, divine, age, move, (y1 - y4) / 3 + MathHelper.clamp(rise, -6, 6),
				Math.min(1.0f, Math.abs(MathHelper.wrapDegrees(e.bodyYaw - e.prevBodyYaw)) * MathHelper.RADIANS_PER_DEGREE));

		for (int i = 0; i < N; i++) {
			ModelPart part = parts[i];
			if (part == null) {
				continue;
			}
			int o = i * 6;
			part.pitch += P[o];
			part.yaw += P[o + 1];
			part.roll += P[o + 2];
			part.pivotX += P[o + 3];
			part.pivotY += P[o + 4];
			part.pivotZ += P[o + 5];
		}
		ModelPart head = parts[HEAD];
		if (head != null) {
			head.pitch += lookPitch;
			head.yaw += lookYaw * 0.8f;
		}
		// the spear keeps its own angle in the world, whatever the arm holding it does
		ModelPart spear = parts[SPEAR];
		if (spear != null) {
			spear.pitch = P[SP * 6] - (pitch(parts[TORSO]) + pitch(parts[CHEST]) + pitch(parts[ARM_R]) + pitch(parts[ARM_R_LOW])
					+ pitch(handR));
		}
		if (parts[TORSO] != null) {
			parts[TORSO].pivotY -= y;
		}
		if (orbit != null) {
			orbit.pivotY -= y;
			orbitPose(s, divine, age, now);
		}
	}

	private static float pitch(ModelPart part) {
		return part == null ? 0 : part.pitch;
	}

	// ------------------------------------------------------------------ which clip plays

	private void sync(AmitarielEntity e, State s, Clip[] set, boolean divine, double now) {
		boolean active = e.getAction() > 0;
		int anim = e.getAnim();
		long start = e.getActionStart();
		if (active && (anim != s.seenAnim || start != s.seenStart)) {
			s.seenAnim = anim;
			s.seenStart = start;
			begin(s, set, divine, anim, start, (float) (e.getActionEnd() - start), now);
		}
		if (s.sustain >= 0 && (!active || anim != s.sustain)) {
			// the server's move is over: the clip goes on from where it waited
			reanchor(s, now, clipTime(s, now));
		}
		// melee: the server swings his arm (MeleeAttackGoal) when the blow lands
		if (!active && e.handSwinging) {
			long at = e.getWorld().getTime() - e.handSwingTicks;
			if (Math.abs(at - s.swingAt) > 1) {
				s.swingAt = at;
				start(s, set, MELEE, at, 2, set[MELEE].ev(), now);
			}
		}
	}

	/** Maps a move of the server to a clip. Wind-ups release {@code total - 8} ticks after they start. */
	private void begin(State s, Clip[] set, boolean divine, int anim, long at, float total, double now) {
		float release = total - 8;
		float spinOn = divine ? 8 : 10, spinOff = divine ? 42 : 32;
		float lift = divine ? 8 : 11, air = divine ? 32 : 30, land = divine ? 35 : 32;
		switch (anim) {
			case AmethystMob.ANIM_THRUST -> start(s, set, THRUST, at, release, set[THRUST].ev(), now);
			case AmethystMob.ANIM_CAST -> start(s, set, CAST, at, release, set[CAST].ev(), now);
			case AmitarielEntity.ANIM_WHIRL -> start(s, set, SPIN, at, release, spinOn, now);
			case AmethystMob.ANIM_SPIN -> {
				if (s.clip != SPIN) {
					start(s, set, SPIN, at, 0, 0, now);
				}
				sustain(s, at, spinOn, spinOff, (spinOff - spinOn) / (divine ? SPIN_TICKS_2 : SPIN_TICKS_1), anim);
			}
			case AmitarielEntity.ANIM_LEAP -> {
				start(s, set, SLAM, at, release, lift, now);
				s.physical = true;
			}
			case AmitarielEntity.ANIM_LEAP_AIR -> {
				if (s.clip != SLAM) {
					start(s, set, SLAM, at, 0, 0, now);
				}
				s.physical = true;
				sustain(s, at, lift, air, (air - lift) / LEAP_TICKS, anim);
			}
			case AmitarielEntity.ANIM_LEAP_LAND -> {
				if (s.clip != SLAM) {
					start(s, set, SLAM, at, 0, 0, now);
				}
				s.physical = true;
				reanchor(s, at, land);
			}
			case AmitarielEntity.ANIM_PILLARS -> start(s, set, SLAM, at, release, set[SLAM].ev(), now);
			case AmitarielEntity.ANIM_STORM -> start(s, set, SPREAD, at, release, set[SPREAD].ev(), now);
			case AmitarielEntity.ANIM_BLINK -> start(s, set, MELEE, at, release, set[MELEE].ev(), now);
			case AmitarielEntity.ANIM_INTRO -> start(s, set, SPREAD, at, total, set[SPREAD].dur(), now);
			case AmitarielEntity.ANIM_TRANSFORM -> start(s, set, PHASE, at, total - 2, set[PHASE].ev(), now);
			case AmethystMob.ANIM_KNEEL -> start(s, set, DEATH, at, 0, 0, now);
			default -> {
				// ANIM_SPREAD after the spears are summoned: the cast plays on
			}
		}
	}

	/** Starts a clip; the pose of the one it interrupts fades out. */
	private void start(State s, Clip[] set, int clip, double at, float windup, float event, double now) {
		float w = fadeWeight(s, now);
		for (int i = 0; i < SIZE; i++) {
			s.fade[i] *= w;
		}
		s.fadeY *= w;
		if (s.clip >= 0) {
			Clip old = set[s.clip];
			float t = clipTime(s, now);
			addKeys(old, old.hold() ? Math.max(t, 0) : MathHelper.clamp(t, 0, old.dur()), s.fade);
			if (t >= 0) {
				s.fadeY += root(s.clip, Math.min(t, old.dur()), s.divine, s.physical);
			}
		}
		s.fadeStart = now;
		s.clip = clip;
		s.start = at;
		s.base = 0;
		s.rate = 1;
		s.windup = Math.max(0, windup);
		s.event = event;
		s.cap = Float.NaN;
		s.sustain = -1;
		s.physical = false;
	}

	/** The same clip goes on from {@code base}, in real time. */
	private static void reanchor(State s, double at, float base) {
		s.start = at;
		s.base = base;
		s.rate = 1;
		s.windup = 0;
		s.cap = Float.NaN;
		s.sustain = -1;
	}

	/** While the server's move {@code anim} runs, the clip moves slowly from {@code from} and waits at {@code cap}. */
	private static void sustain(State s, double at, float from, float cap, float rate, int anim) {
		reanchor(s, at, from);
		s.rate = rate;
		s.cap = cap;
		s.sustain = anim;
	}

	private static float clipTime(State s, double real) {
		double e = real - s.start;
		double v = s.windup > 0 ? (e < s.windup ? s.event * e / s.windup : s.event + (e - s.windup)) : e;
		float t = s.base + (float) v * s.rate;
		return Float.isNaN(s.cap) ? t : Math.min(t, s.cap);
	}

	private static float fadeWeight(State s, double real) {
		double d = real - s.fadeStart;
		return d <= 0 ? 1 : d >= FADE ? 0 : (float) (1 - d / FADE);
	}

	// ------------------------------------------------------------------ the pose

	/** Idle, walk, clip and the fading clip at time {@code t} (entity age) / {@code real} (world time). Returns the lift. */
	private float primary(Clip[] set, boolean divine, State s, float t, double real, float walk, float limbAngle, float[] P) {
		Arrays.fill(P, 0);
		Clip clip = s.clip >= 0 ? set[s.clip] : null;
		float ct = clip == null ? 0 : clipTime(s, real);
		float busy = clip == null ? 0 : clamp01(ct / 4) * (clip.hold() ? 1 : clamp01((clip.dur() - ct) / 6));
		float hover = divine && s.clip == DEATH ? 1 - io(clamp01((ct - 10) / 30)) : 1;
		float y = (divine ? idleDivine(P, t) : idleWarrior(P, t)) * hover;
		float w = walk * (1 - busy);
		walked = w;
		if (w > 0) {
			y += divine ? walkDivine(P, t, w) : walkWarrior(P, limbAngle * 0.5f, w);
		}
		if (clip != null) {
			addKeys(clip, clip.hold() ? Math.max(ct, 0) : MathHelper.clamp(ct, 0, clip.dur()), P);
			if (ct >= 0 && (ct <= clip.dur() || clip.hold())) {
				y += root(s.clip, Math.min(ct, clip.dur()), divine, s.physical);
			}
			if (ct >= 0 && ct <= clip.dur()) {
				extra(s.clip, ct, divine, P);
			}
		}
		float f = fadeWeight(s, real);
		if (f > 0) {
			for (int i = 0; i < SIZE; i++) {
				P[i] += s.fade[i] * f;
			}
			y += s.fadeY * f;
		}
		return y;
	}

	private static float idleWarrior(float[] P, float t) {
		float b = MathHelper.sin(t * 0.09f);
		P[TORSO * 6 + 4] += 0.35f * b;
		add(P, CHEST, -0.035f * b, 0, 0);
		add(P, HEAD, 0.04f + 0.02f * b, 0.18f * MathHelper.sin(t * 0.017f) * MathHelper.sin(t * 0.005f), 0);
		add(P, ARM_L, 0.04f * b, 0, -0.07f - 0.03f * b);
		add(P, ARM_R, -0.12f, 0, 0.07f + 0.03f * b);
		add(P, ARM_R_LOW, -0.35f, 0, 0);
		add(P, ARM_L_LOW, -0.18f, 0, 0);
		add(P, LEG_L, -0.06f, 0, -0.06f);
		add(P, LEG_R, 0.06f, 0, 0.06f);
		add(P, LEG_L_LOW, 0.08f, 0, 0);
		add(P, LEG_R_LOW, 0.08f, 0, 0);
		add(P, SP, 0.25f, 0, 0);
		return 0;
	}

	private static float idleDivine(float[] P, float t) {
		float b = MathHelper.sin(t * 0.06f);
		add(P, CHEST, -0.05f * b, 0, 0.03f * MathHelper.sin(t * 0.04f));
		add(P, HEAD, -0.06f, 0.1f * MathHelper.sin(t * 0.02f), 0.07f * MathHelper.sin(t * 0.03f));
		add(P, ARM_L, -0.15f, 0, -0.28f - 0.06f * b);
		add(P, ARM_L_LOW, -0.35f, 0, 0);
		add(P, ARM_R, -0.2f, 0, 0.2f + 0.05f * b);
		add(P, ARM_R_LOW, -0.45f, 0, 0);
		add(P, LEG_L, 0.1f + 0.05f * b, 0, -0.03f);
		add(P, LEG_R, 0.02f - 0.03f * b, 0, 0.03f);
		add(P, LEG_L_LOW, 0.35f, 0, 0);
		add(P, LEG_R_LOW, 0.5f, 0, 0);
		add(P, SPEAR, 0, 0.25f * MathHelper.sin(t * 0.03f), 0);
		add(P, SP, 0.15f, 0, 0);
		return 4 + 1.6f * b;
	}

	/** Heavy steps; {@code f} is the stride phase. */
	private static float walkWarrior(float[] P, float f, float w) {
		float s = MathHelper.sin(f), c = MathHelper.cos(f);
		add(P, LEG_L, -0.75f * s * w, 0, 0);
		add(P, LEG_R, 0.75f * s * w, 0, 0);
		add(P, LEG_L_LOW, (0.1f + 0.95f * Math.max(0, c)) * w, 0, 0);
		add(P, LEG_R_LOW, (0.1f + 0.95f * Math.max(0, -c)) * w, 0, 0);
		add(P, ARM_L, 0.5f * s * w, 0, 0);
		add(P, ARM_R, -0.18f * s * w, 0, 0);
		add(P, ARM_L_LOW, -0.25f * Math.max(0, -s) * w, 0, 0);
		add(P, TORSO, 0.08f * w, 0.07f * s * w, 0);
		P[TORSO * 6 + 4] += (1.1f * Math.abs(s) - 0.6f) * w;
		add(P, CHEST, 0, -0.12f * s * w, 0.03f * c * w);
		add(P, HEAD, -0.05f * w, 0.08f * s * w, 0);
		return 0;
	}

	/** He does not walk in his true form: he glides, leaning forward, the spear held level. */
	private static float walkDivine(float[] P, float t, float w) {
		float s = MathHelper.sin(t * 0.18f);
		add(P, TORSO, 0.2f * w, 0.05f * s * w, 0);
		add(P, CHEST, 0.05f * w, -0.06f * s * w, 0);
		add(P, LEG_L, (0.35f + 0.08f * s) * w, 0, 0);
		add(P, LEG_R, (0.42f - 0.08f * s) * w, 0, 0);
		add(P, LEG_L_LOW, 0.35f * w, 0, 0);
		add(P, LEG_R_LOW, 0.45f * w, 0, 0);
		add(P, ARM_L, 0.35f * w, 0, -0.25f * w);
		add(P, ARM_R, 0.15f * w, 0, 0.2f * w);
		add(P, HEAD, -0.15f * w, 0, 0);
		P[SPEAR * 6 + 1] *= 1 - w;
		P[SPEAR * 6 + 2] += -0.2f * w;
		return 2 * w;
	}

	/** The clip's lift of the whole body, in pixels. */
	private static float root(int clip, float t, boolean divine, boolean physical) {
		switch (clip) {
			case SLAM -> {
				return divine ? (physical ? 0 : leap(t, 6, 36, 46)) - (t > 34 && t < 44 ? 4 : 0) : physical ? 0 : leap(t, 10, 33, 30);
			}
			case SPIN -> {
				return divine ? leap(t, 4, 46, 6) : 0;
			}
			case SPREAD -> {
				if (divine) {
					return 14 * io(clamp01(t / 30)) * (t < 74 ? 1 : 1 - io(clamp01((t - 74) / 16)));
				}
				return t < 20 ? 0 : t < 32 ? 9 * out((t - 20) / 12) : t < 66 ? 9 + MathHelper.sin((t - 32) * 0.15f) * 1.2f
						: 9 * (1 - io(clamp01((t - 66) / 14)));
			}
			case PHASE -> {
				float y = t < 30 ? 0 : t < 50 ? 4 * io((t - 30) / 20) : t < 58 ? 4 + 8 * out((t - 50) / 8)
						: t < 96 ? 12 + MathHelper.sin((t - 58) * 0.12f) * 1.5f : 12 * (1 - io(clamp01((t - 96) / 14)));
				return divine ? y * 1.6f : y;
			}
			default -> {
				return 0;
			}
		}
	}

	/** Spear twirls and trembling on top of the keys. */
	private static void extra(int clip, float t, boolean divine, float[] P) {
		switch (clip) {
			case THRUST -> {
				if (divine && t > 0 && t < 11) {
					P[SP * 6] += TAU * io(t / 11);
				}
			}
			case SLAM -> {
				if (divine && t > 8 && t < 30) {
					P[SP * 6] += TAU * io((t - 8) / 22);
				}
			}
			case SPIN -> {
				if (divine && t > 4 && t < 44) {
					P[SPEAR * 6 + 1] += TAU * 4 * io((t - 4) / 40);
				}
			}
			case PHASE -> {
				float a = t > 4 && t < 30 ? 0.07f : t > 30 && t < 50 ? 0.12f * (t - 30) / 20 : 0;
				if (a > 0) {
					tremble(P, CHEST, t + 5, a);
					tremble(P, HEAD, t + 4, a);
					tremble(P, ARM_L, t + 5, a);
					tremble(P, ARM_R, t + 5, a);
				}
			}
			case DEATH -> {
				if (!divine && t > 30) {
					float a = 0.02f * Math.max(0, 1 - (t - 30) / 50);
					tremble(P, CHEST, t, a);
					tremble(P, HEAD, t, a);
				}
			}
			default -> {
			}
		}
	}

	/**
	 * Hanging parts follow the body a few ticks late: when the body bends forward by θ they turn back by −θ,
	 * taken from the pose 2, 4 and 6 ticks ago, so they lag and swing.
	 */
	private void secondary(float[] P, boolean divine, float t, float move, float vy, float spin) {
		float sw = divine ? 1.8f : 1.0f, capeGain = divine ? 1.4f : 1.0f;
		float bp2 = bodyPitch(p2), bp4 = bodyPitch(p4), bp6 = bodyPitch(p6);
		float c1 = -bp2 * 0.9f + move * 0.35f * capeGain - vy * 0.05f + spin * 1.8f + wave(t, 0, sw);
		P[CAPE * 6] += Math.max(-0.12f, c1);
		P[CAPE_2 * 6] += Math.max(-0.05f, -(bp4 - bp2) * 0.7f + move * 0.18f + spin * 0.6f - vy * 0.02f + wave(t, 1, sw));
		P[CAPE_3 * 6] += Math.max(-0.05f, -(bp6 - bp4) * 0.7f + move * 0.12f + spin * 0.4f - vy * 0.02f + wave(t, 2, sw));
		float hp2 = bp2 + p2[HEAD * 6], hp4 = bp4 + p4[HEAD * 6];
		add(P, HAIR, Math.max(-0.1f, -hp2 * 0.85f + move * 0.25f - vy * 0.04f + wave(t, 0.5f, sw) * 0.6f), 0, p2[HEAD * 6 + 2] * -0.5f);
		P[HAIR_2 * 6] += Math.max(0, -(hp4 - hp2) * 0.6f) + wave(t, 1.5f, sw) * 0.6f;
		float ll = P[LEG_L * 6], lr = P[LEG_R * 6], tp = -p2[TORSO * 6] * 0.7f;
		P[SKIRT_F * 6] += Math.min(0, Math.min(ll, lr)) * 0.8f + Math.min(0, tp) + wave(t, 0.3f, sw) * 0.3f;
		P[SKIRT_B * 6] += Math.max(0, Math.max(ll, lr)) * 0.8f + Math.max(0, tp) + move * 0.1f + spin * 0.8f + wave(t, 0.6f, sw) * 0.3f;
		P[SKIRT_L * 6 + 2] += -spin * 0.6f + Math.min(0, P[LEG_L * 6 + 2]);
		P[SKIRT_R * 6 + 2] += spin * 0.6f + Math.max(0, P[LEG_R * 6 + 2]);
		float r1 = -bp2 * 0.6f + move * 0.45f - vy * 0.04f + spin * 0.5f;
		P[ROBE * 6] += r1 * 0.5f + wave(t, 0, sw) * 0.6f;
		P[ROBE_2 * 6] += -(bp4 - bp2) * 0.5f + r1 * 0.3f + wave(t, 1, sw) * 0.8f;
		P[ROBE_3 * 6] += r1 * 0.3f + wave(t, 2, sw);
		add(P, TASSEL, MathHelper.sin(t * 0.17f) * 0.25f + (p2[ARM_R * 6] - P[ARM_R * 6]) * 0.8f, 0, MathHelper.sin(t * 0.13f) * 0.2f);
		float beatL = MathHelper.sin(t * 0.07f), beatR = MathHelper.sin(t * 0.07f - 0.2f), beat2 = MathHelper.sin(t * 0.07f - 0.8f);
		P[WING_L * 6 + 2] += 0.06f * beatL - vy * 0.04f;
		P[WING_R * 6 + 2] -= 0.06f * beatR - vy * 0.04f;
		P[WING_L_2 * 6 + 2] += 0.08f * beat2 - vy * 0.05f;
		P[WING_R_2 * 6 + 2] -= 0.08f * beat2 - vy * 0.05f;
		P[HALO * 6 + 2] += (t * 0.02f) % TAU;
	}

	/** The shards circle him, faster and wider while he casts or whirls. */
	private void orbitPose(State s, boolean divine, float t, double now) {
		float ct = s.clip >= 0 ? clipTime(s, now) : 0;
		float boost = divine && s.clip == CAST && ct > 8 && ct < 32 ? MathHelper.sin((float) Math.PI * (ct - 8) / 24) : 0;
		// one whole extra turn on a cast: the circle looks the same after it, so nothing jumps when the clip ends
		float cast = s.clip == CAST ? TAU * io(clamp01((ct - 4) / 24)) : 0;
		float angle = (t * 0.035f) % TAU + cast + boost;
		float wide = s.clip == SPIN ? 0.5f * clamp01((ct - 6) / 3) * clamp01((40 - ct) / 3) : 0;
		float r = 1 + boost * 0.5f + wide;
		orbit.yaw += angle;
		for (int i = 0; i < shards.length; i++) {
			ModelPart shard = shards[i];
			shard.pivotX *= r;
			shard.pivotZ *= r;
			shard.pivotY += MathHelper.sin(angle * 3 + i * 2.1f) * 1.5f;
			shard.yaw += angle * 2;
		}
	}

	// ------------------------------------------------------------------ helpers

	private static float bodyPitch(float[] q) {
		return q[TORSO * 6] + q[CHEST * 6];
	}

	private static float wave(float t, float k, float sw) {
		return MathHelper.sin(t * 0.11f - k * 0.9f) * 0.05f * sw + MathHelper.sin(t * 0.23f - k * 1.3f) * 0.02f * sw;
	}

	private static void add(float[] P, int ch, float pitch, float yaw, float roll) {
		int o = ch * 6;
		P[o] += pitch;
		P[o + 1] += yaw;
		P[o + 2] += roll;
	}

	private static void tremble(float[] P, int ch, float t, float a) {
		add(P, ch, MathHelper.sin(t * 2.7f) * a, MathHelper.sin(t * 3.3f + 1) * a * 0.6f, MathHelper.sin(t * 2.1f + 2) * a);
	}

	private static float leap(float t, float t0, float t1, float h) {
		return t > t0 && t < t1 ? h * MathHelper.sin((float) Math.PI * (t - t0) / (t1 - t0)) : 0;
	}

	private static float clamp01(float v) {
		return MathHelper.clamp(v, 0, 1);
	}

	private static float io(float u) {
		return u * u * (3 - 2 * u);
	}

	private static float out(float u) {
		float v = 1 - u;
		return 1 - v * v * v;
	}

	private static float ease(int e, float u) {
		switch (e) {
			case IN -> {
				return u * u * u;
			}
			case OUT -> {
				return out(u);
			}
			case SNAP -> {
				float v = 1 - u;
				return 1 - v * v * v * v * v;
			}
			case BACK -> {
				float s = 2.2f, v = u - 1;
				return 1 + (s + 1) * v * v * v + s * v * v;
			}
			case LIN -> {
				return u;
			}
			default -> {
				return io(u);
			}
		}
	}

	/** Adds the clip's keyframe pose at time {@code t}. */
	private static void addKeys(Clip c, float t, float[] P) {
		float[] times = c.times();
		int n = times.length;
		float[] a = c.poses()[0], b = a;
		float u = 0;
		if (t > times[0]) {
			a = b = c.poses()[n - 1];
			for (int i = 0; i < n - 1; i++) {
				if (t <= times[i + 1]) {
					a = c.poses()[i];
					b = c.poses()[i + 1];
					u = ease(c.eases()[i + 1], clamp01((t - times[i]) / (times[i + 1] - times[i])));
					break;
				}
			}
		}
		for (int k = 0; k < SIZE; k++) {
			P[k] += a[k] + (b[k] - a[k]) * u;
		}
	}

	// ------------------------------------------------------------------ loading

	private static Clip[][] clips() {
		if (styles == null) {
			styles = load();
		}
		return styles;
	}

	private static Clip[][] load() {
		String path = "/assets/amethystmod/anim/amitariel.json";
		try (InputStream in = AmitarielAnimator.class.getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException("Missing animation " + path);
			}
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			return new Clip[][]{style(root.getAsJsonObject("warrior")), style(root.getAsJsonObject("divine"))};
		} catch (IOException ex) {
			throw new IllegalStateException("Cannot read " + path, ex);
		}
	}

	private static Clip[] style(JsonObject json) {
		Clip[] out = new Clip[CLIP_NAMES.length];
		for (int c = 0; c < CLIP_NAMES.length; c++) {
			JsonObject clip = json.getAsJsonObject(CLIP_NAMES[c]);
			JsonArray keys = clip.getAsJsonArray("keys");
			float[] times = new float[keys.size()];
			int[] eases = new int[keys.size()];
			float[][] poses = new float[keys.size()][SIZE];
			for (int k = 0; k < keys.size(); k++) {
				JsonObject key = keys.get(k).getAsJsonObject();
				times[k] = key.get("t").getAsFloat();
				eases[k] = Math.max(0, Arrays.asList(EASES).indexOf(key.get("e").getAsString()));
				for (Map.Entry<String, JsonElement> e : key.getAsJsonObject("p").entrySet()) {
					int ch = Arrays.asList(CHANNELS).indexOf(e.getKey());
					if (ch < 0) {
						throw new IllegalStateException("Unknown part " + e.getKey() + " in clip " + CLIP_NAMES[c]);
					}
					JsonArray v = e.getValue().getAsJsonArray();
					for (int i = 0; i < Math.min(6, v.size()); i++) {
						poses[k][ch * 6 + i] = v.get(i).getAsFloat();
					}
				}
			}
			out[c] = new Clip(clip.get("dur").getAsFloat(), clip.get("hold").getAsBoolean(), clip.get("ev").getAsFloat(),
					times, eases, poses);
		}
		return out;
	}
}
