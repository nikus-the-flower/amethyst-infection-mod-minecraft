package com.amethystmod.mixin;

import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The player's tracked skin layers and main arm, for the ending's copy of the player (HeroPuppet). */
@Mixin(PlayerEntity.class)
public interface PlayerEntityAccessor {
	@Accessor("PLAYER_MODEL_PARTS")
	static TrackedData<Byte> amethystmod$modelParts() {
		throw new AssertionError();
	}

	@Accessor("MAIN_ARM")
	static TrackedData<Byte> amethystmod$mainArm() {
		throw new AssertionError();
	}
}
