package com.amethystmod.entity;

import com.amethystmod.FightLog;
import com.amethystmod.ModParticles;
import com.amethystmod.item.Fx;
import com.amethystmod.world.Reflection;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.data.DataTracker;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.data.TrackedDataHandlerRegistry;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.TeleportTarget;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Amitariel, apostle of the Amethyst. Greets those who climb the tower, offers them to become
 * followers (answer "yes" in chat and you die; "no", or silence, starts the fight) and then
 * fights in two phases. Phase 1: lunges, shard barrages, crystal pillars, guards. Phase 2
 * (below half health): he transforms and adds a shard storm and blink strikes.
 * <p>
 * The fight is not held in his hall: when it begins he drives his spear into the floor, the hall cracks and
 * shatters like a mirror, and everyone in it falls into its reflection, a wider arena of his own
 * ({@link Reflection}). Its last shattering brings them back.
 */
public class AmitarielEntity extends BossMob {
	private enum State {
		DORMANT, TALKING, ASKING, FIGHT, TRANSFORM,
		/** The hall cracks before it shatters into his reflection. */
		SHATTER
	}

	private static final TrackedData<Integer> PHASE = DataTracker.registerData(AmitarielEntity.class, TrackedDataHandlerRegistry.INTEGER);
	private static final Identifier ENRAGE_ID = Identifier.of("amethystmod", "amitariel_enrage");
	private static final String[] SPEECH = {
			"message.amethystmod.amitariel.line1", "message.amethystmod.amitariel.line2",
			"message.amethystmod.amitariel.line3", "message.amethystmod.amitariel.line4",
			"message.amethystmod.amitariel.question"};
	private static final Set<String> YES = Set.of("да", "yes", "y", "д", "ага", "согласен", "принимаю", "конечно", "так", "згоден", "приймаю");
	private static final Set<String> NO = Set.of("нет", "no", "n", "н", "не", "никогда", "неа", "ні", "ніколи");

	private State state = State.DORMANT;
	private int stateTicks;
	private int line;
	private int askTicks;
	private int lungeTicks;
	private boolean lungeHit;
	/** After the blink he appears behind his target and strikes this many ticks later (0 = no blow coming). */
	private int blinkStrike;
	private LivingEntity blinkTarget;
	/** Ticks between the blink and the blow: long enough to turn and step out of reach once you hear the crack. */
	private static final int BLINK_DELAY = 18;
	/** Reach of the lunge around his body: wide enough to hit, narrow enough to sidestep on foot. */
	private static final double LUNGE_REACH = 1.4;
	/** Everything he deals is multiplied by this (before weakening and the purified armour). */
	public static final float DAMAGE_BOOST = 1.5f;
	private int dying;
	/** He has met these travellers before: when they come back he fights at once. */
	private boolean met;
	/** Ticks with nobody left to fight in his reflection; at ALONE_TICKS he goes home. */
	private int alone;
	/** Times the whole party fell to him (0-4): each takes 5% off the damage he deals. Rewinding time drains him. */
	private int weakening;
	/** Someone fell in this attempt: if nobody is left, it counts as the party's defeat. */
	private boolean fellThisAttempt;
	/** Ticks he waits in the centre of his reflection before he attacks, unless someone comes close. */
	private int grace;
	private static final int MAX_WEAKENING = 4;
	private static final float WEAKENING_STEP = 0.05f;
	private static final int GRACE_TICKS = 100;
	private static final double GRACE_RANGE = 10.0;
	private static final int ALONE_TICKS = 200;
	/** The tick of the shattering at which his spear strikes the floor and the hall breaks. */
	private static final int SHATTER_HIT = 40;
	/** Ticks from the shatter until everyone falls through: the shards fly and the light floods in. */
	private static final int SHATTER_FALL = 32;
	/** The cracks of space start to run this many ticks into the shatter. */
	private static final int SHATTER_CRACK = 8;
	private Vec3d lungeDir = Vec3d.ZERO;
	/** A move that plays out after its wind-up: the whirl or the leap. While it runs nothing else does. */
	private static final int ACT_NONE = 0;
	private static final int ACT_SPIN = 1;
	private static final int ACT_LEAP = 2;
	private int action;
	private int actionTicks;
	private Vec3d leapSpot = Vec3d.ZERO;
	private static final int DEATH_TICKS = 80;
	/*
	 * Moves of his own, so his model (AmitarielAnimator) knows which keyframe clip to play: the shared poses
	 * (AmethystMob.ANIM_*) cannot tell the whirl from the storm or the leap from the blink. The ids continue
	 * after the shared ones; the other models never see them.
	 */
	public static final int ANIM_WHIRL = 20;
	public static final int ANIM_STORM = 21;
	public static final int ANIM_LEAP = 22;
	public static final int ANIM_LEAP_AIR = 23;
	public static final int ANIM_LEAP_LAND = 24;
	public static final int ANIM_BLINK = 25;
	public static final int ANIM_PILLARS = 26;
	public static final int ANIM_INTRO = 27;
	public static final int ANIM_TRANSFORM = 28;

	public AmitarielEntity(EntityType<? extends HostileEntity> type, World world) {
		super(type, world);
		nameBar();
	}

	public static DefaultAttributeContainer.Builder attributes() {
		return HostileEntity.createHostileAttributes()
				.add(EntityAttributes.GENERIC_MAX_HEALTH, 450)
				.add(EntityAttributes.GENERIC_MOVEMENT_SPEED, 0.23)
				.add(EntityAttributes.GENERIC_ATTACK_DAMAGE, 16)
				.add(EntityAttributes.GENERIC_ARMOR, 10)
				.add(EntityAttributes.GENERIC_KNOCKBACK_RESISTANCE, 0.8)
				// he walks up the dais and over a block in his way, instead of getting stuck at its edge
				.add(EntityAttributes.GENERIC_STEP_HEIGHT, 1.1)
				.add(EntityAttributes.GENERIC_FOLLOW_RANGE, 48);
	}

	@Override
	protected void initDataTracker(DataTracker.Builder builder) {
		super.initDataTracker(builder);
		builder.add(PHASE, 1);
	}

	/** 1 before the transformation, 2 after (the model switches texture). */
	@Override
	protected boolean barReady() {
		return state != State.DORMANT;
	}

	/** The bar shows only his name, without the title, and how weakened he is. */
	private void nameBar() {
		Text name = hasCustomName() ? getDisplayName() : Text.translatable("title.amethystmod.amitariel");
		bar.setName(weakening > 0 ? Text.translatable("bossbar.amethystmod.amitariel.weakened", name, weakening * 5) : name);
	}

	/** How many times the party fell to him: his damage is 5% lower for each (see ArtifactEvents). */
	public int weakening() {
		return weakening;
	}

	public float weakeningFactor() {
		return 1.0f - WEAKENING_STEP * weakening;
	}

	/** What his damage is multiplied by: the base boost, less the weakening. */
	public float damageFactor() {
		return DAMAGE_BOOST * weakeningFactor();
	}

	@Override
	public boolean fightActive() {
		return dying > 0 || state == State.FIGHT || state == State.TRANSFORM || state == State.SHATTER;
	}

	/** Who fell wakes in the hall, at the travellers' arrival point, a few steps from the crack. */
	@Override
	public net.minecraft.world.TeleportTarget fallenReturn(ServerWorld world, ServerPlayerEntity player) {
		ServerWorld overworld = world.getServer().getOverworld();
		com.amethystmod.world.TowerState tower = com.amethystmod.world.TowerState.get(overworld);
		if (tower.built) {
			com.amethystmod.world.TowerDesign design = new com.amethystmod.world.TowerDesign(tower.baseY);
			return new net.minecraft.world.TeleportTarget(overworld, Vec3d.ofBottomCenter(design.arrivalPos()), Vec3d.ZERO, 180.0f, 0.0f,
					net.minecraft.world.TeleportTarget.NO_OP);
		}
		return super.fallenReturn(world, player);
	}

	@Override
	public void playerFell(ServerPlayerEntity player) {
		fellThisAttempt = true;
	}

	@Override
	public String fightNote() {
		return weakening > 0 ? "weakened: his damage -" + weakening * 5 + "% after " + weakening + " defeats of the party" : "not weakened";
	}

	@Override
	public void setCustomName(Text name) {
		super.setCustomName(name);
		nameBar();
	}

	public int getPhase() {
		return dataTracker.get(PHASE);
	}

	/** Client only: where his animation clip stands (kept by the model between frames). */
	public Object clientAnim;

	@Override
	protected void initGoals() {
		goalSelector.add(0, new Busy());
		goalSelector.add(1, new SwimGoal(this));
		goalSelector.add(2, new Blink(this));
		goalSelector.add(2, new Lunge(this));
		goalSelector.add(2, new Pillars(this));
		goalSelector.add(2, new Storm(this));
		goalSelector.add(2, new Whirl(this));
		goalSelector.add(2, new Leap(this));
		goalSelector.add(2, new Spears(this));
		goalSelector.add(3, shards());
		goalSelector.add(4, new MeleeAttackGoal(this, 1.0, false) {
			@Override
			public boolean canStart() {
				return !scripted && super.canStart();
			}
		});
		initIdle();
		initTargets();
	}

	private AbilityGoals.Windup shards() {
		return new AbilityGoals.ShootShards(this, 5, 28, 26, 160, 5, 9.0f, 8.0f, 1.3f) {
			@Override
			protected boolean inRange(LivingEntity target, double distanceSq) {
				return !busy() && super.inRange(target, distanceSq);
			}

			@Override
			protected int hitWindow() {
				return 40;
			}
		};
	}

	@Override
	public String fightAttack() {
		if (state == State.TRANSFORM) {
			return "Transformation";
		}
		if (action == ACT_SPIN) {
			return "Whirl";
		}
		if (action == ACT_LEAP) {
			return "Leap";
		}
		return lungeTicks > 0 ? "Lunge" : "melee";
	}

	@Override
	public int fightPhase() {
		return getPhase();
	}

	// ---- no fighting before the conversation is over ---------------------------------

	@Override
	public void setTarget(LivingEntity target) {
		super.setTarget(state == State.FIGHT && dying == 0 ? target : null);
	}

	@Override
	public boolean damage(DamageSource source, float amount) {
		if (dying > 0 && !source.isOf(net.minecraft.entity.damage.DamageTypes.GENERIC_KILL)) {
			return false;
		}
		if (state == State.TRANSFORM || state == State.SHATTER) {
			return false;
		}
		// the killing blow starts his death scene instead
		if (getWorld() instanceof ServerWorld world && dying == 0
				&& !source.isOf(net.minecraft.entity.damage.DamageTypes.GENERIC_KILL)
				&& amount / damageScale() >= getHealth()) {
			boolean hurt = super.damage(source, Math.max(0, (getHealth() - 1.0f) * damageScale()));
			beginDeath(world);
			return hurt;
		}
		if ((state == State.DORMANT || state == State.TALKING || state == State.ASKING)
				&& source.getAttacker() instanceof ServerPlayerEntity) {
			startFight("message.amethystmod.amitariel.attacked");
		}
		return super.damage(source, amount);
	}

	private void say(ServerWorld world, String key) {
		Text message = Text.empty()
				.append(Text.translatable("entity.amethystmod.amitariel.short").formatted(Formatting.LIGHT_PURPLE, Formatting.BOLD))
				.append(Text.literal(": ").formatted(Formatting.GRAY))
				.append(Text.translatable(key).formatted(Formatting.LIGHT_PURPLE, Formatting.ITALIC));
		for (ServerPlayerEntity p : world.getPlayers(pl -> pl.squaredDistanceTo(this) < 64 * 64)) {
			p.sendMessage(message, false);
		}
		Fx.sound(world, this, SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2.0f, 0.5f);
		Fx.particles(world, ModParticles.CRYSTAL_SPARK, getPos().add(0, 2.2, 0), 14, 0.5, 0.05);
	}

	private void startFight(String key) {
		met = true;
		if (getWorld() instanceof ServerWorld world) {
			say(world, key);
			Fx.sound(world, this, SoundEvents.ENTITY_WITHER_SPAWN, 1.5f, 1.3f);
			// the fight moves into his reflection, if there is one to move into
			if (!Reflection.isIn(world) && Reflection.world(world.getServer()) != null) {
				action = ACT_NONE;
				lungeTicks = 0;
				state = State.SHATTER;
				stateTicks = 0;
				return;
			}
		}
		state = State.FIGHT;
		stateTicks = 0;
		for (ServerPlayerEntity p : fighters(30)) {
			setTarget(p);
			break;
		}
	}

	/** Called for every chat message sent near the boss while he waits for an answer. */
	public void onAnswer(ServerPlayerEntity player, String raw) {
		if (state != State.ASKING || !(getWorld() instanceof ServerWorld world)) {
			return;
		}
		String text = raw.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]", "");
		if (YES.contains(text)) {
			say(world, "message.amethystmod.amitariel.yes");
			Fx.particles(world, ModParticles.PRISM_FLARE, player.getPos().add(0, 1, 0), 60, 0.4, 0.4);
			player.damage(world.getDamageSources().genericKill(), Float.MAX_VALUE);
			if (fighters(30).isEmpty()) {
				state = State.DORMANT;
				stateTicks = 0;
			}
		} else if (NO.contains(text)) {
			startFight("message.amethystmod.amitariel.no");
		}
	}

	@Override
	public void tick() {
		super.tick();
		if (getWorld().isClient && age % 16 == 0) {
			getWorld().addParticle(ModParticles.CRYSTAL_SPARK, getX() + random.nextGaussian() * 0.5, getY() + 1.5 + random.nextGaussian(),
					getZ() + random.nextGaussian() * 0.5, random.nextGaussian() * 0.01, random.nextGaussian() * 0.01, random.nextGaussian() * 0.01);
		}
	}

	@Override
	protected void mobTick() {
		super.mobTick();
		if (!(getWorld() instanceof ServerWorld world)) {
			return;
		}
		if (dying > 0) {
			deathTick(world);
			return;
		}

		switch (state) {
			case DORMANT -> {
				getNavigation().stop();
				if (age % 10 == 0) {
					if (met && fighters(12).stream().anyMatch(p -> Math.abs(p.getY() - getY()) < 3 && canSee(p))) {
						// they came back: no more talking
						startFight("message.amethystmod.amitariel.again");
					} else if (fighters(12).stream().anyMatch(p -> Math.abs(p.getY() - getY()) < 3 && canSee(p))) {
						state = State.TALKING;
						stateTicks = 0;
						line = 0;
						play(ANIM_INTRO, 100);
						Cutscenes.play(fighters(30), this, 100, Text.translatable("title.amethystmod.amitariel"),
								Text.translatable("title.amethystmod.amitariel.sub"));
						Fx.sound(world, this, SoundEvents.BLOCK_BEACON_ACTIVATE, 2.0f, 0.6f);
					}
				}
			}
			case TALKING -> {
				getNavigation().stop();
				faceNearestPlayer();
				if (stateTicks % 75 == 0) {
					say(world, SPEECH[line]);
					if (++line >= SPEECH.length) {
						state = State.ASKING;
						askTicks = 20 * 40;
					}
				}
				stateTicks++;
			}
			case ASKING -> {
				getNavigation().stop();
				faceNearestPlayer();
				List<ServerPlayerEntity> near = fighters(40);
				if (near.isEmpty()) {
					state = State.DORMANT;
				} else if (--askTicks <= 0) {
					startFight("message.amethystmod.amitariel.timeout");
				}
			}
			case TRANSFORM -> transformTick(world);
			case SHATTER -> shatterTick(world);
			case FIGHT -> fightTick(world);
		}
	}

	private void faceNearestPlayer() {
		ServerPlayerEntity nearest = null;
		double best = Double.MAX_VALUE;
		for (ServerPlayerEntity p : fighters(40)) {
			double d = p.squaredDistanceTo(this);
			if (d < best) {
				best = d;
				nearest = p;
			}
		}
		if (nearest != null) {
			getLookControl().lookAt(nearest, 30.0f, 30.0f);
		}
	}

	private void fightTick(ServerWorld world) {
		float health = getHealth() / getMaxHealth();
		if (getPhase() == 1 && health < 0.5f) {
			action = ACT_NONE;
			state = State.TRANSFORM;
			stateTicks = 0;
			setTarget(null);
			return;
		}
		if (fighters(50).isEmpty() && age % 100 == 0) {
			heal(10.0f);
		}
		// nobody left in the fight (they fell or fled): he goes home, whole again
		alone = fighters(Reflection.isIn(world) ? 80 : 50).isEmpty() ? alone + 1 : 0;
		if (alone >= ALONE_TICKS) {
			goHome(world);
			return;
		}
		if (grace > 0) {
			// just through the mirror: he lets them look around first, unless someone comes close
			grace--;
			getNavigation().stop();
			faceNearestPlayer();
			if (fighters(GRACE_RANGE).isEmpty()) {
				if (grace > 0) {
					setTarget(null);
					return;
				}
			}
			grace = 0;
			for (ServerPlayerEntity p : fighters(40)) {
				setTarget(p);
				break;
			}
		}
		if (action == ACT_SPIN) {
			spinTick(world);
		} else if (action == ACT_LEAP) {
			leapTick(world);
		}
		if (blinkStrike > 0) {
			blinkStrikeTick(world);
		}

		if (lungeTicks > 0) {
			lungeTicks--;
			// he drives on for the first ticks of the dash, hopping over a block in his way
			if (lungeTicks > 9 && !lungeHit) {
				setVelocity(lungeDir.x * 1.3, getVelocity().y, lungeDir.z * 1.3);
				velocityModified = true;
			}
			if (horizontalCollision && isOnGround()) {
				setVelocity(getVelocity().x, 0.5, getVelocity().z);
				velocityModified = true;
			}
			world.spawnParticles(ModParticles.CRYSTAL_SPARK, getX(), getY() + 1, getZ(), 2, 0.3, 0.5, 0.3, 0.05);
			if (!lungeHit) {
				FightLog.during("Lunge", () -> {
					for (LivingEntity e : Fx.around(world, getPos().add(0, 1, 0), LUNGE_REACH, BossFx.foesOf(this))) {
						lungeHit = true;
						e.damage(world.getDamageSources().mobAttack(this), 14.0f);
						// a fast dash: it carries you along, barely off the ground
						Fx.push(e, getVelocity().multiply(0.8).add(0, 0.2, 0));
						AmethystMob.infect(e, 200);
					}
				});
			}
		}
	}

	/** The transformation: he stops, shouts, and blasts everyone away. */
	private void transformTick(ServerWorld world) {
		getNavigation().stop();
		setVelocity(0, getVelocity().y, 0);
		if (stateTicks == 0) {
			say(world, "message.amethystmod.amitariel.phase2");
			Fx.sound(world, this, SoundEvents.ENTITY_WARDEN_ROAR, 3.0f, 0.7f);
			play(ANIM_TRANSFORM, 72);
			Cutscenes.play(fighters(40), this, 70, Text.translatable("title.amethystmod.amitariel.phase2"),
					Text.translatable("message.amethystmod.amitariel.phase2"));
		}
		if (stateTicks % 10 == 0) {
			Cutscenes.shake(world, getPos(), 40, 0.3f + stateTicks / 70.0f, 8);
		}
		if (stateTicks % 4 == 0) {
			Fx.particles(world, ModParticles.PRISM_FLARE, getPos().add(0, 1.5, 0), 4, 1.2, 0.3);
		}
		if (stateTicks == 70) {
			dataTracker.set(PHASE, 2);
			bar.setColor(BossBar.Color.RED);
			EntityAttributeInstance speed = getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
			speed.addPersistentModifier(new EntityAttributeModifier(ENRAGE_ID, 0.15, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
			EntityAttributeInstance damage = getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE);
			damage.addPersistentModifier(new EntityAttributeModifier(ENRAGE_ID, 0.35, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
			FightLog.during("Transformation", () -> BossFx.erupt(world, this, getPos(), 12, 10.0f, false, 0.0));
			BossFx.spikeRing(world, getPos(), 7, 10, 1.4f);
			Cutscenes.shake(world, getPos(), 50, 3.0f, 16);
			for (LivingEntity e : Fx.around(world, getPos(), 14, BossFx.foesOf(this))) {
				Vec3d away = e.getPos().subtract(getPos()).multiply(1, 0, 1).normalize().multiply(2.0);
				// thrown back, low over the floor: a high throw would end in fall damage after the cutscene
				Fx.push(e, away.add(0, 0.3, 0));
			}
			Fx.sound(world, this, SoundEvents.ENTITY_GENERIC_EXPLODE.value(), 3.0f, 0.6f);
			heal(getMaxHealth() * 0.05f);
			state = State.FIGHT;
			for (ServerPlayerEntity p : fighters(40)) {
				setTarget(p);
				break;
			}
		}
		stateTicks++;
	}

	/** He falls to his knees, speaks his last words, and the crystal in him cracks. */
	private void beginDeath(ServerWorld world) {
		dying = DEATH_TICKS;
		action = ACT_NONE;
		lungeTicks = 0;
		setTarget(null);
		getNavigation().stop();
		// a wind-up cut short would end his death pose (Windup.stop clears the action), so stop them first
		goalSelector.getGoals().stream().filter(net.minecraft.entity.ai.goal.PrioritizedGoal::isRunning).toList()
				.forEach(net.minecraft.entity.ai.goal.PrioritizedGoal::stop);
		play(ANIM_KNEEL, DEATH_TICKS + 20);
		say(world, "message.amethystmod.amitariel.death");
		Cutscenes.play(fighters(40), this, DEATH_TICKS, Text.translatable("title.amethystmod.amitariel.death"),
				Text.translatable("message.amethystmod.amitariel.death"));
		Fx.sound(world, this, SoundEvents.ENTITY_WARDEN_DEATH, 2.0f, 1.2f);
	}

	private void deathTick(ServerWorld world) {
		dying--;
		setVelocity(0, getVelocity().y, 0);
		getNavigation().stop();
		if (dying % 8 == 0) {
			Fx.particles(world, ModParticles.PRISM_FLARE, getPos().add(0, 1.2, 0), 4, 0.6, 0.1);
			Fx.sound(world, this, SoundEvents.BLOCK_AMETHYST_BLOCK_BREAK, 1.5f, 0.6f + (DEATH_TICKS - dying) / 100.0f);
		}
		if (dying == 0) {
			BossFx.spikeRing(world, getPos(), 3, 8, 1.2f);
			Cutscenes.shake(world, getPos(), 40, 2.0f, 12);
			super.damage(world.getDamageSources().genericKill(), Float.MAX_VALUE);
			RiftManager.openTowerRift(world.getServer().getOverworld());
			if (Reflection.isIn(world)) {
				// his reflection outlives him a moment (his drops fall), then shatters and lets everyone go
				com.amethystmod.VisualFx.mirror(world, Reflection.center(), 30.0f, 40, getRandom().nextInt(100000));
				Reflection.collapse(world.getServer(), 72);
			}
		}
	}

	/**
	 * The hall cracks: he raises his spear, cracks of light run out across the floor and the view of everyone
	 * here, then his spear strikes and the hall shatters like a mirror. Everyone in it falls into its reflection.
	 */
	private void shatterTick(ServerWorld world) {
		getNavigation().stop();
		setVelocity(0, getVelocity().y, 0);
		faceNearestPlayer();
		int t = stateTicks++;
		if (t == 0 && !Reflection.prepare(world, getPos())) {
			// no reflection to go to: the fight stays here
			state = State.FIGHT;
			for (ServerPlayerEntity p : fighters(30)) {
				setTarget(p);
				break;
			}
			return;
		}
		if (t == 6) {
			// the slam clip strikes 8 ticks before the end of the pose: on SHATTER_HIT
			play(ANIM_PILLARS, SHATTER_HIT - t + 8);
			Fx.sound(world, this, SoundEvents.BLOCK_BEACON_DEACTIVATE, 3.0f, 0.5f);
		}
		if (t == SHATTER_CRACK) {
			// space itself cracks around the hall like a dome of glass, and breaks on the blow
			com.amethystmod.VisualFx.mirror(world, getPos(), 11.0f, SHATTER_HIT - SHATTER_CRACK, getRandom().nextInt(100000));
		}
		if (t < SHATTER_HIT && t % 2 == 0) {
			// cracks of light run out along the floor from his feet
			float grown = (t + 2) / (float) SHATTER_HIT;
			for (int ray = 0; ray < 7; ray++) {
				double a = ray * Math.PI * 2 / 7 + Math.sin(ray * 3.7) * 0.4 + Math.sin(t * 0.3 + ray) * 0.15;
				double r = 1.0 + grown * 11.0;
				Vec3d at = getPos().add(Math.cos(a) * r, 0.1, Math.sin(a) * r);
				world.spawnParticles(ModParticles.PRISM_FLARE, at.x, at.y, at.z, 2, 0.15, 0.02, 0.15, 0.0);
				world.spawnParticles(ModParticles.CRYSTAL_SPARK, at.x, at.y + 0.3, at.z, 1, 0.2, 0.3, 0.2, 0.02);
			}
			if (t % 6 == 0) {
				Fx.sound(world, this, SoundEvents.BLOCK_GLASS_HIT, 2.0f, 0.5f + grown * 0.6f);
				Fx.sound(world, this, SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 2.0f, 0.4f + grown);
			}
			if (t % 10 == 0) {
				Cutscenes.shake(world, getPos(), 24, 0.2f + grown * 0.8f, 10);
			}
		}
		if (t == SHATTER_HIT) {
			Fx.sound(world, this, SoundEvents.BLOCK_GLASS_BREAK, 4.0f, 0.5f);
			Fx.sound(world, this, SoundEvents.ENTITY_WARDEN_SONIC_BOOM, 3.0f, 0.7f);
			Fx.sound(world, this, SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, 3.0f, 0.4f);
			Fx.particles(world, ModParticles.PRISM_FLARE, getPos().add(0, 1, 0), 80, 4.0, 0.3);
			Cutscenes.shake(world, getPos(), 24, 1.2f, 12);
		}
		if (t == SHATTER_HIT + SHATTER_FALL - 24) {
			// the light behind the mirror floods their view; it holds while they cross over
			for (ServerPlayerEntity p : hallPlayers()) {
				net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(p, new com.amethystmod.ModNetworking.MirrorShatter(20, 34));
			}
		}
		if (t < SHATTER_HIT + SHATTER_FALL) {
			return;
		}
		for (ServerPlayerEntity p : hallPlayers()) {
			Reflection.pull(p, false);
		}
		state = State.FIGHT;
		stateTicks = 0;
		alone = 0;
		ServerWorld into = Reflection.world(world.getServer());
		Vec3d at = Reflection.center();
		if (into != null && teleportTo(new TeleportTarget(into, at, Vec3d.ZERO, getYaw(), 0, TeleportTarget.NO_OP))
				instanceof AmitarielEntity there && there.getWorld() instanceof ServerWorld arena) {
			there.arrived(arena);
		}
	}

	/** Everyone on his floor of the hall. */
	private List<ServerPlayerEntity> hallPlayers() {
		List<ServerPlayerEntity> out = new ArrayList<>();
		for (ServerPlayerEntity p : fighters(30)) {
			if (Math.abs(p.getY() - getY()) < 12 && !p.isSpectator()) {
				out.add(p);
			}
		}
		return out;
	}

	/** Just through the mirror: he speaks, the reflection rings, the fight goes on. */
	private void arrived(ServerWorld world) {
		say(world, "message.amethystmod.amitariel.reflection");
		Fx.particles(world, ModParticles.PRISM_FLARE, getPos().add(0, 1.5, 0), 60, 1.2, 0.2);
		Cutscenes.shake(world, getPos(), 40, 1.5f, 14);
		play(ANIM_SPREAD, 20);
		grace = GRACE_TICKS;
	}

	/** Nobody is left to fight in his reflection: he returns to his hall, whole again, and waits. */
	private void goHome(ServerWorld world) {
		alone = 0;
		grace = 0;
		if (fellThisAttempt) {
			// the whole party fell: he rewinds the fight, and it costs him
			fellThisAttempt = false;
			if (weakening < MAX_WEAKENING) {
				weakening++;
				Text text = Text.translatable("message.amethystmod.amitariel.weakened", weakening * 5).formatted(Formatting.LIGHT_PURPLE, Formatting.ITALIC);
				net.minecraft.world.TeleportTarget home = Reflection.home(world.getServer(), 0);
				for (ServerPlayerEntity p : world.getServer().getPlayerManager().getPlayerList()) {
					if ((p.getWorld() == home.world() && p.squaredDistanceTo(home.pos()) < 80 * 80) || p.getWorld() == world) {
						p.sendMessage(text, false);
					}
				}
			}
			nameBar();
		}
		action = ACT_NONE;
		lungeTicks = 0;
		state = State.DORMANT;
		setTarget(null);
		if (getPhase() == 2) {
			dataTracker.set(PHASE, 1);
			bar.setColor(BossBar.Color.PURPLE);
			getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED).removeModifier(ENRAGE_ID);
			getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE).removeModifier(ENRAGE_ID);
		}
		setHealth(getMaxHealth());
		teleportTo(Reflection.home(world.getServer(), getYaw()));
		Reflection.release(world.getServer());
	}

	// ---- chat -------------------------------------------------------------------------

	@Override
	public void readCustomDataFromNbt(net.minecraft.nbt.NbtCompound nbt) {
		super.readCustomDataFromNbt(nbt);
		if (nbt.getBoolean("Fighting")) {
			state = State.FIGHT;
		}
		if (nbt.getInt("Phase") == 2) {
			dataTracker.set(PHASE, 2);
			bar.setColor(BossBar.Color.RED);
		}
		met = nbt.getBoolean("Met");
		weakening = Math.min(MAX_WEAKENING, nbt.getInt("Weakening"));
		nameBar();
	}

	@Override
	public void writeCustomDataToNbt(net.minecraft.nbt.NbtCompound nbt) {
		super.writeCustomDataToNbt(nbt);
		nbt.putBoolean("Fighting", state == State.FIGHT || state == State.TRANSFORM);
		nbt.putInt("Phase", getPhase());
		nbt.putBoolean("Met", met);
		nbt.putInt("Weakening", weakening);
	}

	// ---- self-test hooks -------------------------------------------------------------------

	/** Self-test only: skips the conversation and fights {@code target}. */
	public void debugFight(LivingEntity target) {
		state = State.FIGHT;
		super.setTarget(target);
	}

	/** Self-test only: plays one of the new moves right now (0 whirl, 1 leap, 2 spears). */
	public void debugMove(int move) {
		LivingEntity target = getTarget();
		if (!(getWorld() instanceof ServerWorld world) || target == null) {
			return;
		}
		switch (move) {
			case 0 -> new Whirl(this).release(world, target);
			case 1 -> {
				Leap leap = new Leap(this);
				leap.windupTick(world, target, 0);
				leap.release(world, target);
			}
			default -> new Spears(this).release(world, target);
		}
	}

	/** Self-test only: answers "no" for the dummy, so the hall shatters into his reflection. */
	public void debugShatter() {
		state = State.ASKING;
		startFight("message.amethystmod.amitariel.no");
	}

	/** Self-test only: the killing blow, with his death scene. */
	public void debugDie() {
		if (getWorld() instanceof ServerWorld world) {
			beginDeath(world);
		}
	}

	/** Self-test only: his attacks by name, in the order the balance table lists them. */
	public static final List<String> ATTACKS = List.of("melee", "Lunge", "Whirl", "Leap", "Pillars", "Spears", "ShootShards", "Storm", "Blink");

	/** Self-test only: a fresh copy of one of his attacks, to be started and ticked by the test ("melee" is null). */
	public AbilityGoals.Windup debugAbility(String name) {
		return switch (name) {
			case "Blink" -> new Blink(this);
			case "Lunge" -> new Lunge(this);
			case "Pillars" -> new Pillars(this);
			case "Storm" -> new Storm(this);
			case "Whirl" -> new Whirl(this);
			case "Leap" -> new Leap(this);
			case "Spears" -> new Spears(this);
			case "ShootShards" -> shards();
			default -> null;
		};
	}

	/** Self-test only: switches to a phase at once, with its stronger blows, without the transformation scene. */
	public void debugPhase(int phase) {
		EntityAttributeInstance speed = getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
		EntityAttributeInstance damage = getAttributeInstance(EntityAttributes.GENERIC_ATTACK_DAMAGE);
		speed.removeModifier(ENRAGE_ID);
		damage.removeModifier(ENRAGE_ID);
		dataTracker.set(PHASE, phase);
		if (phase == 2) {
			speed.addPersistentModifier(new EntityAttributeModifier(ENRAGE_ID, 0.15, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
			damage.addPersistentModifier(new EntityAttributeModifier(ENRAGE_ID, 0.35, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		}
	}

	/** Self-test only: whether a blow or a whirl, leap or blink is still playing out. */
	public boolean debugBusy() {
		return busy();
	}

	public String debugState() {
		return "state " + state + ", action " + action + ", busy " + busy() + ", on ground " + isOnGround() + ", at " + getBlockPos();
	}

	// ---- the whirl and the leap play out after their wind-up -----------------------------

	boolean busy() {
		return action != ACT_NONE || lungeTicks > 0 || blinkStrike > 0;
	}

	/** Behind his target after the blink: he turns, and strikes when the delay is up if they are still in reach. */
	private void blinkStrikeTick(ServerWorld world) {
		getNavigation().stop();
		LivingEntity target = blinkTarget;
		if (target != null) {
			getLookControl().lookAt(target, 60.0f, 60.0f);
		}
		if (--blinkStrike > 0) {
			return;
		}
		blinkTarget = null;
		if (target == null || !target.isAlive()) {
			return;
		}
		Fx.sound(world, this, SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, 1.6f, 0.6f);
		Vec3d to = target.getPos().subtract(getPos()).multiply(1, 0, 1);
		if (to.lengthSquared() <= 3.6 * 3.6 && Math.abs(target.getY() - getY()) < 2.5) {
			FightLog.during("Blink", () -> {
				if (tryAttack(target)) {
					Fx.push(target, (to.lengthSquared() < 0.01 ? Vec3d.ZERO : to.normalize().multiply(1.1)).add(0, 0.3, 0));
				}
			});
		}
	}

	private float power() {
		return getPhase() == 2 ? 1.25f : 1.0f;
	}

	/** He spins with his spear held out, drifting slowly after his target and cutting all around. */
	private void spinTick(ServerWorld world) {
		getNavigation().stop();
		float yaw = getYaw() + 32.0f;
		setYaw(yaw);
		setBodyYaw(yaw);
		setHeadYaw(yaw);
		LivingEntity target = getTarget();
		if (target != null) {
			Vec3d to = target.getPos().subtract(getPos()).multiply(1, 0, 1);
			Vec3d step = to.lengthSquared() < 1 ? Vec3d.ZERO : to.normalize().multiply(0.11);
			setVelocity(step.x, horizontalCollision && isOnGround() ? 0.45 : getVelocity().y, step.z);
		}
		Vec3d c = getPos().add(0, 1.2, 0);
		if (actionTicks % 8 == 0) {
			FightLog.during("Whirl", () -> {
				for (LivingEntity e : Fx.around(world, c, 3.6, BossFx.foesOf(this))) {
					e.damage(world.getDamageSources().mobAttack(this), 6.0f * power());
					Vec3d away = e.getPos().subtract(getPos()).multiply(1, 0, 1);
					// a quick, small blow: it throws you aside, not up
					Fx.push(e, (away.lengthSquared() < 0.01 ? Vec3d.ZERO : away.normalize().multiply(0.9)).add(0, 0.1, 0));
					AmethystMob.infect(e, 100);
				}
			});
			Fx.sound(world, this, SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, 1.5f, 0.6f);
		}
		play(ANIM_SPIN, 4);
		if (--actionTicks <= 0) {
			action = ACT_NONE;
			play(ANIM_RAISE, 0);
		}
	}

	/** In the air after the leap: he steers to the marked spot and smashes the floor when he lands. */
	private void leapTick(ServerWorld world) {
		actionTicks++;
		fallDistance = 0;
		getNavigation().stop();
		int remaining = Math.max(1, LEAP_TICKS - actionTicks);
		Vec3d to = leapSpot.subtract(getPos()).multiply(1, 0, 1).multiply(1.0 / remaining);
		if (to.length() > 1.2) {
			to = to.normalize().multiply(1.2);
		}
		setVelocity(to.x, getVelocity().y, to.z);
		velocityModified = true;
		if (actionTicks % 3 == 0) {
			world.spawnParticles(ModParticles.CRYSTAL_SPARK, getX(), getY() + 1, getZ(), 2, 0.3, 0.5, 0.3, 0.05);
		}
		if ((isOnGround() && actionTicks > 6) || actionTicks > 50) {
			action = ACT_NONE;
			play(ANIM_LEAP_LAND, 6);
			Vec3d at = getPos();
			FightLog.during("Leap", () -> BossFx.erupt(world, this, at, 4.2, 13.0f * power()));
			com.amethystmod.VisualFx.burst(world, at, 0.6f, 0.45f, 0.8f, 10, BeamEffectEntity.AMETHYST);
			// crystals grow out of the floor where the spear struck, and stay a while
			for (int i = 0; i < 7; i++) {
				double a = i * Math.PI * 2 / 7 + random.nextDouble() * 0.5;
				double r = 2.2 + random.nextDouble() * 2.4;
				BossFx.spike(world, at.add(Math.cos(a) * r, 0, Math.sin(a) * r), 1.3f + random.nextFloat() * 0.6f, 70);
			}
			Cutscenes.shake(world, at, 24, 2.2f, 10);
			Fx.sound(world, this, SoundEvents.ENTITY_GENERIC_EXPLODE.value(), 1.6f, 0.7f);
			Fx.sound(world, this, SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, 2.0f, 0.5f);
		}
	}

	private static final int LEAP_TICKS = 22;

	/** While the whirl or the leap runs, his other goals (walking, abilities) stay quiet. */
	private class Busy extends net.minecraft.entity.ai.goal.Goal {
		Busy() {
			setControls(java.util.EnumSet.of(Control.MOVE, Control.LOOK, Control.JUMP));
		}

		@Override
		public boolean canStart() {
			return action != ACT_NONE || dying > 0 || state == State.SHATTER || grace > 0;
		}

		@Override
		public boolean shouldContinue() {
			return canStart();
		}
	}

	/** He raises his spear, a circle lights up around him, then he whirls. */
	private static class Whirl extends AbilityGoals.Windup {
		private final AmitarielEntity boss;

		Whirl(AmitarielEntity boss) {
			super(boss, 18, 200);
			this.boss = boss;
		}

		@Override
		protected int anim() {
			return ANIM_WHIRL;
		}

		@Override
		protected boolean inRange(LivingEntity target, double distanceSq) {
			return !boss.busy() && distanceSq <= 7 * 7;
		}

		@Override
		protected void windupTick(ServerWorld world, LivingEntity target, int elapsed) {
			if (elapsed == 0) {
				BossFx.marker(world, boss.getPos(), 3.6, 20);
				Fx.sound(world, boss, SoundEvents.ITEM_TRIDENT_RIPTIDE_1.value(), 1.5f, 0.7f);
			}
		}

		@Override
		protected void release(ServerWorld world, LivingEntity target) {
			boss.action = ACT_SPIN;
			boss.actionTicks = boss.getPhase() == 2 ? 64 : 48;
			BeamEffectEntity.whirl(world, boss, 2.6f, 0.56f, boss.actionTicks + 4, BeamEffectEntity.AMETHYST);
			Fx.sound(world, boss, SoundEvents.ITEM_TRIDENT_RIPTIDE_3.value(), 1.5f, 0.8f);
		}

		@Override
		protected int hitWindow() {
			return 70;
		}
	}

	/** He crouches, leaps high toward where you stood and drives his spear into the floor there. */
	private static class Leap extends AbilityGoals.Windup {
		private final AmitarielEntity boss;
		private Vec3d spot = Vec3d.ZERO;

		Leap(AmitarielEntity boss) {
			super(boss, 16, 210);
			this.boss = boss;
		}

		@Override
		protected int anim() {
			return ANIM_LEAP;
		}

		@Override
		protected boolean inRange(LivingEntity target, double distanceSq) {
			return !boss.busy() && boss.isOnGround() && distanceSq >= 25 && distanceSq <= 20 * 20;
		}

		@Override
		protected void windupTick(ServerWorld world, LivingEntity target, int elapsed) {
			if (elapsed == 0) {
				// the spot is marked from the start: there is time to get out of the circle
				spot = target.getPos();
				BossFx.marker(world, spot, 4.2, 16 + LEAP_TICKS + 6);
			}
		}

		@Override
		protected void release(ServerWorld world, LivingEntity target) {
			boss.leapSpot = spot;
			boss.action = ACT_LEAP;
			boss.actionTicks = 0;
			Vec3d to = spot.subtract(boss.getPos()).multiply(1, 0, 1).multiply(1.0 / LEAP_TICKS);
			boss.setVelocity(to.x, 1.0, to.z);
			boss.velocityModified = true;
			boss.play(ANIM_LEAP_AIR, 40);
			Fx.sound(world, boss, SoundEvents.ENTITY_ENDER_DRAGON_FLAP, 1.5f, 0.6f);
		}

		@Override
		protected int hitWindow() {
			return LEAP_TICKS + 34;
		}
	}

	/** Spears of light appear in a ring over his head, take aim one by one and shoot. */
	private static class Spears extends AbilityGoals.Windup {
		private final AmitarielEntity boss;

		Spears(AmitarielEntity boss) {
			super(boss, 20, 240);
			this.boss = boss;
		}

		@Override
		protected int anim() {
			return ANIM_CAST;
		}

		@Override
		protected boolean inRange(LivingEntity target, double distanceSq) {
			return !boss.busy() && distanceSq <= 30 * 30;
		}

		@Override
		protected void windupTick(ServerWorld world, LivingEntity target, int elapsed) {
			if (elapsed == 0) {
				Fx.sound(world, boss, SoundEvents.ENTITY_ILLUSIONER_PREPARE_MIRROR, 2.0f, 0.6f);
			}
		}

		@Override
		protected void release(ServerWorld world, LivingEntity target) {
			List<ServerPlayerEntity> players = boss.fighters(32);
			int count = boss.getPhase() == 2 ? 6 : 4;
			for (int i = 0; i < count; i++) {
				LivingEntity aim = players.isEmpty() ? target : players.get(i % players.size());
				PhantomSpearEntity.summon(world, boss, aim, i, count, 30 + i * 10, 9.0f * boss.power());
			}
			boss.play(ANIM_SPREAD, 30);
			Fx.sound(world, boss, SoundEvents.ENTITY_ILLUSIONER_CAST_SPELL, 2.0f, 0.7f);
		}

		@Override
		protected java.util.Collection<? extends LivingEntity> aimedAt(LivingEntity target) {
			List<ServerPlayerEntity> players = boss.fighters(32);
			return players.isEmpty() ? List.of(target) : players;
		}

		@Override
		protected int hitWindow() {
			return 150;
		}
	}

	// ---- abilities --------------------------------------------------------------------

	/** A dash across the arena that cuts through whoever it reaches. */
	private static class Lunge extends AbilityGoals.Windup {
		private final AmitarielEntity boss;

		Lunge(AmitarielEntity boss) {
			super(boss, 24, 170);
			this.boss = boss;
		}

		@Override
		protected int anim() {
			return ANIM_THRUST;
		}

		@Override
		protected boolean inRange(LivingEntity target, double distanceSq) {
			return !boss.busy() && distanceSq >= 36 && distanceSq <= 18 * 18;
		}

		/** Where he aims: fixed 8 ticks before the dash, so a step to the side in that time takes you off his line. */
		private Vec3d aim;

		@Override
		protected void windupTick(ServerWorld world, LivingEntity target, int elapsed) {
			if (elapsed % 3 == 0) {
				Vec3d eye = boss.getPos().add(0, 1.5, 0);
				world.spawnParticles(ModParticles.PRISM_FLARE, eye.x, eye.y, eye.z, 1, 0.5, 0.8, 0.5, 0.05);
			}
			if (elapsed <= 1) {
				aim = null;
			}
			if (elapsed == 16) {
				aim = target.getPos();
				Fx.sound(world, boss, SoundEvents.BLOCK_AMETHYST_BLOCK_RESONATE, 1.6f, 1.4f);
			}
		}

		@Override
		protected void release(ServerWorld world, LivingEntity target) {
			Vec3d at = aim != null ? aim : target.getPos();
			aim = null;
			Vec3d dir = at.subtract(boss.getPos()).multiply(1, 0, 1).normalize();
			boss.setVelocity(dir.x * 1.5, 0.25, dir.z * 1.5);
			boss.velocityModified = true;
			boss.lungeDir = dir;
			boss.lungeTicks = 16;
			boss.lungeHit = false;
			Fx.sound(world, boss, SoundEvents.ENTITY_ENDER_DRAGON_FLAP, 1.5f, 0.7f);
		}

		@Override
		protected int hitWindow() {
			return 20;
		}
	}

	/** Crystal pillars burst out beneath every player in the fight. */
	private static class Pillars extends AbilityGoals.Windup {
		private final AmitarielEntity boss;
		private final List<Vec3d> spots = new ArrayList<>();

		Pillars(AmitarielEntity boss) {
			super(boss, 34, 190);
			this.boss = boss;
		}

		@Override
		protected int anim() {
			return ANIM_PILLARS;
		}

		@Override
		protected boolean inRange(LivingEntity target, double distanceSq) {
			return !boss.busy() && distanceSq <= 30 * 30;
		}

		@Override
		protected void windupTick(ServerWorld world, LivingEntity target, int elapsed) {
			if (elapsed == 0) {
				spots.clear();
				for (LivingEntity p : boss.areaTargets(32)) {
					spots.add(p.getPos());
					BossFx.marker(world, p.getPos(), 2.6, 34);
				}
			}
		}

		@Override
		protected void release(ServerWorld world, LivingEntity target) {
			for (Vec3d spot : spots) {
				BossFx.erupt(world, boss, spot, 2.6, 15.0f);
			}
		}

		@Override
		protected java.util.Collection<? extends LivingEntity> aimedAt(LivingEntity target) {
			return boss.areaTargets(32);
		}

		@Override
		protected int hitWindow() {
			return 4;
		}
	}

	/** Phase 2: a rain of crystal shards falls on and around every player. */
	private static class Storm extends AbilityGoals.Windup {
		private final AmitarielEntity boss;
		private final List<Vec3d> spots = new ArrayList<>();

		Storm(AmitarielEntity boss) {
			super(boss, 44, 190);
			this.boss = boss;
		}

		@Override
		protected int anim() {
			return ANIM_STORM;
		}

		@Override
		protected boolean inRange(LivingEntity target, double distanceSq) {
			return !boss.busy() && boss.getPhase() == 2 && distanceSq <= 30 * 30;
		}

		@Override
		protected void windupTick(ServerWorld world, LivingEntity target, int elapsed) {
			if (elapsed == 0) {
				spots.clear();
				for (LivingEntity p : boss.areaTargets(32)) {
					spots.add(p.getPos());
					for (int i = 0; i < 3; i++) {
						spots.add(p.getPos().add(boss.random.nextDouble() * 12 - 6, 0, boss.random.nextDouble() * 12 - 6));
					}
				}
				Fx.sound(world, boss, SoundEvents.ENTITY_ILLUSIONER_PREPARE_MIRROR, 2.0f, 0.5f);
			}
			if (elapsed == 1) {
				for (Vec3d spot : spots) {
					BossFx.marker(world, spot, 1.6, 43);
				}
			}
			if (elapsed % 8 == 0) {
				// all the spots share one packet
				for (Vec3d spot : spots) {
					com.amethystmod.VisualFx.puff(world, ModParticles.PRISM_FLARE, spot.add(0, 12, 0), 1, 0.4, 0.0);
				}
			}
		}

		@Override
		protected void release(ServerWorld world, LivingEntity target) {
			for (Vec3d spot : spots) {
				for (int i = 0; i < 3; i++) {
					CrystalShardEntity shard = new CrystalShardEntity(world, boss, 9.0f);
					shard.setPosition(spot.x + boss.random.nextDouble() - 0.5, spot.y + 12 + i * 1.5, spot.z + boss.random.nextDouble() - 0.5);
					shard.setVelocity(0, -1, 0, 1.6f, 0.5f);
					world.spawnEntity(shard);
				}
			}
			Fx.sound(world, boss, SoundEvents.ENTITY_ILLUSIONER_CAST_SPELL, 2.0f, 0.8f);
		}

		@Override
		protected java.util.Collection<? extends LivingEntity> aimedAt(LivingEntity target) {
			return boss.areaTargets(32);
		}

		@Override
		protected int hitWindow() {
			return 50;
		}
	}

	/** Phase 2: vanishes in a flash and strikes from behind. */
	private static class Blink extends AbilityGoals.Windup {
		private final AmitarielEntity boss;

		Blink(AmitarielEntity boss) {
			super(boss, 20, 170);
			this.boss = boss;
		}

		@Override
		protected int anim() {
			return ANIM_BLINK;
		}

		@Override
		protected boolean inRange(LivingEntity target, double distanceSq) {
			return !boss.busy() && boss.getPhase() == 2 && distanceSq >= 16 && distanceSq <= 22 * 22;
		}

		@Override
		protected void windupTick(ServerWorld world, LivingEntity target, int elapsed) {
			Fx.particles(world, ParticleTypes.REVERSE_PORTAL, boss.getPos().add(0, 1.5, 0), 10, 0.5, 0.4);
		}

		@Override
		protected void release(ServerWorld world, LivingEntity target) {
			Vec3d look = target.getRotationVec(1.0f).multiply(1, 0, 1).normalize();
			Vec3d behind = target.getPos().subtract(look.multiply(2.2));
			Fx.particles(world, ModParticles.PRISM_FLARE, boss.getPos().add(0, 1.5, 0), 30, 0.6, 0.3);
			boss.requestTeleport(behind.x, behind.y, behind.z);
			boss.setYaw((float) (Math.toDegrees(Math.atan2(look.z, look.x)) - 90.0));
			Fx.particles(world, ModParticles.PRISM_FLARE, boss.getPos().add(0, 1.5, 0), 30, 0.6, 0.3);
			Fx.sound(world, boss, SoundEvents.ENTITY_ENDERMAN_TELEPORT, 2.0f, 0.6f);
			// the blow comes half a second later, announced by a crystal crack: time to turn, block or step away
			Fx.sound(world, boss, SoundEvents.BLOCK_AMETHYST_CLUSTER_BREAK, 2.0f, 1.5f);
			boss.play(ANIM_THRUST, BLINK_DELAY + 6);
			boss.blinkStrike = BLINK_DELAY;
			boss.blinkTarget = target;
		}

		@Override
		protected int hitWindow() {
			return BLINK_DELAY + 4;
		}
	}
}
