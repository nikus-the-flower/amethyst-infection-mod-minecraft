package com.amethystmod.world;

import com.amethystmod.AmethystMod;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameRules;
import net.minecraft.world.Heightmap;
import net.minecraft.world.PersistentState;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The four story locations in the overworld: the Upgraded Cottage starting house and the three
 * major ruins (Centre/Hub, Filan with its 3-floor Prismarine Bunker, and the Emperor's Palace).
 *
 * <p>Every new world places them at fixed coordinates within ~800 blocks of the Amethyst Tower (0, 0),
 * while {@link SiteBuilder} adapts each building cleanly to whatever hills, valleys or shores exist
 * at those coordinates on the world's seed.
 */
public final class WorldSites {
	public enum Kind {
		/** Starting Upgraded Cottage (south-west of the Tower, ~412 blocks away). */
		HOUSE(-320, 260, 42, 84),
		/** Ruins of the Centre / Hub (south-east of the Tower, ~576 blocks away). */
		RUINS(480, 320, 68, 86),
		/** Ruins of Filan: pit + altar + Ricardo + 3-floor bunker + 6 surface ruins (north-east, ~707 blocks). */
		CRATER(520, -480, 88, 112),
		/** The Emperor's Palace ruins (north-west of the Tower, ~792 blocks away). */
		CASTLE(-580, -540, 48, 72);

		public final int fixedX;
		public final int fixedZ;
		/** Clean radius kept free from surface infection painting. */
		public final int cleanRadius;
		/** Exclusion radius kept free from infection cores. */
		public final int coreFreeRadius;

		Kind(int fixedX, int fixedZ, int cleanRadius, int coreFreeRadius) {
			this.fixedX = fixedX;
			this.fixedZ = fixedZ;
			this.cleanRadius = cleanRadius;
			this.coreFreeRadius = coreFreeRadius;
		}

		public String id() {
			return name().toLowerCase();
		}

		public List<Blueprint.SitePiece> pieces(long seed) {
			return switch (this) {
				case HOUSE -> SiteDesigns.housePieces(seed);
				case RUINS -> SiteDesigns.centrePieces(seed);
				case CRATER -> SiteDesigns.filanPieces(seed);
				case CASTLE -> SiteDesigns.palacePieces(seed);
			};
		}
	}

	/** One placed story site. */
	public static final class Site {
		public final Kind kind;
		public int x;
		public int z;
		public int y;
		public boolean built;

		Site(Kind kind, int x, int z) {
			this.kind = kind;
			this.x = x;
			this.z = z;
		}

		public BlockPos origin() {
			return new BlockPos(x, y, z);
		}
	}

	public static final class State extends PersistentState {
		public final Map<Kind, Site> sites = new LinkedHashMap<>();

		public static final PersistentState.Type<State> TYPE = new PersistentState.Type<>(State::new, State::load, null);

		private static State load(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
			State s = new State();
			for (Kind k : Kind.values()) {
				if (nbt.contains(k.id())) {
					NbtCompound c = nbt.getCompound(k.id());
					Site site = new Site(k, c.getInt("x"), c.getInt("z"));
					site.y = c.getInt("y");
					site.built = c.getBoolean("built");
					s.sites.put(k, site);
				}
			}
			return s;
		}

		@Override
		public NbtCompound writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup lookup) {
			for (Site site : sites.values()) {
				NbtCompound c = new NbtCompound();
				c.putInt("x", site.x);
				c.putInt("z", site.z);
				c.putInt("y", site.y);
				c.putBoolean("built", site.built);
				nbt.put(site.kind.id(), c);
			}
			return nbt;
		}

		public static State get(ServerWorld overworld) {
			return overworld.getPersistentStateManager().getOrCreate(TYPE, "amethystmod_sites");
		}
	}

	private static final double BUILD_TRIGGER_DIST = 260.0;
	private static SiteBuilder job;

	private WorldSites() {
	}

	public static void register() {
		ServerLifecycleEvents.SERVER_STARTED.register(WorldSites::start);
		ServerTickEvents.END_SERVER_TICK.register(WorldSites::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> job = null);
		CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> commands(dispatcher));
	}

	public static Site site(MinecraftServer server, Kind kind) {
		return State.get(server.getOverworld()).sites.get(kind);
	}

	public static boolean busy() {
		return job != null;
	}

	private static void start(MinecraftServer server) {
		ServerWorld world = server.getOverworld();
		State state = State.get(world);
		boolean fresh = world.getTime() < 200 && !state.sites.containsKey(Kind.HOUSE);
		if (state.sites.size() < Kind.values().length) {
			initFixedSites(world, state);
		}
		Site house = state.sites.get(Kind.HOUSE);
		if (house != null && !house.built) {
			// The starting house is compact: build synchronously once so players spawn safely inside
			SiteBuilder b = new SiteBuilder(world, house, house.kind.pieces(seed(world, house.kind)));
			while (!b.tick()) {
				// keep building
			}
			if (fresh) {
				world.setSpawnPos(house.origin().add(-3, 0, 1), 180.0f);
				world.getGameRules().get(GameRules.SPAWN_RADIUS).set(0, server);
			}
		}
	}

	private static long seed(ServerWorld world, Kind kind) {
		return world.getSeed() * 31 + kind.ordinal() * 7919L + 0x5EEDL;
	}

	/**
	 * Places each missing story location near its fixed regional coordinates, snapping within +-120 blocks
	 * to the flattest dry landmass (avoiding sheer alpine peaks and deep oceans without loading chunks).
	 */
	private static void initFixedSites(ServerWorld world, State state) {
		for (Kind kind : Kind.values()) {
			if (!state.sites.containsKey(kind)) {
				int[] pos = snapToFlatDryLand(world, kind);
				state.sites.put(kind, new Site(kind, pos[0], pos[1]));
			}
		}
		state.markDirty();
		for (Site s : state.sites.values()) {
			AmethystMod.LOGGER.info("Amethyst site {} placed at ({}, {}) [anchor {}, {}]",
					s.kind.id(), s.x, s.z, s.kind.fixedX, s.kind.fixedZ);
		}
	}

	/** Fast noise-only search (+-120 blocks around fixedX/fixedZ) for a flat, dry plateau. */
	private static int[] snapToFlatDryLand(ServerWorld world, Kind kind) {
		var chunkMgr = world.getChunkManager();
		var gen = chunkMgr.getChunkGenerator();
		var noise = chunkMgr.getNoiseConfig();
		int sea = world.getSeaLevel();
		int span = switch (kind) {
			case HOUSE -> 14;
			case CASTLE -> 28;
			case RUINS -> 42;
			case CRATER -> 48;
		};
		int bestX = kind.fixedX;
		int bestZ = kind.fixedZ;
		double bestScore = Double.POSITIVE_INFINITY;

		for (int ox = -120; ox <= 120; ox += 40) {
			for (int oz = -120; oz <= 120; oz += 40) {
				int cx = kind.fixedX + ox;
				int cz = kind.fixedZ + oz;
				int minH = Integer.MAX_VALUE;
				int maxH = Integer.MIN_VALUE;
				int sumH = 0;
				int wet = 0;
				int[][] pts = {
						{0, 0}, {span, 0}, {-span, 0}, {0, span}, {0, -span},
						{span, span}, {-span, span}, {span, -span}, {-span, -span}
				};
				for (int[] p : pts) {
					int h = gen.getHeightInGround(cx + p[0], cz + p[1], Heightmap.Type.OCEAN_FLOOR_WG, world, noise);
					minH = Math.min(minH, h);
					maxH = Math.max(maxH, h);
					sumH += h;
					if (h < sea) {
						wet++;
					}
				}
				double avgH = sumH / (double) pts.length;
				int relief = maxH - minH;
				double score = relief * 6.5
						+ Math.max(0.0, avgH - 88.0) * 3.5
						+ wet * 160.0
						+ Math.hypot(ox, oz) * 0.25;
				if (score < bestScore) {
					bestScore = score;
					bestX = cx;
					bestZ = cz;
				}
			}
		}
		return new int[]{bestX, bestZ};
	}

	/** Ruins build incrementally when a player first approaches within 260 blocks. */
	private static void tick(MinecraftServer server) {
		if (job != null) {
			if (job.tick()) {
				job = null;
			}
			return;
		}
		if (server.getTicks() % 40 != 0) {
			return;
		}
		ServerWorld world = server.getOverworld();
		State state = State.get(world);
		for (Site site : state.sites.values()) {
			if (site.built) {
				continue;
			}
			for (ServerPlayerEntity p : world.getPlayers()) {
				double dx = p.getX() - site.x;
				double dz = p.getZ() - site.z;
				if (dx * dx + dz * dz < BUILD_TRIGGER_DIST * BUILD_TRIGGER_DIST) {
					build(world, site);
					return;
				}
			}
		}
	}

	public static void build(ServerWorld world, Site site) {
		if (job == null) {
			job = new SiteBuilder(world, site, site.kind.pieces(seed(world, site.kind)));
		}
	}

	/** Runs a site's build to completion synchronously (used by SelfTest and commands). */
	public static void buildNow(ServerWorld world, Site site) {
		SiteBuilder b = new SiteBuilder(world, site, site.kind.pieces(seed(world, site.kind)));
		while (!b.tick()) {
			// keep building
		}
	}

	private static void commands(CommandDispatcher<ServerCommandSource> dispatcher) {
		dispatcher.register(CommandManager.literal("amethyst").requires(s -> s.hasPermissionLevel(2))
				.then(CommandManager.literal("sites")
						.executes(ctx -> {
							ServerCommandSource source = ctx.getSource();
							for (Site s : State.get(source.getServer().getOverworld()).sites.values()) {
								source.sendFeedback(() -> Text.literal(s.kind.id() + ": " + s.x + " " + s.z + (s.built ? " (built)" : "")), false);
							}
							return 1;
						})
						.then(CommandManager.literal("tp").then(CommandManager.argument("site", StringArgumentType.word())
								.executes(ctx -> {
									ServerCommandSource source = ctx.getSource();
									Kind kind = Kind.valueOf(StringArgumentType.getString(ctx, "site").toUpperCase());
									Site s = site(source.getServer(), kind);
									ServerWorld world = source.getServer().getOverworld();
									world.getChunk(s.x >> 4, s.z >> 4);
									int y = s.built ? s.y : world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, s.x, s.z);
									source.getPlayerOrThrow().teleport(world, s.x + 0.5, y + 12, s.z + 0.5, 0, 30);
									return 1;
								})))
						.then(CommandManager.literal("rebuild").then(CommandManager.argument("site", StringArgumentType.word())
								.executes(ctx -> {
									ServerCommandSource source = ctx.getSource();
									Kind kind = Kind.valueOf(StringArgumentType.getString(ctx, "site").toUpperCase());
									Site s = site(source.getServer(), kind);
									s.built = false;
									build(source.getServer().getOverworld(), s);
									source.sendFeedback(() -> Text.literal("building " + kind.id()), true);
									return 1;
								})))));
	}
}
