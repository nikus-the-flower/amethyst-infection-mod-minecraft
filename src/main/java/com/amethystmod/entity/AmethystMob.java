package com.amethystmod.entity;

import com.amethystmod.effect.ModEffects;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.ai.goal.ActiveTargetGoal;
import net.minecraft.entity.ai.goal.LookAroundGoal;
import net.minecraft.entity.ai.goal.LookAtEntityGoal;
import net.minecraft.entity.ai.goal.RevengeGoal;
import net.minecraft.entity.ai.goal.WanderAroundFarGoal;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.world.World;

/** Base of every creature of the amethyst: crystal sounds, the blight on hit, and an action timer for animations. */
public abstract class AmethystMob extends HostileEntity implements CrystalKin {
	/** World time at which the current pose ends: sent once per pose instead of a countdown every tick. */
	private static final TrackedData<Long> ACTION_END = DataTracker.registerData(AmethystMob.class, TrackedDataHandlerRegistry.LONG);
	/** World time at which the current pose started: lets a model play a keyframe clip, not just a fixed pose. */
	private static final TrackedData<Long> ACTION_START = DataTracker.registerData(AmethystMob.class, TrackedDataHandlerRegistry.LONG);
	private static final TrackedData<Integer> ANIM = DataTracker.registerData(AmethystMob.class, TrackedDataHandlerRegistry.INTEGER);

	// Animation poses the models know (see GeoModel). ACTION_END says when the pose is over.
	public static final int ANIM_RAISE = 0;
	public static final int ANIM_THRUST = 1;
	public static final int ANIM_CAST = 2;
	public static final int ANIM_SLAM = 3;
	public static final int ANIM_SPREAD = 4;
	public static final int ANIM_CROUCH = 5;
	public static final int ANIM_KNEEL = 6;
	public static final int ANIM_SPIN = 7;
	/** A pounce at the target: the creatures' leap clip. */
	public static final int ANIM_LEAP = 8;

	/** The ability goal used last, so the same one is rarely chosen twice in a row. */
	public Object lastAbility;
	/** Self-test only: its abilities wait to be started by the test instead of choosing themselves. */
	public boolean scripted;

	protected AmethystMob(EntityType<? extends HostileEntity> type, World world) {
		super(type, world);
	}

	@Override
	protected void initDataTracker(DataTracker.Builder builder) {
		super.initDataTracker(builder);
		builder.add(ACTION_END, 0L);
		builder.add(ACTION_START, 0L);
		builder.add(ANIM, 0);
	}

	/** Remaining ticks of the current ability animation (0 = none). Synced to the client for the model. */
	public int getAction() {
		return (int) Math.max(0L, dataTracker.get(ACTION_END) - getWorld().getTime());
	}

	public void setAction(int ticks) {
		dataTracker.set(ACTION_END, ticks <= 0 ? 0L : getWorld().getTime() + ticks);
	}

	public int getAnim() {
		return dataTracker.get(ANIM);
	}

	/** World time at which the current pose started, and at which it ends (0 when none runs). */
	public long getActionStart() {
		return dataTracker.get(ACTION_START);
	}

	public long getActionEnd() {
		return dataTracker.get(ACTION_END);
	}

	/**
	 * Starts a pose for {@code ticks} ticks. Playing the pose that is already running only moves its end
	 * (the whirl refreshes its pose every tick), so the start is not sent again.
	 */
	public void play(int anim, int ticks) {
		if (anim != getAnim() || getAction() <= 0) {
			dataTracker.set(ACTION_START, getWorld().getTime());
		}
		dataTracker.set(ANIM, anim);
		setAction(ticks);
	}

	public static void infect(LivingEntity target, int ticks) {
		if (!com.amethystmod.ArtifactEvents.blightProof(target)) {
			// the blight lasts a little over half as long as its source says: it should hurt, not cripple
			target.addStatusEffect(new StatusEffectInstance(ModEffects.BLIGHT, ticks * 6 / 10));
		}
	}

	@Override
	public boolean tryAttack(Entity target) {
		boolean hit = super.tryAttack(target);
		if (hit && target instanceof LivingEntity living) {
			infect(living, 200);
		}
		return hit;
	}

	/** Attack players and whoever hurt us; creatures of the amethyst never fight each other. */
	protected void initTargets() {
		targetSelector.add(1, new RevengeGoal(this));
		targetSelector.add(2, new ActiveTargetGoal<>(this, PlayerEntity.class, true));
	}

	protected void initIdle() {
		goalSelector.add(7, new WanderAroundFarGoal(this, 0.8));
		goalSelector.add(8, new LookAtEntityGoal(this, PlayerEntity.class, 10.0f));
		goalSelector.add(8, new LookAroundGoal(this));
	}

	/** The infection glows; amethyst creatures do not need darkness to appear or to walk somewhere. */
	@Override
	public float getPathfindingFavor(net.minecraft.util.math.BlockPos pos, net.minecraft.world.WorldView world) {
		return 0.0f;
	}

	@Override
	protected SoundEvent getAmbientSound() {
		return SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME;
	}

	@Override
	protected SoundEvent getHurtSound(DamageSource source) {
		return SoundEvents.BLOCK_AMETHYST_CLUSTER_HIT;
	}

	@Override
	protected SoundEvent getDeathSound() {
		return SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK;
	}
}
