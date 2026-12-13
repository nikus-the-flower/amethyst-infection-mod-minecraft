package com.amethystmod.servermixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.entity.EntityData;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.passive.CatEntity;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.structure.StructureStart;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.LocalDifficulty;
import net.minecraft.world.ServerWorldAccess;
import net.minecraft.world.gen.StructureAccessor;
import net.minecraft.world.gen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A cat placed by a village or witch hut asks the real server world whether it stands in a witch hut (to turn
 * black). When the structure is generated on another thread, as Distant Horizons does for its far terrain, that
 * question makes the server thread load or generate the chunk while the generator waits, freezing the game for
 * 1–2 seconds each time (found with the {@code [stall]} log). Off the server thread the check is skipped: such
 * cats only feed far-terrain previews, which are thrown away.
 *
 * <p>{@code @WrapOperation}, not {@code @Redirect}: MixinExtras 0.5.4 (in the player's Fabric Loader) crashed
 * the game at start while rewriting a {@code @Redirect} on this class.
 */
@Mixin(CatEntity.class)
public abstract class CatEntityMixin {
	@WrapOperation(method = "initialize", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/gen/StructureAccessor;getStructureContaining(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/registry/tag/TagKey;)Lnet/minecraft/structure/StructureStart;"))
	private StructureStart amethystmod$noBlockingStructureCheck(StructureAccessor structures, BlockPos pos, TagKey<Structure> tag,
			Operation<StructureStart> original, ServerWorldAccess world, LocalDifficulty difficulty, SpawnReason reason, EntityData data) {
		if (!world.toServerWorld().getServer().isOnThread()) {
			return StructureStart.DEFAULT;
		}
		return original.call(structures, pos, tag);
	}
}
