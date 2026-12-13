package com.amethystmod;

import com.amethystmod.entity.BossMob;
import com.amethystmod.entity.CrystalKin;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.stat.Stats;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * A report of every boss fight, so a playtest needs no retelling. For each player it counts, per boss attack,
 * how often the attack was aimed at them, how often it landed, was dodged or blocked by a shield, and the
 * damage before and after armour; the damage they dealt per weapon; swings that hit nothing; healing; deaths
 * and what killed them; the items used up (food, potions, totems) and the gear they wore. The boss's phases
 * are timed. Each report goes to {@code logs/latest.log} ({@code [fight]}) and to
 * {@code amethystmod/fights/<date>_<boss>.txt} in the game folder.
 *
 * <p>Attacks are named by the boss code: an attack is "launched" at its targets with a time window
 * ({@link #attack}); damage in that window that the boss deals while the attack runs ({@link #during}), or
 * through a projectile spawned by it, counts as that attack. Any other damage the boss deals is named by
 * {@link BossMob#fightAttack()}. Damage from other sources (minions, falling, the blight) is listed under
 * its own name. Costs nothing outside boss fights: every hook first checks whether a fight is running.
 */
public final class FightLog {
	/** An attack open until the boss ends it ({@link #endAttacks}). */
	public static final int OPEN = -1;
	private static final double JOIN_RANGE = 40;
	private static final double STAY_RANGE = 96;
	/** The fight ends this long after the boss vanished or the last player left or died. */
	private static final int GONE_TICKS = 300;

	private static final Map<UUID, Fight> fights = new LinkedHashMap<>();
	/** How many fights each boss has had since the server started: a new attempt after everyone died is a new report. */
	private static final Map<UUID, Integer> attempts = new HashMap<>();
	private static final Map<Entity, String> tagged = new WeakHashMap<>();
	/**
	 * Health (with absorption) just before a hit. Fabric's "damage taken" is counted before armour, Protection and
	 * Resistance, so what a hit really cost is the health it took away.
	 */
	private static final Map<LivingEntity, Float> healthBefore = new WeakHashMap<>();
	private static String current;
	private static MinecraftServer server;

	/** Self-test: told of every hit a boss lands on anything, players or not. */
	public interface HitListener {
		void hit(BossMob boss, LivingEntity victim, String attack, float raw, float taken, boolean blocked);
	}

	public static HitListener hitListener;

	private FightLog() {
	}

	/** Players spared from death in a fight (BossDeaths), and the tick it happened. */
	private static final Map<LivingEntity, Integer> spared = new java.util.WeakHashMap<>();

	public static void register() {
		ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);
		ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
			for (Fight f : List.copyOf(fights.values())) {
				end(f, "the server stopped");
			}
			server = null;
		});
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
			if (server != null && (entity instanceof BossMob || source.getAttacker() instanceof BossMob
					|| (!fights.isEmpty() && entity instanceof ServerPlayerEntity))) {
				healthBefore.put(entity, entity.getHealth() + entity.getAbsorptionAmount());
			}
			return true;
		});
		ServerLivingEntityEvents.AFTER_DAMAGE.register(FightLog::afterDamage);
		ServerLivingEntityEvents.AFTER_DEATH.register(FightLog::afterDeath);
		ServerTickEvents.END_SERVER_TICK.register(FightLog::tick);
		// projectiles and spears spawned while an attack is released carry its name
		ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
			if (current != null && !(entity instanceof LivingEntity)) {
				tagged.put(entity, current);
			}
		});
		AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
			if (!world.isClient && player instanceof ServerPlayerEntity p && !fights.isEmpty()) {
				Fight f = entity instanceof BossMob b ? fights.get(b.getUuid()) : fightOf(p);
				if (f != null) {
					f.join(p).meleeAttempts++;
				}
			}
			return ActionResult.PASS;
		});
	}

	// ---- called by the bosses ------------------------------------------------------------

	/** The boss starts {@code name} against {@code aimedAt}; damage within {@code window} ticks counts as a hit. */
	public static void attack(BossMob boss, String name, Collection<? extends LivingEntity> aimedAt, int window) {
		if (server == null) {
			return;
		}
		Fight f = null;
		for (LivingEntity e : aimedAt) {
			if (!(e instanceof ServerPlayerEntity p) || !p.isAlive()) {
				continue;
			}
			if (f == null) {
				f = fight(boss, true);
			}
			AttackStats s = f.join(p).attack(name);
			s.launched++;
			s.tracked = true;
			f.pending.add(new Pending(name, p.getUuid(), window < 0 ? Long.MAX_VALUE : f.now() + window));
		}
	}

	public static void attack(BossMob boss, String name, LivingEntity aimedAt, int window) {
		attack(boss, name, aimedAt == null ? List.of() : List.of(aimedAt), window);
	}

	/** The boss's open attacks ended: whoever they did not hit dodged them. */
	public static void endAttacks(BossMob boss) {
		Fight f = fights.get(boss.getUuid());
		if (f != null) {
			f.resolve(true);
		}
	}

	/** Runs the release of an attack: damage dealt in it, and projectiles spawned by it, are named {@code name}. */
	public static void during(String name, Runnable release) {
		String before = current;
		current = name;
		try {
			release.run();
		} finally {
			current = before;
		}
	}

	/** The attack being released right now, or null. */
	public static String current() {
		return current;
	}

	/** Something worth noting happened to a player in a fight (a crystal totem saved them, ...). */
	public static void event(ServerPlayerEntity player, String what) {
		Fight f = fightOf(player);
		if (f != null) {
			f.events.add(time(f.now() - f.start) + " " + player.getName().getString() + ": " + what);
		}
	}

	/** Mixin hook: a swing of the arm (a click), hit or not. */
	public static void swing(ServerPlayerEntity player) {
		if (!fights.isEmpty()) {
			Fight f = fightOf(player);
			if (f != null) {
				f.join(player).swings++;
			}
		}
	}

	/** Mixin hook: healing, counted only as far as it fills the health bar. */
	public static void healed(LivingEntity entity, float amount) {
		if (!fights.isEmpty() && amount > 0 && entity instanceof ServerPlayerEntity p && p.isAlive()) {
			Fight f = fightOf(p);
			if (f != null) {
				f.join(p).healed += Math.min(amount, p.getMaxHealth() - p.getHealth());
			}
		}
	}

	/** The name damage from this boss gets: the attack being released, the projectile's attack, or the boss's own. */
	public static String attackName(BossMob boss, DamageSource source) {
		if (current != null) {
			return current;
		}
		Entity direct = source.getSource();
		if (direct != null && direct != boss) {
			String tag = tagged.get(direct);
			return tag != null ? tag : id(direct);
		}
		return boss.fightAttack();
	}

	// ---- events --------------------------------------------------------------------------

	private static BossMob bossOf(DamageSource source) {
		return source.getAttacker() instanceof BossMob b ? b : null;
	}

	private static void afterDamage(LivingEntity victim, DamageSource source, float raw, float beforeArmour, boolean blocked) {
		if (server == null) {
			return;
		}
		Integer sparedAt = spared.remove(victim);
		if (sparedAt != null && sparedAt == server.getTicks()) {
			healthBefore.remove(victim);
			return;
		}
		Float before = healthBefore.remove(victim);
		float taken = before == null ? beforeArmour : Math.max(0, before - victim.getHealth() - victim.getAbsorptionAmount());
		if (victim instanceof BossMob boss) {
			bossHurt(boss, source, taken);
			return;
		}
		BossMob boss = bossOf(source);
		String name = boss != null ? attackName(boss, source) : null;
		if (boss != null && hitListener != null) {
			hitListener.hit(boss, victim, name, raw, taken, blocked);
		}
		if (!(victim instanceof ServerPlayerEntity p)) {
			if (victim instanceof CrystalKin && source.getAttacker() instanceof ServerPlayerEntity attacker) {
				Fight f = fightOf(attacker);
				if (f != null) {
					Combatant c = f.join(attacker);
					c.minionHits++;
					c.minionDamage += taken;
				}
			}
			return;
		}
		Fight f = boss != null ? fight(boss, true) : fightOf(p);
		if (f == null) {
			return;
		}
		if (name == null) {
			Entity attacker = source.getAttacker();
			name = attacker != null ? id(attacker) + (attacker instanceof CrystalKin ? " (minion)" : "")
					: source.isOf(DamageTypes.MAGIC) && p.hasStatusEffect(com.amethystmod.effect.ModEffects.BLIGHT) ? "blight (infection)"
					: "other: " + type(source);
		}
		Combatant c = f.join(p);
		AttackStats s = c.attack(name);
		Pending pending = f.find(name, p.getUuid());
		if (pending == null) {
			// not announced (environment, minions): every hit is its own attack
			s.launched++;
			if (blocked) {
				s.blocked++;
			} else {
				s.landed++;
			}
		} else if (!pending.resolved) {
			pending.resolved = true;
			if (blocked) {
				s.blocked++;
			} else {
				s.landed++;
			}
		}
		if (!blocked) {
			s.hits++;
			s.raw += raw;
			s.taken += taken;
			s.biggest = Math.max(s.biggest, taken);
		}
		c.lastHitBy = name;
		c.lowest = Math.min(c.lowest, p.getHealth() + p.getAbsorptionAmount());
	}

	private static void bossHurt(BossMob boss, DamageSource source, float taken) {
		boolean byPlayer = source.getAttacker() instanceof ServerPlayerEntity;
		Fight f = fight(boss, byPlayer);
		if (f == null) {
			return;
		}
		f.bossDamage += taken;
		if (source.getAttacker() instanceof ServerPlayerEntity p) {
			DealtStats d = f.join(p).dealt.computeIfAbsent(weapon(p, source), k -> new DealtStats());
			d.hits++;
			d.damage += taken;
			d.biggest = Math.max(d.biggest, taken);
		} else {
			f.bossOther += taken;
		}
	}

	private static void afterDeath(LivingEntity entity, DamageSource source) {
		if (server == null) {
			return;
		}
		// the game reports no "after damage" for a killing blow: count it here, for the health it took
		Float before = healthBefore.get(entity);
		if (before != null) {
			afterDamage(entity, source, before, before, false);
		}
		if (fights.isEmpty()) {
			return;
		}
		if (entity instanceof BossMob boss) {
			Fight f = fights.get(boss.getUuid());
			if (f != null) {
				end(f, "the boss was killed");
			}
			return;
		}
		if (entity instanceof ServerPlayerEntity p) {
			playerDied(p, source, "died");
		}
	}

	/**
	 * A player fell in a boss fight and was spared (see BossDeaths): the blow and the death count as
	 * they would, and the attempt ends if nobody is left standing.
	 */
	public static void fell(ServerPlayerEntity player, DamageSource source) {
		if (server == null) {
			return;
		}
		Float before = healthBefore.get(player);
		if (before != null) {
			afterDamage(player, source, before, before, false);
		}
		// the game may still report the blow after this: it is already counted
		spared.put(player, server.getTicks());
		playerDied(player, source, "fell");
	}

	private static void playerDied(ServerPlayerEntity p, DamageSource source, String verb) {
		{
			Fight f = fightOf(p);
			if (f != null) {
				Combatant c = f.join(p);
				c.deaths++;
				f.events.add(time(f.now() - f.start) + " " + p.getName().getString() + " " + verb + ", last hit by " + c.lastHitBy
						+ " (" + type(source) + ")");
				// nobody left standing: this attempt is over, and the next one gets its own report
				boolean anyone = false;
				for (Combatant other : f.players.values()) {
					ServerPlayerEntity o = server.getPlayerManager().getPlayer(other.uuid);
					if (o != null && o != p && o.isAlive() && f.boss != null && o.getWorld() == f.boss.getWorld()
							&& o.squaredDistanceTo(f.boss) < STAY_RANGE * STAY_RANGE) {
						anyone = true;
					}
				}
				if (!anyone) {
					end(f, "every player died");
				}
			}
		}
	}

	private static void tick(MinecraftServer s) {
		if (fights.isEmpty()) {
			return;
		}
		for (Fight f : List.copyOf(fights.values())) {
			f.resolve(false);
			if (s.getTicks() % 20 != 0) {
				continue;
			}
			BossMob boss = f.locate(s);
			long now = f.now();
			if (boss == null) {
				if (now - f.bossSeen > GONE_TICKS) {
					end(f, "the boss vanished (reset or unloaded)");
				}
				continue;
			}
			f.bossSeen = now;
			int phase = boss.fightPhase();
			if (phase < f.phase) {
				end(f, "the boss reset to phase " + phase);
				continue;
			}
			if (phase != f.phase) {
				f.phase = phase;
				f.events.add(time(now - f.start) + " phase " + phase + " at " + percent(boss) + " health");
			}
			boolean anyone = false;
			if (boss.getWorld() instanceof ServerWorld world) {
				for (ServerPlayerEntity p : world.getPlayers(p -> p.isAlive() && !p.isSpectator()
						&& p.squaredDistanceTo(boss) < JOIN_RANGE * JOIN_RANGE)) {
					f.join(p);
				}
				for (Combatant c : f.players.values()) {
					ServerPlayerEntity p = s.getPlayerManager().getPlayer(c.uuid);
					if (p != null && p.isAlive() && p.getWorld() == world && p.squaredDistanceTo(boss) < STAY_RANGE * STAY_RANGE) {
						anyone = true;
					}
				}
			}
			if (anyone) {
				f.playersSeen = now;
			} else if (now - f.playersSeen > GONE_TICKS) {
				end(f, "every player died or left");
			}
		}
	}

	// ---- fights --------------------------------------------------------------------------

	private static Fight fight(BossMob boss, boolean create) {
		Fight f = fights.get(boss.getUuid());
		if (f == null && create && server != null) {
			f = new Fight(boss);
			fights.put(boss.getUuid(), f);
		}
		if (f != null) {
			f.boss = boss;
		}
		return f;
	}

	private static Fight fightOf(ServerPlayerEntity player) {
		Fight found = null;
		for (Fight f : fights.values()) {
			if (f.players.containsKey(player.getUuid())) {
				found = f;
			}
		}
		return found;
	}

	private static void end(Fight f, String outcome) {
		fights.remove(f.bossUuid);
		f.resolve(true);
		if (f.bossDamage <= 0 && f.players.values().stream().allMatch(c -> c.attacks.isEmpty())) {
			return; // nothing happened: no report
		}
		String report = f.report(outcome);
		AmethystMod.LOGGER.info("[fight] {}", report);
		if (server != null) {
			try {
				Path dir = server.getRunDirectory().resolve("amethystmod").resolve("fights");
				Files.createDirectories(dir);
				String name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + "_" + f.bossId + ".txt";
				Files.writeString(dir.resolve(name), report, StandardCharsets.UTF_8);
			} catch (IOException e) {
				AmethystMod.LOGGER.warn("[fight] could not write the report: {}", e.toString());
			}
		}
	}

	private static final class Pending {
		final String attack;
		final UUID player;
		final long deadline;
		boolean resolved;

		Pending(String attack, UUID player, long deadline) {
			this.attack = attack;
			this.player = player;
			this.deadline = deadline;
		}
	}

	public static final class AttackStats {
		/** Times the attack was aimed at the player (or hit them, for attacks not announced). */
		public int launched;
		public int landed;
		public int dodged;
		public int blocked;
		/** Damage instances: one landed attack may hit several times. */
		public int hits;
		public float raw;
		public float taken;
		public float biggest;
		boolean tracked;
	}

	public static final class DealtStats {
		public int hits;
		public float damage;
		public float biggest;
	}

	public static final class Combatant {
		public final UUID uuid;
		public final String name;
		public final Map<String, AttackStats> attacks = new LinkedHashMap<>();
		public final Map<String, DealtStats> dealt = new LinkedHashMap<>();
		public int swings;
		public int meleeAttempts;
		public int minionHits;
		public float minionDamage;
		public float healed;
		public float lowest;
		public int deaths;
		String lastHitBy = "nothing yet";
		final long joined;
		final String gear;
		final Map<Item, Integer> usedBefore = new LinkedHashMap<>();
		/** The USED counts last given back from (see takeUsedUp). */
		final Map<Item, Integer> returnBase = new HashMap<>();
		/** What they carried when they joined, merged by kind: what used-up items are given back from. */
		final List<ItemStack> kit = new java.util.ArrayList<>();
		final Map<String, Integer> customBefore = new LinkedHashMap<>();

		Combatant(ServerPlayerEntity p, long joined) {
			this.uuid = p.getUuid();
			this.name = p.getName().getString();
			this.joined = joined;
			this.lowest = p.getHealth() + p.getAbsorptionAmount();
			this.gear = gear(p);
			for (Item item : Registries.ITEM) {
				int n = p.getStatHandler().getStat(Stats.USED.getOrCreateStat(item));
				if (n > 0) {
					usedBefore.put(item, n);
				}
			}
			for (int i = 0; i < p.getInventory().size(); i++) {
				ItemStack s = p.getInventory().getStack(i);
				if (s.isEmpty()) {
					continue;
				}
				ItemStack same = kit.stream().filter(k -> ItemStack.areItemsAndComponentsEqual(k, s)).findFirst().orElse(null);
				if (same != null) {
					same.increment(s.getCount());
				} else {
					kit.add(s.copy());
				}
			}
			for (Identifier stat : CUSTOM) {
				customBefore.put(stat.getPath(), p.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(stat)));
			}
		}

		public AttackStats attack(String name) {
			return attacks.computeIfAbsent(name, k -> new AttackStats());
		}
	}

	/**
	 * What the player used up in their fight since they joined it or since the last call, as stacks to
	 * give back: whitelisted items (food, potions, totems, ender pearls) by the USED statistic, copied
	 * from what they carried when they joined (so a potion comes back as the same potion), at most as
	 * many as they carried; and arrows, one per shot of a bow or crossbow, of the kinds they now lack.
	 */
	public static List<ItemStack> takeUsedUp(ServerPlayerEntity p, java.util.function.Predicate<ItemStack> returnable) {
		Fight f = fightOf(p);
		if (f == null) {
			return List.of();
		}
		Combatant c = f.join(p);
		List<ItemStack> out = new java.util.ArrayList<>();
		int shots = 0;
		for (Item item : Registries.ITEM) {
			int now = p.getStatHandler().getStat(Stats.USED.getOrCreateStat(item));
			int base = c.returnBase.getOrDefault(item, c.usedBefore.getOrDefault(item, 0));
			c.returnBase.put(item, now);
			int used = now - base;
			if (used <= 0) {
				continue;
			}
			if (item instanceof net.minecraft.item.RangedWeaponItem) {
				shots += used;
				continue;
			}
			for (ItemStack kit : c.kit) {
				if (used <= 0) {
					break;
				}
				if (kit.isOf(item) && returnable.test(kit)) {
					int n = Math.min(used, kit.getCount());
					out.add(kit.copyWithCount(n));
					used -= n;
				}
			}
		}
		for (ItemStack kit : c.kit) {
			if (shots <= 0) {
				break;
			}
			if (kit.getItem() instanceof net.minecraft.item.ArrowItem) {
				int have = 0;
				for (int i = 0; i < p.getInventory().size(); i++) {
					ItemStack s = p.getInventory().getStack(i);
					if (ItemStack.areItemsAndComponentsEqual(s, kit)) {
						have += s.getCount();
					}
				}
				int n = Math.min(shots, Math.max(0, kit.getCount() - have));
				if (n > 0) {
					out.add(kit.copyWithCount(n));
					shots -= n;
				}
			}
		}
		return out;
	}

	private static final List<Identifier> CUSTOM = List.of(Stats.DAMAGE_TAKEN, Stats.DAMAGE_BLOCKED_BY_SHIELD,
			Stats.DAMAGE_ABSORBED, Stats.DAMAGE_RESISTED);

	public static final class Fight {
		final UUID bossUuid;
		final String bossId;
		final String bossName;
		final float bossMax;
		final float scale;
		final long start;
		final String world;
		BossMob boss;
		long bossSeen;
		long playersSeen;
		int phase;
		float bossDamage;
		float bossOther;
		final Map<UUID, Combatant> players = new LinkedHashMap<>();
		final List<Pending> pending = new ArrayList<>();
		final List<String> events = new ArrayList<>();

		final int attempt;

		Fight(BossMob boss) {
			this.boss = boss;
			this.bossUuid = boss.getUuid();
			this.bossId = id(boss);
			this.bossName = boss.getName().getString();
			this.bossMax = boss.getMaxHealth();
			this.scale = boss.fightDamageScale();
			this.start = server.getTicks();
			this.world = boss.getWorld().getRegistryKey().getValue().toString();
			this.bossSeen = start;
			this.playersSeen = start;
			this.phase = boss.fightPhase();
			this.attempt = attempts.merge(bossUuid, 1, Integer::sum);
			events.add("0:00 phase " + phase + " at " + percent(boss) + " health");
		}

		long now() {
			return server == null ? start : server.getTicks();
		}

		Combatant join(ServerPlayerEntity p) {
			return players.computeIfAbsent(p.getUuid(), k -> new Combatant(p, now()));
		}

		Pending find(String attack, UUID player) {
			Pending open = null;
			for (Pending p : pending) {
				if (p.attack.equals(attack) && p.player.equals(player)) {
					if (!p.resolved) {
						return p;
					}
					open = p;
				}
			}
			return open;
		}

		/** Attacks whose window is over (or all, when {@code all}) and that never hit were dodged. */
		void resolve(boolean all) {
			long now = now();
			for (Iterator<Pending> it = pending.iterator(); it.hasNext(); ) {
				Pending p = it.next();
				if (all || p.deadline <= now) {
					if (!p.resolved) {
						Combatant c = players.get(p.player);
						if (c != null) {
							c.attack(p.attack).dodged++;
						}
					}
					it.remove();
				}
			}
		}

		BossMob locate(MinecraftServer s) {
			if (boss != null && !boss.isRemoved()) {
				return boss;
			}
			for (ServerWorld w : s.getWorlds()) {
				if (w.getEntity(bossUuid) instanceof BossMob b && !b.isRemoved()) {
					boss = b;
					return b;
				}
			}
			return null;
		}

		String report(String outcome) {
			long ticks = now() - start;
			StringBuilder out = new StringBuilder();
			out.append("=== fight with ").append(bossName).append(" (").append(bossId).append("), attempt ").append(attempt)
					.append(" since the server started ===\n");
			out.append("world ").append(world).append(", lasted ").append(time(ticks)).append(" (").append(ticks)
					.append(" ticks), outcome: ").append(outcome).append('\n');
			out.append(String.format(java.util.Locale.ROOT, "boss: %.0f health, incoming damage divided by %.2f for the players present; it took %.0f damage from players, %.0f from other sources%n",
					bossMax, scale, bossDamage - bossOther, bossOther));
			String note = boss == null ? "" : boss.fightNote();
			if (!note.isEmpty()) {
				out.append("boss state: ").append(note).append('\n');
			}
			out.append("timeline:\n");
			for (String e : events) {
				out.append("  ").append(e).append('\n');
			}
			for (Combatant c : players.values()) {
				out.append("--- ").append(c.name).append(" (joined at ").append(time(c.joined - start)).append(") ---\n");
				out.append("gear at the start: ").append(c.gear).append('\n');
				out.append("attacks against you:\n");
				out.append(String.format(java.util.Locale.ROOT, "  %-26s %8s %6s %6s %7s %5s %8s %8s %8s%n", "attack", "aimed", "hit", "dodged", "blocked",
						"hits", "raw dmg", "taken", "biggest"));
				int aimed = 0;
				int landed = 0;
				int dodged = 0;
				int blocked = 0;
				int hits = 0;
				float raw = 0;
				float taken = 0;
				for (Map.Entry<String, AttackStats> e : c.attacks.entrySet()) {
					AttackStats s = e.getValue();
					out.append(String.format(java.util.Locale.ROOT, "  %-26s %8s %6d %6s %7d %5d %8.1f %8.1f %8.1f%n", e.getKey(),
							s.tracked ? Integer.toString(s.launched) : "-", s.landed, s.tracked ? Integer.toString(s.dodged) : "-",
							s.blocked, s.hits, s.raw, s.taken, s.biggest));
					if (s.tracked) {
						aimed += s.launched;
						dodged += s.dodged;
					}
					landed += s.landed;
					blocked += s.blocked;
					hits += s.hits;
					raw += s.raw;
					taken += s.taken;
				}
				out.append(String.format(java.util.Locale.ROOT, "  %-26s %8d %6d %6d %7d %5d %8.1f %8.1f%n", "total (announced attacks)", aimed, landed, dodged,
						blocked, hits, raw, taken));
				out.append("your damage to the boss (after its armour):\n");
				float dealt = 0;
				for (Map.Entry<String, DealtStats> e : c.dealt.entrySet()) {
					DealtStats d = e.getValue();
					dealt += d.damage;
					out.append(String.format(java.util.Locale.ROOT, "  %-44s %5d hits %8.1f damage, biggest %.1f%n", e.getKey(), d.hits, d.damage, d.biggest));
				}
				out.append(String.format(java.util.Locale.ROOT, "  total %.1f (%.0f%% of its health), %.1f per second%n", dealt, bossMax > 0 ? 100 * dealt / bossMax : 0,
						ticks > 0 ? dealt * 20 / ticks : 0));
				out.append(String.format(java.util.Locale.ROOT, "damage to minions: %d hits, %.1f%n", c.minionHits, c.minionDamage));
				// arm swings also come from using items (eating, the crescent blade, blocks), so the misses are an upper bound
				out.append(String.format(java.util.Locale.ROOT, "arm swings %d, melee blows that reached a target %d, so at most %d swings missed (item uses swing the arm too)%n",
						c.swings, c.meleeAttempts, Math.max(0, c.swings - c.meleeAttempts)));
				out.append(String.format(java.util.Locale.ROOT, "healed %.1f, lowest health %.1f, deaths %d%n", c.healed, c.lowest, c.deaths));
				ServerPlayerEntity p = server == null ? null : server.getPlayerManager().getPlayer(c.uuid);
				if (p != null) {
					StringBuilder used = new StringBuilder();
					Map<String, Integer> sorted = new TreeMap<>();
					for (Item item : Registries.ITEM) {
						int n = p.getStatHandler().getStat(Stats.USED.getOrCreateStat(item)) - c.usedBefore.getOrDefault(item, 0);
						// weapons and shields count a use per blow or block: only what is used up is listed
						if (n > 0 && !item.getDefaultStack().isDamageable()) {
							sorted.put(Registries.ITEM.getId(item).getPath(), n);
						}
					}
					sorted.forEach((k, v) -> used.append(used.isEmpty() ? "" : ", ").append(k).append(" x").append(v));
					out.append("used up (eaten, drunk, thrown, totems, placed): ").append(used.isEmpty() ? "nothing" : used).append('\n');
					StringBuilder stats = new StringBuilder();
					for (Identifier stat : CUSTOM) {
						int n = p.getStatHandler().getStat(Stats.CUSTOM.getOrCreateStat(stat)) - c.customBefore.getOrDefault(stat.getPath(), 0);
						stats.append(stats.isEmpty() ? "" : ", ").append(stat.getPath()).append(' ').append(String.format(java.util.Locale.ROOT, "%.1f", n / 10.0));
					}
					out.append("game statistics (health points): ").append(stats).append('\n');
				}
			}
			return out.toString();
		}
	}

	// ---- names ---------------------------------------------------------------------------

	private static String id(Entity e) {
		return Registries.ENTITY_TYPE.getId(e.getType()).getPath();
	}

	private static String type(DamageSource source) {
		return source.getTypeRegistryEntry().getKey().map(k -> k.getValue().getPath()).orElse("unknown");
	}

	private static String item(ItemStack stack) {
		return stack.isEmpty() ? "empty hand" : Registries.ITEM.getId(stack.getItem()).getPath();
	}

	/** What the player hit with: the melee weapon, the projectile, or the held item and the damage type of an ability. */
	private static String weapon(ServerPlayerEntity p, DamageSource source) {
		Entity direct = source.getSource();
		if (direct == p && source.isOf(DamageTypes.PLAYER_ATTACK)) {
			return "melee: " + item(p.getMainHandStack());
		}
		if (direct != null && direct != p) {
			return id(direct) + " (" + type(source) + ")";
		}
		ItemStack held = p.getActiveItem().isEmpty() ? p.getMainHandStack() : p.getActiveItem();
		return item(held) + " (" + type(source) + ")";
	}

	private static String gear(ServerPlayerEntity p) {
		StringBuilder out = new StringBuilder();
		for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
				EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND}) {
			ItemStack stack = p.getEquippedStack(slot);
			out.append(out.isEmpty() ? "" : ", ").append(slot.getName()).append(' ').append(stack.isEmpty() ? "-" : item(stack));
			ItemEnchantmentsComponent ench = stack.getEnchantments();
			if (!ench.isEmpty()) {
				StringBuilder e = new StringBuilder();
				for (var entry : ench.getEnchantmentEntries()) {
					RegistryEntry<Enchantment> key = entry.getKey();
					e.append(e.isEmpty() ? "" : " ").append(key.getKey().map(k -> k.getValue().getPath()).orElse("?")).append(entry.getIntValue());
				}
				out.append(" [").append(e).append(']');
			}
		}
		// the mod's items and the usual fight supplies carried along
		Map<String, Integer> carried = new TreeMap<>();
		for (int i = 0; i < p.getInventory().size(); i++) {
			ItemStack stack = p.getInventory().getStack(i);
			Identifier id = Registries.ITEM.getId(stack.getItem());
			if (!stack.isEmpty() && (id.getNamespace().equals(AmethystMod.MOD_ID) || id.getPath().contains("apple")
					|| id.getPath().contains("totem") || id.getPath().contains("potion"))) {
				carried.merge(id.getPath(), stack.getCount(), Integer::sum);
			}
		}
		out.append("; carried: ");
		if (carried.isEmpty()) {
			out.append("nothing of note");
		} else {
			StringBuilder c = new StringBuilder();
			carried.forEach((k, v) -> c.append(c.isEmpty() ? "" : ", ").append(k).append(" x").append(v));
			out.append(c);
		}
		out.append(String.format(java.util.Locale.ROOT, "; health %.0f, absorption %.0f, armour %d", p.getHealth(), p.getAbsorptionAmount(), p.getArmor()));
		return out.toString();
	}

	private static String percent(BossMob boss) {
		return Math.round(100 * boss.getHealth() / Math.max(1, boss.getMaxHealth())) + "%";
	}

	static String time(long ticks) {
		long s = Math.max(0, ticks) / 20;
		return s / 60 + ":" + String.format(java.util.Locale.ROOT, "%02d", s % 60);
	}
}
