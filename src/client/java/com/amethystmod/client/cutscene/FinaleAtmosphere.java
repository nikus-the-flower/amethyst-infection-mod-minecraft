package com.amethystmod.client.cutscene;

import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * The ending's light over the real world, on this client only: the sky, clouds and fog sink into a deep violet
 * dark once the Heart falls and flash with the big moments (the blow, the breach, the hit on the crystal, the
 * spells). Nothing on the server changes (time, weather and the dimension stay as they are); it ends with the
 * scene. Flashes follow the player's flash setting.
 */
public final class FinaleAtmosphere {
	/** The violet dark the sky sinks into. */
	private static final Vec3d DARK = new Vec3d(0.085, 0.035, 0.16);
	/** The colour of a flash. */
	private static final Vec3d FLASH = new Vec3d(0.93, 0.74, 1.0);
	/** Flashes: tick, strength, how fast it dies away (ticks). */
	private static final float[][] PULSES = {
			{65, 0.55f, 7}, {72, 1.0f, 14}, {101, 0.45f, 8}, {136, 0.35f, 12}, {310, 0.4f, 10}, {332, 0.22f, 8},
			{354, 0.22f, 8}, {376, 0.22f, 8}, {398, 0.22f, 8}, {420, 0.3f, 9}, {565, 0.8f, 16}};

	private FinaleAtmosphere() {
	}

	private static double smooth(double t) {
		t = MathHelper.clamp(t, 0, 1);
		return t * t * (3 - 2 * t);
	}

	/** Whether the ending's light applies this frame. */
	public static boolean active() {
		CutscenePlayer.Session s = CutscenePlayer.session();
		return s != null && s.ending && s.def != null;
	}

	/** How far the world has sunk into the dark at scene tick {@code t} (0..1). */
	static double darkness(double t) {
		return (0.3 * smooth(t / 20) + 0.6 * smooth((t - 108) / 40)) * (1 - 0.35 * smooth((t - 440) / 60));
	}

	/** How bright the flashes are at scene tick {@code t} (0..1), before the player's flash setting. */
	static double flash(double t) {
		double sum = 0;
		for (float[] p : PULSES) {
			if (t >= p[0]) {
				sum += p[1] * Math.exp(-(t - p[0]) / p[2]);
			}
		}
		return Math.min(1, sum);
	}

	/** A sky, cloud or fog colour under the ending's light; {@code amount} scales the whole effect. */
	public static Vec3d tint(Vec3d vanilla, double amount) {
		CutscenePlayer.Session s = CutscenePlayer.session();
		if (s == null) {
			return vanilla;
		}
		double t = FinaleClock.score(s.frameTime);
		Vec3d c = vanilla.lerp(DARK, darkness(t) * amount);
		return c.lerp(FLASH, flash(t) * 0.75 * amount * CutsceneSettings.flashScale());
	}
}
