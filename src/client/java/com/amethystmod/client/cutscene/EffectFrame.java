package com.amethystmod.client.cutscene;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;

/**
 * One visual event of a scene in one frame. Reused from frame to frame for the same event: read it, do not
 * keep references to its vectors.
 */
public final class EffectFrame {
	/** The event's id ({@code magic_circle}). */
	public String id;
	/** The event's start and end ticks ({@code to} = {@code at} for a one-shot event). */
	public float at;
	public float to;
	/** Ticks since {@code at}, with the frame's fraction. */
	public float localTime;
	/** 0 at {@code at}, 1 at {@code to} (1 for a one-shot event). */
	public float progress;
	/** Where it happens now (it moves if its point follows an entity or an actor's point) and its turn. */
	public Vec3d pos = Vec3d.ZERO;
	public float yaw;
	/** The event's {@code params} object from the scene file (never null). */
	public JsonObject params = new JsonObject();
	public SceneView scene;

	CutscenePlayer.Session owner;

	/** Adds a client-only entity for this scene; it is removed when the scene ends, however it ends. */
	public void spawn(Entity entity) {
		if (owner != null) {
			owner.spawn(entity);
		}
	}

	public float param(String key, float fallback) {
		JsonElement e = params.get(key);
		return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsFloat() : fallback;
	}

	public String param(String key, String fallback) {
		JsonElement e = params.get(key);
		return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
	}

	/** A colour param ({@code "#RRGGBB"} or {@code "#AARRGGBB"}) as ARGB; the fallback if missing or broken. */
	public int color(String key, int fallback) {
		JsonElement e = params.get(key);
		if (e == null || !e.isJsonPrimitive()) {
			return fallback;
		}
		Integer c = SceneParser.parseColor(e.getAsString());
		return c != null ? c : fallback;
	}
}
