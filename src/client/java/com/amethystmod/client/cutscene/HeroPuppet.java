package com.amethystmod.client.cutscene;

import com.amethystmod.mixin.PlayerEntityAccessor;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;

/**
 * A copy of the watching player for the ending's shots: the same game profile (so the same skin, arm model and
 * cape as the player list has for them), the same skin layers and main arm, a copy of their armour (elytra
 * included); empty hands. It is never added to the world: {@link HeroActor} draws it with the game's own player
 * renderer, and {@code CutscenePuppetModelMixin} gives the model the pose set here after the game's own angles.
 * The real player, their inventory and their state are never touched.
 */
public final class HeroPuppet extends OtherClientPlayerEntity {
	/** Pitch, yaw, roll (radians) of head, body, right arm, left arm, right leg, left leg. */
	public final float[][] pose = new float[6][3];

	HeroPuppet(ClientWorld world, ClientPlayerEntity source) {
		super(world, source.getGameProfile());
		setSilent(true);
		setNoGravity(true);
		copyLook(source);
	}

	/** Takes the player's skin layers, main arm and armour as they are now (copies, nothing shared). */
	void copyLook(ClientPlayerEntity source) {
		getDataTracker().set(PlayerEntityAccessor.amethystmod$modelParts(), source.getDataTracker().get(PlayerEntityAccessor.amethystmod$modelParts()));
		getDataTracker().set(PlayerEntityAccessor.amethystmod$mainArm(), source.getDataTracker().get(PlayerEntityAccessor.amethystmod$mainArm()));
		for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
			getInventory().armor.set(slot.getEntitySlotId(), source.getEquippedStack(slot).copy());
		}
	}

	/** Shown in full whatever the player's game mode (a spectator would be drawn as a floating head). */
	@Override
	public boolean isSpectator() {
		return false;
	}

	@Override
	public boolean isCreative() {
		return false;
	}

	@Override
	public boolean isInvisibleTo(PlayerEntity player) {
		return false;
	}

	@Override
	public boolean shouldRenderName() {
		return false;
	}

	void set(int part, float pitch, float yaw, float roll) {
		pose[part][0] = pitch;
		pose[part][1] = yaw;
		pose[part][2] = roll;
	}

	/** Called by the model mixin after the game set its angles: the scene's pose wins. */
	public void apply(ModelPart head, ModelPart hat, ModelPart body, ModelPart rightArm, ModelPart leftArm, ModelPart rightLeg,
					  ModelPart leftLeg) {
		ModelPart[] parts = {head, body, rightArm, leftArm, rightLeg, leftLeg};
		for (int i = 0; i < parts.length; i++) {
			parts[i].pitch = pose[i][0];
			parts[i].yaw = pose[i][1];
			parts[i].roll = pose[i][2];
		}
		hat.copyTransform(head);
	}
}
