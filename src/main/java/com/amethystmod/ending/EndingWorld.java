package com.amethystmod.ending;

import com.amethystmod.AmethystMod;
import com.amethystmod.cutscene.Cutscene;
import com.amethystmod.cutscene.CutsceneDirector;
import com.amethystmod.world.AmethystWorld;
import com.amethystmod.world.StoryState;
import com.amethystmod.world.TempleBuilder;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The world side of the Heart's ending, for the scene that stages it: where it happens, wrecking the arena,
 * placing the players, and what changes for good once it is over (see docs/ending-world.md).
 *
 * <p>Order of calls: {@link #prepare} → {@link #configure} on the scene's builder → essential marks call
 * {@link #moveToImpact} and {@link #breakStage} 1, 2, 3 → the end handler calls {@link #finish} (FINISHED,
 * SKIPPED) or {@link #cancel} (CANCELLED). Server thread only.
 */
public final class EndingWorld {
	public static final String ARENA = "arena";
	public static final String IMPACT = "impact";
	public static final String RIFT = "rift";
	public static final String GIANT_BASE = "giant_base";
	/** The point the scene's camera, effects and props are laid out from: the impact site on the real platform. */
	public static final String STAGE = "stage";
	/**
	 * Session param telling the client how the arena breaks: {@value #RUIN_REAL} (the server wrecks it, the client
	 * only shows the debris), {@value #RUIN_VISUAL} (a rehearsal: the client hides the blocks on its own and puts
	 * them back) or {@value #RUIN_NONE} (a stand-in place: nothing to break).
	 */
	public static final String RUIN = "ruin";
	public static final String RUIN_REAL = "real";
	public static final String RUIN_VISUAL = "visual";
	public static final String RUIN_NONE = "none";
	/** Scene ticks of the world operations; the client's choreography of the wreck uses the same numbers. */
	public static final int BREACH_TICK = 116;
	public static final int LAND_TICK = 184;
	public static final int FLOOR_TICK = 535;
	public static final int FALL_TICK = 613;

	/** Mirror of {@link EndingState#done} for hot paths (spawning, entity loading). */
	private static volatile boolean overworldCleared;
	/** Who watched each running ending scene (the scene forgets its viewers before its end handler runs). */
	private static final Map<Integer, Set<UUID>> WATCHERS = new HashMap<>();
	private static boolean siteChecked;

	private EndingWorld() {
	}

	/**
	 * The ending's fixed points. {@code temple}: the real site by the Temple of the Amethyst (built, wreckable);
	 * otherwise a stand-in laid out from the given arena and yaw, where nothing in the world changes.
	 */
	public record Layout(Vec3d arena, Vec3d impact, Vec3d rift, Vec3d giant, float yaw, boolean temple) {
		/** Free spots on the platform for {@code count} players (the first one is {@link #impact}). */
		public List<Vec3d> spots(ServerWorld world, int count) {
			if (temple) {
				return EndingSite.spots(world, count);
			}
			List<Vec3d> out = new ArrayList<>();
			for (int i = 0; i < count; i++) {
				out.add(impact);
			}
			return out;
		}
	}

	/** The temple's layout, whatever the world holds (pure numbers: for previews). */
	public static Layout templeLayout() {
		return new Layout(EndingSite.ARENA, EndingSite.IMPACT, EndingSite.IMPACT, EndingSite.ARENA, EndingSite.YAW, true);
	}

	// ---- the contract ---------------------------------------------------------------------------------------

	/**
	 * The ending's points for an arena. For the Temple of the Amethyst (the Amethyst world, {@code arena} within 12
	 * blocks of its centre) this is always the temple's own site, whatever {@code yaw} says, and the platform is
	 * built now if the world has none yet. Anywhere else a stand-in: impact 96 blocks behind the arena along
	 * {@code yaw}, nothing built and nothing to wreck.
	 */
	public static Layout prepare(ServerWorld world, Vec3d arena, float yaw) {
		if (isTemple(world, arena)) {
			ensureSite(world);
			return templeLayout();
		}
		double rad = Math.toRadians(yaw);
		// local (0, 0, -96): behind the arena, seen from where it looks
		Vec3d impact = new Vec3d(arena.x + 96 * Math.sin(rad), arena.y, arena.z - 96 * Math.cos(rad));
		return new Layout(arena, impact, impact, arena, yaw, false);
	}

	/** Adds the named points arena, impact, rift and giant_base (with the layout's yaw). Sets no actors and no timing. */
	public static void configure(Cutscene.Builder builder, Layout layout) {
		builder.point(ARENA, layout.arena(), layout.yaw());
		builder.point(IMPACT, layout.impact(), layout.yaw());
		builder.point(RIFT, layout.rift(), layout.yaw());
		builder.point(GIANT_BASE, layout.giant(), layout.yaw());
	}

	/**
	 * A stand-in layout seen from a place where nothing may change: {@code impact} where the player stands, the arena
	 * 96 blocks ahead along {@code yaw}. Nothing is built and nothing breaks.
	 */
	public static Layout standIn(Vec3d impact, float yaw) {
		double rad = Math.toRadians(yaw);
		Vec3d arena = new Vec3d(impact.x - 96 * Math.sin(rad), impact.y, impact.z + 96 * Math.cos(rad));
		return new Layout(arena, impact, impact, arena, yaw, false);
	}

	/**
	 * The story's staging: the points, the scene's {@value #STAGE} at the real impact site, and the world operations
	 * on the essential marks. Associate the scene with its viewers before the first destructive mark.
	 */
	public static void stageFinale(Cutscene.Builder builder, ServerWorld world, Layout layout) {
		configure(builder, layout);
		// Once the party lands, the boss may be outside the simulation distance.
		if (layout.temple()) {
			for (int tick=0; tick<CutsceneDirector.ENDING_DEMO_TICKS; tick+=40)
				builder.mark(tick, (scene, skipping) -> EndingRehearsal.holdChunks(world));
		}
		builder.point(STAGE, layout.impact(), layout.yaw())
				.param("giant", "apotheosis")
				.param(RUIN, layout.temple() ? RUIN_REAL : RUIN_NONE)
				.mark(0, (scene, skipping) -> remember(scene))
				.essential(BREACH_TICK, (scene, skipping) -> breakStage(scene, 1, skipping))
				.essential(LAND_TICK, (scene, skipping) -> moveToImpact(scene))
				.essential(FLOOR_TICK, (scene, skipping) -> breakStage(scene, 2, skipping))
				.essential(FALL_TICK, (scene, skipping) -> breakStage(scene, 3, skipping));
	}

	/**
	 * The same pictures with no world operation at all: the points and the scene's {@value #STAGE}. At the temple's
	 * own layout the client hides and restores the arena's blocks by itself ({@value #RUIN_VISUAL}).
	 */
	public static void stageRehearsal(Cutscene.Builder builder, Layout layout, String giant) {
		configure(builder, layout);
		builder.point(STAGE, layout.impact(), layout.yaw())
				.param("giant", giant)
				.param(RUIN, layout.temple() ? RUIN_VISUAL : RUIN_NONE);
	}

	/**
	 * Wrecks the temple's arena, stage 1 (the wall breach), 2 (the floor) or 3 (the columns and the dome), a few
	 * block layers a tick. {@code skipping}: faster and without debris. Calling it again, or for a stage already
	 * done, does nothing. For a stand-in layout it does nothing.
	 */
	public static void breakStage(Cutscene scene, int stage, boolean skipping) {
		if (stage < 1 || stage > EndingRuin.STAGES) {
			AmethystMod.LOGGER.error("Ending: no arena stage {} (1 to {})", stage, EndingRuin.STAGES);
			return;
		}
		remember(scene);
		if (!isTemple(scene)) {
			return;
		}
		MinecraftServer server = scene.world().getServer();
		EndingState state = EndingState.get(server);
		if (!state.done) {
			state.sceneActive = true;
		}
		EndingRuin.queueBreak(server, stage, skipping);
	}

	/**
	 * Puts every watching player on the platform, each on a spot of their own, still and safe from falling, and
	 * makes the scene hold them there.
	 */
	public static void moveToImpact(Cutscene scene) {
		remember(scene);
		Vec3d impact = scene.point(IMPACT);
		if (impact == null) {
			AmethystMod.LOGGER.error("Ending: scene {} has no point '{}': call EndingWorld.configure", scene.sceneId(), IMPACT);
			return;
		}
		List<ServerPlayerEntity> players = scene.viewers();
		List<Vec3d> spots = isTemple(scene) ? EndingSite.spots(scene.world(), players.size()) : null;
		for (int i = 0; i < players.size(); i++) {
			ServerPlayerEntity player = players.get(i);
			Vec3d to = spots != null ? spots.get(i) : impact;
			player.stopRiding();
			player.setVelocity(Vec3d.ZERO);
			player.fallDistance = 0;
			player.networkHandler.requestTeleport(to.x, to.y, to.z, player.getYaw(), player.getPitch());
			scene.holdAt(player, to);
		}
	}

	/**
	 * The ending happened (FINISHED or SKIPPED): finishes the wreck, changes the worlds for good, and shows the
	 * final screen to everyone who took part (now, or when they come back). Once a world; later calls do nothing.
	 */
	public static void finish(Cutscene scene) {
		MinecraftServer server = scene.world().getServer();
		Set<UUID> watchers = WATCHERS.remove(scene.id());
		Set<UUID> who = watchers != null ? watchers : new LinkedHashSet<>();
		for (ServerPlayerEntity p : scene.viewers()) {
			who.add(p.getUuid());
		}
		if (who.isEmpty()) {
			// nobody was seen watching (no mark ran): those standing by the arena took part
			Vec3d arena = scene.point(ARENA);
			for (ServerPlayerEntity p : scene.world().getPlayers()) {
				if (arena != null && p.squaredDistanceTo(arena) < 160 * 160 && !p.isSpectator()) {
					who.add(p.getUuid());
				}
			}
		}
		finish(server, isTemple(scene), who);
	}

	static void finish(MinecraftServer server, boolean temple, Set<UUID> who) {
		EndingState state = EndingState.get(server);
		if (state.done) {
			AmethystMod.LOGGER.warn("Ending: the story ending already happened in this world; nothing more to do");
			return;
		}
		state.done = true;
		state.doneAt = server.getOverworld().getTime();
		state.sceneActive = false;
		state.participants.addAll(who);
		state.screenPending.addAll(who);
		state.markDirty();
		if (temple) {
			for (int stage = 1; stage <= EndingRuin.STAGES; stage++) {
				EndingRuin.queueBreak(server, stage, true);
			}
		}
		StoryState.markHeartDefeated(server);
		overworldCleared = true;
		EndingAftermath.clearOverworld(server);
		EndingAftermath.offerScreens(server);
		AmethystMod.LOGGER.info("Ending: the story ending happened; {} took part", who.size());
	}

	/**
	 * The ending was cancelled: nothing counts, and the temple's arena is put back as it was (only where there
	 * is air: what players placed stays). A finished ending is never undone.
	 */
	public static void cancel(Cutscene scene) {
		WATCHERS.remove(scene.id());
		MinecraftServer server = scene.world().getServer();
		EndingState state = EndingState.get(server);
		if (state.done || !isTemple(scene)) {
			return;
		}
		if (state.sceneActive || state.stagesApplied != 0 || !state.queue.isEmpty()) {
			EndingRuin.queueRestore(server);
		}
		state.sceneActive = false;
		state.markDirty();
	}

	// ---- for the rest of the mod ----------------------------------------------------------------------------

	/** Whether the story ending has happened in this world (an egg Heart must not play it again). */
	public static boolean storyDone(MinecraftServer server) {
		return EndingState.get(server).done;
	}

	/** True once the ending has emptied the overworld of the Amethyst's creatures and Ricardo (no more spawning there). */
	public static boolean overworldCleared() {
		return overworldCleared;
	}

	// ---- inside -----------------------------------------------------------------------------------------------

	private static void remember(Cutscene scene) {
		Set<UUID> set = WATCHERS.computeIfAbsent(scene.id(), id -> new LinkedHashSet<>());
		for (ServerPlayerEntity p : scene.viewers()) {
			set.add(p.getUuid());
		}
	}

	static boolean isTemple(ServerWorld world, Vec3d arena) {
		return world.getRegistryKey() == AmethystWorld.WORLD && arena != null
				&& arena.squaredDistanceTo(EndingSite.ARENA.x, arena.y, EndingSite.ARENA.z) < 12 * 12
				&& Math.abs(arena.y - EndingSite.ARENA.y) < 8;
	}

	private static boolean isTemple(Cutscene scene) {
		return isTemple(scene.world(), scene.point(ARENA));
	}

	/** Builds the site by the temple if this world has none yet (into air only). */
	static void ensureSite(ServerWorld world) {
		EndingState state = EndingState.get(world.getServer());
		if (state.siteVersion < EndingSite.VERSION) {
			if (state.siteVersion == 1) EndingSite.retireOldSpikes(world);
			EndingSite.build(world);
			state.siteVersion = EndingSite.VERSION;
			state.markDirty();
		}
	}

	public static void register() {
		EndingPackets.register();
		CrystalPlain.register();
		EndingAftermath.register();
		EndingTestCommand.register();
		EndingSelfTest.register();
		EndingRehearsal.register();
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			EndingState state = EndingState.get(server);
			overworldCleared = state.done;
			siteChecked = false;
			if (state.sceneActive && !state.done) {
				// the server went down in the middle of the ending: it did not happen, the arena goes back
				AmethystMod.LOGGER.warn("Ending: the server stopped during the ending; putting the temple's arena back");
				EndingRuin.queueRestore(server);
				state.sceneActive = false;
				state.markDirty();
			}
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			EndingRuin.tick(server);
			if (!siteChecked && server.getTicks() % 40 == 0) {
				ServerWorld world = server.getWorld(AmethystWorld.WORLD);
				if (world == null) {
					siteChecked = true;
				} else if (TempleBuilder.State.get(world).built && !TempleBuilder.busy()) {
					if (EndingState.get(server).siteVersion < EndingSite.VERSION) {
						ensureSite(world);
					}
					siteChecked = true;
				}
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			overworldCleared = false;
			WATCHERS.clear();
			EndingRuin.reset();
			EndingAftermath.reset();
		});
	}
}
