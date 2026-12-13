package com.amethystmod.client;

import com.amethystmod.entity.AmethystMob;
import com.amethystmod.entity.HeartEntity;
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
import java.util.HashMap;
import java.util.Map;

/**
 * The Amethyst Heart's animation (anim family "heart"): the "ritual" style of the preview page
 * tools/concepts/heart/app.js. One heavy slow beat, the armour plates open like an iris, and the rings and runes
 * move into a formation for each attack. The key tables come from assets/amethystmod/anim/amethyst_heart.json
 * (written by export_anim.js); the rig that turns the channels into a pose is ported here.
 * <p>
 * Every clip drives a few scalar channels (lift, size, squash, plates open, beat rate, ring speed and tilt...).
 * The server says which attack started and when ({@link AmethystMob#getActionStart()}); the clip plays from
 * there and runs its recovery after the attack is over. The open window (the weak points can be hit) is a
 * second clip played on top, timed by {@link HeartEntity#getOpenTime()}. The beat phase and the ring angle are
 * integrals of their speed channels, kept on the entity, so a change of speed never makes them jump.
 * <p>
 * The hit boxes of the weak points stand at fixed places, so the open clip barely moves the body.
 * Nothing is allocated per frame.
 */
final class HeartAnimator {
	private static final String[] CHANNELS = {"lift", "sz", "sq", "shiver", "open", "rate", "amp", "glow", "tilt", "ring",
			"ringTilt", "ringR", "ringY", "runeR", "runeY", "runeAng", "vein"};
	private static final int LIFT = 0, SZ = 1, SQ = 2, SHIVER = 3, OPEN = 4, RATE = 5, AMP = 6, GLOW = 7, TILT = 8,
			RING = 9, RING_TILT = 10, RING_R = 11, RING_Y = 12, RUNE_R = 13, RUNE_Y = 14, RUNE_ANG = 15, VEIN = 16;
	private static final int NC = CHANNELS.length;

	private static final String[] EASES = {"io", "in", "out", "snap", "back", "lin"};
	private static final int IO = 0, IN = 1, OUT = 2, SNAP = 3, BACK = 4, LIN = 5;

	private static final float TAU = (float) (Math.PI * 2);
	/** Ticks over which the channels of an interrupted clip fade into the new one. */
	private static final float FADE = 6.0f;
	/** The open clip holds at this time while the Heart stays open, and plays on from here when it closes. */
	private static final float OPEN_HOLD = 78;
	/** The shots of the volley (HeartEntity.volley). */
	private static final int[] VOLLEY_SHOTS = {8, 14, 20, 26, 32, 38, 44};
	/** The death beam locks on at this tick of its clip; on the server it locks earlier in later phases. */
	private static final float BEAM_LOCK = 40;
	/** How far the runes float from the middle, in model pixels (the model places them there too). */
	private static final float RUNE_RADIUS = 22;

	private record Track(float[] times, int[] eases, float[][] values) {
	}

	/** len: how long the server plays the act; dur: the clip with its recovery; loop: the part stretched to fit. */
	private record Clip(String name, float len, float dur, boolean hold, float loopA, float loopB, Track[] tracks) {
	}

	private static Map<String, Clip> clips;
	private static float period, ringBase, squash, runeOrbit, beatK, glowBeat;

	/** Where an entity's animation stands; kept on the entity ({@link HeartEntity#clientAnim}). */
	static final class State {
		double last = Double.NaN;
		/** The beat phase (1 = one beat) and the ring angle: integrals of their speeds. */
		double phase;
		double ringAngle;
		/** The turns of the runes left by finished clips. */
		float runeTurn;
		int seenAnim = Integer.MIN_VALUE;
		long seenStart = Long.MIN_VALUE;
		Clip clip;
		long start;
		/** How long the server plays this act. */
		float span;
		int stage;
		/** The channels of the clip that was cut short, fading out. */
		final float[] fade = new float[NC];
		double fadeStart = -1.0e9;
		/** The clip channels of the last frame (what a cut-short clip fades from). */
		final float[] lastMove = new float[NC];
	}

	private final ModelPart core;
	private final ModelPart ring1;
	private final ModelPart ring2;
	private final ModelPart arch;
	private final ModelPart[] platesF = new ModelPart[8];
	private final ModelPart[] platesB = new ModelPart[8];
	private final ModelPart[] nodes = new ModelPart[4];
	private final ModelPart[] shells = new ModelPart[4];
	private final ModelPart[] weak2 = new ModelPart[4];
	private final ModelPart[] caps2 = new ModelPart[4];
	private final ModelPart[] weak3 = new ModelPart[4];
	private final ModelPart[] caps3 = new ModelPart[4];
	private final ModelPart[] runes = new ModelPart[4];
	private final ModelPart[] aortas = new ModelPart[3];
	private final ModelPart[] veins = new ModelPart[6];
	private final ModelPart[] veinTips = new ModelPart[6];
	private final ModelPart[] shards1;
	private final ModelPart[] shards2;
	// work buffers (rendering is single-threaded)
	private final float[] move = new float[NC];
	private final float[] open = new float[NC];
	private final float[] ch = new float[NC];

	/** The order the plates open in (by index), each a little after the one before. */
	private static final int[] PLATE_ORDER = {0, 3, 5, 1, 6, 2, 4, 7};
	private static final int[] PLATE_COL = {-1, -1, -1, 0, 0, 1, 1, 1};
	private static final int[] PLATE_ROW = {-1, 0, 1, -1, 1, -1, 0, 1};
	private static final float[] PLATE_LAG = new float[8];

	static {
		for (int k = 0; k < 8; k++) {
			PLATE_LAG[PLATE_ORDER[k]] = k * 1.3f;
		}
	}

	HeartAnimator(Map<String, ModelPart> byName) {
		core = byName.get("core");
		ring1 = byName.get("spin_ring");
		ring2 = byName.get("spin_ring2");
		arch = byName.get("aorta_0_arch");
		for (int i = 0; i < 8; i++) {
			platesF[i] = byName.get("plate_f_" + i);
			platesB[i] = byName.get("plate_b_" + i);
		}
		for (int i = 0; i < 4; i++) {
			nodes[i] = byName.get("node_" + i);
			shells[i] = byName.get("node_shell_" + i);
			weak2[i] = byName.get("weak2_" + i);
			caps2[i] = byName.get("weak2_cap_" + i);
			weak3[i] = byName.get("weak3_" + i);
			caps3[i] = byName.get("weak3_cap_" + i);
			runes[i] = byName.get("rune_" + i);
		}
		for (int i = 0; i < 3; i++) {
			aortas[i] = byName.get("aorta_" + i);
		}
		for (int i = 0; i < 6; i++) {
			veins[i] = byName.get("sway_vein_" + i);
			veinTips[i] = byName.get("sway_vein_" + i + "_b");
		}
		shards1 = numbered(byName, "ring_shard_");
		shards2 = numbered(byName, "ring2_shard_");
	}

	private static ModelPart[] numbered(Map<String, ModelPart> byName, String prefix) {
		int n = 0;
		while (byName.containsKey(prefix + n)) {
			n++;
		}
		ModelPart[] out = new ModelPart[n];
		for (int i = 0; i < n; i++) {
			out[i] = byName.get(prefix + i);
		}
		return out;
	}

	/** Poses the Heart; returns how bright its glow layer is (0..1). */
	float apply(HeartEntity e, float age) {
		Map<String, Clip> set = clips();
		if (!(e.clientAnim instanceof State)) {
			e.clientAnim = new State();
		}
		State s = (State) e.clientAnim;
		float tickDelta = age - e.age;
		double now = e.getWorld().getTime() + tickDelta;
		int stage = e.getStage();
		sync(e, s, set, now);

		// the attack (or awakening, rage, death) clip, faded in from a clip it cut short
		Arrays.fill(move, 0);
		float t = 0;
		if (s.clip != null) {
			t = clipTime(s, (float) (now - s.start));
			if (!s.clip.hold() && t > s.clip.dur()) {
				s.runeTurn += value(s.clip, RUNE_ANG, s.clip.dur());
				s.clip = null;
			} else {
				eval(s.clip, t, move);
				if (s.clip.name().equals("volley")) {
					volley(t, move);
				}
			}
		}
		float fadeIn = smooth((float) (now - s.fadeStart) / FADE);
		if (fadeIn < 1) {
			for (int c = 0; c < NC; c++) {
				move[c] = s.fade[c] + (move[c] - s.fade[c]) * fadeIn;
			}
		}
		System.arraycopy(move, 0, s.lastMove, 0, NC);

		// the open window, on top
		Arrays.fill(open, 0);
		float tOpen = openTime(e, tickDelta);
		Clip openClip = set.get("open");
		if (tOpen >= 0) {
			eval(openClip, tOpen, open);
		}
		for (int c = 0; c < NC; c++) {
			ch[c] = move[c] + open[c];
		}

		// the beat and the rings run on the integrals of their speeds
		double dt = now - s.last;
		if (dt > 0 && dt < 3) {
			s.phase += dt * Math.max(0, 1 + ch[RATE]) / period;
			s.ringAngle += dt * (ringBase + ch[RING]);
		}
		if (!(dt <= 0)) {
			s.last = now;
		}
		s.phase -= Math.floor(s.phase);
		s.ringAngle %= Math.PI * 2;
		float phase = (float) s.phase;
		float amp = Math.max(0, 1 + ch[AMP]);
		float beat = beat(phase) * amp;
		float alive = MathHelper.clamp(1 + ch[RATE], 0, 1);

		// the core: size, a beat that squeezes it, squash, lift, shiver, a slow twist
		if (core != null) {
			float sz = (1 + ch[SZ]) * (1 - beatK * beat);
			float sq = ch[SQ] * squash + 0.02f * beat * squash;
			core.xScale = sz * (1 + sq * 0.5f);
			core.yScale = sz * (1 - sq);
			core.zScale = sz * (1 + sq * 0.5f);
			core.pivotY += ch[LIFT] + MathHelper.sin(age * 0.05f) * 1.2f * alive;
			float sh = ch[SHIVER];
			if (sh != 0) {
				core.pivotX += MathHelper.sin(age * 3.1f) * sh;
				core.pivotY += MathHelper.sin(age * 2.3f) * sh * 0.3f;
				core.pivotZ += MathHelper.cos(age * 2.7f) * sh;
			}
			core.pitch += ch[TILT];
			core.yaw += MathHelper.sin(age * 0.013f) * 0.05f;
		}

		// which parts this phase has
		for (int i = 0; i < 8; i++) {
			boolean gone = plateGone(stage, i);
			show(platesF[i], !gone);
			show(platesB[i], !gone);
		}
		for (int i = 0; i < 4; i++) {
			show(nodes[i], stage <= 1);
			show(shells[i], stage <= 1);
			show(weak2[i], stage == 2);
			show(caps2[i], stage == 2);
			show(weak3[i], stage >= 3);
			show(caps3[i], stage == 3);
		}
		float opened = ch[OPEN];
		if (stage >= 4) {
			opened = Math.max(opened, 1);
		}
		weakPoints(opened, age, beat);

		// the plates open like an iris, one after another, and breathe with the beat
		for (int i = 0; i < 8; i++) {
			float lag = PLATE_LAG[i];
			float o = 0;
			if (s.clip != null) {
				o += value(s.clip, OPEN, clipTime(s, (float) (now - s.start) - lag));
			}
			if (fadeIn < 1) {
				o = s.fade[OPEN] + (o - s.fade[OPEN]) * fadeIn;
			}
			if (tOpen >= 0) {
				o += value(openClip, OPEN, tOpen - lag);
			}
			if (stage >= 4) {
				o = Math.max(o, 1);
			}
			int col = PLATE_COL[i], row = PLATE_ROW[i];
			float len = MathHelper.sqrt(col * col + row * row);
			float roll = o * 0.45f * (col == 0 ? 1 : col) * (row == 0 ? 1 : row);
			plate(platesF[i], col / len * o * 3.2f, -row / len * o * 3.2f, -(o * 1.6f + 0.2f * beat), roll);
			plate(platesB[i], col / len * o * 3.2f, -row / len * o * 3.2f, o * 1.6f + 0.2f * beat, -roll);
		}

		// the vessels pump one after another, a wave running up from the body
		for (int i = 0; i < 3; i++) {
			ModelPart a = aortas[i];
			if (a != null) {
				float p = beatAt(phase, 0.06f + i * 0.05f) * amp;
				a.xScale = 1 + 0.14f * p;
				a.yScale = 1 + 0.04f * p;
				a.zScale = 1 + 0.14f * p;
				a.pitch += 0.04f * p;
			}
		}
		if (arch != null) {
			arch.roll -= 0.06f * beatAt(phase, 0.14f) * amp;
		}
		// roots: sway, a pulse running down them, a curl when the Heart strains or dies
		float v = ch[VEIN];
		for (int i = 0; i < 6; i++) {
			float a = (i * 60 + 30) * MathHelper.RADIANS_PER_DEGREE;
			float sway = MathHelper.sin(age * 0.08f + i * 1.7f) * 0.06f * alive;
			if (veins[i] != null) {
				veins[i].pitch += sway + 0.05f * beatAt(phase, 0.12f) * amp + MathHelper.sin(a) * v;
				veins[i].roll += MathHelper.cos(age * 0.07f + i) * 0.18f * alive - MathHelper.cos(a) * v;
			}
			if (veinTips[i] != null) {
				veinTips[i].pitch += sway * 1.3f + 0.08f * beatAt(phase, 0.2f) * amp + MathHelper.sin(a) * v * 1.4f;
				veinTips[i].roll -= MathHelper.cos(a) * v * 1.4f;
			}
		}

		// the rings: speed, tilt, radius and height come from the channels
		float angle = (float) s.ringAngle;
		float tilt = ch[RING_TILT];
		float radius = Math.max(0.2f, 1 + ch[RING_R]);
		float ringY = ch[RING_Y];
		if (ring1 != null) {
			ring1.pitch += tilt * 0.5f;
			ring1.yaw += angle;
			ring1.pivotY += ringY;
		}
		if (ring2 != null) {
			ring2.yaw -= angle * 0.75f;
			ring2.roll += tilt;
			ring2.pivotY += ringY * 0.8f;
		}
		for (ModelPart shard : shards1) {
			shard.pivotX *= radius;
			shard.pivotZ *= radius;
			shard.pitch += age * 0.04f;
			shard.roll += age * 0.03f;
		}
		for (ModelPart shard : shards2) {
			shard.pivotX *= radius;
			shard.pivotZ *= radius;
			shard.yaw += age * 0.05f;
		}
		// the runes float around it, gather, spread and turn
		for (int i = 0; i < 4; i++) {
			ModelPart rune = runes[i];
			if (rune == null) {
				continue;
			}
			float a = i * TAU / 4 + TAU / 8;
			float turn = ch[RUNE_ANG] + s.runeTurn + age * runeOrbit;
			float r = RUNE_RADIUS * (1 + ch[RUNE_R]);
			rune.pivotX = r * MathHelper.cos(a + turn);
			rune.pivotZ = r * MathHelper.sin(a + turn);
			rune.pivotY += MathHelper.sin(age * 0.06f + i * 1.6f) * 3 * alive + ch[RUNE_Y];
			rune.yaw -= turn;
		}

		// the rage: the plates that break off in this phase fly away
		if (s.clip != null && s.clip.name().equals("rage") && t < 18) {
			for (int i = 0; i < 8; i++) {
				if (plateGone(stage, i) && !plateGone(stage - 1, i)) {
					fly(platesF[i], i, t, -1);
					fly(platesB[i], i, t, 1);
				}
			}
		}
		float glow = Math.max(0.05f, 1 + ch[GLOW] + glowBeat * beat * alive);
		return glow < 1 ? 0.85f * glow : Math.min(1, 0.85f + 0.3f * (glow - 1));
	}

	/** Picks up a new act from the server. Back to idle keeps the clip playing its recovery. */
	private static void sync(HeartEntity e, State s, Map<String, Clip> set, double now) {
		int anim = e.getAnim();
		long start = e.getActionStart();
		if (anim == s.seenAnim && start == s.seenStart) {
			return;
		}
		s.seenAnim = anim;
		s.seenStart = start;
		Clip next = set.get(clipName(anim));
		if (next == null) {
			return;
		}
		System.arraycopy(s.lastMove, 0, s.fade, 0, NC);
		s.fadeStart = now;
		s.clip = next;
		s.start = start;
		s.span = Math.max(1, e.getActionEnd() - start);
		s.stage = Math.max(1, e.getStage());
	}

	private static String clipName(int anim) {
		if (anim == HeartEntity.AN_AWAKEN) {
			return "awaken";
		}
		if (anim == HeartEntity.AN_RAGE) {
			return "rage";
		}
		if (anim == HeartEntity.AN_DYING) {
			return "death";
		}
		int m = anim - HeartEntity.AN_MOVE;
		HeartEntity.Move[] moves = HeartEntity.Move.values();
		if (m < 0 || m >= moves.length) {
			return "";
		}
		return switch (moves[m]) {
			case ERUPTION -> "eruption";
			case VOLLEY -> "volley";
			case SHOCKWAVE -> "shockwave";
			case RING_BEAMS -> "ringbeams";
			case WALLS -> "walls";
			case SENTINELS -> "sentinels";
			case SECTORS -> "sectors";
			case PULL_NOVA -> "nova";
			case FLASH -> "flash";
			case PENTAGON -> "pentagon";
			case SPIRAL, BIG_SPIRAL, DOUBLE_SPIRAL, SPIRAL_PENTAGON -> "spiral";
			case CHASE, SPIRAL_CHASE, CHASE_PENTAGON -> "chase";
			case GROW, RAIN, RAIN_GROW, CATACLYSM -> "rain";
			case DEATH_BEAM -> "beam";
			case LASERS, LASER_STORM, LASER_WAVE -> "lasers";
			default -> "";
		};
	}

	/** The clip time for a real time since the act started: fitted to how long the server plays the act. */
	private static float clipTime(State s, float real) {
		Clip c = s.clip;
		if (c.name().equals("beam")) {
			// the beam locks on earlier in later phases (HeartBricks.DeathBeam)
			float lock = Math.max(8, BEAM_LOCK - 4 * (s.stage - 1));
			return real < lock ? real * BEAM_LOCK / lock : real + BEAM_LOCK - lock;
		}
		float span = s.span;
		if (c.loopA() < 0 || Math.abs(span - c.len()) < 0.5f) {
			return real;
		}
		float a = c.loopA(), b = c.loopB();
		float tail = span - (c.len() - b);
		if (tail <= a + 1) {
			return real < span ? real * c.len() / span : real - span + c.len();
		}
		if (real <= a) {
			return real;
		}
		if (real >= tail) {
			return real - (span - c.len());
		}
		return a + (b - a) * (real - a) / (tail - a);
	}

	/** The time in the open clip, or -1 when it does not play. */
	private static float openTime(HeartEntity e, float tickDelta) {
		int t = e.getOpenTime();
		float now = (float) (e.getWorld().getTime() % 1_000_000_000L) + tickDelta;
		if (t > 0) {
			return Math.min(now - t, OPEN_HOLD);
		}
		float closed = now + t;
		return closed >= 0 && closed < 24 ? OPEN_HOLD + closed : -1;
	}

	private static void volley(float t, float[] out) {
		for (int shot : VOLLEY_SHOTS) {
			float d = t - shot;
			if (d >= -2 && d < 6) {
				out[SZ] += d < 0 ? -0.03f * (2 + d) / 2 : 0.07f * (float) Math.exp(-d * 0.8f);
				if (d >= 0) {
					out[GLOW] += 0.5f * (float) Math.exp(-d);
				}
			}
		}
	}

	private void weakPoints(float open, float age, float beat) {
		float o = Math.min(1, open);
		for (int i = 0; i < 4; i++) {
			scale(caps2[i], 1 - o * 0.8f);
			scale(caps3[i], 1 - o * 0.8f);
			float w = 0.8f + 0.2f * o + 0.1f * MathHelper.sin(age * 0.3f + i) * o + 0.12f * beat * o;
			scale(weak2[i], w);
			scale(weak3[i], w);
			ModelPart shell = shells[i];
			if (shell != null) {
				shell.pivotY -= o * 9;
				shell.xScale = 1 - o * 0.4f;
				shell.zScale = 1 - o * 0.4f;
			}
			scale(nodes[i], 0.7f + 0.3f * o + 0.12f * MathHelper.sin(age * 0.3f + i) * o + 0.15f * beat * o);
		}
	}

	private static void plate(ModelPart p, float x, float y, float z, float roll) {
		if (p != null) {
			p.pivotX += x;
			p.pivotY += y;
			p.pivotZ += z;
			p.roll += roll;
		}
	}

	private static void fly(ModelPart p, int i, float t, int side) {
		if (p == null) {
			return;
		}
		p.visible = true;
		p.pivotX += (i < 3 ? -1 : 1) * t * 0.9f;
		p.pivotY += t * t * 0.05f - t * 0.6f;
		p.pivotZ += side * t * 2.2f;
		p.pitch += side * t * 0.25f;
		p.roll += t * 0.2f;
		scale(p, 1 - t / 18 * 0.7f);
	}

	private static boolean plateGone(int stage, int i) {
		return stage >= 3 || (stage == 2 && (i == 0 || i == 5));
	}

	private static void show(ModelPart p, boolean visible) {
		if (p != null) {
			p.visible = visible;
		}
	}

	private static void scale(ModelPart p, float s) {
		if (p != null) {
			p.xScale = s;
			p.yScale = s;
			p.zScale = s;
		}
	}

	/** One heavy beat, a soft echo after it. f is the phase in the beat, 0..1. */
	private static float beat(float f) {
		return gauss(f, 0.05f, 0.06f) + 0.18f * gauss(f, 0.36f, 0.12f) + gauss(f, 1.05f, 0.06f);
	}

	private static float beatAt(float phase, float delay) {
		float q = phase - delay;
		return beat(q - MathHelper.floor(q));
	}

	private static float gauss(float x, float m, float s) {
		float d = (x - m) / s;
		return (float) Math.exp(-d * d);
	}

	private static float smooth(float u) {
		u = MathHelper.clamp(u, 0, 1);
		return u * u * (3 - 2 * u);
	}

	private static float ease(int e, float u) {
		return switch (e) {
			case IN -> u * u * u;
			case OUT -> 1 - (1 - u) * (1 - u) * (1 - u);
			case SNAP -> {
				float v = 1 - u;
				yield 1 - v * v * v * v * v;
			}
			case BACK -> {
				float s = 1.8f, v = u - 1;
				yield 1 + (s + 1) * v * v * v + s * v * v;
			}
			case LIN -> u;
			default -> u * u * (3 - 2 * u);
		};
	}

	/** Adds the clip's channels at time t (the tracks are summed). */
	private static void eval(Clip c, float t, float[] out) {
		if (c.hold()) {
			t = Math.max(0, t);
		} else {
			t = MathHelper.clamp(t, 0, c.dur());
		}
		for (Track track : c.tracks()) {
			float[] times = track.times();
			int n = times.length;
			int ia = 0, ib = 0;
			float u = 0;
			if (t > times[0]) {
				ia = ib = n - 1;
				for (int i = 0; i < n - 1; i++) {
					if (t <= times[i + 1]) {
						ia = i;
						ib = i + 1;
						u = ease(track.eases()[ib], MathHelper.clamp((t - times[i]) / (times[ib] - times[i]), 0, 1));
						break;
					}
				}
			}
			float[] a = track.values()[ia], b = track.values()[ib];
			for (int k = 0; k < NC; k++) {
				out[k] += a[k] + (b[k] - a[k]) * u;
			}
		}
	}

	/** One channel of the clip at time t. */
	private static float value(Clip c, int channel, float t) {
		t = c.hold() ? Math.max(0, t) : MathHelper.clamp(t, 0, c.dur());
		float sum = 0;
		for (Track track : c.tracks()) {
			float[] times = track.times();
			int n = times.length;
			int ia = 0, ib = 0;
			float u = 0;
			if (t > times[0]) {
				ia = ib = n - 1;
				for (int i = 0; i < n - 1; i++) {
					if (t <= times[i + 1]) {
						ia = i;
						ib = i + 1;
						u = ease(track.eases()[ib], MathHelper.clamp((t - times[i]) / (times[ib] - times[i]), 0, 1));
						break;
					}
				}
			}
			float a = track.values()[ia][channel], b = track.values()[ib][channel];
			sum += a + (b - a) * u;
		}
		return sum;
	}

	private static Map<String, Clip> clips() {
		if (clips == null) {
			clips = load();
		}
		return clips;
	}

	private static Map<String, Clip> load() {
		String path = "/assets/amethystmod/anim/amethyst_heart.json";
		try (InputStream in = HeartAnimator.class.getResourceAsStream(path)) {
			if (in == null) {
				throw new IllegalStateException("Missing animation " + path);
			}
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			JsonObject style = root.getAsJsonObject("style");
			period = style.get("period").getAsFloat();
			ringBase = style.get("ringBase").getAsFloat();
			squash = style.get("squash").getAsFloat();
			runeOrbit = style.get("runeOrbit").getAsFloat();
			beatK = style.get("beatK").getAsFloat();
			glowBeat = style.get("glowBeat").getAsFloat();
			Map<String, Clip> out = new HashMap<>();
			for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("clips").entrySet()) {
				JsonObject clip = entry.getValue().getAsJsonObject();
				JsonArray tracks = clip.getAsJsonArray("tracks");
				Track[] parsed = new Track[tracks.size()];
				for (int k = 0; k < tracks.size(); k++) {
					parsed[k] = track(entry.getKey(), tracks.get(k).getAsJsonArray());
				}
				JsonArray loop = clip.has("loop") ? clip.getAsJsonArray("loop") : null;
				out.put(entry.getKey(), new Clip(entry.getKey(), clip.get("len").getAsFloat(), clip.get("dur").getAsFloat(),
						clip.get("hold").getAsBoolean(), loop == null ? -1 : loop.get(0).getAsFloat(),
						loop == null ? -1 : loop.get(1).getAsFloat(), parsed));
			}
			if (!out.containsKey("open")) {
				throw new IllegalStateException("No open clip in " + path);
			}
			return out;
		} catch (IOException ex) {
			throw new IllegalStateException("Cannot read " + path, ex);
		}
	}

	private static Track track(String clip, JsonArray keys) {
		float[] times = new float[keys.size()];
		int[] eases = new int[keys.size()];
		float[][] values = new float[keys.size()][NC];
		for (int k = 0; k < keys.size(); k++) {
			JsonObject key = keys.get(k).getAsJsonObject();
			times[k] = key.get("t").getAsFloat();
			eases[k] = Math.max(0, Arrays.asList(EASES).indexOf(key.get("e").getAsString()));
			for (Map.Entry<String, JsonElement> e : key.getAsJsonObject("p").entrySet()) {
				int c = Arrays.asList(CHANNELS).indexOf(e.getKey());
				if (c < 0) {
					throw new IllegalStateException("Unknown channel " + e.getKey() + " in clip " + clip);
				}
				values[k][c] = e.getValue().getAsFloat();
			}
		}
		return new Track(times, eases, values);
	}
}
