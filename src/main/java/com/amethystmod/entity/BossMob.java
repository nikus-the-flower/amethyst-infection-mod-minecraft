package com.amethystmod.entity;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.world.World;

/** A boss: boss bar, no despawning and health that grows with the number of players nearby. */
public abstract class BossMob extends AmethystMob {
	protected final ServerBossBar bar;
	private final double baseHealth;
	private int lastPlayerCount = 1;

	protected BossMob(EntityType<? extends HostileEntity> type, World world) {
		super(type, world);
		bar = new ServerBossBar(getDisplayName(), BossBar.Color.PURPLE, BossBar.Style.NOTCHED_10);
		baseHealth = getMaxHealth();
		experiencePoints = 500;
		setPersistent();
	}

	/** Players currently in the fight. */
	protected java.util.List<ServerPlayerEntity> fighters(double range) {
		if (!(getWorld() instanceof ServerWorld world)) {
			return java.util.List.of();
		}
		return BossFx.playersNear(world, getPos(), range);
	}

	/**
	 * Who an attack on everyone in the fight covers: the players, plus (in the self-test) the armoured
	 * stand-ins the balance table measures damage on.
	 */
	public java.util.List<net.minecraft.entity.LivingEntity> areaTargets(double range) {
		java.util.List<net.minecraft.entity.LivingEntity> list = new java.util.ArrayList<>(fighters(range));
		for (net.minecraft.entity.LivingEntity e : com.amethystmod.SelfTest.STAND_INS) {
			if (e.getWorld() == getWorld() && e.isAlive() && e.squaredDistanceTo(this) <= range * range) {
				list.add(e);
			}
		}
		return list;
	}

	@Override
	protected void mobTick() {
		super.mobTick();
		bar.setPercent(getHealth() / getMaxHealth());
		if (age % 10 == 0) {
			updateBarViewers();
		}
		if (age % 40 == 0) {
			int count = Math.max(1, fighters(64).size());
			lastPlayerCount = count;
		}
	}

	/** Players farther than this from the boss do not see its bar. */
	protected static final double BAR_RANGE = 50.0;

	/** Whether the fight has begun (its opening scene started), so the bar may show at all. */
	protected boolean barReady() {
		return true;
	}

	/** The bar shows only to players close to the fight, and only once it has begun. */
	private void updateBarViewers() {
		if (!(getWorld() instanceof ServerWorld)) {
			return;
		}
		boolean ready = barReady() && isAlive();
		for (ServerPlayerEntity p : java.util.List.copyOf(bar.getPlayers())) {
			if (!ready || p.getWorld() != getWorld() || p.squaredDistanceTo(this) > BAR_RANGE * BAR_RANGE) {
				bar.removePlayer(p);
			}
		}
		if (ready) {
			for (ServerPlayerEntity p : ((ServerWorld) getWorld()).getPlayers(
					pl -> pl.networkHandler != null && pl.squaredDistanceTo(this) <= BAR_RANGE * BAR_RANGE)) {
				bar.addPlayer(p);
			}
		}
	}

	protected float damageScale() {
		return (float) (1.0 + 0.7 * (lastPlayerCount - 1));
	}

	/** For the fight log: what the incoming damage is divided by. */
	public float fightDamageScale() {
		return damageScale();
	}

	/** For the fight log: the name of damage the boss deals outside an announced attack (its own ticks, melee). */
	public String fightAttack() {
		return "melee";
	}

	/** Whether a fight is on: a player who falls in it is spared (see BossDeaths), and nobody may build near it. */
	public boolean fightActive() {
		return false;
	}

	/** Where a player who fell in this fight wakes up: the entrance of the arena. */
	public net.minecraft.world.TeleportTarget fallenReturn(ServerWorld world, ServerPlayerEntity player) {
		return new net.minecraft.world.TeleportTarget(world.getServer().getOverworld(),
				net.minecraft.util.math.Vec3d.ofBottomCenter(world.getServer().getOverworld().getSpawnPos()),
				net.minecraft.util.math.Vec3d.ZERO, player.getYaw(), 0.0f, net.minecraft.world.TeleportTarget.NO_OP);
	}

	/** A player fell in this fight and was spared. */
	public void playerFell(ServerPlayerEntity player) {
	}

	/** For the fight log: a note on the boss's state worth reporting, or an empty string. */
	public String fightNote() {
		return "";
	}

	/** For the fight log: the phase the fight is in (1 = first). */
	public int fightPhase() {
		return 1;
	}

	/** A plain melee blow is an attack too: it is logged as aimed at its target. */
	@Override
	public boolean tryAttack(Entity target) {
		if (com.amethystmod.FightLog.current() == null && target instanceof net.minecraft.entity.LivingEntity living) {
			com.amethystmod.FightLog.attack(this, fightAttack(), living, 2);
		}
		return super.tryAttack(target);
	}

	/**
	 * More players, tougher boss: every extra player adds 70% effective health. Health itself is
	 * capped at 1024 by the game, so incoming damage is divided instead.
	 */
	@Override
	public boolean damage(net.minecraft.entity.damage.DamageSource source, float amount) {
		if (!source.isOf(net.minecraft.entity.damage.DamageTypes.GENERIC_KILL)) {
			amount /= damageScale();
		}
		return super.damage(source, amount);
	}

	@Override
	public void onStartedTrackingBy(ServerPlayerEntity player) {
		super.onStartedTrackingBy(player);
	}

	@Override
	public void onStoppedTrackingBy(ServerPlayerEntity player) {
		super.onStoppedTrackingBy(player);
		bar.removePlayer(player);
	}

	@Override
	public void setCustomName(Text name) {
		super.setCustomName(name);
		bar.setName(getDisplayName());
	}

	@Override
	public void remove(Entity.RemovalReason reason) {
		super.remove(reason);
		bar.clearPlayers();
	}

	@Override
	public boolean canImmediatelyDespawn(double distanceSquared) {
		return false;
	}

	@Override
	public boolean canUsePortals(boolean allowVehicles) {
		return false;
	}
}
