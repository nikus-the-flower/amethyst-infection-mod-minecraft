package com.amethystmod.client.cutscene;

import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;

/**
 * Draws one role of a scene (registered in {@link CutsceneActors}). The player does not know models, bones
 * or file formats: it only hands over the role, the clip and the time.
 *
 * <p>Every frame, for every actor track of the running scene: {@link #update} first (also when the actor is not
 * visible), then {@link #render} in the world pass if visible, then {@link #renderFirstPerson} in the
 * first-person pass if visible.
 */
public interface CutsceneActorRenderer {
	/** Before anything is drawn this frame: register the actor's named points here ({@link ActorFrame#point}). */
	default void update(ActorFrame actor) {
	}

	/**
	 * The world pass (after the world's translucent layer). {@code matrices} already stand at the actor's origin:
	 * the player moved them by {@code actor.pos - cameraPos} (the camera position is subtracted there, never
	 * by the renderer), turned them by the actor's yaw (local +Z is where it faces) and scaled them by
	 * {@code actor.scale}. Draw in the actor's local space, in blocks. The player draws the buffers afterwards.
	 *
	 * @param light the packed light at the actor's origin (full bright is {@code LightmapTextureManager.MAX_LIGHT_COORDINATE})
	 */
	void render(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light);

	/**
	 * The first-person pass, drawn over the world after the depth is cleared, like the vanilla hand: {@code
	 * matrices} are view space (the camera at the origin, looking at -Z, +Y up), in blocks. Used by the
	 * {@code player_hand} role; other roles leave it empty.
	 */
	default void renderFirstPerson(ActorFrame actor, MatrixStack matrices, VertexConsumerProvider buffers, int light) {
	}

	/** The scene ended (or was cut off): forget anything kept for it. */
	default void end(SceneView scene) {
	}
}
