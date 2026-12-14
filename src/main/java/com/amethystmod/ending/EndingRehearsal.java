package com.amethystmod.ending;

import com.amethystmod.AmethystMod;
import com.amethystmod.cutscene.Cutscene;
import com.amethystmod.cutscene.CutsceneDirector;
import com.amethystmod.world.AmethystWorld;
import com.amethystmod.world.TempleBuilder;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ChunkTicketType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.PersistentState;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /cutscene demo}: the whole ending, played in the real Temple of the Amethyst without changing anything.
 *
 * <ol>
 * <li>Where the player stands (world, position, view) is written down, also to the save, so a crash or a quit
 * still brings them back on their next join.</li>
 * <li>The player is taken to the impact site on the platform, safe from harm, and the temple's chunks are held
 * loaded; after {@value #PREP_TICKS} ticks (time for the client to receive the terrain) the scene starts.</li>
 * <li>The scene carries only pictures: the client hides the arena's blocks itself and throws their debris
 * ({@link EndingWorld#RUIN_VISUAL}); the server breaks nothing and the story does not move.</li>
 * <li>At the end the preview of the final screen opens; its buttons, a skip, {@code /cutscene stop}, a cancel or
 * the server stopping bring the player back where they were. A quit or a crash: on the next join.</li>
 * </ol>
 *
 * A second {@code /cutscene demo} during one keeps the first place to come back to. Server thread only.
 */
public final class EndingRehearsal {
	/** Ticks between arriving at the platform and the first frame, so the client has the temple's terrain. */
	static final int PREP_TICKS = 80;
	/** How long the preview of the final screen may stay open before the player is brought back anyway. */
	private static final int CHOICE_TIMEOUT = 20 * 180;
	private static final ChunkTicketType<ChunkPos> TICKET = ChunkTicketType.create("amethystmod_rehearsal",
			Comparator.comparingLong(ChunkPos::toLong), 60);

	/** One rehearsal in progress. */
	private static final class Run {
		final UUID player;
		final String giant;
		int prep = PREP_TICKS;
		int session = -1;
		/** Ticks left on the final screen's preview, or 0 while the scene plays. */
		int choice;

		Run(UUID player, String giant) {
			this.player = player;
			this.giant = giant;
		}
	}

	private static final Map<UUID, Run> RUNS = new HashMap<>();
	/** Players to bring home on the next tick (just joined with a return still saved). */
	private static final List<UUID> RETURNING = new ArrayList<>();
	private static int ticketTimer;

	private EndingRehearsal() {
	}

	// ---- starting -------------------------------------------------------------------------------------------

	/** Starts (or restarts) the rehearsal for a player. Returns the command result. */
	public static int start(ServerPlayerEntity player, String giant, ServerCommandSource feedback) {
		MinecraftServer server = player.getServer();
		ServerWorld amethyst = server == null ? null : server.getWorld(AmethystWorld.WORLD);
		if (amethyst == null) {
			feedback.sendError(Text.literal("The Amethyst world is missing: the rehearsal plays in its temple"));
			return 0;
		}
		if (TempleBuilder.busy() || !TempleBuilder.State.get(amethyst).built) {
			feedback.sendError(Text.literal("The Temple of the Amethyst is still being built; try again in a moment"));
			return 0;
		}
		if (player.isDead()) {
			return 0;
		}
		EndingWorld.ensureSite(amethyst);
		Returns returns = Returns.get(server);
		UUID id = player.getUuid();
		Run old = RUNS.get(id);
		if (old == null && !returns.places.containsKey(id)) {
			returns.places.put(id, Place.of(player));
			returns.markDirty();
		}
		// replace before stopping the old scene: its end handler sees it is no longer current and leaves the player be
		Run run = new Run(id, giant);
		RUNS.put(id, run);
		Cutscene current = CutsceneDirector.of(player);
		if (current != null) {
			current.end(Cutscene.Outcome.CANCELLED);
		}
		Vec3d to = EndingSite.IMPACT;
		player.stopRiding();
		player.setVelocity(Vec3d.ZERO);
		player.fallDistance = 0;
		player.teleport(amethyst, to.x, to.y, to.z, EndingSite.YAW, -8.0f);
		holdChunks(amethyst);
		feedback.sendFeedback(() -> Text.literal("Ending rehearsal in the Temple of the Amethyst: nothing in the world changes; "
				+ "you come back here when it is over"), false);
		AmethystMod.LOGGER.info("Ending rehearsal for {}", player.getName().getString());
		return 1;
	}

	private static void launch(ServerPlayerEntity player, Run run) {
		ServerWorld world = player.getServerWorld();
		Cutscene.Builder b = Cutscene.builder(CutsceneDirector.ENDING_DEMO, CutsceneDirector.ENDING_DEMO_TICKS)
				.world(world).debug().endWhenEmpty().viewers(List.of(player));
		EndingWorld.stageRehearsal(b, EndingWorld.templeLayout(), run.giant);
		b.mark(CutsceneDirector.ENDING_DEMO_TICKS - 1, (scene, skipping) -> {
			if (RUNS.get(run.player) == run) {
				for (ServerPlayerEntity viewer : scene.viewers()) {
					if (viewer.getUuid().equals(run.player) && ServerPlayNetworking.canSend(viewer, EndingPackets.Screen.ID)) {
						ServerPlayNetworking.send(viewer, new EndingPackets.Screen(true));
						run.choice = CHOICE_TIMEOUT;
					}
				}
			}
		});
		b.onEnd((scene, outcome) -> ended(world.getServer(), run, outcome));
		run.session = b.start().id();
	}

	private static void ended(MinecraftServer server, Run run, Cutscene.Outcome outcome) {
		if (RUNS.get(run.player) != run) {
			return; // a newer rehearsal took over
		}
		ServerPlayerEntity player = server.getPlayerManager().getPlayer(run.player);
		if (outcome == Cutscene.Outcome.FINISHED && run.choice > 0 && player != null) {
			return; // the final screen's preview is open: its button brings the player back
		}
		bringBack(server, run.player);
	}

	// ---- coming back ----------------------------------------------------------------------------------------

	/** A button of the final screen's preview: true if it belonged to a rehearsal (and the player goes back). */
	public static boolean onChoice(ServerPlayerEntity player) {
		Run run = RUNS.get(player.getUuid());
		if (run == null || run.choice <= 0) {
			return false;
		}
		bringBack(player.getServer(), player.getUuid());
		return true;
	}

	/** Puts the player back where the rehearsal found them (if online), and forgets the rehearsal. */
	private static void bringBack(MinecraftServer server, UUID id) {
		RUNS.remove(id);
		ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
		if (player == null) {
			return; // the saved place brings them back when they join
		}
		Returns returns = Returns.get(server);
		Place place = returns.places.remove(id);
		returns.markDirty();
		if (place == null) {
			return;
		}
		ServerWorld world = server.getWorld(place.world);
		if (world == null) {
			world = server.getOverworld();
		}
		player.stopRiding();
		player.setVelocity(Vec3d.ZERO);
		player.fallDistance = 0;
		player.teleport(world, place.pos.x, place.pos.y, place.pos.z, place.yaw, place.pitch);
		AmethystMod.LOGGER.info("Ending rehearsal over for {}: back at {} {}", player.getName().getString(), place.world.getValue(), place.pos);
	}

	/** Whether the player is in a rehearsal (they take no harm until they are back). */
	public static boolean rehearsing(ServerPlayerEntity player) {
		return RUNS.containsKey(player.getUuid());
	}

	// ---- every tick -----------------------------------------------------------------------------------------

	private static void tick(MinecraftServer server) {
		for (UUID id : new ArrayList<>(RETURNING)) {
			RETURNING.remove(id);
			if (!RUNS.containsKey(id) && Returns.get(server).places.containsKey(id)) {
				bringBack(server, id);
			}
		}
		if (RUNS.isEmpty()) {
			return;
		}
		ServerWorld amethyst = server.getWorld(AmethystWorld.WORLD);
		if (amethyst != null && --ticketTimer <= 0) {
			ticketTimer = 20;
			holdChunks(amethyst);
		}
		for (Run run : new ArrayList<>(RUNS.values())) {
			ServerPlayerEntity player = server.getPlayerManager().getPlayer(run.player);
			if (player == null) {
				RUNS.remove(run.player);
				continue;
			}
			if (run.session < 0) {
				if (player.getWorld().getRegistryKey() != AmethystWorld.WORLD) {
					// left the Amethyst world on their own before the scene began: nothing to bring back from
					RUNS.remove(run.player);
					Returns returns = Returns.get(server);
					returns.places.remove(run.player);
					returns.markDirty();
					continue;
				}
				if (--run.prep <= 0) {
					launch(player, run);
				}
			} else if (run.choice > 0 && --run.choice == 0 && CutsceneDirector.of(player) == null) {
				bringBack(server, run.player);
			}
		}
	}

	/** The temple and the platform stay loaded while someone rehearses (the ticket runs out 3 s after the last one). */
	static void holdChunks(ServerWorld world) {
		for (int cx = -3; cx <= 2; cx++) {
			for (int cz = -3; cz <= 6; cz++) {
				ChunkPos pos = new ChunkPos(cx, cz);
				world.getChunkManager().addTicket(TICKET, pos, 1, pos);
			}
		}
	}

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(EndingRehearsal::tick);
		// safe until back home: before the scene, during it and while the final screen's preview is open
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
				!(entity instanceof ServerPlayerEntity player && RUNS.containsKey(player.getUuid())
						&& !source.isIn(DamageTypeTags.BYPASSES_INVULNERABILITY)));
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (Returns.get(server).places.containsKey(handler.player.getUuid())) {
				RETURNING.add(handler.player.getUuid());
			}
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			Run run = RUNS.remove(handler.player.getUuid());
			if (run != null) {
				AmethystMod.LOGGER.info("Ending rehearsal: {} left; they come back home on their next join", handler.player.getName().getString());
			}
		});
		// died anyway (the void, /kill): they respawn as usual, there is nowhere to bring them back from
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
			if (!alive && RUNS.remove(newPlayer.getUuid()) != null) {
				Returns returns = Returns.get(newPlayer.getServer());
				returns.places.remove(newPlayer.getUuid());
				returns.markDirty();
			}
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			for (UUID id : new ArrayList<>(RUNS.keySet())) {
				bringBack(server, id);
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			RUNS.clear();
			RETURNING.clear();
		});
	}

	// ---- the save -------------------------------------------------------------------------------------------

	/** Where a player was before the rehearsal. */
	record Place(RegistryKey<World> world, Vec3d pos, float yaw, float pitch) {
		static Place of(ServerPlayerEntity player) {
			return new Place(player.getWorld().getRegistryKey(), player.getPos(), player.getYaw(), player.getPitch());
		}
	}

	/** Places to come back to, saved with the world ({@code data/amethystmod_rehearsal.dat} in the overworld). */
	static final class Returns extends PersistentState {
		static final PersistentState.Type<Returns> TYPE = new PersistentState.Type<>(Returns::new, Returns::load, null);
		final Map<UUID, Place> places = new HashMap<>();

		static Returns get(MinecraftServer server) {
			return server.getOverworld().getPersistentStateManager().getOrCreate(TYPE, "amethystmod_rehearsal");
		}

		private static Returns load(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
			Returns r = new Returns();
			for (String key : nbt.getKeys()) {
				NbtCompound p = nbt.getCompound(key);
				try {
					RegistryKey<World> world = RegistryKey.of(RegistryKeys.WORLD, Identifier.of(p.getString("world")));
					r.places.put(UUID.fromString(key), new Place(world, new Vec3d(p.getDouble("x"), p.getDouble("y"), p.getDouble("z")),
							p.getFloat("yaw"), p.getFloat("pitch")));
				} catch (RuntimeException e) {
					AmethystMod.LOGGER.warn("Ending rehearsal: skipping a broken return place {}", key);
				}
			}
			return r;
		}

		@Override
		public NbtCompound writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
			places.forEach((id, place) -> {
				NbtCompound p = new NbtCompound();
				p.putString("world", place.world.getValue().toString());
				p.putDouble("x", place.pos.x);
				p.putDouble("y", place.pos.y);
				p.putDouble("z", place.pos.z);
				p.putFloat("yaw", place.yaw);
				p.putFloat("pitch", place.pitch);
				nbt.put(id.toString(), p);
			});
			return nbt;
		}
	}
}
