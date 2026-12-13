package com.amethystmod;

import com.amethystmod.world.Reflection;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.BucketItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.PowderSnowBucketItem;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * No building on the arenas: in Amitariel's reflection always, and near a boss while its fight is on
 * (his hall, the temple). Covers placing and breaking blocks and buckets. Creative mode is exempt.
 */
public final class ArenaRules {
	private ArenaRules() {
	}

	public static void register() {
		PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> !forbidden(world, player, pos));
		UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
			ItemStack stack = player.getStackInHand(hand);
			if (builds(stack) && forbidden(world, player, hit.getBlockPos())) {
				return ActionResult.FAIL;
			}
			return ActionResult.PASS;
		});
		UseItemCallback.EVENT.register((player, world, hand) -> {
			ItemStack stack = player.getStackInHand(hand);
			if (builds(stack) && forbidden(world, player, player.getBlockPos())) {
				return TypedActionResult.fail(stack);
			}
			return TypedActionResult.pass(stack);
		});
	}

	private static boolean builds(ItemStack stack) {
		return stack.getItem() instanceof BlockItem || stack.getItem() instanceof BucketItem || stack.getItem() instanceof PowderSnowBucketItem;
	}

	private static boolean forbidden(World world, PlayerEntity player, BlockPos pos) {
		if (player.isCreative() || player.isSpectator()) {
			return false;
		}
		// the client cannot know whether a fight is on; the server corrects it
		boolean no = Reflection.isIn(world) || (!world.isClient && BossDeaths.fightNear(world, pos));
		if (no && !world.isClient) {
			player.sendMessage(Text.translatable("message.amethystmod.arena.no_build").formatted(Formatting.LIGHT_PURPLE), true);
		}
		return no;
	}
}
