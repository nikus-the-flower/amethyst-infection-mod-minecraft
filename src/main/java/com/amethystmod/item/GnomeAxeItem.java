package com.amethystmod.item;

import com.amethystmod.VisualFx;
import com.amethystmod.entity.BeamEffectEntity;
import com.amethystmod.entity.BossMob;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.ToolMaterial;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.UseAction;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Axe of the Great Gnome: Kelhun's axe, sold by his student Ricardo. A tap of the use button sweeps
 * the axe all around you; holding it shows the arc of a leap straight ahead, the farther the higher
 * you look (drawn by the client, {@code LeapArcRenderer}), and letting go leaps there: the landing hurts and throws back the enemies around (bosses stand their ground), and
 * the leap itself never costs fall damage. Sneak and use on a log to strip it, as with any axe.
 */
public class GnomeAxeItem extends AxeItem {
	/** Held shorter than this, the use is a sweep; longer, it aims a leap. */
	public static final int LEAP_HOLD = 6;
	public static final double LEAP_RANGE = 16.0;
	public static final double MIN_LEAP = 3.0;
	public static final double SWEEP_RADIUS = 3.5;
	public static final double LAND_RADIUS = 4.0;
	public static final float LAND_DAMAGE = 12.0f;
	public static final int SWEEP_COOLDOWN = 20;
	public static final int LEAP_COOLDOWN = 100;
	/** A player's ballistics in the air: gravity, vertical drag and horizontal drag per tick. */
	private static final double GRAVITY = 0.08, DRAG_Y = 0.98, DRAG_XZ = 0.91;

	/** Players in the air after a leap, with the ticks they have flown. */
	private static final Map<UUID, Integer> LEAPING = new HashMap<>();

	public GnomeAxeItem(ToolMaterial material, Settings settings) {
		super(material, settings);
	}

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(GnomeAxeItem::tick);
		// the leap never costs fall damage, even when the landing is lower than the take-off
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
				!(source.isIn(DamageTypeTags.IS_FALL) && LEAPING.containsKey(entity.getUuid())));
	}

	@Override
	public ActionResult useOnBlock(ItemUsageContext context) {
		// a plain use is the axe's own (sweep or leap); stripping a log needs a sneak
		if (context.getPlayer() != null && !context.getPlayer().isSneaking()) {
			return ActionResult.PASS;
		}
		return super.useOnBlock(context);
	}

	@Override
	public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
		if (user.getItemCooldownManager().isCoolingDown(this)) {
			return TypedActionResult.fail(user.getStackInHand(hand));
		}
		user.setCurrentHand(hand);
		return TypedActionResult.consume(user.getStackInHand(hand));
	}

	@Override
	public int getMaxUseTime(ItemStack stack, LivingEntity user) {
		return 72000;
	}

	@Override
	public UseAction getUseAction(ItemStack stack) {
		return UseAction.SPEAR;
	}

	@Override
	public void onStoppedUsing(ItemStack stack, World world, LivingEntity user, int remainingUseTicks) {
		if (!(world instanceof ServerWorld serverWorld) || !(user instanceof ServerPlayerEntity player)) {
			return;
		}
		int used = getMaxUseTime(stack, user) - remainingUseTicks;
		EquipmentSlot slot = player.getActiveHand() == Hand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND;
		if (used < LEAP_HOLD) {
			sweep(serverWorld, player);
			player.getItemCooldownManager().set(this, SWEEP_COOLDOWN);
			stack.damage(1, player, slot);
			return;
		}
		Vec3d to = landing(serverWorld, player);
		if (to == null) {
			return;
		}
		player.setVelocity(launch(player.getPos(), to));
		player.velocityModified = true;
		player.fallDistance = 0;
		LEAPING.put(player.getUuid(), 0);
		player.swingHand(player.getActiveHand());
		player.getItemCooldownManager().set(this, LEAP_COOLDOWN);
		stack.damage(2, player, slot);
		VisualFx.burst(serverWorld, player.getPos().add(0, 0.1, 0), 0.4f, 0.35f, 0.15f, 6, BeamEffectEntity.PURE);
		Fx.sound(serverWorld, player, SoundEvents.ENTITY_GOAT_LONG_JUMP, 1.4f, 0.7f);
	}

	/** The axe swept all around: a hit for everything in reach, and a shove for all but the bosses. */
	private static void sweep(ServerWorld world, ServerPlayerEntity player) {
		Vec3d center = player.getPos();
		float damage = (float) player.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE) * 0.7f;
		for (LivingEntity e : Fx.around(world, center.add(0, 1, 0), SWEEP_RADIUS, Fx.hostileTo(player))) {
			e.damage(world.getDamageSources().playerAttack(player), damage);
			if (!(e instanceof BossMob)) {
				Vec3d away = e.getPos().subtract(center).multiply(1, 0, 1);
				Fx.push(e, (away.lengthSquared() < 0.01 ? Vec3d.ZERO : away.normalize().multiply(0.9)).add(0, 0.35, 0));
			}
		}
		// a ring of light runs out at waist height, as far as the axe reaches
		VisualFx.burst(world, center.add(0, 0.9, 0), 0.8f, 0.55f, 0.2f, 6, BeamEffectEntity.PURE);
		player.swingHand(player.getActiveHand());
		Fx.sound(world, player, SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, 1.4f, 0.6f);
	}

	/** The landing: the ground shakes, enemies around are hurt and thrown back. */
	private static void land(ServerWorld world, ServerPlayerEntity player) {
		Vec3d center = player.getPos();
		for (LivingEntity e : Fx.around(world, center.add(0, 0.5, 0), LAND_RADIUS, Fx.hostileTo(player))) {
			double dist = e.getPos().distanceTo(center);
			e.damage(world.getDamageSources().playerAttack(player), LAND_DAMAGE * (float) (1.0 - 0.4 * dist / LAND_RADIUS));
			if (!(e instanceof BossMob)) {
				Vec3d away = e.getPos().subtract(center).multiply(1, 0, 1);
				Fx.push(e, (away.lengthSquared() < 0.01 ? Vec3d.ZERO : away.normalize().multiply(1.3)).add(0, 0.55, 0));
			}
		}
		// a shock wave over the ground, out to the edge of the blow
		VisualFx.burst(world, center.add(0, 0.1, 0), 0.6f, 0.75f, 0.5f, (int) Math.ceil(LAND_RADIUS / 0.75), BeamEffectEntity.PURE);
		VisualFx.flash(world, center.add(0, 0.6, 0), 1.6f, 5, BeamEffectEntity.PURE);
		Fx.sound(world, player, SoundEvents.ENTITY_GENERIC_EXPLODE.value(), 0.8f, 1.3f);
		Fx.sound(world, player, SoundEvents.BLOCK_ANVIL_LAND, 0.6f, 0.6f);
	}

	private static void tick(MinecraftServer server) {
		if (LEAPING.isEmpty()) {
			return;
		}
		List<ServerPlayerEntity> landed = new ArrayList<>();
		for (Iterator<Map.Entry<UUID, Integer>> it = LEAPING.entrySet().iterator(); it.hasNext(); ) {
			Map.Entry<UUID, Integer> e = it.next();
			ServerPlayerEntity player = server.getPlayerManager().getPlayer(e.getKey());
			int flown = e.getValue() + 1;
			if (player == null || !player.isAlive() || flown > 200) {
				it.remove();
				continue;
			}
			e.setValue(flown);
			player.fallDistance = 0;
			if (flown > 3 && (player.isOnGround() || player.isTouchingWater())) {
				it.remove();
				landed.add(player);
			}
		}
		for (ServerPlayerEntity player : landed) {
			land(player.getServerWorld(), player);
		}
	}

	/**
	 * Where a leap would land: straight ahead, the farther the higher you look (3 blocks looking 30 degrees
	 * down or lower, 16 looking 45 degrees up or higher), on the ground nearest your own height there;
	 * if there is no room to stand, the spot moves back towards you. Null if there is none at all.
	 * Shared by the server (the leap) and the client (the arc it draws).
	 */
	public static Vec3d landing(World world, PlayerEntity player) {
		double up = -player.getPitch();
		double reach = MathHelper.clamp(MIN_LEAP + (up + 30.0) / 75.0 * (LEAP_RANGE - MIN_LEAP), MIN_LEAP, LEAP_RANGE);
		double yaw = Math.toRadians(player.getYaw());
		Vec3d dir = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
		for (double d = reach; d >= MIN_LEAP; d -= 0.5) {
			Vec3d spot = ground(world, player.getPos().add(dir.multiply(d)), player.getBlockY());
			if (spot != null) {
				return spot;
			}
		}
		return null;
	}

	/** The standing spot in this column nearest to height {@code y}: two free blocks over a solid one. */
	private static Vec3d ground(World world, Vec3d at, int y) {
		BlockPos.Mutable pos = new BlockPos.Mutable();
		// 0, +1, -1, +2, -2 ... : up to 6 above and 12 below
		for (int i = 0; i <= 24; i++) {
			int dy = (i & 1) == 1 ? i / 2 + 1 : -(i / 2);
			if (dy > 6 || dy < -12) {
				continue;
			}
			pos.set(at.x, y + dy, at.z);
			if (free(world, pos) && free(world, pos.up()) && !free(world, pos.down())) {
				return new Vec3d(at.x, pos.getY(), at.z);
			}
		}
		return null;
	}

	private static boolean free(World world, BlockPos pos) {
		return world.getBlockState(pos).getCollisionShape(world, pos).isEmpty() && world.getFluidState(pos).isEmpty();
	}

	/** Ticks in the air for a leap of this length: short hops are quick, long ones arc high. */
	private static int flightTicks(double horizontal) {
		return MathHelper.clamp((int) Math.round(12 + horizontal * 1.0), 14, 30);
	}

	/** The take-off velocity that lands a player on {@code to} after {@link #flightTicks} ticks of their own physics. */
	public static Vec3d launch(Vec3d from, Vec3d to) {
		Vec3d d = to.subtract(from);
		double horizontal = Math.sqrt(d.x * d.x + d.z * d.z);
		int t = flightTicks(horizontal);
		double xz = horizontal * (1 - DRAG_XZ) / (1 - Math.pow(DRAG_XZ, t));
		// height after t ticks is linear in the take-off speed: y = v0 * s + c
		double s = 0, c = 0, v = 0, k = 1;
		for (int i = 0; i < t; i++) {
			s += k;
			c += v;
			k *= DRAG_Y;
			v = (v - GRAVITY) * DRAG_Y;
		}
		double vy = MathHelper.clamp((d.y - c) / s, 0.3, 2.2);
		Vec3d flat = horizontal < 1e-4 ? Vec3d.ZERO : new Vec3d(d.x / horizontal * xz, 0, d.z / horizontal * xz);
		return new Vec3d(flat.x, vy, flat.z);
	}

	/** The points the leap passes through, one per tick, for the preview. */
	public static List<Vec3d> path(Vec3d from, Vec3d to) {
		Vec3d v = launch(from, to);
		int t = flightTicks(Math.sqrt(to.subtract(from).horizontalLengthSquared()));
		List<Vec3d> points = new ArrayList<>();
		Vec3d p = from;
		for (int i = 0; i < t; i++) {
			p = p.add(v);
			points.add(p);
			v = new Vec3d(v.x * DRAG_XZ, (v.y - GRAVITY) * DRAG_Y, v.z * DRAG_XZ);
		}
		return points;
	}

	@Override
	public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
		tooltip.add(Text.translatable(getTranslationKey() + ".tooltip").formatted(Formatting.GOLD));
	}
}
