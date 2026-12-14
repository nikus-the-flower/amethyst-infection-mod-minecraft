package com.amethystmod.client.cutscene;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.Nullable;

/**
 * What an actor or an effect can read about the scene being played, this frame. All positions are world
 * positions; all times are game ticks (20 a second) with the fraction of the current frame.
 */
public interface SceneView {
	/** The session id (one per start of a scene, never reused while the game runs). */
	int session();

	/** The scene, e.g. {@code amethystmod:ending_demo}. */
	Identifier scene();

	/** Ticks since the scene started, with the frame's fraction. */
	float time();

	/** The frame's fraction of a tick (for entity interpolation). */
	float tickDelta();

	/** Where the camera is this frame. */
	Vec3d cameraPos();

	/**
	 * A named point: a point of the session ({@code arena}, {@code heart}, {@code impact}, {@code ricardo},
	 * {@code rift}, {@code player_eye}) or a point an actor registered this frame ({@code ricardo.hand}).
	 * Null if unknown.
	 */
	@Nullable
	Vec3d point(String name);

	/** The turn of a session point (degrees, Minecraft yaw), 0 for actor points and unknown names. */
	float pointYaw(String name);

	/** A local position around a point (turned by the point's yaw) as a world position; null if unknown. */
	@Nullable
	Vec3d toWorld(String point, Vec3d local);

	/** A text value sent by the server with the session (e.g. {@code giant}), or the fallback. */
	String param(String key, String fallback);

	ClientWorld world();
}
