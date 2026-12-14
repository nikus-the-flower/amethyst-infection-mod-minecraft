package com.amethystmod.client.cutscene;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which effect runs for which event id of a scene. Register from the client initializer:
 *
 * <pre>{@code
 * CutsceneEffects.register("magic_circle", new MagicCircleEffect());
 * }</pre>
 *
 * The cutscene system ships simple stand-ins for {@code arena_crack}, {@code barrier}, {@code barrier_hit},
 * {@code magic_circle}, {@code rift_open} and {@code flare}; registering the same id replaces the stand-in.
 * An event whose id has no effect at all is skipped (with one warning in the log).
 */
public final class CutsceneEffects {
	private static final Map<String, CutsceneEffect> EFFECTS = new HashMap<>();
	private static final Map<String, CutsceneEffect> DEFAULTS = new HashMap<>();

	private CutsceneEffects() {
	}

	public static void register(String id, CutsceneEffect effect) {
		EFFECTS.put(id, effect);
	}

	static void registerDefault(String id, CutsceneEffect effect) {
		DEFAULTS.put(id, effect);
	}

	@Nullable
	public static CutsceneEffect get(String id) {
		CutsceneEffect e = EFFECTS.get(id);
		return e != null ? e : DEFAULTS.get(id);
	}

	static List<CutsceneEffect> all() {
		List<CutsceneEffect> list = new ArrayList<>(EFFECTS.values());
		list.addAll(DEFAULTS.values());
		return list;
	}
}
