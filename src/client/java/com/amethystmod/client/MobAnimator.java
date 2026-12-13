package com.amethystmod.client;

import com.amethystmod.entity.AmethystMob;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.model.ModelPart;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.util.math.MathHelper;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Plays a creature's baked clips (assets/amethystmod/anim/mobs/&lt;model&gt;.json, written by
 * tools/mob_anims/bake.py): idle and move blended by speed, the melee clip when it swings, and its
 * ability clip while the server runs that ability. Each clip holds one sample per tick of pitch,
 * yaw, roll (radians) and pivot offsets (pixels), added to the rest pose.
 */
final class MobAnimator {
	/**
	 * How one creature uses its clips: the melee clip, the ability clip and the pose that starts it,
	 * where in the ability clip it starts and where its blow lands, how many strides the move clip
	 * holds (0 = it plays by time, for flyers), and the clips for standing threats and banking turns.
	 */
	private record Spec(@Nullable String attack, String special, int specialAnim, float from, float hit, int strides,
						@Nullable String threat, @Nullable String bank) {
	}

	private static final Map<String, Spec> SPECS = Map.of(
			"amethyst_stalker", new Spec("bite", "leap", AmethystMob.ANIM_LEAP, 0.28f, 1.0f, 3, null, null),
			"crystal_weaver", new Spec("bite", "bite", AmethystMob.ANIM_LEAP, 0.3f, 1.0f, 3, "threat", null),
			"shard_walker", new Spec("strike", "cast", AmethystMob.ANIM_CAST, 0.0f, 0.42f, 2, null, null),
			"void_lurker", new Spec("slash", "leap", AmethystMob.ANIM_LEAP, 0.28f, 1.0f, 3, null, null),
			"geode_colossus", new Spec("strike", "slam", AmethystMob.ANIM_SLAM, 0.0f, 0.5f, 2, null, null),
			"celestial_drifter", new Spec(null, "cast", AmethystMob.ANIM_CAST, 0.0f, 0.43f, 0, null, "bank"));

	/** Limb swing per stride of the vanilla walk (cos(limbAngle * 0.6662)). */
	private static final float STRIDE = (float) (2.0 * Math.PI / 0.6662);
	/** Ticks the melee clip takes from the moment of the swing to its end. */
	private static final float ATTACK_TICKS = 16.0f;
	private static final float ATTACK_FROM = 0.3f;

	/** One clip: for each moving channel, its slot in the pose buffer and one value per tick. */
	private record Clip(int ticks, int[] slots, float[][] values) {
	}

	/** What the animator remembers of each creature between frames. */
	private static final class State {
		float lastAge = -1.0f;
		float threat;
		float bank;
		float bankT = 0.25f;
		boolean special;
		float specialT;
		boolean swinging;
		boolean attack;
		float attackT;
	}

	private final Spec spec;
	private final ModelPart[] parts;
	/** Pitch, yaw, roll, x, y, z offsets for every animated part, summed over the clips of a frame. */
	private final float[] pose;
	private final Clip idle;
	private final Clip move;
	@Nullable
	private final Clip attack;
	private final Clip special;
	@Nullable
	private final Clip threat;
	@Nullable
	private final Clip bank;
	private final Map<MobEntity, State> states = new WeakHashMap<>();

	private MobAnimator(Spec spec, JsonObject clips, Map<String, ModelPart> byName) {
		this.spec = spec;
		Map<String, Integer> index = new HashMap<>();
		List<ModelPart> found = new ArrayList<>();
		for (Map.Entry<String, JsonElement> clip : clips.entrySet()) {
			for (String part : clip.getValue().getAsJsonObject().getAsJsonObject("tracks").keySet()) {
				ModelPart model = byName.get(part);
				if (model != null && !index.containsKey(part)) {
					index.put(part, found.size());
					found.add(model);
				}
			}
		}
		this.parts = found.toArray(ModelPart[]::new);
		this.pose = new float[parts.length * 6];
		this.idle = clip(clips, "idle", index);
		this.move = clip(clips, "move", index);
		this.attack = spec.attack() == null ? null : clip(clips, spec.attack(), index);
		this.special = clip(clips, spec.special(), index);
		this.threat = spec.threat() == null ? null : clip(clips, spec.threat(), index);
		this.bank = spec.bank() == null ? null : clip(clips, spec.bank(), index);
	}

	/** The animator for a model, or null when it has no baked clips (it is then posed procedurally). */
	@Nullable
	static MobAnimator create(String model, Map<String, ModelPart> parts) {
		Spec spec = SPECS.get(model);
		if (spec == null) {
			return null;
		}
		String path = "/assets/amethystmod/anim/mobs/" + model + ".json";
		try (InputStream in = MobAnimator.class.getResourceAsStream(path)) {
			if (in == null) {
				return null;
			}
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			return new MobAnimator(spec, root.getAsJsonObject("clips"), parts);
		} catch (IOException ex) {
			throw new IllegalStateException("Cannot read " + path, ex);
		}
	}

	private static Clip clip(JsonObject clips, String name, Map<String, Integer> index) {
		JsonObject json = clips.getAsJsonObject(name);
		if (json == null) {
			throw new IllegalStateException("Missing clip " + name);
		}
		int ticks = json.get("ticks").getAsInt();
		List<Integer> slots = new ArrayList<>();
		List<float[]> values = new ArrayList<>();
		for (Map.Entry<String, JsonElement> track : json.getAsJsonObject("tracks").entrySet()) {
			Integer part = index.get(track.getKey());
			if (part == null) {
				continue;
			}
			for (Map.Entry<String, JsonElement> channel : track.getValue().getAsJsonObject().entrySet()) {
				float[] v = new float[ticks];
				var array = channel.getValue().getAsJsonArray();
				for (int i = 0; i < ticks; i++) {
					v[i] = array.get(i).getAsFloat();
				}
				slots.add(part * 6 + Integer.parseInt(channel.getKey()));
				values.add(v);
			}
		}
		return new Clip(ticks, slots.stream().mapToInt(Integer::intValue).toArray(), values.toArray(float[][]::new));
	}

	/** Adds {@code weight} of the clip at {@code t} (0..1 of its length; it loops) to the pose. */
	private void add(Clip clip, float t, float weight) {
		if (weight <= 0.0f) {
			return;
		}
		float f = (t - MathHelper.floor(t)) * clip.ticks;
		int i = MathHelper.floor(f) % clip.ticks;
		int j = (i + 1) % clip.ticks;
		float k = f - MathHelper.floor(f);
		for (int c = 0; c < clip.slots.length; c++) {
			float[] v = clip.values[c];
			pose[clip.slots[c]] += weight * (v[i] + (v[j] - v[i]) * k);
		}
	}

	/** Lays {@code weight} of the clip over what the pose holds so far. */
	private void over(Clip clip, float t, float weight) {
		if (weight <= 0.0f) {
			return;
		}
		weight = Math.min(1.0f, weight);
		for (int i = 0; i < pose.length; i++) {
			pose[i] *= 1.0f - weight;
		}
		add(clip, t, weight);
	}

	/** Fades a one-shot clip in right after {@code from} and out before its end. */
	private static float fade(float t, float from) {
		return MathHelper.clamp((t - from) / 0.06f, 0.0f, 1.0f) * MathHelper.clamp((1.0f - t) / 0.12f, 0.0f, 1.0f);
	}

	private static float approach(float value, float target, float step) {
		return value < target ? Math.min(target, value + step) : Math.max(target, value - step);
	}

	void apply(MobEntity entity, float limbAngle, float limbDistance, float age) {
		State s = states.computeIfAbsent(entity, e -> new State());
		float dt = s.lastAge < 0 ? 0.0f : MathHelper.clamp(age - s.lastAge, 0.0f, 5.0f);
		s.lastAge = age;
		Arrays.fill(pose, 0.0f);

		// walking: idle and move by speed; the move clip follows the feet, not the clock
		float moving = MathHelper.clamp(limbDistance * 2.0f, 0.0f, 1.0f);
		add(idle, age / idle.ticks, 1.0f - moving);
		add(move, spec.strides() > 0 ? limbAngle / (STRIDE * spec.strides()) : age / move.ticks, moving);

		if (threat != null) {
			s.threat = approach(s.threat, entity.isAttacking() && moving < 0.3f ? 1.0f : 0.0f, dt * 0.08f);
			over(threat, age / threat.ticks, s.threat);
		}
		if (bank != null) {
			float turn = MathHelper.wrapDegrees(entity.bodyYaw - entity.prevBodyYaw);
			if (Math.abs(turn) > 0.5f) {
				s.bankT = turn > 0 ? 0.25f : 0.75f;
			}
			s.bank = approach(s.bank, MathHelper.clamp(Math.abs(turn) / 5.0f, 0.0f, 1.0f), dt * 0.06f);
			over(bank, s.bankT, s.bank * 0.8f);
		}

		// the ability: stretched over the server's wind-up up to its blow, then played out
		if (entity instanceof AmethystMob mob) {
			if (mob.getAction() > 0 && mob.getAnim() == spec.specialAnim()) {
				long start = mob.getActionStart();
				long span = mob.getActionEnd() - start - (spec.specialAnim() == AmethystMob.ANIM_LEAP ? 0 : 8);
				float now = mob.getWorld().getTime() + (age - MathHelper.floor(age));
				float p = MathHelper.clamp((now - start) / Math.max(1L, span), 0.0f, 1.0f);
				s.special = true;
				s.specialT = spec.from() + (spec.hit() - spec.from()) * p;
			} else if (s.special) {
				s.specialT += dt / special.ticks;
				s.special = s.specialT < 1.0f;
			}
			if (s.special) {
				over(special, s.specialT, fade(s.specialT, spec.from()));
			}
		}

		// the melee blow: the swing is the moment it lands, so the clip starts just before its hit
		if (attack != null) {
			boolean swinging = entity.handSwingProgress > 0.0f;
			if (swinging && !s.swinging) {
				s.attack = true;
				s.attackT = ATTACK_FROM;
			}
			s.swinging = swinging;
			if (s.attack) {
				s.attackT += dt * (1.0f - ATTACK_FROM) / ATTACK_TICKS;
				s.attack = s.attackT < 1.0f;
				if (s.attack) {
					over(attack, s.attackT, fade(s.attackT, ATTACK_FROM));
				}
			}
		}

		for (int i = 0; i < parts.length; i++) {
			ModelPart part = parts[i];
			int o = i * 6;
			part.pitch += pose[o];
			part.yaw += pose[o + 1];
			part.roll += pose[o + 2];
			part.pivotX += pose[o + 3];
			part.pivotY += pose[o + 4];
			part.pivotZ += pose[o + 5];
		}
	}
}
