package com.amethystmod.client.cutscene;

import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Which renderer draws which role of a scene. Register from the client initializer:
 *
 * <pre>{@code
 * CutsceneActors.register("giant", "leviathan", new LeviathanActor());
 * CutsceneActors.register("ricardo", null, new RicardoActor());   // any variant
 * }</pre>
 *
 * A role with no renderer is drawn as a labelled placeholder marker, so a scene can be staged before its
 * models exist.
 */
public final class CutsceneActors {
	private static final Map<String, CutsceneActorRenderer> RENDERERS = new HashMap<>();
	private static final Map<String, CutsceneActorRenderer> DEFAULTS = new HashMap<>();

	private CutsceneActors() {
	}

	/** {@code variant} null: for every variant that has no renderer of its own. Replaces any earlier one. */
	public static void register(String role, @Nullable String variant, CutsceneActorRenderer renderer) {
		RENDERERS.put(key(role, variant), renderer);
	}

	/** A stand-in used only while nothing is {@link #register registered} for the role. */
	static void registerDefault(String role, @Nullable String variant, CutsceneActorRenderer renderer) {
		DEFAULTS.put(key(role, variant), renderer);
	}

	/** The renderer for a role and variant: exact, then any-variant, then the stand-ins, then the marker. */
	public static CutsceneActorRenderer get(String role, String variant) {
		CutsceneActorRenderer r = RENDERERS.get(key(role, variant));
		if (r == null) {
			r = RENDERERS.get(key(role, null));
		}
		if (r == null) {
			r = DEFAULTS.get(key(role, variant));
		}
		if (r == null) {
			r = DEFAULTS.get(key(role, null));
		}
		return r != null ? r : Placeholders.MARKER;
	}

	static Iterable<CutsceneActorRenderer> all() {
		java.util.List<CutsceneActorRenderer> list = new java.util.ArrayList<>(RENDERERS.values());
		list.addAll(DEFAULTS.values());
		list.add(Placeholders.MARKER);
		return list;
	}

	private static String key(String role, @Nullable String variant) {
		return variant == null || variant.isEmpty() ? role : role + "/" + variant;
	}
}
