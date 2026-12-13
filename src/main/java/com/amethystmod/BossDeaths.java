package com.amethystmod;

import com.amethystmod.entity.BossMob;
import com.amethystmod.item.ModItems;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.PotionItem;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Falling in a boss fight does not end the run. The blow that would kill a player in a fight
 * (Amitariel's, in his hall or his reflection, or the Heart's) is cancelled: they wake at the
 * arena's entrance with full health, keep their inventory, and get back what they used up in the
 * fight (food, potions, totems, ender pearls, arrows: see {@link FightLog#takeUsedUp}). The boss resets
 * once nobody is left in the fight. Not in hardcore; a totem of undying in hand saves them as usual.
 */
public final class BossDeaths {
	/** How far from a boss with a fight on a player counts as in it. */
	private static final double FIGHT_RANGE = 64.0;
	/** Spared players, sent to the entrance at the end of the tick (not in the middle of the blow). */
	private static final List<Runnable> pending = new ArrayList<>();

	private BossDeaths() {
	}

	public static void register() {
		// after ArtifactEvents: the crystal totem goes first
		ServerLivingEntityEvents.ALLOW_DEATH.register(BossDeaths::allowDeath);
		ServerTickEvents.END_SERVER_TICK.register(BossDeaths::tick);
	}

	/** The boss whose fight is on near this position, if any. */
	@Nullable
	public static BossMob fightNear(World world, Vec3d pos, double range) {
		BossMob best = null;
		double bestDistance = Double.MAX_VALUE;
		for (BossMob boss : world.getEntitiesByClass(BossMob.class, new Box(pos, pos).expand(range), BossMob::fightActive)) {
			double d = boss.squaredDistanceTo(pos);
			if (d < bestDistance) {
				bestDistance = d;
				best = boss;
			}
		}
		return best;
	}

	public static boolean fightNear(World world, BlockPos pos) {
		return fightNear(world, Vec3d.ofCenter(pos), FIGHT_RANGE) != null;
	}

	/** Used up in a fight and given back after a fall: food, potions, totems and ender pearls (arrows are counted apart). */
	public static boolean returnable(ItemStack stack) {
		return stack.contains(DataComponentTypes.FOOD) || stack.getItem() instanceof PotionItem
				|| stack.isOf(Items.TOTEM_OF_UNDYING) || stack.isOf(ModItems.CRYSTAL_TOTEM) || stack.isOf(Items.ENDER_PEARL);
	}

	/** Whether the death goes ahead (package-private for the self-test, whose fake players cannot be hurt). */
	static boolean allowDeath(LivingEntity entity, DamageSource source, float amount) {
		if (!(entity instanceof ServerPlayerEntity player) || player.getServer() == null || player.getServer().isHardcore()
				|| player.isSpectator() || player.isCreative()) {
			return true;
		}
		// /kill and the like stay final, and so does answering "yes" to him
		if (source.isOf(DamageTypes.GENERIC_KILL) || source.isOf(DamageTypes.OUT_OF_WORLD)) {
			return true;
		}
		if (player.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING) || player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
			return true;
		}
		BossMob boss = fightNear(player.getWorld(), player.getPos(), FIGHT_RANGE);
		if (boss == null) {
			return true;
		}
		spare(player, boss, source);
		return false;
	}

	private static void spare(ServerPlayerEntity player, BossMob boss, DamageSource source) {
		ServerWorld world = player.getServerWorld();
		// what they used up comes back first: the fight log forgets them if nobody is left standing
		List<ItemStack> back = FightLog.takeUsedUp(player, BossDeaths::returnable);
		FightLog.fell(player, source);
		boss.playerFell(player);

		player.setHealth(player.getMaxHealth());
		player.clearStatusEffects();
		player.extinguish();
		player.setFrozenTicks(0);
		player.fallDistance = 0;
		player.setStuckArrowCount(0);
		player.setStingerCount(0);
		player.getHungerManager().setFoodLevel(20);
		player.getHungerManager().setSaturationLevel(5.0f);
		player.setVelocity(Vec3d.ZERO);
		player.velocityModified = true;
		world.playSound(null, player.getBlockPos(), SoundEvents.BLOCK_AMETHYST_BLOCK_BREAK, SoundCategory.PLAYERS, 1.5f, 0.5f);

		var target = boss.fallenReturn(world, player);
		pending.add(() -> {
			if (player.isRemoved() || player.isDead()) {
				return;
			}
			player.teleport(target.world(), target.pos().x, target.pos().y, target.pos().z, target.yaw(), target.pitch());
			player.setVelocity(Vec3d.ZERO);
			player.velocityModified = true;
			player.fallDistance = 0;
			for (ItemStack stack : back) {
				player.getInventory().offerOrDrop(stack);
			}
			player.sendMessage(Text.translatable(back.isEmpty() ? "message.amethystmod.boss.fell" : "message.amethystmod.boss.fell_returned")
					.formatted(Formatting.LIGHT_PURPLE, Formatting.ITALIC), false);
		});
	}

	private static void tick(MinecraftServer server) {
		if (pending.isEmpty()) {
			return;
		}
		List<Runnable> now = List.copyOf(pending);
		pending.clear();
		now.forEach(Runnable::run);
	}
}
