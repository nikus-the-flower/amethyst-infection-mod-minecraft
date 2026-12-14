package com.amethystmod.client.cutscene;

import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;

/**
 * A visual event of a scene ({@code arena_crack}, {@code barrier_hit}, {@code magic_circle}, {@code rift_open}),
 * registered by id in {@link CutsceneEffects}. Effects are only pictures and sound: they never change the world.
 *
 * <p>{@link #start} runs once when the scene's clock passes the event's {@code at}, even if that frame was
 * skipped; but not when the clock jumped there (joining late, a rewind) and the moment is more than half a second
 * old, so a jump never fires a pile of old sounds. {@link #render} runs every frame while {@code at <= time < to}
 * and should draw from {@link EffectFrame#localTime} alone, so that a lasting effect looks right after any jump.
 */
public interface CutsceneEffect {
	/** The one-shot part: a sound, a burst of particles, a temporary entity ({@link EffectFrame#spawn}). */
	default void start(EffectFrame event) {
	}

	/**
	 * The lasting part, each frame in the world pass. {@code matrices} stand at the event's point (camera
	 * position already subtracted), turned by its yaw. The player draws the buffers afterwards.
	 */
	default void render(EffectFrame event, MatrixStack matrices, VertexConsumerProvider buffers) {
	}

	/** The scene ended or was cut off: drop anything kept for it (temporary entities are removed by the player). */
	default void end(SceneView scene) {
	}
}
