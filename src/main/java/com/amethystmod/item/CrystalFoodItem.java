package com.amethystmod.item;

import com.amethystmod.effect.ModEffects;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.world.World;

import java.util.List;

/** Food of the mod: its effects come from its food component; purified food also cures the blight. */
public class CrystalFoodItem extends Item {
	private final boolean cures;
	private final Formatting color;

	public CrystalFoodItem(Settings settings, boolean curesBlight, Formatting tooltipColor) {
		super(settings);
		this.cures = curesBlight;
		this.color = tooltipColor;
	}

	/** Ticks of Absorption a purified apple gives. */
	public static final int APPLE_ABSORPTION = 200;

	@Override
	public ItemStack finishUsing(ItemStack stack, World world, LivingEntity user) {
		if (cures && !world.isClient) {
			user.removeStatusEffect(ModEffects.BLIGHT);
		}
		// the purified apple's golden hearts last ten seconds, and another apple does not renew them while they last
		if (stack.isOf(ModItems.PURIFIED_CRYSTAL_APPLE) && !world.isClient && !user.hasStatusEffect(StatusEffects.ABSORPTION)) {
			user.addStatusEffect(new StatusEffectInstance(StatusEffects.ABSORPTION, APPLE_ABSORPTION, 0));
		}
		return super.finishUsing(stack, world, user);
	}

	@Override
	public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
		tooltip.add(Text.translatable(getTranslationKey() + ".tooltip").formatted(color));
	}
}
