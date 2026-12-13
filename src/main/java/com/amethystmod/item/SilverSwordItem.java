package com.amethystmod.item;

import com.amethystmod.entity.BossMob;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.SwordItem;
import net.minecraft.item.ToolMaterial;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.UseAction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.List;

/**
 * The Sword of the Silver Order. The use button opens a short parry window: a melee blow or a projectile
 * from in front that lands in it does no harm, and the attacker is thrown back (bosses stand their
 * ground). Spells, explosions and blows from behind cannot be parried. A parry, caught or missed, needs
 * a moment before the next one.
 */
public class SilverSwordItem extends SwordItem {
	/** Ticks the parry window stays open. */
	public static final int WINDOW = 10;
	/** Cooldown after a parry that caught a blow, and after one that caught nothing. */
	public static final int CAUGHT_COOLDOWN = 30;
	public static final int MISSED_COOLDOWN = 20;

	public SilverSwordItem(ToolMaterial material, Settings settings) {
		super(material, settings);
	}

	/** Registered before the other damage hooks, so a parried blow never reaches them. */
	public static void register() {
		ServerLivingEntityEvents.ALLOW_DAMAGE.register(SilverSwordItem::allowDamage);
	}

	@Override
	public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
		if (user.getItemCooldownManager().isCoolingDown(this)) {
			return TypedActionResult.fail(user.getStackInHand(hand));
		}
		user.setCurrentHand(hand);
		if (world instanceof ServerWorld serverWorld) {
			Fx.sound(serverWorld, user, SoundEvents.ITEM_ARMOR_EQUIP_CHAIN.value(), 1.0f, 1.6f);
			Vec3d blade = user.getEyePos().add(user.getRotationVec(1.0f).multiply(0.8)).add(0, -0.4, 0);
			Fx.particles(serverWorld, ParticleTypes.ENCHANTED_HIT, blade, 6, 0.2, 0.05);
		}
		return TypedActionResult.consume(user.getStackInHand(hand));
	}

	@Override
	public int getMaxUseTime(ItemStack stack, LivingEntity user) {
		return 72000;
	}

	/** No shield pose: a held "block" would make the game block everything, spells too, for free. */
	@Override
	public UseAction getUseAction(ItemStack stack) {
		return UseAction.NONE;
	}

	@Override
	public void usageTick(World world, LivingEntity user, ItemStack stack, int remainingUseTicks) {
		if (!world.isClient && getMaxUseTime(stack, user) - remainingUseTicks >= WINDOW) {
			user.stopUsingItem();
		}
	}

	@Override
	public void onStoppedUsing(ItemStack stack, World world, LivingEntity user, int remainingUseTicks) {
		if (user instanceof PlayerEntity player && !player.getItemCooldownManager().isCoolingDown(this)) {
			player.getItemCooldownManager().set(this, MISSED_COOLDOWN);
		}
	}

	private static boolean allowDamage(LivingEntity entity, DamageSource source, float amount) {
		if (!(entity instanceof ServerPlayerEntity player) || !player.isUsingItem()
				|| !(player.getActiveItem().getItem() instanceof SilverSwordItem sword) || player.getItemUseTime() > WINDOW) {
			return true;
		}
		if (source.isIn(DamageTypeTags.BYPASSES_ARMOR) || source.isIn(DamageTypeTags.IS_EXPLOSION)
				|| source.isIn(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
			return true;
		}
		Entity direct = source.getSource();
		Entity attacker = source.getAttacker();
		boolean projectile = direct instanceof ProjectileEntity;
		boolean melee = direct instanceof LivingEntity && direct == attacker;
		if (!projectile && !melee) {
			return true;
		}
		Vec3d look = player.getRotationVec(1.0f).multiply(1, 0, 1);
		Vec3d toward = direct.getPos().subtract(player.getPos()).multiply(1, 0, 1);
		if (toward.lengthSquared() > 1e-4 && look.lengthSquared() > 1e-4 && toward.normalize().dotProduct(look.normalize()) < 0) {
			return true;
		}
		// caught: the blow does no harm
		player.getItemCooldownManager().set(sword, CAUGHT_COOLDOWN);
		player.stopUsingItem();
		ServerWorld world = player.getServerWorld();
		if (melee && attacker instanceof LivingEntity foe && !(foe instanceof BossMob)) {
			Vec3d away = foe.getPos().subtract(player.getPos()).multiply(1, 0, 1);
			Fx.push(foe, (away.lengthSquared() < 0.01 ? Vec3d.ZERO : away.normalize().multiply(1.2)).add(0, 0.35, 0));
		}
		Vec3d spark = player.getEyePos().add(toward.lengthSquared() > 1e-4 ? toward.normalize().multiply(0.7) : Vec3d.ZERO).add(0, -0.3, 0);
		Fx.particles(world, ParticleTypes.CRIT, spark, 16, 0.25, 0.3);
		Fx.particles(world, ParticleTypes.ENCHANTED_HIT, spark, 10, 0.2, 0.2);
		Fx.sound(world, player, SoundEvents.BLOCK_ANVIL_PLACE, 0.6f, 1.9f);
		Fx.sound(world, player, SoundEvents.ITEM_SHIELD_BLOCK, 1.0f, 1.3f);
		return false;
	}

	@Override
	public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
		tooltip.add(Text.translatable(getTranslationKey() + ".tooltip").formatted(Formatting.WHITE));
	}
}
