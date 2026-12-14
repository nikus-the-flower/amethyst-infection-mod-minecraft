package com.amethystmod.client.cutscene;

import net.minecraft.util.math.Vec3d;

import java.util.Map;

/**
 * One actor of a scene in one frame: who it is, which clip it plays and how far, and where it stands. The
 * object is reused from frame to frame for the same track: read it, do not keep references to its vectors.
 */
public final class ActorFrame {
	/** The track's id (its {@code id} field, by default the role): actor points are named {@code <id>.<point>}. */
	public String id;
	/** {@code heart}, {@code giant}, {@code ricardo}, {@code player_hand}, or any other role a scene names. */
	public String role;
	/** The form, e.g. {@code humanoid} or {@code leviathan} for the giant; empty if none. */
	public String variant;
	/** The clip, the part after the dot of the clip names (e.g. {@code emerge} of {@code giant.emerge}). */
	public String clip;
	/** Ticks since the track's {@code from} (with the frame's fraction); wraps around when it loops. */
	public float localTime;
	/** 0 at {@code from}, 1 at {@code to}. */
	public float progress;
	public boolean loop;
	/** The actor's origin in the world, its turn (Minecraft yaw, degrees) and its scale. */
	public Vec3d pos = Vec3d.ZERO;
	public float yaw;
	public float scale = 1.0f;
	/** False before {@code from} and after {@code to}: render nothing (update still runs). */
	public boolean visible;
	public SceneView scene;

	Map<String, Vec3d> points;

	/** A local position of the actor (turned by its yaw, scaled) in the world. */
	public Vec3d toWorld(double x, double y, double z) {
		double r = Math.toRadians(yaw);
		double cos = Math.cos(r), sin = Math.sin(r);
		return pos.add((x * cos - z * sin) * scale, y * scale, (x * sin + z * cos) * scale);
	}

	/**
	 * Names a point of this actor for this frame (a hand, the core), in the actor's local space, so that events
	 * and the camera can follow it as {@code <id>.<name>} (e.g. {@code ricardo.hand}).
	 */
	public void point(String name, double x, double y, double z) {
		if (points != null) {
			points.put(id + "." + name, toWorld(x, y, z));
		}
	}

	/** The same for a point already in world coordinates. */
	public void pointWorld(String name, Vec3d world) {
		if (points != null) {
			points.put(id + "." + name, world);
		}
	}
}
